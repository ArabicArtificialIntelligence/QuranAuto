package com.arabai.quranauto.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.arabai.quranauto.Graph
import com.arabai.quranauto.R
import com.arabai.quranauto.data.OfflineStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Downloads every wanted surah that isn't on the phone yet, one after another, showing a
 * progress notification. Runs under WorkManager, so it survives the app being closed, waits
 * for Wi-Fi when "Wi-Fi only" is on, and resumes partial files after interruptions.
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val nm = context.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        Graph.init(applicationContext)
        val store = Graph.offline
        createChannel()
        runCatching { setForeground(foregroundInfo("جارٍ تجهيز التنزيل…", 0, 0)) }

        while (!isStopped) {
            val pending = store.pending()
            val surah = pending.firstOrNull() ?: break
            val name = Graph.meta.surah(surah).arabicName
            try {
                // Verse timings too, so ranges inside this surah work with no internet.
                Graph.audio.chapter(Graph.prefs.reciterId, surah)
                store.downloadSurah(
                    surah,
                    isStopped = { isStopped || surah !in store.wanted },
                ) { done, total ->
                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                    runBlocking {
                        setProgress(workDataOf(
                            KEY_SURAH to surah, KEY_DONE to done, KEY_TOTAL to total, KEY_LEFT to pending.size,
                        ))
                    }
                    nm.notify(NOTIFICATION_ID, notification("$surah. $name · $pct% · متبقٍ ${pending.size}", pct, 100))
                }
                if (surah !in store.wanted) store.delete(listOf(surah)) // removed while downloading
            } catch (e: OfflineStore.NotEnoughSpaceException) {
                Log.e(TAG, "Out of space", e)
                nm.notify(NOTIFICATION_ID + 1, notification("لا توجد مساحة كافية لتنزيل $name", 0, 0, ongoing = false))
                return@withContext Result.failure()
            } catch (e: IOException) {
                Log.w(TAG, "Download of surah $surah interrupted; will retry", e)
                return@withContext Result.retry()
            }
        }
        if (!isStopped && store.pending().isEmpty()) {
            val count = store.downloadedSurahs().size
            nm.notify(NOTIFICATION_ID + 1, notification("اكتمل التنزيل · $count سورة على الهاتف", 0, 0, ongoing = false))
        }
        Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo("جارٍ تنزيل تلاوة القرآن…", 0, 0)

    private fun foregroundInfo(text: String, progress: Int, max: Int): ForegroundInfo {
        // On Android 11 and older, WorkManager asks for this before doWork() runs (expedited work),
        // so the channel must exist here or startForeground crashes with "Bad notification".
        createChannel()
        val n = notification(text, progress, max)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIFICATION_ID, n)
    }

    private fun notification(text: String, progress: Int, max: Int, ongoing: Boolean = true) =
        NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Quran Auto · التلاوة دون إنترنت")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setSilent(true)
            .apply { if (max > 0) setProgress(max, progress, false) }
            .build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "التنزيلات", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        private const val TAG = "QuranDownload"
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 4201
        const val KEY_SURAH = "surah"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_LEFT = "left"
    }
}
