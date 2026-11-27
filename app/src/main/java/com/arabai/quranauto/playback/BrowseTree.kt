package com.arabai.quranauto.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.arabai.quranauto.data.AudioRepository
import com.arabai.quranauto.data.Ayah
import com.arabai.quranauto.data.Prefs
import com.arabai.quranauto.data.QuranMeta
import com.arabai.quranauto.data.Selection

/**
 * What the car screen shows. The four top-level folders become Android Auto's tabs:
 *
 *  Verses  → surah → (block of 20) → "From verse N" → "To verse M"  ▶ plays N–M
 *  Pages   → juz group → "From page N" → "Page N only" / "To page M" ▶ plays N–M
 *  Juz     → Juz 1 … Juz 30                                         ▶ plays the juz
 *  Saved   → last played + ranges saved on the phone                 ▶
 *
 * Everything is picked by tapping; no typing needed while driving. Voice search
 * ("play Baqarah 255 to 260", "page 50 to 52", "juz 30") reaches the same playlists.
 */
class BrowseTree(
    private val meta: QuranMeta,
    private val prefs: Prefs,
    private val text: com.arabai.quranauto.data.QuranText,
    /** Whether a surah's audio is downloaded on the phone (plays with no internet). */
    private val isDownloaded: (Int) -> Boolean = { false },
    /** How many surahs of a reciter are on the phone. */
    private val offlineCount: (Int) -> Int = { 0 },
) {
    /** All surahs a selection needs are on the phone. */
    private fun offline(sel: Selection) = meta.splitBySurah(sel.range(meta)).all { isDownloaded(it.first) }

    private fun downloadedExtras(on: Boolean): Bundle? =
        if (on) Bundle().apply { putLong(EXTRA_DOWNLOAD_STATUS, STATUS_DOWNLOADED) } else null

    fun root(): MediaItem = folder(ROOT, "القرآن")

    /** Root offered to the system for "resume where you left off". */
    fun recentRoot(): MediaItem = folder(RECENT, "الأخيرة")

    fun children(parentId: String): List<MediaItem>? {
        val parts = parentId.split(":")
        val kind = parts[0]
        val a = parts.getOrNull(1)?.toIntOrNull()
        val b = parts.getOrNull(2)?.toIntOrNull()
        return when (kind) {
            ROOT -> listOf(
                folder(VERSES, "الآيات"),
                folder(PAGES, "الصفحات"),
                folder(JUZ, "الأجزاء"),
                folder(SAVED, "المحفوظة"),
            )

            // ---------- Verses: surah → from → to ----------
            VERSES -> meta.surahs.map { s ->
                val off = isDownloaded(s.number)
                folder(
                    "$SURAH:${s.number}", "${s.number} · سورة ${s.arabicName}",
                    (if (off) "✓ على الهاتف · " else "") + ayat(s.ayahCount),
                    downloadedExtras(off),
                )
            }
            SURAH -> a?.takeIf { it in 1..114 }?.let { surahStartChoices(it) }
            START_BLOCK -> if (a != null && b != null && a in 1..114) {
                val last = meta.surah(a).ayahCount
                (b..minOf(b + BLOCK - 1, last)).map { startFolder(a, it) }
            } else null
            FROM_VERSE -> if (a != null && b != null && meta.isValid(Ayah(a, b))) endChoices(a, b) else null
            // "To verses 61-80" block inside the same surah: tb:surah:from:blockStart
            TO_BLOCK -> {
                val c = parts.getOrNull(3)?.toIntOrNull()
                if (a != null && b != null && c != null && meta.isValid(Ayah(a, b)) && meta.isValid(Ayah(a, c))) {
                    val last = meta.surah(a).ayahCount
                    (c..minOf(c + BLOCK - 1, last)).map { toVerse(Ayah(a, b), Ayah(a, it)) }
                } else null
            }
            // "Continue into a later surah": tl:surah:from → list of later surahs
            TO_LATER -> if (a != null && b != null && meta.isValid(Ayah(a, b))) {
                (a + 1..114).map { s2 ->
                    val s = meta.surah(s2)
                    folder("$TO_SURAH:$a:$b:$s2", "إلى ${s2} · سورة ${s.arabicName}", ayat(s.ayahCount))
                }
            } else null
            // Pick the last verse inside that later surah: ts:surah:from:surah2[:blockStart]
            TO_SURAH -> {
                val s2 = parts.getOrNull(3)?.toIntOrNull()
                val blk = parts.getOrNull(4)?.toIntOrNull()
                if (a != null && b != null && s2 != null && meta.isValid(Ayah(a, b)) && s2 in (a + 1)..114) {
                    laterSurahEndChoices(Ayah(a, b), s2, blk)
                } else null
            }

            // ---------- Pages: from → to ----------
            PAGES -> (1..meta.juzCount).map { j ->
                val p = pagesStartingInJuz(j)
                folder("$PAGE_GROUP:$j", "الصفحات ⁦${p.first}-${p.last}⁩", "الجزء $j")
            }
            PAGE_GROUP -> a?.takeIf { it in 1..meta.juzCount }?.let { j ->
                pagesStartingInJuz(j).map { p ->
                    folder("$FROM_PAGE:$p", "من صفحة $p · ${meta.describe(meta.pageRange(p))}", pageOpening(p))
                }
            }
            FROM_PAGE -> a?.takeIf { it in 1..meta.pageCount }?.let { p ->
                buildList {
                    val near = minOf(p + MAX_PAGES - 1, meta.pageCount)
                    for (q in p..near) add(toPage(p, q))
                    // Farther pages, grouped by juz: "To a page in Juz 7 · pp. 121-141"
                    if (near < meta.pageCount) {
                        for (j in 1..meta.juzCount) {
                            val pr = pagesStartingInJuz(j)
                            val from = maxOf(pr.first, near + 1)
                            if (from > pr.last) continue
                            add(folder("$TO_PAGE_GROUP:$p:$j", "إلى صفحة في الجزء $j", "الصفحات ⁦$from-${pr.last}⁩"))
                        }
                    }
                }
            }
            // tg:fromPage:juz → the pages of that juz (after the near ones)
            TO_PAGE_GROUP -> if (a != null && b != null && a in 1..meta.pageCount && b in 1..meta.juzCount) {
                val pr = pagesStartingInJuz(b)
                (maxOf(pr.first, a + MAX_PAGES)..pr.last).map { q -> toPage(a, q) }
            } else null

            // ---------- Juz: from → to ----------
            JUZ -> (1..meta.juzCount).map { j ->
                folder("$FROM_JUZ:$j", "من الجزء $j", meta.describe(meta.juzRange(j)))
            }
            FROM_JUZ -> a?.takeIf { it in 1..meta.juzCount }?.let { j ->
                (j..meta.juzCount).map { k ->
                    playable(
                        Selection.Juz(j, k),
                        if (k == j) "الجزء $j فقط" else "إلى الجزء $k · ${count(k - j + 1, "جزء واحد", "جزآن", "أجزاء", "جزءًا")}",
                        if (k == j) meta.describe(meta.juzRange(j)) else "ينتهي عند: " + meta.describe(meta.juzRange(k)),
                    )
                }
            }

            RECENT -> listOfNotNull(prefs.lastSpec?.let { Selection.fromSpec(it, meta) }?.let { playable(it) })

            // ---------- Saved ----------
            SAVED -> buildList {
                val r = AudioRepository.reciter(prefs.reciterId)
                add(folder(RECITERS, "🎙 القارئ: ${r.arabicName}", "اضغط لتغيير القارئ"))
                prefs.lastSpec?.let { Selection.fromSpec(it, meta) }?.let {
                    add(playable(it, "آخر تشغيل: ${it.title(meta)}"))
                }
                prefs.saved.forEach { s ->
                    Selection.fromSpec(s.spec, meta)?.let { add(playable(it, s.label)) }
                }
            }
            // Tapping a reciter switches to them and continues the current selection.
            RECITERS -> AudioRepository.RECITERS.map(::reciterItem)
            else -> null
        }
    }

    fun reciterItem(r: com.arabai.quranauto.data.Reciter): MediaItem {
        val current = r.id == prefs.reciterId
        val n = offlineCount(r.id)
        val sub = when {
            n >= 114 -> "✓ القرآن كاملًا على الهاتف"
            n > 0 -> "$n سورة على الهاتف"
            else -> "عبر الإنترنت"
        }
        return MediaItem.Builder()
            .setMediaId(RECITER_PREFIX + r.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle((if (current) "✓ " else "") + r.arabicName)
                    .setSubtitle(sub)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setExtras(downloadedExtras(n >= 114))
                    .build()
            ).build()
    }

    private fun ayat(n: Int) = Selection.ayatCount(n)

    /** Arabic count phrase: 1 → one, 2 → two, 3-10 → "n plural", 11+ → "n singular". */
    private fun count(n: Int, one: String, two: String, plural: String, many: String) = when {
        n == 1 -> one
        n == 2 -> two
        n % 100 in 3..10 -> "$n $plural"
        else -> "$n $many"
    }

    /** Short surahs list every start verse; long ones are split into blocks of 20 first. */
    private fun surahStartChoices(n: Int): List<MediaItem> = buildList {
        val count = meta.surah(n).ayahCount
        add(playable(Selection.WholeSurah(n), "▶ السورة كاملة"))
        if (count <= DIRECT_LIMIT) {
            for (v in 1..count) add(startFolder(n, v))
        } else {
            for (v in 1..count step BLOCK) {
                val end = minOf(v + BLOCK - 1, count)
                add(folder("$START_BLOCK:$n:$v", "من الآيات ⁦$v-$end⁩",
                    "ص ⁦${meta.pageOf(Ayah(n, v))}-${meta.pageOf(Ayah(n, end))}⁩"))
            }
        }
    }

    /** How a mushaf page begins: the opening words of its first verse. */
    private fun pageOpening(page: Int): String = meta.pageRange(page).start.let { text.opening(it.surah, it.ayah) }

    /** "From verse 255 · p. 42" with the verse's opening words underneath. */
    private fun startFolder(surah: Int, v: Int) =
        folder("$FROM_VERSE:$surah:$v", "من الآية $v · ص ${meta.pageOf(Ayah(surah, v))}", text.opening(surah, v))

    /**
     * After choosing the first verse, pick the last one (each option shows how it begins):
     * the next 20 verses directly, the rest of the surah in blocks of 20, the end of the surah,
     * or "into a later surah" for ranges that cross surahs.
     */
    private fun endChoices(surah: Int, from: Int): List<MediaItem> = buildList {
        val last = meta.surah(surah).ayahCount
        val start = Ayah(surah, from)
        fun to(ayah: Int, label: String) =
            playable(Selection.Verses(start, Ayah(surah, ayah)), label, text.opening(surah, ayah))

        add(to(from, "الآية $from فقط"))
        // Until the end of the mushaf page this verse is on.
        val pageEnd = meta.pageRange(meta.pageOf(start)).end
        if (pageEnd.surah == surah && pageEnd.ayah > from) {
            add(to(pageEnd.ayah, "إلى آخر الصفحة ${meta.pageOf(start)} · الآية ${pageEnd.ayah}"))
        }
        val near = minOf(from + NEAR_VERSES, last)
        for (ayah in from + 1..near) add(toVerse(start, Ayah(surah, ayah)))
        for (blockStart in near + 1..last step BLOCK) {
            val blockEnd = minOf(blockStart + BLOCK - 1, last)
            add(folder("$TO_BLOCK:$surah:$from:$blockStart", "إلى الآيات ⁦$blockStart-$blockEnd⁩",
                "ص ⁦${meta.pageOf(Ayah(surah, blockStart))}-${meta.pageOf(Ayah(surah, blockEnd))}⁩"))
        }
        if (last > from) add(to(last, "إلى آخر السورة · الآية $last"))
        if (surah < 114) add(folder("$TO_LATER:$surah:$from", "المتابعة إلى سورة تالية…", "مقطع يمتد عبر أكثر من سورة"))
    }

    private fun toVerse(start: Ayah, end: Ayah): MediaItem {
        val n = meta.verseCount(com.arabai.quranauto.data.AyahRange(start, end))
        val label = if (end.surah == start.surah) "إلى الآية ${end.ayah} · ${ayat(n)}"
        else "إلى ${meta.surah(end.surah).arabicName} ${end.ayah} · ${ayat(n)}"
        return playable(Selection.Verses(start, end), label, text.opening(end.surah, end.ayah))
    }

    /** Last verse inside a later surah: whole surah end first, then verses (blocks of 20 if long). */
    private fun laterSurahEndChoices(start: Ayah, s2: Int, block: Int?): List<MediaItem> = buildList {
        val count = meta.surah(s2).ayahCount
        if (block != null) {
            for (v in block..minOf(block + BLOCK - 1, count)) add(toVerse(start, Ayah(s2, v)))
            return@buildList
        }
        add(playable(Selection.Verses(start, Ayah(s2, count)), "إلى آخر سورة ${meta.surah(s2).arabicName}", text.opening(s2, count)))
        if (count <= DIRECT_LIMIT) {
            for (v in 1..count) add(toVerse(start, Ayah(s2, v)))
        } else {
            for (v in 1..count step BLOCK) {
                val e = minOf(v + BLOCK - 1, count)
                add(folder("$TO_SURAH:${start.surah}:${start.ayah}:$s2:$v", "إلى الآيات ⁦$v-$e⁩", "ص ⁦${meta.pageOf(Ayah(s2, v))}-${meta.pageOf(Ayah(s2, e))}⁩"))
            }
        }
    }

    private fun toPage(from: Int, q: Int) = playable(
        Selection.Pages(from, q),
        if (q == from) "الصفحة $from فقط" else "إلى صفحة $q · ${count(q - from + 1, "صفحة واحدة", "صفحتان", "صفحات", "صفحة")}",
        pageOpening(q),
    )

    /** A page belongs to the juz in which it starts, so every page appears exactly once. */
    private fun pagesStartingInJuz(j: Int): IntRange {
        val first = if (j == 1) 1 else meta.pageOf(meta.juzRange(j).start).let { p ->
            if (meta.pageRange(p).start < meta.juzRange(j).start) p + 1 else p
        }
        val last = if (j == meta.juzCount) meta.pageCount else {
            val nextStart = meta.pageOf(meta.juzRange(j + 1).start)
            if (meta.pageRange(nextStart).start < meta.juzRange(j + 1).start) nextStart else nextStart - 1
        }
        return first..last
    }

    /** Builds the playable item for a selection (used by onGetItem and search results). */
    fun itemFor(sel: Selection, label: String? = null) = playable(sel, label)

    private fun playable(sel: Selection, label: String? = null, subtitle: String? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(sel.spec)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(label ?: sel.title(meta))
                    .setSubtitle(subtitle ?: sel.subtitle(meta))
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setExtras(downloadedExtras(offline(sel)))
                    .build()
            ).build()

    private fun folder(id: String, title: String, subtitle: String? = null, extras: Bundle? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setIsPlayable(false)
                    .setIsBrowsable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setExtras(extras)
                    .build()
            ).build()

    companion object {
        const val ROOT = "root"
        const val RECENT = "recent"
        const val VERSES = "verses"
        const val SURAH = "s"          // s:2
        const val START_BLOCK = "sb"   // sb:2:241  (start verses 241-260)
        const val FROM_VERSE = "fv"    // fv:2:255  (choose the end verse)
        const val PAGES = "pages"
        const val PAGE_GROUP = "pg"    // pg:3  (pages that start in juz 3)
        const val FROM_PAGE = "fp"     // fp:50 (choose the end page)
        const val JUZ = "juz"
        const val FROM_JUZ = "fj"      // fj:3   (choose the end juz)
        const val TO_BLOCK = "tb"      // tb:2:255:281 (end verses 281-286 in the same surah)
        const val TO_LATER = "tl"      // tl:2:255 (pick a later surah)
        const val TO_SURAH = "ts"      // ts:2:255:3[:21] (end verse inside surah 3)
        const val TO_PAGE_GROUP = "tg" // tg:50:7 (end page inside juz 7)
        const val NEAR_VERSES = 20
        const val SAVED = "saved"
        const val RECITERS = "reciters"
        const val RECITER_PREFIX = "reciter:" // reciter:54 (playable: switch reciter)

        const val BLOCK = 20
        const val DIRECT_LIMIT = 30
        const val MAX_VERSES = 40
        const val MAX_PAGES = 20

        // Android Auto content-style hints.
        const val CONTENT_STYLE_BROWSABLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        const val CONTENT_STYLE_PLAYABLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
        const val STYLE_LIST = 1

        // Android Auto / Automotive show a "downloaded" icon for items with this extra.
        const val EXTRA_DOWNLOAD_STATUS = "android.media.extra.DOWNLOAD_STATUS"
        const val STATUS_DOWNLOADED = 2L
    }
}
