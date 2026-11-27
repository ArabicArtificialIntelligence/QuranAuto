package com.arabai.quranauto.data

/**
 * Turns free text (typed on the phone or spoken to Android Auto / Google Assistant)
 * into a [Selection]. Accepted forms include:
 *
 *   2              → whole surah 2
 *   2:255          → single verse
 *   2:255-260      → Al-Baqara 255 to 260
 *   2:255-3:10     → across surahs
 *   2 255 260      → same as 2:255-260 (handy for voice)
 *   baqara 255 to 260, surah al kahf, yaseen
 *   page 50, p50, pages 50-52, juz 30, hizb 5
 *   Arabic: صفحة ٥٠ ، جزء ٣٠ ، سورة الكهف ١٠ إلى ٢٠
 */
class SelectionParser(private val meta: QuranMeta) {

    fun parse(input: String): Selection? {
        var q = normalizeDigits(input).lowercase().trim()
        q = q.replace(Regex("[–—]"), "-")
            .replace(Regex("\\b(to|till|until|through|thru)\\b"), " - ")
            .replace(Regex("(^|\\s)(الى|إلى|حتى)(\\s|$)"), " - ")
            .replace(Regex("^(play|listen to|recite|read|شغل|اقرأ|اقرا)\\s+"), "")
            .replace(Regex("\\s+(on|in|from)\\s+quran\\s*(auto)?$"), "")
            .trim()

        keyword(q, "(?:pages?|p|صفحة|صفحه|الصفحة)")?.let { (a, b) ->
            return Selection.Pages(a, b ?: a).takeIf { it.isValid(meta) }
        }
        keyword(q, "(?:juz'?|juzz|para|parah|j|جزء|الجزء)")?.let { (a, b) ->
            return Selection.Juz(a, b ?: a).takeIf { it.isValid(meta) }
        }
        keyword(q, "(?:hizb|hezb|h|حزب|الحزب)")?.let { (a, _) ->
            return Selection.Hizb(a).takeIf { it.isValid(meta) }
        }

        // Generic: [surah name | number] [ayah] [- [surah:]ayah]
        // A dash is a range separator only before a number ("255-260"); in names it's a hyphen ("al-kahf").
        q = q.replace(Regex("[:.,،]"), " ")
            .replace(Regex("\\s*-\\s*(?=\\d)"), " ~ ")
            .replace("-", " ")
            .replace("~", "-")
        val filler = setOf(
            "surah", "sura", "surat", "soorah", "chapter", "verse", "verses", "ayah", "ayahs",
            "ayat", "aya", "ayaat", "from", "of", "number", "the", "quran",
            "سورة", "سوره", "اية", "آية", "ايه", "الآية", "الاية", "آيات", "من", "رقم",
        )
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() && it !in filler }
        if (tokens.isEmpty()) return null

        val words = tokens.takeWhile { it.toIntOrNull() == null && it != "-" }
        val rest = tokens.drop(words.size)
        val nums = mutableListOf<Int?>() // null == dash
        for (t in rest) {
            if (t == "-") nums += null else nums += (t.toIntOrNull() ?: return null)
        }

        val surahFromName = if (words.isNotEmpty()) matchSurahName(words.joinToString(" ")) ?: return null else null
        val all: List<Int?> = if (surahFromName != null) listOf(surahFromName) + nums else nums
        return fromNumbers(all)
    }

    private fun fromNumbers(t: List<Int?>): Selection? {
        val sel: Selection? = when {
            t.size == 1 && t[0] != null -> Selection.WholeSurah(t[0]!!)
            // S A
            t.size == 2 && t.none { it == null } -> v(t[0]!!, t[1]!!, t[0]!!, t[1]!!)
            // S A B   (voice: "two two five five two six zero")
            t.size == 3 && t.none { it == null } -> v(t[0]!!, t[1]!!, t[0]!!, t[2]!!)
            // S A - B
            t.size == 4 && t[2] == null && t.count { it == null } == 1 -> v(t[0]!!, t[1]!!, t[0]!!, t[3]!!)
            // S A - S2 A2
            t.size == 5 && t[2] == null && t.count { it == null } == 1 -> v(t[0]!!, t[1]!!, t[3]!!, t[4]!!)
            // S - S2  (whole surahs)
            t.size == 3 && t[1] == null && t[0] != null && t[2] != null -> {
                val a = t[0]!!; val b = t[2]!!
                if (a in 1..114 && b in a..114) Selection.Verses(Ayah(a, 1), Ayah(b, meta.surah(b).ayahCount)) else null
            }
            else -> null
        }
        return sel?.takeIf { it.isValid(meta) }
    }

    private fun v(s1: Int, a1: Int, s2: Int, a2: Int): Selection? {
        if (s1 !in 1..114 || s2 !in 1..114) return null
        // Clamp an over-long end verse to the end of the surah ("2:280-300" → 280-286).
        val endAyah = minOf(a2, meta.surah(s2).ayahCount)
        val from = Ayah(s1, a1)
        val to = Ayah(s2, endAyah)
        if (from.ayah == 1 && to.ayah == meta.surah(s2).ayahCount && s1 == s2) return Selection.WholeSurah(s1)
        return Selection.Verses(from, to)
    }

    /** "page 50", "p50", "pages 50-52", "page 50 to 52" → (50, 52). */
    private fun keyword(q: String, kw: String): Pair<Int, Int?>? {
        val m = Regex("^$kw\\s*(\\d+)(?:\\s*-\\s*(\\d+))?$").find(q) ?: return null
        return m.groupValues[1].toInt() to m.groupValues[2].toIntOrNull()
    }

    // ---- Surah name matching -------------------------------------------------------------

    private val nameIndex: List<Pair<String, Int>> by lazy {
        val out = mutableListOf<Pair<String, Int>>()
        meta.surahs.forEach { s ->
            out += latinKey(s.name) to s.number
            out += latinKey(s.englishName) to s.number
            out += arabicKey(s.arabicName) to s.number
        }
        ALIASES.forEach { (alias, n) -> out += latinKey(alias) to n }
        out.filter { it.first.isNotEmpty() }
    }

    fun matchSurahName(text: String): Int? {
        val isArabic = text.any { it in '؀'..'ۿ' }
        val key = if (isArabic) arabicKey(text) else latinKey(text)
        if (key.isEmpty()) return null
        nameIndex.firstOrNull { it.first == key }?.let { return it.second }
        // Closest name by edit distance, tolerant to spelling variants (yasin / yaseen).
        val best = nameIndex.minByOrNull { levenshtein(it.first, key) } ?: return null
        val d = levenshtein(best.first, key)
        return if (d <= maxOf(1, key.length / 4)) best.second else null
    }

    companion object {
        private val ALIASES = listOf(
            "fatiha" to 1, "baqarah" to 2, "imran" to 3, "nisa" to 4, "maidah" to 5,
            "anam" to 6, "araf" to 7, "tawbah" to 9, "taubah" to 9, "yunus" to 10, "yusuf" to 12,
            "kahf" to 18, "maryam" to 19, "taha" to 20, "ta ha" to 20, "anbiya" to 21, "hajj" to 22,
            "muminun" to 23, "noor" to 24, "nur" to 24, "furqan" to 25, "yasin" to 36, "yaseen" to 36,
            "ya sin" to 36, "saffat" to 37, "sad" to 38, "zumar" to 39, "ghafir" to 40, "fussilat" to 41,
            "dukhan" to 44, "fath" to 48, "hujurat" to 49, "qaf" to 50, "rahman" to 55, "rahmaan" to 55,
            "waqiah" to 56, "waqia" to 56, "hadid" to 57, "mulk" to 67, "tabarak" to 67, "qalam" to 68,
            "muzzammil" to 73, "muddathir" to 74, "insan" to 76, "dahr" to 76, "naba" to 78,
            "ikhlas" to 112, "falaq" to 113, "nas" to 114, "naas" to 114, "kawthar" to 108, "kauthar" to 108,
        )

        fun normalizeDigits(s: String): String = buildString {
            for (c in s) append(
                when (c) {
                    in '٠'..'٩' -> '0' + (c - '٠')
                    in '۰'..'۹' -> '0' + (c - '۰')
                    else -> c
                }
            )
        }

        fun latinKey(s: String): String {
            var k = s.lowercase()
            // Articles written with a separator: "Al-Baqara", "An Nisa", "Ash-Shams", "The Cow".
            k = k.replace(Regex("^(al|an|ar|as|at|ad|adh|az|ash|ath|aal|the)[\\s'-]+"), "")
            k = k.replace(Regex("[^a-z]"), "")
            // "alkahf", "albaqarah": a glued-on "al".
            if (k.length > 5) k = k.replace(Regex("^al"), "")
            return k.replace("aa", "a").replace("ee", "i").replace("oo", "u")
                .replace("ou", "u").replace("h$".toRegex(), "")
        }

        fun arabicKey(s: String): String {
            var k = s.replace(Regex("[\\u064B-\\u0652\\u0670\\u0640]"), "") // tashkeel, tatweel
                .replace(Regex("[أإآٱ]"), "ا").replace('ة', 'ه').replace('ى', 'ي')
                .replace(Regex("\\s+"), "")
            if (k.startsWith("ال")) k = k.substring(2)
            return k
        }

        fun levenshtein(a: String, b: String): Int {
            val dp = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..b.length) {
                    val tmp = dp[j]
                    dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                    prev = tmp
                }
            }
            return dp[b.length]
        }
    }
}
