package com.arabai.quranauto.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.arabai.quranauto.Graph
import com.arabai.quranauto.R
import com.arabai.quranauto.data.AudioRepository
import com.arabai.quranauto.data.Ayah
import com.arabai.quranauto.data.Selection
import androidx.media3.common.ForwardingPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.arabai.quranauto.ui.MainActivity
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import java.io.File

/**
 * Media3 library service: serves the browse tree to Android Auto (and any MediaBrowser),
 * resolves "play this range/page" requests into clipped surah audio, and plays them.
 */
@OptIn(UnstableApi::class)
class QuranPlaybackService : MediaLibraryService() {

    // A failure in background work (no internet, bad timing data…) is logged instead of killing
    // the app. Without this, one error while restoring the last selection crashed every launch.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main +
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> Log.e(TAG, "Background task failed", e) })
    private lateinit var player: ExoPlayer
    private lateinit var tree: BrowseTree
    private lateinit var queue: QueueBuilder
    private var session: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        tree = BrowseTree(Graph.meta, Graph.prefs, Graph.text,
            isDownloaded = { Graph.offline.isDownloaded(it) },
            offlineCount = { Graph.offline.downloadedCount(it) })
        queue = QueueBuilder(Graph.meta, Graph.audio, Graph.offline, Graph.text,
            artwork = runCatching { assets.open("artwork.png").use { it.readBytes() } }.getOrNull())

        // Long surahs are big (Al-Baqara ≈ 116 MB). Cache what's been streamed so replaying a
        // range doesn't re-download, and seek by bytes in these CBR files instead of scanning.
        val dataSource = CacheDataSource.Factory()
            .setCache(cache(this))
            .setUpstreamDataSourceFactory(
                DefaultDataSource.Factory(
                    this,
                    DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true),
                )
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)

        val localOrCached = LocalOrCachedDataSource.Factory(
            local = androidx.media3.datasource.FileDataSource.Factory(),
            cached = dataSource,
        )

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(localOrCached, extractors))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = player.currentMediaItemIndex
                // The whole selection wrapped around (repeat on): beep so the listener knows.
                val looped = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT ||
                    (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && idx == 0 &&
                        lastItemIndex == player.mediaItemCount - 1 && player.mediaItemCount > 1)
                lastItemIndex = idx
                repKey = null
                scheduleVerseRepeats()
                if (looped) beepThenContinue()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) beep() // selection finished (no repeat)
                if (state == Player.STATE_READY && verseMessages.isEmpty()) scheduleVerseRepeats()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                Log.i(TAG, "isPlaying=$isPlaying item=${player.currentMediaItem?.mediaId} pos=${player.currentPosition}")
                if (!isPlaying) savePosition()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.e(TAG, "Playback error", error)
            }
        })

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        player.repeatMode = if (Graph.prefs.repeatOn) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        player.addListener(object : Player.Listener {
            // Keep the car button in sync if repeat is changed from elsewhere (phone, notification).
            override fun onRepeatModeChanged(repeatMode: Int) {
                Graph.prefs.repeatOn = repeatMode != Player.REPEAT_MODE_OFF
                session?.setMediaButtonPreferences(controlButtons())
            }
        })

        // The standard ⏮ / ⏭ (car, steering wheel, Bluetooth, notification) step by verse.
        val sessionPlayer = object : ForwardingPlayer(player) {
            private val skip = listOf(
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon().addAll(*skip.toIntArray()).build()
            override fun isCommandAvailable(command: Int) = command in skip || super.isCommandAvailable(command)
            override fun seekToNext() = navigate(NavUnit.VERSE, forward = true)
            override fun seekToPrevious() = navigate(NavUnit.VERSE, forward = false)
            override fun seekToNextMediaItem() = navigate(NavUnit.VERSE, forward = true)
            override fun seekToPreviousMediaItem() = navigate(NavUnit.VERSE, forward = false)
        }

        session = MediaLibrarySession.Builder(this, sessionPlayer, Callback())
            .setSessionActivity(openApp)
            .setMediaButtonPreferences(controlButtons())
            .build()

        // Publish "now at 2:257 · page 43 · juz 3" for the phone's control pad.
        scope.launch {
            while (true) {
                delay(1_000)
                val cur = currentAyah() ?: continue
                session?.setSessionExtras(Bundle().apply {
                    putInt(EXTRA_SURAH, cur.surah)
                    putInt(EXTRA_AYAH, cur.ayah)
                    putInt(EXTRA_PAGE, Graph.meta.pageOf(cur))
                    putInt(EXTRA_JUZ, Graph.meta.juzOf(cur))
                    putInt(EXTRA_VERSE_REPEAT, Graph.prefs.verseRepeat)
                    putInt("verse_repeat_done", if (repKey == cur) repDone else 1)
                })
            }
        }

        // Save the position every few seconds so a killed process still resumes close by.
        scope.launch {
            while (true) {
                delay(5_000)
                if (player.isPlaying) savePosition()
            }
        }
        // Start with the last selection loaded (paused) so the car shows it, ready to play.
        scope.launch {
            if (player.mediaItemCount == 0) restoreLast()?.let { r ->
                if (player.mediaItemCount == 0) {
                    player.setMediaItems(r.mediaItems, r.startIndex, r.startPositionMs)
                    player.prepare()
                }
            }
        }
    }

    /**
     * Car / notification controls besides play-pause and ⏮⏭ (verse):
     *   repeat, then page ◀ ▶, surah ◀ ▶, juz ◀ ▶.
     */
    private fun controlButtons(): List<CommandButton> {
        fun nav(unit: NavUnit, forward: Boolean, icon: Int, slot: Int) =
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(icon)
                .setDisplayName((if (forward) "التالي: " else "السابق: ") + unit.label)
                .setSessionCommand(SessionCommand(navAction(unit, forward), Bundle.EMPTY))
                .setSlots(slot)
                .build()
        val on = Graph.prefs.repeatOn
        val repeat = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(if (on) R.drawable.ic_repeat_on else R.drawable.ic_repeat_off)
            .setDisplayName(if (on) "تكرار المقطع: مفعّل" else "تكرار المقطع: متوقف")
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_REPEAT, Bundle.EMPTY))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
        // Android Auto shows the custom actions in order next to ⏮ ⏭ (5 fit on a wide screen;
        // the rest go to its overflow). Most-used first: page ◀ ▶, surah ◀ ▶, repeat, juz ◀ ▶.
        // (The "secondary" slots are dropped for car/legacy controllers, so everything is OVERFLOW.)
        val o = CommandButton.SLOT_OVERFLOW
        val vr = Graph.prefs.verseRepeat
        val verseRepeat = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(
                when (vr) {
                    2 -> R.drawable.ic_verse_repeat_2
                    3 -> R.drawable.ic_verse_repeat_3
                    4 -> R.drawable.ic_verse_repeat_4
                    5 -> R.drawable.ic_verse_repeat_5
                    else -> R.drawable.ic_verse_repeat_off
                }
            )
            .setDisplayName(if (vr <= 1) "تكرار كل آية: متوقف" else "تكرار كل آية ×$vr")
            .setSessionCommand(SessionCommand(ACTION_VERSE_REPEAT, Bundle.EMPTY))
            .setSlots(o)
            .build()
        return listOf(
            nav(NavUnit.PAGE, false, R.drawable.ic_nav_page_prev, o),
            nav(NavUnit.PAGE, true, R.drawable.ic_nav_page_next, o),
            verseRepeat,
            repeat,
            nav(NavUnit.SURAH, false, R.drawable.ic_nav_surah_prev, o),
            nav(NavUnit.SURAH, true, R.drawable.ic_nav_surah_next, o),
            nav(NavUnit.JUZ, false, R.drawable.ic_nav_juz_prev, o),
            nav(NavUnit.JUZ, true, R.drawable.ic_nav_juz_next, o),
        )
    }

    // ---------- repeat each verse (×2 … ×5) ----------

    private val verseMessages = mutableListOf<androidx.media3.exoplayer.PlayerMessage>()
    private var repKey: Ayah? = null
    private var repDone = 0
    private var lastItemIndex = 0

    /**
     * Puts a marker at the end of every verse of the current clip. When playback reaches one
     * and that verse hasn't been played [Prefs.verseRepeat] times yet, it jumps back to the
     * verse's start. Markers stay armed, so they fire again on each repetition.
     */
    private fun scheduleVerseRepeats() {
        verseMessages.forEach { it.cancel() }
        verseMessages.clear()
        val times = Graph.prefs.verseRepeat
        if (times <= 1) return
        val item = player.currentMediaItem ?: return
        val idx = player.currentMediaItemIndex
        scope.launch {
            val sel = Selection.fromSpec(QueueBuilder.specOf(item.mediaId), Graph.meta) ?: return@launch
            val (surah, from, to) = Graph.meta.splitBySurah(sel.range(Graph.meta)).getOrNull(partIndex(item.mediaId)) ?: return@launch
            val ch = runCatching { Graph.audio.chapter(Graph.prefs.reciterId, surah) }.getOrNull() ?: return@launch
            if (player.currentMediaItem?.mediaId != item.mediaId) return@launch // moved on meanwhile
            val clipStart = item.clippingConfiguration.startPositionMs
            for (v in from..to) {
                val ayah = Ayah(surah, v)
                val startRel = (ch.startMs(v) - clipStart).coerceAtLeast(0L)
                // The last verse ends with the clip; others ~60 ms before the next verse begins.
                val at = if (v == to) C.TIME_END_OF_SOURCE else (ch.endMs(v) - clipStart - 60).coerceAtLeast(startRel + 1)
                verseMessages += player.createMessage { _, _ -> onVerseEnd(ayah, idx, startRel) }
                    .setLooper(mainLooper)
                    .setPosition(idx, at)
                    .setDeleteAfterDelivery(false)
                    .send()
            }
        }
    }

    private fun onVerseEnd(ayah: Ayah, idx: Int, startRel: Long) {
        val times = Graph.prefs.verseRepeat
        if (repKey != ayah) { repKey = ayah; repDone = 1 } // first time through this verse
        if (repDone < times) {
            repDone++
            Log.i(TAG, "verse repeat $ayah: play $repDone of $times")
            player.seekTo(idx, startRel)
        } else {
            repKey = null // done: let it continue to the next verse
        }
    }

    /** Car/phone button: off → ×2 → ×3 → ×4 → ×5 → off. */
    private fun cycleVerseRepeat() {
        val next = if (Graph.prefs.verseRepeat >= 5) 1 else Graph.prefs.verseRepeat + 1
        Graph.prefs.verseRepeat = next
        repKey = null
        scheduleVerseRepeats()
        session?.setMediaButtonPreferences(controlButtons())
    }

    // ---------- beep at the loop point ----------

    private val tone by lazy {
        runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70) }.getOrNull()
    }

    private fun beep() { tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 180) }

    /** Short pause + beep before the selection starts again. */
    private fun beepThenContinue() {
        if (!player.playWhenReady) return
        Log.i(TAG, "selection looped: beep")
        scope.launch {
            player.pause()
            beep()
            delay(700)
            player.play()
        }
    }

    // ---------- verse / page / surah / juz navigation ----------

    private val navigator by lazy { Navigator(Graph.meta) }

    /** The verse being recited now, from the playing clip and the surah's verse timings. */
    private suspend fun currentAyah(): Ayah? {
        val item = player.currentMediaItem ?: return null
        val sel = Selection.fromSpec(QueueBuilder.specOf(item.mediaId), Graph.meta) ?: return null
        val parts = Graph.meta.splitBySurah(sel.range(Graph.meta))
        val (surah, from, to) = parts.getOrNull(partIndex(item.mediaId)) ?: return null
        val ch = runCatching { Graph.audio.chapter(Graph.prefs.reciterId, surah) }.getOrNull() ?: return Ayah(surah, from)
        val abs = item.clippingConfiguration.startPositionMs + player.currentPosition
        return Ayah(surah, (from..to).lastOrNull { ch.startMs(it) <= abs + 30 } ?: from)
    }

    private fun partIndex(mediaId: String) = mediaId.substringAfter('#', "0").substringBefore('@').toIntOrNull() ?: 0

    /** Skip by verse / page / surah / juz: seek inside the selection, or play the target unit. */
    private fun navigate(unit: NavUnit, forward: Boolean) {
        scope.launch {
            val item = player.currentMediaItem ?: return@launch
            val meta = Graph.meta
            val sel = Selection.fromSpec(QueueBuilder.specOf(item.mediaId), meta) ?: return@launch
            val cur = currentAyah() ?: return@launch
            val reciter = Graph.prefs.reciterId
            val ch = Graph.audio.chapter(reciter, cur.surah)
            val abs = item.clippingConfiguration.startPositionMs + player.currentPosition
            val start = navigator.unitStart(unit, cur)
            val into = if (start.surah == cur.surah) abs - ch.startMs(start.ayah) else Long.MAX_VALUE
            val target = navigator.target(unit, forward, cur, into) ?: return@launch
            val play = player.playWhenReady || player.playbackState == Player.STATE_ENDED
            val range = sel.range(meta)
            Log.i(TAG, "navigate $unit ${if (forward) "+" else "-"} from $cur to $target")
            repKey = null

            if (target in range.start..range.end) {
                // Inside what's playing: just seek.
                val parts = meta.splitBySurah(range)
                val pi = parts.indexOfFirst { it.first == target.surah }
                val part = parts[pi]
                val pch = Graph.audio.chapter(reciter, target.surah)
                val clipStart = if (part.second == 1) 0L else pch.startMs(part.second)
                val pos = if (target.ayah == part.second) 0L else pch.startMs(target.ayah) - clipStart
                player.seekTo(pi, pos.coerceAtLeast(0L))
            } else {
                // Outside: play that verse / page / surah / juz.
                val next = navigator.selectionFor(unit, target)
                Graph.prefs.lastSpec = next.spec
                val items = runCatching { queue.build(next, reciter, Graph.prefs.reciterName, 1) }
                    .getOrElse { Log.e(TAG, "navigate failed", it); return@launch }
                player.setMediaItems(items, 0, 0L)
                player.prepare()
            }
            player.playWhenReady = play
        }
    }

    // ---------- reciter ----------

    /**
     * Switches reciter and rebuilds the current selection with their recording, starting at the
     * verse being recited now (verse timings differ per reciter). Null if nothing was loaded.
     */
    private suspend fun switchReciter(id: Int): MediaItemsWithStartPosition? {
        if (AudioRepository.RECITERS.none { it.id == id }) return null
        val meta = Graph.meta
        val cur = currentAyah() // uses the old reciter's timings, so ask before switching
        val spec = player.currentMediaItem?.mediaId?.let(QueueBuilder::specOf) ?: Graph.prefs.lastSpec
        Graph.prefs.reciterId = id
        Log.i(TAG, "reciter → $id (${Graph.prefs.reciterName}) at $cur")
        session?.let { s ->
            for (parent in listOf(BrowseTree.SAVED, BrowseTree.RECITERS, BrowseTree.VERSES)) {
                s.notifyChildrenChanged(parent, Int.MAX_VALUE, null)
            }
        }
        val sel = spec?.let { Selection.fromSpec(it, meta) } ?: return null
        Graph.prefs.lastSpec = sel.spec
        val items = queue.build(sel, id, Graph.prefs.reciterName, 1)
        val range = sel.range(meta)
        if (cur == null || cur !in range.start..range.end) return MediaItemsWithStartPosition(items, 0, 0L)
        val pi = meta.splitBySurah(range).indexOfFirst { it.first == cur.surah }.coerceAtLeast(0)
        val ch = Graph.audio.chapter(id, cur.surah)
        val pos = (ch.startMs(cur.ayah) - items[pi].clippingConfiguration.startPositionMs).coerceAtLeast(0L)
        return MediaItemsWithStartPosition(items, pi, pos)
    }

    private fun switchReciterNow(id: Int) {
        scope.launch {
            val play = player.playWhenReady
            val r = runCatching { switchReciter(id) }.getOrElse { Log.e(TAG, "reciter switch failed", it); null } ?: return@launch
            player.setMediaItems(r.mediaItems, r.startIndex, r.startPositionMs)
            player.prepare()
            player.playWhenReady = play
        }
    }

    private fun toggleRepeat() {
        // onRepeatModeChanged persists the choice and refreshes the button.
        player.repeatMode = if (player.repeatMode == Player.REPEAT_MODE_OFF) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    }

    /** Rebuilds the last played selection at the saved part/position, or null if there is none. */
    private suspend fun restoreLast(): MediaItemsWithStartPosition? {
        val sel = Graph.prefs.lastSpec?.let { Selection.fromSpec(it, Graph.meta) } ?: return null
        val items = runCatching { queue.build(sel, Graph.prefs.reciterId, Graph.prefs.reciterName, 1) }
            .getOrElse { Log.e(TAG, "restore failed", it); return null }
        if (items.isEmpty()) return null
        val idx = Graph.prefs.sp.getInt("last_index", 0).coerceIn(0, items.size - 1)
        val pos = Graph.prefs.sp.getLong("last_pos", 0L).coerceAtLeast(0L)
        Log.i(TAG, "Restored ${sel.spec} at part $idx, ${pos}ms")
        return MediaItemsWithStartPosition(items, idx, pos)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        savePosition()
        session?.run { player.release(); release() }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private fun savePosition() {
        if (player.mediaItemCount == 0) return
        Graph.prefs.sp.edit()
            .putInt("last_index", player.currentMediaItemIndex)
            .putLong("last_pos", player.currentPosition)
            .apply()
    }

    /** Resolves a request (media id from the browse tree / phone, or a voice query) to a queue. */
    private suspend fun resolve(request: MediaItem): List<MediaItem> {
        val meta = Graph.meta
        val sel: Selection? = Selection.fromSpec(QueueBuilder.specOf(request.mediaId), meta)
            ?: request.requestMetadata.searchQuery?.let { Graph.parser.parse(it) }
            ?: request.mediaMetadata.title?.toString()?.let { Graph.parser.parse(it) }
        if (sel == null) {
            Log.w(TAG, "Could not resolve request id='${request.mediaId}' query='${request.requestMetadata.searchQuery}'")
            return emptyList()
        }
        Graph.prefs.lastSpec = sel.spec
        Graph.prefs.sp.edit().putInt("last_index", 0).putLong("last_pos", 0L).apply()
        return runCatching {
            queue.build(sel, Graph.prefs.reciterId, Graph.prefs.reciterName, 1)
        }.onSuccess { items ->
            Log.i(TAG, "Resolved ${sel.spec} → " + items.joinToString {
                "${it.localConfiguration?.uri?.lastPathSegment}[${it.clippingConfiguration.startPositionMs}..${it.clippingConfiguration.endPositionMs}]"
            })
        }.onFailure { Log.e(TAG, "Could not load audio for ${sel.spec}", it) }
            .getOrDefault(emptyList())
    }

    private inner class Callback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_TOGGLE_REPEAT, Bundle.EMPTY))
                .add(SessionCommand(ACTION_VERSE_REPEAT, Bundle.EMPTY))
                .add(SessionCommand(ACTION_SET_RECITER, Bundle.EMPTY))
                .apply {
                    for (u in NavUnit.entries) for (f in listOf(true, false)) add(SessionCommand(navAction(u, f), Bundle.EMPTY))
                }
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_TOGGLE_REPEAT) {
                toggleRepeat()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == ACTION_VERSE_REPEAT) {
                cycleVerseRepeat()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == ACTION_SET_RECITER) {
                switchReciterNow(args.getInt(EXTRA_RECITER_ID, customCommand.customExtras.getInt(EXTRA_RECITER_ID)))
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            parseNavAction(customCommand.customAction)?.let { (unit, forward) ->
                navigate(unit, forward)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val extras = Bundle().apply {
                putBoolean(BrowseTree.SEARCH_SUPPORTED, true)
                putInt(BrowseTree.CONTENT_STYLE_BROWSABLE, BrowseTree.STYLE_LIST)
                putInt(BrowseTree.CONTENT_STYLE_PLAYABLE, BrowseTree.STYLE_LIST)
            }
            // System UI / Android Auto ask for a "recent" root to offer resuming the last selection.
            if (params?.isRecent == true) {
                val recentParams = LibraryParams.Builder().setRecent(true).build()
                return Futures.immediateFuture(LibraryResult.ofItem(tree.recentRoot(), recentParams))
            }
            val rootParams = LibraryParams.Builder().setExtras(extras).build()
            return Futures.immediateFuture(LibraryResult.ofItem(tree.root(), rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val all = tree.children(parentId)
                ?: return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItemList(paged(all, page, pageSize), params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            if (mediaId.startsWith(BrowseTree.RECITER_PREFIX)) {
                val r = AudioRepository.RECITERS.firstOrNull { it.id == mediaId.removePrefix(BrowseTree.RECITER_PREFIX).toIntOrNull() }
                    ?: return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
                return Futures.immediateFuture(LibraryResult.ofItem(tree.reciterItem(r), null))
            }
            val sel = Selection.fromSpec(QueueBuilder.specOf(mediaId), Graph.meta)
                ?: return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(tree.itemFor(sel), null))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            session.notifySearchResultChanged(browser, query, searchResults(query).size, params)
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            Futures.immediateFuture(LibraryResult.ofItemList(paged(searchResults(query), page, pageSize), params))

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            val first = mediaItems.firstOrNull()
            // Car: a reciter was tapped → switch and continue what was playing.
            first?.mediaId?.takeIf { it.startsWith(BrowseTree.RECITER_PREFIX) }?.let { id ->
                val rid = id.removePrefix(BrowseTree.RECITER_PREFIX).toIntOrNull() ?: 0
                return@future runCatching { switchReciter(rid) }.getOrNull()
                    ?: restoreLast()
                    ?: MediaItemsWithStartPosition(emptyList(), 0, C.TIME_UNSET)
            }
            val items = first?.let { resolve(it) }.orEmpty()
            // If a controller resumes a specific segment (e.g. "juz:1#1"), start there.
            val segIndex = first?.mediaId?.let { id -> items.indexOfFirst { it.mediaId == id } } ?: -1
            MediaItemsWithStartPosition(
                items,
                if (segIndex >= 0) segIndex else 0,
                if (segIndex >= 0 && startPositionMs != C.TIME_UNSET) startPositionMs else C.TIME_UNSET,
            )
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            mediaItems.flatMap { resolve(it) }.toMutableList()
        }

        @Deprecated("Media3 keeps this overload for compatibility")
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            restoreLast() ?: run {
                Graph.prefs.lastSpec = Selection.WholeSurah(1).spec
                restoreLast() ?: MediaItemsWithStartPosition(emptyList(), 0, C.TIME_UNSET)
            }
        }
    }

    private fun searchResults(query: String): List<MediaItem> {
        val meta = Graph.meta
        val out = LinkedHashMap<String, MediaItem>()
        Graph.parser.parse(query)?.let { out[it.spec] = tree.itemFor(it) }
        // Also offer surah-name matches ("kahf" → Al-Kahf) for partial queries.
        Graph.parser.matchSurahName(query)?.let { n ->
            val s = Selection.WholeSurah(n)
            out.putIfAbsent(s.spec, tree.itemFor(s))
        }
        Graph.prefs.saved.filter { it.label.contains(query, ignoreCase = true) }.forEach { saved ->
            Selection.fromSpec(saved.spec, meta)?.let { out.putIfAbsent(it.spec, tree.itemFor(it, saved.label)) }
        }
        return out.values.toList()
    }

    private fun <T> paged(all: List<T>, page: Int, pageSize: Int): ImmutableList<T> {
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE) return ImmutableList.copyOf(all)
        val from = (page.toLong() * pageSize).coerceAtMost(all.size.toLong()).toInt()
        val to = (from + pageSize).coerceAtMost(all.size)
        return ImmutableList.copyOf(all.subList(from, to))
    }

    companion object {
        private const val TAG = "QuranPlayback"
        const val ACTION_TOGGLE_REPEAT = "com.arabai.quranauto.TOGGLE_REPEAT"
        const val ACTION_VERSE_REPEAT = "com.arabai.quranauto.VERSE_REPEAT"
        const val EXTRA_VERSE_REPEAT = "verse_repeat"
        const val ACTION_SET_RECITER = "com.arabai.quranauto.SET_RECITER"
        const val EXTRA_RECITER_ID = "reciter_id"
        private const val NAV_PREFIX = "com.arabai.quranauto.NAV."

        /** e.g. "com.arabai.quranauto.NAV.PAGE.NEXT" — also sent by the phone's control pad. */
        fun navAction(unit: NavUnit, forward: Boolean) = NAV_PREFIX + unit.name + if (forward) ".NEXT" else ".PREV"

        fun parseNavAction(action: String): Pair<NavUnit, Boolean>? {
            if (!action.startsWith(NAV_PREFIX)) return null
            val (u, d) = action.removePrefix(NAV_PREFIX).split('.').takeIf { it.size == 2 } ?: return null
            val unit = NavUnit.entries.firstOrNull { it.name == u } ?: return null
            return unit to (d == "NEXT")
        }

        // Session extras: where playback is now.
        const val EXTRA_SURAH = "now_surah"
        const val EXTRA_AYAH = "now_ayah"
        const val EXTRA_PAGE = "now_page"
        const val EXTRA_JUZ = "now_juz"
        @Volatile private var sharedCache: SimpleCache? = null

        fun cache(ctx: android.content.Context): SimpleCache = sharedCache ?: synchronized(this) {
            sharedCache ?: SimpleCache(
                File(ctx.cacheDir, "audio"),
                LeastRecentlyUsedCacheEvictor(1024L * 1024 * 1024), // 1 GB
                StandaloneDatabaseProvider(ctx),
            ).also { sharedCache = it }
        }
    }
}
