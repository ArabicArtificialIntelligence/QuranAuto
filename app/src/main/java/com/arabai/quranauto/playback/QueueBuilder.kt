package com.arabai.quranauto.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.core.net.toUri
import com.arabai.quranauto.data.AudioRepository
import com.arabai.quranauto.data.QuranMeta
import com.arabai.quranauto.data.Selection

/**
 * Converts a [Selection] into a playlist of *clipped* surah recordings.
 *
 * A selection inside one surah becomes a single MediaItem whose ClippingConfiguration starts
 * at the first verse's timestamp and ends where the last verse finishes. A selection spanning
 * several surahs (a page, a juz…) becomes one clipped item per surah, played gaplessly.
 */
class QueueBuilder(
    private val meta: QuranMeta,
    private val audio: AudioRepository,
    private val offline: com.arabai.quranauto.data.OfflineStore? = null,
    private val text: com.arabai.quranauto.data.QuranText? = null,
    /** PNG shown as the cover in the car and notification, in place of the art inside the MP3s. */
    private val artwork: ByteArray? = null,
) {

    /**
     * The line shown under the title while playing: how the selection starts and how it ends,
     * e.g. "من: اللَّهُ لَا إِلَٰهَ إِلَّا … ← إلى: وَإِذْ قَالَ إِبْرَاهِيمُ رَبِّ …".
     */
    fun fromToLines(sel: Selection): Pair<String, String?>? {
        val t = text ?: return null
        val r = sel.range(meta)
        // RLM makes each line right-to-left, so a narrow car screen cuts the end, not "من".
        if (r.start == r.end) return "‏" + fit(r.start.surah, r.start.ayah, 40) to null
        val from = fit(r.start.surah, r.start.ayah, 32)
        val to = fit(r.end.surah, r.end.ayah, 32)
        return "‏من: $from" to "‏إلى: $to"
    }

    /** Opening words of a verse, as many as fit in [maxLetters] letters (diacritics don't take space). */
    private fun fit(surah: Int, ayah: Int, maxLetters: Int): String {
        val t = text!!
        for (words in 6 downTo 2) {
            val s = t.opening(surah, ayah, words)
            if (s.count { it.isLetter() || it == ' ' } <= maxLetters) return s
        }
        return t.opening(surah, ayah, 2)
    }

    /**
     * One line for car screens (Android Auto shows a single line under the title):
     * "من: اللَّهُ لَا إِلَٰهَ … ← إلى: وَإِذْ قَالَ …".
     */
    fun fromToOneLine(sel: Selection): String? {
        if (text == null) return null
        val r = sel.range(meta)
        if (r.start == r.end) return "‏" + fit(r.start.surah, r.start.ayah, 40)
        return "‏من: ${fit(r.start.surah, r.start.ayah, 20)} ← إلى: ${fit(r.end.surah, r.end.ayah, 20)}"
    }

    suspend fun build(sel: Selection, reciterId: Int, reciterName: String, repeat: Int): List<MediaItem> {
        val parts = meta.splitBySurah(sel.range(meta))
        val fromTo = fromToLines(sel)
        val oneLine = fromToOneLine(sel)
        // The phone shows من and إلى on two separate lines from these extras.
        val extras = android.os.Bundle().apply {
            fromTo?.first?.let { putString(EXTRA_FROM_LINE, it) }
            fromTo?.second?.let { putString(EXTRA_TO_LINE, it) }
        }
        val once = parts.mapIndexed { i, (surah, fromAyah, toAyah) ->
            val ch = audio.chapter(reciterId, surah)
            val ayahs = meta.surah(surah).ayahCount
            // Verse 1 starts at 0 so the isti'adha/basmala preamble is kept.
            val startMs = if (fromAyah == 1) 0L else ch.startMs(fromAyah)
            val endMs = if (toAyah >= ayahs) C.TIME_END_OF_SOURCE else ch.endMs(toAyah)
            val partTitle = meta.describe(com.arabai.quranauto.data.AyahRange(
                com.arabai.quranauto.data.Ayah(surah, fromAyah), com.arabai.quranauto.data.Ayah(surah, toAyah)))
            val title = if (parts.size == 1) sel.title(meta) else "${sel.title(meta)} · $partTitle"
            // Use the downloaded file when it's on the phone; otherwise stream.
            val uri = offline?.fileFor(surah)?.takeIf { it.exists() }?.let { android.net.Uri.fromFile(it) } ?: ch.url.toUri()
            MediaItem.Builder()
                .setMediaId("${sel.spec}#$i")
                .setUri(uri)
                .setMimeType("audio/mpeg")
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(endMs)
                        .build()
                )
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setDisplayTitle(title)
                        // Android Auto shows the title plus one line (artist): put من … ← إلى … there.
                        .setArtist(oneLine ?: reciterName)
                        .setSubtitle(oneLine ?: reciterName)
                        .setAlbumTitle("$reciterName · ${sel.subtitle(meta)}")
                        .setAlbumArtist(reciterName)
                        // Overrides the cover embedded in the MP3 files (the source site's logo).
                        .apply { artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) } }
                        .setExtras(extras)
                        .setIsPlayable(true)
                        .setIsBrowsable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                        .build()
                )
                .build()
        }
        val times = repeat.coerceAtLeast(1)
        return if (times == 1) once else (0 until times).flatMap { r ->
            once.map { it.buildUpon().setMediaId("${it.mediaId}@$r").build() }
        }
    }

    companion object {
        const val EXTRA_FROM_LINE = "from_line"
        const val EXTRA_TO_LINE = "to_line"

        /** "page:50#1@2" → "page:50" */
        fun specOf(mediaId: String) = mediaId.substringBefore('#').substringBefore('@')
    }
}
