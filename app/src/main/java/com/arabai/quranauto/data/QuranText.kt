package com.arabai.quranauto.data

/**
 * Arabic text of every verse (Tanzil "simple" script, via assets/quran_text.txt: "surah|ayah|text"),
 * used to show the opening words of a verse in the car lists so you can recognise where a range
 * starts and ends. The text is shown verbatim; only the leading basmala of verse 1 is skipped,
 * since it is the same for every surah.
 */
class QuranText(raw: String, private val meta: QuranMeta) {
    private val verses: Array<String>
    private val offsets: IntArray = IntArray(115)

    init {
        var total = 0
        for (s in 1..114) { offsets[s] = total; total += meta.surah(s).ayahCount }
        verses = Array(total) { "" }
        raw.removePrefix("﻿").lineSequence().forEach { line ->
            val p = line.split('|', limit = 3)
            if (p.size == 3) {
                val s = p[0].trim().removePrefix("﻿").toIntOrNull() ?: return@forEach
                val a = p[1].toIntOrNull() ?: return@forEach
                if (s in 1..114 && a in 1..meta.surah(s).ayahCount) verses[offsets[s] + a - 1] = p[2].trim()
            }
        }
    }

    fun verse(surah: Int, ayah: Int): String = verses[offsets[surah] + ayah - 1]

    /** The first [words] words of a verse, with "…" if it continues. */
    fun opening(surah: Int, ayah: Int, words: Int = 7): String {
        var tokens = verse(surah, ayah).removePrefix("﻿").split(' ').filter { it.isNotBlank() }
        // Skip the 4-word basmala that prefixes verse 1 (compare letters only; diacritic order varies).
        if (ayah == 1 && surah != 1 && tokens.size > 4 && tokens[0].filter { it in 'ء'..'ي' } == "بسم") {
            tokens = tokens.drop(4)
        }
        val out = ArrayList<String>()
        var counted = 0
        for (t in tokens) {
            if (counted == words) break
            out += t
            if (t.any { it.isLetter() }) counted++ // pause marks (ۚ ۖ …) don't count as words
        }
        return if (out.size < tokens.size) out.joinToString(" ") + " …" else out.joinToString(" ")
    }
}
