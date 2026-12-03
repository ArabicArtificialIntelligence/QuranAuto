package com.arabai.quranauto.ui

import android.Manifest
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.arabai.quranauto.Graph
import com.arabai.quranauto.data.AudioRepository
import com.arabai.quranauto.data.SavedItem
import com.arabai.quranauto.data.Selection
import com.arabai.quranauto.playback.QuranPlaybackService
import com.google.common.util.concurrent.MoreExecutors

class MainActivity : ComponentActivity() {

    private var controller by mutableStateOf<MediaController?>(null)
    private var nowPlaying by mutableStateOf<String?>(null)
    private var isPlaying by mutableStateOf(false)
    private var repeatOn by mutableStateOf(false)
    private var nowPlayingText by mutableStateOf<String?>(null)
    private var nowAt by mutableStateOf<Bundle?>(null)

    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Graph.init(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != 0
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            MaterialTheme(colorScheme = if (androidx.compose.foundation.isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                // Arabic UI: right-to-left layout everywhere.
                CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                Surface(Modifier.fillMaxSize()) {
                    var showDownloads by rememberSaveable { mutableStateOf(false) }
                    if (showDownloads) {
                        androidx.activity.compose.BackHandler { showDownloads = false }
                        DownloadsScreen(onBack = { showDownloads = false })
                    } else {
                        Screen(
                            controller = controller,
                            nowPlaying = nowPlaying,
                            nowPlayingText = nowPlayingText,
                            isPlaying = isPlaying,
                            repeatOn = repeatOn,
                            nowAt = nowAt,
                            onPlay = ::play,
                            onOpenDownloads = { showDownloads = true },
                        )
                    }
                }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, QuranPlaybackService::class.java))
        val future = MediaController.Builder(this, token)
            .setListener(object : MediaController.Listener {
                // The service publishes the current verse/page/surah/juz every second.
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    nowAt = Bundle(extras)
                }
            })
            .buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            nowAt = c.sessionExtras.takeIf { !it.isEmpty }
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh(player)
            })
            refresh(c)
        }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        // Throws "Service not registered" if the playback service already died; nothing to release then.
        runCatching { controller?.release() }
        controller = null
        super.onStop()
    }

    private fun refresh(p: Player) {
        nowPlaying = p.mediaMetadata.title?.toString()
        val x = p.mediaMetadata.extras
        nowPlayingText = listOfNotNull(
            x?.getString(com.arabai.quranauto.playback.QueueBuilder.EXTRA_FROM_LINE),
            x?.getString(com.arabai.quranauto.playback.QueueBuilder.EXTRA_TO_LINE),
        ).joinToString("\n").ifEmpty { p.mediaMetadata.artist?.toString() }
        isPlaying = p.isPlaying
        repeatOn = p.repeatMode != Player.REPEAT_MODE_OFF
    }

    private fun play(sel: Selection) {
        val c = controller ?: return
        c.setMediaItem(MediaItem.Builder().setMediaId(sel.spec).build())
        c.prepare()
        c.play()
    }
}

/** Reciter dropdown. Switching continues the current selection from the same verse. */
@Composable
private fun ReciterPicker(controller: MediaController?) {
    val prefs = Graph.prefs
    var current by remember { mutableIntStateOf(prefs.reciterId) }
    var open by remember { mutableStateOf(false) }
    val r = AudioRepository.reciter(current)
    Box {
        OutlinedCard(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("القارئ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(r.arabicName, style = MaterialTheme.typography.titleMedium)
                }
                Text("تغيير ▾", style = MaterialTheme.typography.labelLarge)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AudioRepository.RECITERS.forEach { rc ->
                val n = remember(open) { Graph.offline.downloadedCount(rc.id) }
                DropdownMenuItem(
                    text = {
                        Column {
                            Text((if (rc.id == current) "✓ " else "") + rc.arabicName, fontWeight = if (rc.id == current) FontWeight.Bold else null)
                            Text(
                                when {
                                    n >= 114 -> "القرآن كاملًا على الهاتف"
                                    n > 0 -> "$n سورة على الهاتف"
                                    else -> "عبر الإنترنت"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    },
                    onClick = {
                        open = false
                        if (rc.id == current) return@DropdownMenuItem
                        current = rc.id
                        val c = controller
                        if (c != null) {
                            c.sendCustomCommand(
                                SessionCommand(QuranPlaybackService.ACTION_SET_RECITER, Bundle.EMPTY),
                                Bundle().apply { putInt(QuranPlaybackService.EXTRA_RECITER_ID, rc.id) },
                            )
                        } else prefs.reciterId = rc.id
                    },
                )
            }
        }
    }
}

@Composable
private fun Screen(
    controller: MediaController?,
    nowPlaying: String?,
    nowPlayingText: String?,
    isPlaying: Boolean,
    repeatOn: Boolean,
    nowAt: Bundle?,
    onPlay: (Selection) -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val meta = Graph.meta
    val prefs = Graph.prefs
    var query by remember { mutableStateOf("") }
    val parsed = remember(query) { if (query.isBlank()) null else Graph.parser.parse(query) }
    var saved by remember { mutableStateOf(prefs.saved) }

    LazyColumn(
        Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Quran Auto", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "اختر الآيات أو صفحة من المصحف هنا أو في Android Auto، ولا يُتلى إلا ما اخترته من تسجيل السورة.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            val onPhone = Graph.offline.downloadedCount(prefs.reciterId) // current reciter
            OutlinedButton(onClick = onOpenDownloads, modifier = Modifier.fillMaxWidth()) {
                Text(if (onPhone == 0) "التنزيل للاستماع دون إنترنت" else "التنزيل دون إنترنت · $onPhone من 114 سورة على الهاتف")
            }
        }

        item {
            PlayerCard(
                controller = controller,
                title = nowPlaying,
                fromTo = nowPlayingText,
                isPlaying = isPlaying,
                nowAt = nowAt,
                repeatOn = repeatOn,
            )
        }

        item {
            ReciterPicker(controller)
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("ماذا تريد أن تسمع؟") },
                placeholder = { Text("2:255-260 · صفحة 50 · جزء 30 · الكهف 1-10") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { parsed?.let(onPlay) }),
                supportingText = {
                    when {
                        query.isBlank() -> Text("سورة:آية-آية، أو اسم السورة، أو صفحة N، أو جزء N، أو حزب N")
                        parsed == null -> Text("لم أفهم المطلوب", color = MaterialTheme.colorScheme.error)
                        else -> Text("${parsed.title(meta)} — ${parsed.subtitle(meta)}")
                    }
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { parsed?.let(onPlay) }, enabled = parsed != null && controller != null) {
                    Text("تشغيل")
                }
                OutlinedButton(onClick = {
                    parsed?.let {
                        prefs.addSaved(SavedItem(it.spec, it.title(meta)))
                        saved = prefs.saved
                        query = ""
                    }
                }, enabled = parsed != null) { Text("حفظ للسيارة") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("تكرار المقطع حتى الإيقاف")
                Spacer(Modifier.weight(1f))
                Switch(
                    checked = repeatOn,
                    enabled = controller != null,
                    onCheckedChange = { on ->
                        controller?.repeatMode = if (on) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                    },
                )
            }
        }

        item {
            Text("المحفوظة (تظهر في Android Auto › المحفوظة)", style = MaterialTheme.typography.titleMedium)
        }
        items(saved, key = { it.spec }) { s ->
            val sel = Selection.fromSpec(s.spec, meta)
            ListItem(
                headlineContent = { Text(s.label) },
                supportingContent = { sel?.let { Text(it.subtitle(meta)) } },
                leadingContent = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                trailingContent = {
                    IconButton(onClick = { prefs.removeSaved(s.spec); saved = prefs.saved }) {
                        Icon(Icons.Filled.Delete, contentDescription = "إزالة")
                    }
                },
                modifier = Modifier.clickable(enabled = sel != null) { sel?.let(onPlay) },
            )
        }
        item {
            Text(
                "التلاوات وتوقيت الآيات: mp3quran.net · بيانات الصفحات والنص: Tanzil.net",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
