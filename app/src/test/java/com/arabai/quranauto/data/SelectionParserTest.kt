package com.arabai.quranauto.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class SelectionParserTest {
    private val meta = QuranMeta(File("src/main/assets/quran_meta.json").readText())
    private val p = SelectionParser(meta)

    private fun spec(q: String) = p.parse(q)?.spec

    @Test fun metadataShape() {
        assertEquals(114, meta.surahs.size)
        assertEquals(604, meta.pageCount)
        assertEquals(30, meta.juzCount)
        assertEquals(60, meta.hizbCount)
        assertEquals(AyahRange(Ayah(1, 1), Ayah(1, 7)), meta.pageRange(1))
        assertEquals(AyahRange(Ayah(2, 1), Ayah(2, 5)), meta.pageRange(2))
        assertEquals(Ayah(114, 6), meta.pageRange(604).end)
        assertEquals(AyahRange(Ayah(78, 1), Ayah(114, 6)), meta.juzRange(30))
        assertEquals(42, meta.pageOf(Ayah(2, 255)))
        assertEquals(6236, meta.verseCount(AyahRange(Ayah(1, 1), Ayah(114, 6))))
    }

    @Test fun numericForms() {
        assertEquals("surah:2", spec("2"))
        assertEquals("range:2:255-2:255", spec("2:255"))
        assertEquals("range:2:255-2:260", spec("2:255-260"))
        assertEquals("range:2:255-2:260", spec("2 255 260"))
        assertEquals("range:2:255-2:260", spec("2:255 to 260"))
        assertEquals("range:2:255-3:10", spec("2:255-3:10"))
        assertEquals("range:2:280-2:286", spec("2:280-300"))
        assertEquals("surah:18", spec("18:1-110"))
        assertEquals("range:2:255-2:260", spec("٢:٢٥٥-٢٦٠"))
    }

    @Test fun keywords() {
        assertEquals("page:50", spec("page 50"))
        assertEquals("page:50", spec("p50"))
        assertEquals("page:50-52", spec("pages 50-52"))
        assertEquals("page:50-52", spec("play page 50 to 52"))
        assertEquals("juz:30", spec("juz 30"))
        assertEquals("juz:3-5", spec("juz 3 to 5"))
        assertNull(spec("juz 5-3"))
        assertEquals("hizb:5", spec("hizb 5"))
        assertEquals("page:50", spec("صفحة ٥٠"))
        assertEquals("juz:30", spec("جزء 30"))
        assertNull(spec("page 605"))
        assertNull(spec("juz 31"))
    }

    @Test fun names() {
        assertEquals("surah:18", spec("al kahf"))
        assertEquals("surah:18", spec("surah al-kahf"))
        assertEquals("surah:36", spec("yaseen"))
        assertEquals("surah:36", spec("yasin"))
        assertEquals("surah:67", spec("mulk"))
        assertEquals("range:2:255-2:260", spec("baqarah 255 to 260"))
        assertEquals("range:18:1-18:10", spec("surah kahf verses 1-10"))
        assertEquals("surah:2", spec("the cow"))
        assertEquals("surah:29", spec("ankabut"))
        assertEquals("range:18:1-18:10", spec("سورة الكهف ١ إلى ١٠"))
        assertNull(spec("blah blah"))
    }
}
