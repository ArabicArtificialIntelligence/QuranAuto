package com.arabai.quranauto.playback

import com.arabai.quranauto.data.Ayah
import com.arabai.quranauto.data.QuranMeta
import com.arabai.quranauto.data.Selection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class NavigatorTest {
    private val meta = QuranMeta(File("src/main/assets/quran_meta.json").readText())
    private val nav = Navigator(meta)
    private val early = 500L     // just started the unit
    private val late = 10_000L   // well into the unit

    @Test fun verse() {
        assertEquals(Ayah(2, 256), nav.target(NavUnit.VERSE, true, Ayah(2, 255), early))
        assertEquals(Ayah(2, 254), nav.target(NavUnit.VERSE, false, Ayah(2, 255), early))
        assertEquals(Ayah(2, 255), nav.target(NavUnit.VERSE, false, Ayah(2, 255), late)) // restart verse
        assertEquals(Ayah(3, 1), nav.target(NavUnit.VERSE, true, Ayah(2, 286), early))  // across surahs
        assertEquals(Ayah(1, 7), nav.target(NavUnit.VERSE, false, Ayah(2, 1), early))
        assertNull(nav.target(NavUnit.VERSE, true, Ayah(114, 6), early))
        assertNull(nav.target(NavUnit.VERSE, false, Ayah(1, 1), early))
    }

    @Test fun page() {
        // 2:255 is on page 42 (2:253–256); page 43 starts at 2:257.
        assertEquals(Ayah(2, 257), nav.target(NavUnit.PAGE, true, Ayah(2, 255), early))
        assertEquals(Ayah(2, 253), nav.target(NavUnit.PAGE, false, Ayah(2, 255), late))  // start of page 42
        assertEquals(meta.pageRange(41).start, nav.target(NavUnit.PAGE, false, Ayah(2, 253), early))
        assertNull(nav.target(NavUnit.PAGE, true, Ayah(114, 1), early))
    }

    @Test fun surahAndJuz() {
        assertEquals(Ayah(3, 1), nav.target(NavUnit.SURAH, true, Ayah(2, 255), early))
        assertEquals(Ayah(2, 1), nav.target(NavUnit.SURAH, false, Ayah(2, 255), late))
        assertEquals(Ayah(1, 1), nav.target(NavUnit.SURAH, false, Ayah(2, 1), early))
        assertEquals(meta.juzRange(4).start, nav.target(NavUnit.JUZ, true, Ayah(2, 255), early))
        assertEquals(meta.juzRange(3).start, nav.target(NavUnit.JUZ, false, Ayah(2, 255), late))
        assertEquals(meta.juzRange(2).start, nav.target(NavUnit.JUZ, false, Ayah(2, 253), early))
    }

    @Test fun selections() {
        assertEquals(Selection.Verses(Ayah(2, 256), Ayah(2, 256)), nav.selectionFor(NavUnit.VERSE, Ayah(2, 256)))
        assertEquals(Selection.Pages(43), nav.selectionFor(NavUnit.PAGE, Ayah(2, 257)))
        assertEquals(Selection.WholeSurah(3), nav.selectionFor(NavUnit.SURAH, Ayah(3, 1)))
        assertEquals(Selection.Juz(4), nav.selectionFor(NavUnit.JUZ, meta.juzRange(4).start))
    }
}
