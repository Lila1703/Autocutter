package de.linus.autocutter.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.PlayerView
import de.linus.autocutter.ExportState
import de.linus.autocutter.MainViewModel
import de.linus.autocutter.Screen
import de.linus.autocutter.analysis.Segment
import kotlinx.coroutines.delay

/** Was der Player gerade von selbst abspielt. */
private sealed interface Playback {
    data object Free : Playback
    data class Scene(val id: Int) : Playback
    data object AllScenes : Playback
}

@OptIn(UnstableApi::class)
@Composable
fun ReviewScreen(state: Screen.Review, model: MainViewModel) {
    val context = LocalContext.current
    val player = remember(state.video.uri) {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true,
            )
            setMediaItem(MediaItem.fromUri(state.video.uri))
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LifecycleStartEffect(player) { onStopOrDispose { player.pause() } }

    var positionUs by remember { mutableLongStateOf(0L) }
    var playback by remember { mutableStateOf<Playback>(Playback.Free) }
    var showExport by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val segments by rememberUpdatedState(state.segments)

    fun seek(us: Long, exact: Boolean) {
        player.setSeekParameters(if (exact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        player.seekTo(us / 1000)
        positionUs = us
    }

    fun play(mode: Playback, fromUs: Long) {
        playback = mode
        seek(fromUs, exact = true)
        player.play()
    }

    // Folgt der Abspielposition und springt am Szenenende weiter oder hält an.
    LaunchedEffect(player) {
        while (true) {
            if (player.isPlaying) {
                val now = player.currentPosition * 1000
                positionUs = now
                when (val mode = playback) {
                    Playback.Free -> Unit
                    is Playback.Scene -> {
                        val scene = segments.firstOrNull { it.id == mode.id }
                        if (scene == null || now >= scene.endUs) {
                            player.pause()
                            playback = Playback.Free
                        }
                    }
                    Playback.AllScenes -> {
                        val active = segments.filter { it.enabled }
                        if (active.none { now + 100_000 >= it.startUs && now < it.endUs }) {
                            val next = active.firstOrNull { it.startUs > now }
                            if (next != null) seek(next.startUs, exact = true) else {
                                player.pause()
                                playback = Playback.Free
                            }
                        }
                    }
                }
            } else if (player.playbackState == androidx.media3.common.Player.STATE_READY) {
                positionUs = player.currentPosition * 1000
            }
            delay(50)
        }
    }

    // Ein weggewischter Export läuft weiter und meldet sich, wenn er fertig ist.
    val exportFinished = state.export is ExportState.Done || state.export is ExportState.Failed
    LaunchedEffect(exportFinished) { if (exportFinished) showExport = true }

    fun leave() {
        if (state.edited) confirmLeave = true else model.close()
    }
    BackHandler { leave() }

    val enabled = state.segments.filter { it.enabled }
    Scaffold(
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).navigationBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (enabled.size == 1) "1 Szene" else "${enabled.size} Szenen")
                        Text(
                            "${formatTime(enabled.sumOf { it.durationUs })} von ${formatTime(state.curve.durationUs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { player.pause(); showExport = true }, enabled = enabled.isNotEmpty()) {
                        Text(if (state.export is ExportState.Running) "Export läuft …" else "Exportieren")
                    }
                }
            }
        },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(state.video.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = ::leave) { Text("Anderes Video") }
            }
            AndroidView(
                factory = {
                    PlayerView(it).apply {
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        controllerShowTimeoutMs = 1500
                        // Beim Verschieben der Szenengrenzen soll das Bild frei bleiben.
                        controllerAutoShow = false
                        hideController()
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxWidth().height(220.dp),
            )
            OverviewTimeline(
                state.curve, state.segments, state.selectedId, { positionUs },
                onSeek = { us ->
                    playback = Playback.Free
                    seek(us, exact = true)
                    model.select(state.segments.firstOrNull { us in it.startUs..it.endUs }?.id)
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            state.segments.firstOrNull { it.id == state.selectedId }?.let { segment ->
                SelectedSegment(
                    state, segment, { positionUs }, model,
                    onScrub = { playback = Playback.Free; player.pause(); seek(it, exact = false) },
                )
            }
            SceneList(
                state, model,
                onPlay = { model.select(it.id); play(Playback.Scene(it.id), it.startUs) },
                onPlayAll = { enabled.firstOrNull()?.let { play(Playback.AllScenes, it.startUs) } },
                onAdd = { player.pause(); model.addSegment(positionUs); model.persistEdits() },
                canAdd = state.segments.none { positionUs in it.startUs..it.endUs },
            )
        }
    }

    if (state.pendingSettings != null) {
        ConfirmDialog(
            title = "Szenen neu berechnen?",
            text = "Deine Änderungen an den Szenen gehen dabei verloren.",
            confirm = "Neu berechnen",
            onResult = model::confirmSettings,
        )
    }
    if (confirmLeave) {
        ConfirmDialog(
            title = "Video schließen?",
            text = "Deine Änderungen an den Szenen gehen dabei verloren.",
            confirm = "Schließen",
            onResult = { confirmLeave = false; if (it) model.close() },
        )
    }
    if (showExport) {
        ExportSheet(
            enabled, state.export,
            onExport = model::export,
            onCancel = model::cancelExport,
            onDismiss = {
                showExport = false
                if (state.export !is ExportState.Running) model.dismissExport()
            },
        )
    }
}

@Composable
private fun SelectedSegment(
    state: Screen.Review,
    segment: Segment,
    positionUs: () -> Long,
    model: MainViewModel,
    onScrub: (Long) -> Unit,
) {
    // Der Ausschnitt bleibt beim Ziehen stehen und richtet sich erst bei neuer Auswahl neu aus.
    val window = remember(segment.id, state.settings) {
        val margin = maxOf(10_000_000L, segment.durationUs / 3)
        (segment.startUs - margin).coerceAtLeast(0) to (segment.endUs + margin).coerceAtMost(state.curve.durationUs)
    }
    Column(Modifier.padding(horizontal = 16.dp)) {
        SegmentEditor(
            state.curve, state.segments, segment, window.first, window.second, positionUs,
            onResize = { start, end -> model.resize(segment.id, start, end) },
            onScrub = onScrub,
            onDone = model::persistEdits,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Anfang ${formatTime(segment.startUs)}", style = MaterialTheme.typography.bodySmall)
            Text("Griffe ziehen zum Anpassen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Ende ${formatTime(segment.endUs)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SceneList(
    state: Screen.Review,
    model: MainViewModel,
    onPlay: (Segment) -> Unit,
    onPlayAll: () -> Unit,
    onAdd: () -> Unit,
    canAdd: Boolean,
) {
    val list = rememberLazyListState()
    LaunchedEffect(state.selectedId) {
        val index = state.segments.indexOfFirst { it.id == state.selectedId }
        if (index >= 0) list.animateScrollToItem(index + 1)
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
        item(key = "settings") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                SettingsForm(state.settings, state.defaults, onApply = model::applySettings, onSaveDefaults = model::saveDefaults)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPlayAll, enabled = state.segments.any { it.enabled }) { Text("Alle abspielen") }
                    OutlinedButton(onClick = onAdd, enabled = canAdd) { Text("Szene hier ergänzen") }
                }
                if (state.segments.isEmpty()) {
                    Text(
                        "Keine Bewegung gefunden. Stell die Empfindlichkeit höher oder ergänze Szenen von Hand.",
                        Modifier.padding(top = 12.dp),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
        items(state.segments, key = { it.id }) { segment ->
            Surface(color = if (segment.id == state.selectedId) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().clickable { onPlay(segment) }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = segment.enabled, onCheckedChange = { model.setEnabled(segment.id, it) })
                    Text("${formatTime(segment.startUs)} – ${formatTime(segment.endUs)}", Modifier.weight(1f))
                    Text(formatTime(segment.durationUs), Modifier.padding(end = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(title: String, text: String, confirm: String, onResult: (Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { onResult(false) },
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { onResult(true) }) { Text(confirm) } },
    dismissButton = { TextButton(onClick = { onResult(false) }) { Text("Abbrechen") } },
)
