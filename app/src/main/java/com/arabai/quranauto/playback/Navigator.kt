package com.arabai.quranauto.playback

import com.arabai.quranauto.data.Ayah
import com.arabai.quranauto.data.QuranMeta
import com.arabai.quranauto.data.Selection

/** Step sizes for the skip controls. */
enum class NavUnit(val label: String) { VERSE("آية"), PAGE("صفحة"), SURAH("سورة"), JUZ("جزء") }

/**
 * Pure logic for "previous/next verse, page, surah, juz".
 *
 *  - next: the start of the following verse / page / surah / juz.
 *  - previous: like ⏮ in music players. If you're more than [RESTART_MS] into the current
 *    unit, go back to its start; otherwise go to the start of the previous unit.
 *
 * The service seeks there when the target is inside what's playing, otherwise it starts
 * playing the target unit itself ([selectionFor]).
 */
class Navigator(private val meta: QuranMeta) {

    /** First verse of the unit that contains [cur]. */
    fun unitStart(unit: NavUnit, cur: Ayah): Ayah = when (unit) {
        NavUnit.VERSE -> cur
        NavUnit.PAGE -> meta.pageRange(meta.pageOf(cur)).start
        NavUnit.SURAH -> Ayah(cur.surah, 1)
        NavUnit.JUZ -> meta.juzRange(meta.juzOf(cur)).start
    }

    /** Where a skip lands, or null at the very beginning/end of the Quran. */
    fun target(unit: NavUnit, forward: Boolean, cur: Ayah, msIntoUnit: Long): Ayah? {
        if (!forward && msIntoUnit > RESTART_MS) return unitStart(unit, cur)
        return when (unit) {
            NavUnit.VERSE ->
                if (forward) next(cur) else cur.takeIf { it != FIRST }?.let { meta.previous(it) }
            NavUnit.PAGE -> {
                val p = meta.pageOf(cur) + if (forward) 1 else -1
                if (p in 1..meta.pageCount) meta.pageRange(p).start else null
            }
            NavUnit.SURAH -> {
                val s = cur.surah + if (forward) 1 else -1
                if (s in 1..114) Ayah(s, 1) else null
            }
            NavUnit.JUZ -> {
                val j = meta.juzOf(cur) + if (forward) 1 else -1
                if (j in 1..meta.juzCount) meta.juzRange(j).start else null
            }
        }
    }

    /** What to play when the target is outside the current selection: the unit itself. */
    fun selectionFor(unit: NavUnit, t: Ayah): Selection = when (unit) {
        NavUnit.VERSE -> Selection.Verses(t, t)
        NavUnit.PAGE -> Selection.Pages(meta.pageOf(t))
        NavUnit.SURAH -> Selection.WholeSurah(t.surah)
        NavUnit.JUZ -> Selection.Juz(meta.juzOf(t))
    }

    private fun next(a: Ayah): Ayah? = when {
        a.ayah < meta.surah(a.surah).ayahCount -> Ayah(a.surah, a.ayah + 1)
        a.surah < 114 -> Ayah(a.surah + 1, 1)
        else -> null
    }

    companion object {
        const val RESTART_MS = 3_000L
        private val FIRST = Ayah(1, 1)
    }
}
