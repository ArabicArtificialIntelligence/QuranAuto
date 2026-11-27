package com.arabai.quranauto.ui

import android.os.Bundle
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import com.arabai.quranauto.Graph
import com.arabai.quranauto.playback.NavUnit
import com.arabai.quranauto.playback.QuranPlaybackService

/**
 * Now-playing card with a control pad: one row per step size, each showing where you are
 * and big ◀ / ▶ buttons on both sides.
 *
 *   ◀   Verse 257    ▶
 *   ◀   Page 43      ▶
 *   ◀   Al-Baqara    ▶
 *   ◀   Juz 3        ▶
 */
@Composable
fun PlayerCard(
    controller: MediaController?,
    title: String?,
    fromTo: String?,
    isPlaying: Boolean,
    nowAt: Bundle?,
    repeatOn: Boolean = false,
) {
    val meta = Graph.meta
    val surah = nowAt?.getInt(QuranPlaybackService.EXTRA_SURAH)?.takeIf { it in 1..114 }
    val ayah = nowAt?.getInt(QuranPlaybackService.EXTRA_AYAH)?.takeIf { it > 0 }
    val page = nowAt?.getInt(QuranPlaybackService.EXTRA_PAGE)?.takeIf { it > 0 }
    val juz = nowAt?.getInt(QuranPlaybackService.EXTRA_JUZ)?.takeIf { it > 0 }

    fun send(unit: NavUnit, forward: Boolean) {
        controller?.sendCustomCommand(
            SessionCommand(QuranPlaybackService.navAction(unit, forward), Bundle.EMPTY), Bundle.EMPTY,
        )
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("يُتلى الآن", style = MaterialTheme.typography.labelMedium)
            Text(title ?: "—", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            fromTo?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Right, modifier = Modifier.fillMaxWidth())
            }

            Button(
                onClick = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
                enabled = controller != null,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Text(if (isPlaying) "❚❚  إيقاف مؤقت" else "▶  تشغيل", fontSize = 20.sp)
            }

            // Repeat controls: the whole selection, and each verse (off → ×2 … ×5 → off).
            val vr = nowAt?.getInt(QuranPlaybackService.EXTRA_VERSE_REPEAT, Graph.prefs.verseRepeat) ?: Graph.prefs.verseRepeat
            val vrDone = nowAt?.getInt("verse_repeat_done", 1) ?: 1
            Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val selColors = if (repeatOn) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors()
                Button(
                    onClick = { controller?.repeatMode = if (repeatOn) androidx.media3.common.Player.REPEAT_MODE_OFF else androidx.media3.common.Player.REPEAT_MODE_ALL },
                    enabled = controller != null, colors = selColors,
                    modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(4.dp),
                ) { Text(if (repeatOn) "🔁 تكرار المقطع: مفعّل" else "🔁 تكرار المقطع: متوقف", fontSize = 15.sp) }
                val verseColors = if (vr > 1) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors()
                Button(
                    onClick = {
                        controller?.sendCustomCommand(SessionCommand(QuranPlaybackService.ACTION_VERSE_REPEAT, Bundle.EMPTY), Bundle.EMPTY)
                    },
                    enabled = controller != null, colors = verseColors,
                    modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(4.dp),
                ) { Text(if (vr <= 1) "تكرار كل آية: متوقف" else "كل آية ×$vr ($vrDone/$vr)", fontSize = 15.sp) }
            }

            NavRow("الآية", ayah?.let { "الآية $it" } ?: "—", controller != null) { send(NavUnit.VERSE, it) }
            NavRow("الصفحة", page?.let { "الصفحة $it" } ?: "—", controller != null) { send(NavUnit.PAGE, it) }
            NavRow("السورة", surah?.let { "$it · ${meta.surah(it).arabicName}" } ?: "—", controller != null) { send(NavUnit.SURAH, it) }
            NavRow("الجزء", juz?.let { "الجزء $it" } ?: "—", controller != null) { send(NavUnit.JUZ, it) }
        }
    }
}

@Composable
private fun NavRow(unit: String, value: String, enabled: Boolean, onSkip: (forward: Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(
            onClick = { onSkip(false) }, enabled = enabled,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(0.dp),
        ) { Text("▶  السابق", fontSize = 16.sp) }
        Column(Modifier.weight(1.3f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1, textAlign = TextAlign.Center)
        }
        FilledTonalButton(
            onClick = { onSkip(true) }, enabled = enabled,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(0.dp),
        ) { Text("التالي  ◀", fontSize = 16.sp) }
    }
}
