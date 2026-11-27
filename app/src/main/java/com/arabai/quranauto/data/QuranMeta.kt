package com.arabai.quranauto.data

import org.json.JSONArray
import org.json.JSONObject

/** A single verse reference, e.g. 2:255. */
data class Ayah(val surah: Int, val ayah: Int) : Comparable<Ayah> {
    override fun compareTo(other: Ayah): Int =
        if (surah != other.surah) surah.compareTo(other.surah) else ayah.compareTo(other.ayah)

    override fun toString() = "$surah:$ayah"
}

/** An inclusive verse range, possibly spanning several surahs. */
data class AyahRange(val start: Ayah, val end: Ayah)

data class Surah(
    val number: Int,
    val ayahCount: Int,
    val arabicName: String,
    val name: String,        // transliterated, e.g. "Al-Baqara"
    val englishName: String, // e.g. "The Cow"
)

/**
 * Static Quran structure (Madani mushaf, Hafs numbering): surahs, the 604 pages,
 * 30 juz and 240 hizb quarters. Loaded from assets/quran_meta.json (Tanzil metadata, CC BY 3.0).
 */
class QuranMeta(json: String) {
    val surahs: List<Surah>
    private val pageStarts: List<Ayah>   // 604 + end sentinel
    private val juzStarts: List<Ayah>    // 30 + end sentinel
    private val quarterStarts: List<Ayah> // 240 + end sentinel

    init {
        val root = JSONObject(json)
        val s = root.getJSONArray("surahs")
        surahs = (0 until s.length()).map { i ->
            val o = s.getJSONObject(i)
            Surah(i + 1, o.getInt("ayahs"), o.getString("ar"), o.getString("tr"), o.getString("en"))
        }
        pageStarts = pairs(root.getJSONArray("pages"))
        juzStarts = pairs(root.getJSONArray("juz"))
        quarterStarts = pairs(root.getJSONArray("hizbQuarters"))
    }

    private fun pairs(a: JSONArray) = (0 until a.length()).map {
        val p = a.getJSONArray(it); Ayah(p.getInt(0), p.getInt(1))
    }

    val pageCount get() = pageStarts.size - 1
    val juzCount get() = juzStarts.size - 1
    val hizbCount get() = (quarterStarts.size - 1) / 4

    fun surah(n: Int) = surahs[n - 1]

    fun isValid(a: Ayah) = a.surah in 1..114 && a.ayah in 1..surah(a.surah).ayahCount

    /** The verse immediately before [a] (crossing surah boundaries). */
    fun previous(a: Ayah): Ayah =
        if (a.ayah > 1) Ayah(a.surah, a.ayah - 1)
        else Ayah(a.surah - 1, surah(a.surah - 1).ayahCount)

    private fun rangeFromStarts(starts: List<Ayah>, index: Int): AyahRange {
        val start = starts[index]
        val next = starts[index + 1]
        val end = if (next.surah > 114) Ayah(114, 6) else previous(next)
        return AyahRange(start, end)
    }

    fun surahRange(n: Int) = AyahRange(Ayah(n, 1), Ayah(n, surah(n).ayahCount))
    fun pageRange(page: Int) = rangeFromStarts(pageStarts, page - 1)
    fun juzRange(juz: Int) = rangeFromStarts(juzStarts, juz - 1)
    fun hizbRange(hizb: Int): AyahRange {
        val first = rangeFromStarts(quarterStarts, (hizb - 1) * 4)
        val last = rangeFromStarts(quarterStarts, (hizb - 1) * 4 + 3)
        return AyahRange(first.start, last.end)
    }

    /** Page number (1..604) containing the verse. */
    fun pageOf(a: Ayah): Int = indexContaining(pageStarts, a) + 1
    fun juzOf(a: Ayah): Int = indexContaining(juzStarts, a) + 1

    private fun indexContaining(starts: List<Ayah>, a: Ayah): Int {
        var lo = 0
        var hi = starts.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (starts[mid] <= a) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** Pages whose content belongs (at least partly) to the given juz. */
    fun pagesInJuz(juz: Int): IntRange {
        val r = juzRange(juz)
        return pageOf(r.start)..pageOf(r.end)
    }

    /** Pages that contain verses of the given surah. */
    fun pagesInSurah(n: Int): IntRange {
        val r = surahRange(n)
        return pageOf(r.start)..pageOf(r.end)
    }

    /** Splits a range into per-surah pieces: (surah, firstAyah, lastAyah). */
    fun splitBySurah(r: AyahRange): List<Triple<Int, Int, Int>> =
        (r.start.surah..r.end.surah).map { s ->
            val from = if (s == r.start.surah) r.start.ayah else 1
            val to = if (s == r.end.surah) r.end.ayah else surah(s).ayahCount
            Triple(s, from, to)
        }

    fun verseCount(r: AyahRange): Int = splitBySurah(r).sumOf { it.third - it.second + 1 }

    /** Arabic label, e.g. "البقرة 255-260" or "الفاتحة 1 – البقرة 5" (whole surah: "سورة الكهف"). */
    fun describe(r: AyahRange): String {
        val a = surah(r.start.surah)
        if (r.start.surah == r.end.surah) {
            return if (r.start.ayah == 1 && r.end.ayah == a.ayahCount) "سورة ${a.arabicName}"
            else if (r.start.ayah == r.end.ayah) "${a.arabicName} ${r.start.ayah}"
            else "${a.arabicName} ⁦${r.start.ayah}-${r.end.ayah}⁩"
        }
        val b = surah(r.end.surah)
        return "${a.arabicName} ${r.start.ayah} – ${b.arabicName} ${r.end.ayah}"
    }
}
