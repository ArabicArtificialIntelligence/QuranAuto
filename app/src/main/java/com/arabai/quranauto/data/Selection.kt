package com.arabai.quranauto.data

/**
 * Something the user can play: a whole surah, a verse range, a mushaf page (or page span),
 * a juz or a hizb. Each has a stable string [spec] used as the Android Auto media id and
 * for saved favourites.
 */
sealed class Selection {
    abstract val spec: String
    abstract fun range(meta: QuranMeta): AyahRange
    abstract fun title(meta: QuranMeta): String

    data class WholeSurah(val surah: Int) : Selection() {
        override val spec get() = "surah:$surah"
        override fun range(meta: QuranMeta) = meta.surahRange(surah)
        override fun title(meta: QuranMeta) = "$surah · سورة ${meta.surah(surah).arabicName}"
    }

    data class Verses(val from: Ayah, val to: Ayah) : Selection() {
        override val spec get() = "range:$from-$to"
        override fun range(meta: QuranMeta) = AyahRange(from, to)
        override fun title(meta: QuranMeta) = meta.describe(range(meta))
    }

    data class Pages(val from: Int, val to: Int = from) : Selection() {
        override val spec get() = if (from == to) "page:$from" else "page:$from-$to"
        override fun range(meta: QuranMeta) = AyahRange(meta.pageRange(from).start, meta.pageRange(to).end)
        override fun title(meta: QuranMeta) = if (from == to) "صفحة $from" else "الصفحات ⁦$from-$to⁩"
    }

    data class Juz(val juz: Int, val to: Int = juz) : Selection() {
        override val spec get() = if (to == juz) "juz:$juz" else "juz:$juz-$to"
        override fun range(meta: QuranMeta) = AyahRange(meta.juzRange(juz).start, meta.juzRange(to).end)
        override fun title(meta: QuranMeta) = if (to == juz) "الجزء $juz" else "الأجزاء ⁦$juz-$to⁩"
    }

    data class Hizb(val hizb: Int) : Selection() {
        override val spec get() = "hizb:$hizb"
        override fun range(meta: QuranMeta) = meta.hizbRange(hizb)
        override fun title(meta: QuranMeta) = "الحزب $hizb"
    }

    /** "Al-Baqara 255-260 · page 42" style secondary line. */
    fun subtitle(meta: QuranMeta): String {
        val r = range(meta)
        val p1 = meta.pageOf(r.start)
        val p2 = meta.pageOf(r.end)
        val pages = if (p1 == p2) "ص $p1" else "ص ⁦$p1-$p2⁩"
        val verses = meta.verseCount(r)
        return when (this) {
            is Verses -> "$pages · ${ayatCount(verses)}"
            else -> "${meta.describe(r)} · $pages"
        }
    }

    companion object {
        /** Arabic count: آية واحدة / آيتان / 3 آيات / 11 آية. */
        fun ayatCount(n: Int) = when {
            n == 1 -> "آية واحدة"
            n == 2 -> "آيتان"
            n % 100 in 3..10 -> "$n آيات"
            else -> "$n آية"
        }

        /** Parses a [spec] produced by [Selection.spec]. Returns null if malformed or out of range. */
        fun fromSpec(spec: String, meta: QuranMeta): Selection? = runCatching {
            val (kind, rest) = spec.split(":", limit = 2)
            val sel = when (kind) {
                "surah" -> WholeSurah(rest.toInt())
                "page" -> rest.split("-").map { it.toInt() }.let { Pages(it[0], it.getOrElse(1) { _ -> it[0] }) }
                "juz" -> rest.split("-").map { it.toInt() }.let { Juz(it[0], it.getOrElse(1) { _ -> it[0] }) }
                "hizb" -> Hizb(rest.toInt())
                "range" -> {
                    val (a, b) = rest.split("-")
                    Verses(parseAyah(a), parseAyah(b))
                }
                else -> null
            }
            sel?.takeIf { it.isValid(meta) }
        }.getOrNull()

        private fun parseAyah(s: String): Ayah = s.split(":").let { Ayah(it[0].toInt(), it[1].toInt()) }
    }

    fun isValid(meta: QuranMeta): Boolean = when (this) {
        is WholeSurah -> surah in 1..114
        is Pages -> from in 1..meta.pageCount && to in from..meta.pageCount
        is Juz -> juz in 1..meta.juzCount && to in juz..meta.juzCount
        is Hizb -> hizb in 1..meta.hizbCount
        is Verses -> meta.isValid(from) && meta.isValid(to) && from <= to
    }
}
