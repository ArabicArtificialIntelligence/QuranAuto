package com.arabai.quranauto.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * A surah-by-surah recitation on mp3quran.net that also has per-verse timings.
 * [readId] is the id in mp3quran's ayat_timing API; [folderUrl] holds 001.mp3 … 114.mp3.
 */
data class Reciter(val id: Int, val name: String, val arabicName: String, val folderUrl: String)

/** One surah recording plus where each verse starts and ends inside it (milliseconds). */
class ChapterAudio(
    val surah: Int,
    val url: String,
    /** index = ayah number - 1 → [from, to] */
    private val from: LongArray,
    private val to: LongArray,
) {
    // Clamped so timing data with a missing verse can't throw out of bounds.
    fun startMs(ayah: Int): Long = from.getOrElse(ayah - 1) { if (it < 0) 0L else to.lastOrNull() ?: 0L }
    fun endMs(ayah: Int): Long = to.getOrElse(ayah - 1) { if (it < 0) 0L else to.lastOrNull() ?: 0L }
    val ayahCount get() = from.size

    /**
     * Fills verses the timing data lacks (e.g. Ali al-Hudhaifi's Al Imran stops at 199 of 200):
     * a missing verse starts where the one before it ended and ends where the next one starts.
     */
    fun padded(count: Int): ChapterAudio {
        val n = maxOf(count, from.size)
        val missing = BooleanArray(n) { it >= from.size || (it > 0 && from[it] == 0L && to[it] == 0L) }
        if (missing.none { it }) return this
        val f = LongArray(n) { if (it < from.size) from[it] else 0L }
        val t = LongArray(n) { if (it < to.size) to[it] else 0L }
        for (i in 0 until n) if (missing[i]) f[i] = if (i == 0) 0L else t[i - 1]
        for (i in n - 1 downTo 0) if (missing[i]) t[i] = if (i == n - 1) f[i] else maxOf(f[i], f[i + 1])
        return ChapterAudio(surah, url, f, t)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("surah", surah).put("url", url)
        .put("from", JSONArray(from.toList())).put("to", JSONArray(to.toList()))

    companion object {
        fun fromJson(o: JSONObject): ChapterAudio {
            val f = o.getJSONArray("from"); val t = o.getJSONArray("to")
            return ChapterAudio(
                o.getInt("surah"), o.getString("url"),
                LongArray(f.length()) { f.getLong(it) }, LongArray(t.length()) { t.getLong(it) },
            )
        }
    }
}

/**
 * Gapless surah recordings with per-verse timestamps from mp3quran.net:
 *   timings: GET https://www.mp3quran.net/api/v3/ayat_timing?surah={n}&read={readId}
 *            → [{ "ayah": 1, "start_time": 6780, "end_time": 15560, … }, …]  (ms)
 *   audio:   {folderUrl}{nnn}.mp3
 * Each surah's timings are fetched once and cached on disk.
 */
class AudioRepository(
    context: Context,
    /** Real verse count of a surah; timings are padded to it (some reciters' data misses verses). */
    private val ayahCount: (surah: Int) -> Int = { 0 },
) {
    private val cacheDir = File(context.filesDir, "timings").apply { mkdirs() }
    private val memory = HashMap<String, ChapterAudio>()
    private val mutex = Mutex()

    suspend fun chapter(reciterId: Int, surah: Int): ChapterAudio = mutex.withLock {
        val reciter = reciter(reciterId)
        val key = "mp3q-${reciter.id}-$surah"
        memory[key]?.let { return it }
        val file = File(cacheDir, "$key.json")
        val audio = withContext(Dispatchers.IO) {
            file.takeIf { it.exists() }?.let { f ->
                runCatching { ChapterAudio.fromJson(JSONObject(f.readText())) }.getOrNull()
            } ?: run {
                val json = httpGet("https://www.mp3quran.net/api/v3/ayat_timing?surah=$surah&read=${reciter.id}")
                val url = reciter.folderUrl + surah.toString().padStart(3, '0') + ".mp3"
                parseTimings(surah, url, JSONArray(json)).also { file.writeText(it.toJson().toString()) }
            }
        }
        val complete = audio.padded(ayahCount(surah))
        memory[key] = complete
        complete
    }

    private fun parseTimings(surah: Int, url: String, arr: JSONArray): ChapterAudio {
        val entries = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optInt("ayah", 0) >= 1 } // ignore a basmala entry numbered 0, if present
        val n = entries.maxOf { it.getInt("ayah") }
        val from = LongArray(n); val to = LongArray(n)
        for (e in entries) {
            val i = e.getInt("ayah") - 1
            from[i] = e.getLong("start_time")
            to[i] = e.getLong("end_time")
        }
        return ChapterAudio(surah, url, from, to)
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode} for $url")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        val RECITERS = listOf(
            Reciter(133, "Maher al-Muaiqly", "ماهر المعيقلي", "https://cdn.mp3quran.net/audio/maher-muaiqly/r3/"),
            Reciter(54, "Abdul Rahman al-Sudais", "عبدالرحمن السديس", "https://cdn.mp3quran.net/audio/abdulrahman-sudais/r1/"),
            Reciter(31, "Saud al-Shuraim", "سعود الشريم", "https://cdn.mp3quran.net/audio/saud-shuraim/r1/"),
            Reciter(30, "Saad al-Ghamdi", "سعد الغامدي", "https://cdn.mp3quran.net/audio/saad-ghamdi/r1/"),
            Reciter(92, "Yasser al-Dosari", "ياسر الدوسري", "https://cdn.mp3quran.net/audio/yasser-dosari/r1/"),
            Reciter(86, "Nasser al-Qatami", "ناصر القطامي", "https://cdn.mp3quran.net/audio/nasser-qatami/r1/"),
            Reciter(74, "Ali al-Hudhaifi", "علي الحذيفي", "https://cdn.mp3quran.net/audio/ali-hudhaifi/r1/"),
            Reciter(118, "Mahmoud Khalil al-Husary", "محمود خليل الحصري", "https://cdn.mp3quran.net/audio/mahmoud-husary/r1/"),
            Reciter(112, "Mohamed Siddiq al-Minshawi", "محمد صديق المنشاوي", "https://cdn.mp3quran.net/audio/muhammad-minshawi/r1/"),
            Reciter(53, "Abdul Basit Abdul Samad", "عبدالباسط عبدالصمد", "https://cdn.mp3quran.net/audio/abdulbasit-abdulsamad/r3/"),
            // More: https://www.mp3quran.net/api/v3/ayat_timing/reads (id = read id, folderUrl = folder_url),
            // plus app/src/main/assets/sizes/<id>.json with the 114 file sizes for offline downloads.
        )
        val DEFAULT_RECITER_ID = RECITERS[0].id

        fun reciter(id: Int): Reciter = RECITERS.firstOrNull { it.id == id } ?: RECITERS[0]
    }
}
