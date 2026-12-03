package com.arabai.quranauto.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterAudioTest {
    private fun ch(vararg v: Pair<Long, Long>) =
        ChapterAudio(3, "u", LongArray(v.size) { v[it].first }, LongArray(v.size) { v[it].second })

    @Test fun missingLastVerseStartsWhereThePreviousEnded() {
        // Ali al-Hudhaifi's Al Imran: timings stop one verse short.
        val c = ch(0L to 10L, 10L to 20L).padded(3)
        assertEquals(3, c.ayahCount)
        assertEquals(20L, c.startMs(3))
        assertEquals(20L, c.endMs(3))
    }

    @Test fun missingMiddleVerseFillsTheGap() {
        val c = ch(0L to 10L, 0L to 0L, 25L to 30L).padded(3)
        assertEquals(10L, c.startMs(2))
        assertEquals(25L, c.endMs(2))
    }

    @Test fun completeDataIsUnchanged() {
        val c = ch(0L to 10L, 10L to 20L)
        assertEquals(c, c.padded(2))
    }

    @Test fun outOfRangeVerseDoesNotThrow() {
        val c = ch(0L to 10L, 10L to 20L)
        assertEquals(20L, c.startMs(5))
        assertEquals(0L, c.startMs(0))
    }
}
