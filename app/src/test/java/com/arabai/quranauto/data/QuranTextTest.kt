package com.arabai.quranauto.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QuranTextTest {
    private val meta = QuranMeta(File("src/main/assets/quran_meta.json").readText())
    private val text = QuranText(File("src/main/assets/quran_text.txt").readText(), meta)

    @Test fun allVersesLoaded() {
        for (s in 1..114) for (a in 1..meta.surah(s).ayahCount) {
            assertTrue("empty $s:$a", text.verse(s, a).isNotBlank())
        }
    }

    @Test fun openings() {
        // Fatiha 1 is the basmala itself and is kept.
        assertTrue(text.opening(1, 1).startsWith("بِسْمِ"))
        // Other surahs: the basmala prefix is skipped.
        assertEquals("الم", text.opening(2, 1))
        assertFalse(text.opening(18, 1).startsWith("بِسْمِ"))
        // Ayat al-Kursi: 7 words then an ellipsis (compared on letters; diacritic order varies).
        fun letters(s: String) = s.filter { it in 'ء'..'ي' || it == ' ' || it == '…' }
        assertEquals("الله لا إله إلا هو الحي القيوم …", letters(text.opening(2, 255)))
        // Pause marks (ۚ) are kept but don't count as words.
        assertTrue(text.opening(2, 255, words = 8).endsWith("ۚ لَا …"))
    }
}
