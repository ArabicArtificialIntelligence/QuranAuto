package com.arabai.quranauto.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.arabai.quranauto.Graph
import com.arabai.quranauto.data.OfflineStore
import com.arabai.quranauto.offline.DownloadWorker
import kotlinx.coroutines.delay

/** Phone screen for keeping surahs on the phone so they play with no internet (also in the car). */
@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = Graph.offline
    val meta = Graph.meta

    val work by remember {
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(OfflineStore.WORK_NAME)
    }.collectAsState(initial = emptyList())
    val info = work.firstOrNull()
    val running = info?.state == WorkInfo.State.RUNNING
    val waiting = info?.state == WorkInfo.State.ENQUEUED

    // Re-read what's on disk whenever the download makes progress or the user acts.
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(running) { while (running) { delay(1500); version++ } }
    val downloaded = remember(version, info) { store.downloadedSurahs().toSet() }
    val wanted = remember(version, info) { store.wanted }
    val pending = remember(version, info) { store.pending() }
    val usedBytes = remember(version, info) { store.downloadedBytes() }
    val freeBytes = remember(version) { store.freeBytes() }
    var wifiOnly by remember { mutableStateOf(store.wifiOnly) }
    var byJuz by remember { mutableStateOf(false) }
    fun refresh() { version++ }

    val totalAll = store.sizeOf((1..114).toList())
    val remainingAll = store.sizeOf((1..114).filterNot { it in downloaded })

    LazyColumn(
        Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع") }
                Text("التنزيل للاستماع دون إنترنت", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            val rc = com.arabai.quranauto.data.AudioRepository.reciter(com.arabai.quranauto.Graph.prefs.reciterId)
            Text("القارئ: ${rc.arabicName}", style = MaterialTheme.typography.titleMedium)
            Text(
                "السور المنزّلة تعمل دون إنترنت على الهاتف وفي Android Auto، وكذلك مقاطع الآيات والصفحات والأجزاء. " +
                    "لكل قارئ ملفاته الخاصة؛ غيّر القارئ من الشاشة الرئيسية لتنزيل تلاوة قارئ آخر.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("على الهاتف: ${downloaded.size} من 114 سورة · ${mb(usedBytes)} من ${mb(totalAll)}")
                    Text("المساحة المتاحة: ${mb(freeBytes)}", style = MaterialTheme.typography.bodySmall)
                    when {
                        running -> {
                            val p = info!!.progress
                            val s = p.getInt(DownloadWorker.KEY_SURAH, 0)
                            val done = p.getLong(DownloadWorker.KEY_DONE, 0)
                            val total = p.getLong(DownloadWorker.KEY_TOTAL, 0)
                            val label = if (s > 0) "سورة ${meta.surah(s).arabicName}" else "جارٍ البدء…"
                            Text("جارٍ تنزيل $label · متبقٍ ${pending.size}", fontWeight = FontWeight.SemiBold)
                            if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, Modifier.fillMaxWidth())
                            else LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        waiting && pending.isNotEmpty() ->
                            Text(if (wifiOnly) "بانتظار شبكة Wi-Fi… (${pending.size} في الانتظار)" else "بانتظار الإنترنت… (${pending.size} في الانتظار)")
                        info?.state == WorkInfo.State.FAILED ->
                            Text("توقف التنزيل: لا توجد مساحة كافية.", color = MaterialTheme.colorScheme.error)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (pending.isNotEmpty()) {
                            OutlinedButton(onClick = { store.cancel(); refresh() }) { Text("إيقاف") }
                        }
                        if (downloaded.isNotEmpty()) {
                            TextButton(onClick = { store.deleteAll(); refresh() }) { Text("حذف الكل") }
                        }
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("التنزيل عبر Wi-Fi فقط", Modifier.weight(1f))
                Switch(checked = wifiOnly, onCheckedChange = {
                    wifiOnly = it; store.wifiOnly = it; store.start(); refresh()
                })
            }
            Button(
                onClick = { store.download((1..114).toList()); refresh() },
                enabled = remainingAll > 0 && pending.size < 114 - downloaded.size,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (remainingAll == 0L) "تم تنزيل القرآن كاملًا" else "تنزيل القرآن كاملًا (${mb(remainingAll)})")
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !byJuz, onClick = { byJuz = false }, label = { Text("حسب السورة") })
                FilterChip(selected = byJuz, onClick = { byJuz = true }, label = { Text("حسب الجزء") })
            }
        }

        if (!byJuz) {
            items((1..114).toList(), key = { "s$it" }) { s ->
                val surah = meta.surah(s)
                DownloadRow(
                        title = "$s · سورة ${surah.arabicName}",
                        subtitle = mb(store.sizeOf(s)),
                        state = when {
                            s in downloaded -> RowState.Done
                            s in wanted -> RowState.Queued
                            else -> RowState.None
                        },
                        onDownload = { store.download(listOf(s)); refresh() },
                        onDelete = { store.delete(listOf(s)); refresh() },
                )
            }
        } else {
            items((1..meta.juzCount).toList(), key = { "j$it" }) { j ->
                val surahs = meta.splitBySurah(meta.juzRange(j)).map { it.first }
                val have = surahs.count { it in downloaded }
                DownloadRow(
                        title = "الجزء $j",
                        subtitle = "${meta.describe(meta.juzRange(j))} · عدد السور ${surahs.size} · ${mb(store.sizeOf(surahs))}" +
                            if (have in 1 until surahs.size) " · $have/${surahs.size} على الهاتف" else "",
                        state = when {
                            have == surahs.size -> RowState.Done
                            surahs.all { it in downloaded || it in wanted } -> RowState.Queued
                            else -> RowState.None
                        },
                        onDownload = { store.download(surahs); refresh() },
                        onDelete = { store.delete(surahs); refresh() },
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

private enum class RowState { None, Queued, Done }

@Composable
private fun DownloadRow(
    title: String, subtitle: String, state: RowState, onDownload: () -> Unit, onDelete: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = {
            if (state == RowState.Done) Icon(Icons.Filled.CheckCircle, "تم التنزيل", tint = MaterialTheme.colorScheme.primary)
        },
        trailingContent = {
            when (state) {
                RowState.Done -> IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "حذف") }
                RowState.Queued -> TextButton(onClick = onDelete) { Text("في الانتظار · إلغاء") }
                RowState.None -> TextButton(onClick = onDownload) { Text("تنزيل") }
            }
        },
    )
}

private fun mb(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f جيجابايت".format(bytes / (1L shl 30).toDouble())
    else -> "%.0f ميجابايت".format(bytes / (1L shl 20).toDouble())
}
