package com.arabai.quranauto.data

import android.content.Context
import android.os.StatFs
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.arabai.quranauto.offline.DownloadWorker
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Whole-surah MP3s kept permanently on the phone for offline playback.
 *
 * Files live in the app's own storage (Android/data/online.apptrek.quranauto/files/offline/<reciter>/NNN.mp3),
 * which Android does not clear like a cache. A surah is "downloaded" once NNN.mp3 exists; while downloading
 * it is NNN.mp3.part, so an interrupted download resumes where it stopped (HTTP Range).
 *
 * The user marks surahs as *wanted*; [DownloadWorker] downloads every wanted surah that isn't on disk yet.
 */
class OfflineStore(private val context: Context, private val prefs: Prefs) {

    private val reciter get() = AudioRepository.reciter(prefs.reciterId)

    /** File sizes per reciter, from assets/sizes/<readId>.json. */
    private val sizeTables = HashMap<Int, LongArray>()
    private val sizes: LongArray
        get() = synchronized(sizeTables) { sizeTables.getOrPut(reciter.id) { loadSizes(context, reciter.id) } }

    /** Number of surahs on the phone for any reciter (shown in the reciter picker). */
    fun downloadedCount(reciterId: Int): Int {
        val d = File(context.getExternalFilesDir(null) ?: context.filesDir, "offline/$reciterId")
        return d.listFiles { f -> f.name.endsWith(".mp3") }?.size ?: 0
    }

    val dir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "offline/${reciter.id}").apply { mkdirs() }

    fun fileFor(surah: Int) = File(dir, surah.toString().padStart(3, '0') + ".mp3")
    private fun partFor(surah: Int) = File(dir, surah.toString().padStart(3, '0') + ".mp3.part")

    fun isDownloaded(surah: Int) = fileFor(surah).exists()
    fun downloadedSurahs(): List<Int> = (1..114).filter(::isDownloaded)
    fun downloadedBytes(): Long = (1..114).sumOf { fileFor(it).takeIf(File::exists)?.length() ?: 0L }
    fun partialBytes(surah: Int): Long = partFor(surah).takeIf(File::exists)?.length() ?: 0L

    /** Expected file size (from assets/sizes/<readId>.json). */
    fun sizeOf(surah: Int): Long = sizes.getOrElse(surah - 1) { 0L }
    fun sizeOf(surahs: Collection<Int>): Long = surahs.sumOf(::sizeOf)

    fun freeBytes(): Long = runCatching { StatFs(dir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    // ---------- wanted set ----------

    // Each reciter has its own list (Maher keeps the original key from before reciters were added).
    private val wantedKey get() = if (reciter.id == 133) KEY_WANTED else "${KEY_WANTED}_${reciter.id}"

    var wanted: Set<Int>
        get() = prefs.sp.getStringSet(wantedKey, emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()
        private set(v) { prefs.sp.edit().putStringSet(wantedKey, v.map { it.toString() }.toSet()).apply() }

    var wifiOnly: Boolean
        get() = prefs.sp.getBoolean(KEY_WIFI_ONLY, true)
        set(v) { prefs.sp.edit().putBoolean(KEY_WIFI_ONLY, v).apply() }

    /** Wanted surahs that still have to be downloaded, in order. */
    fun pending(): List<Int> = wanted.filterNot(::isDownloaded).sorted()

    /** Queue surahs for download and start (or keep) the background download. */
    fun download(surahs: Collection<Int>) {
        wanted = wanted + surahs.filter { it in 1..114 }
        start()
    }

    /** Remove downloaded files (and stop wanting them). */
    fun delete(surahs: Collection<Int>) {
        wanted = wanted - surahs.toSet()
        surahs.forEach { fileFor(it).delete(); partFor(it).delete() }
    }

    fun deleteAll() = delete((1..114).toList())

    /** Stop downloading; already finished surahs are kept. */
    fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        wanted = wanted.filter(::isDownloaded).toSet()
        (1..114).forEach { partFor(it).delete() }
    }

    fun start() {
        if (pending().isEmpty()) return
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build()
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        // REPLACE so a changed Wi-Fi setting takes effect; the worker resumes partial files anyway.
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Downloads one surah, resuming a partial file. [onProgress] gets (bytesDone, bytesTotal).
     * Throws IOException on network problems (the worker retries later).
     */
    fun downloadSurah(surah: Int, isStopped: () -> Boolean, onProgress: (Long, Long) -> Unit) {
        val target = fileFor(surah)
        if (target.exists()) return
        val part = partFor(surah)
        val url = reciter.folderUrl + surah.toString().padStart(3, '0') + ".mp3"
        var have = if (part.exists()) part.length() else 0L

        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        try {
            val code = c.responseCode
            val total: Long = when (code) {
                206 -> c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: (have + c.contentLengthLong)
                200 -> { have = 0; c.contentLengthLong } // server ignored Range: start over
                416 -> { // already complete
                    if (part.length() == sizeOf(surah) || sizeOf(surah) == 0L) { part.renameTo(target); return }
                    part.delete(); throw IOException("Range not satisfiable for $url")
                }
                else -> throw IOException("HTTP $code for $url")
            }
            if (total > 0 && freeBytes() < total - have + 50L * 1024 * 1024) throw NotEnoughSpaceException(total - have)

            RandomAccessFile(part, "rw").use { out ->
                out.setLength(have)
                out.seek(have)
                c.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        if (isStopped()) return
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        if (have - lastReport > 512 * 1024) { onProgress(have, total); lastReport = have }
                    }
                }
            }
            if (total > 0 && have != total) throw IOException("Incomplete download of $url ($have of $total)")
            if (!part.renameTo(target)) throw IOException("Could not save $target")
            onProgress(have, total)
        } finally {
            c.disconnect()
        }
    }

    class NotEnoughSpaceException(val needed: Long) : IOException("Not enough free space (need $needed bytes)")

    companion object {
        const val WORK_NAME = "offline-download"
        private const val KEY_WANTED = "offline_wanted"
        private const val KEY_WIFI_ONLY = "offline_wifi_only"

        fun loadSizes(context: Context, reciterId: Int): LongArray = runCatching {
            val a = JSONArray(context.assets.open("sizes/$reciterId.json").bufferedReader().use { it.readText() })
            LongArray(a.length()) { a.getLong(it) }
        }.getOrDefault(LongArray(114))
    }
}
