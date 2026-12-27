package de.linus.autocutter.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.linus.autocutter.ExportState
import de.linus.autocutter.analysis.Segment
import de.linus.autocutter.export.ExportMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    segments: List<Segment>,
    export: ExportState?,
    onExport: (ExportMode) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var mode by rememberSaveable { mutableStateOf(ExportMode.SINGLE_VIDEO) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (export) {
                null -> {
                    Text("Export", style = MaterialTheme.typography.titleLarge)
                    ModeOption("One video", "All scenes in a row, ${formatTime(segments.sumOf { it.durationUs })}", mode == ExportMode.SINGLE_VIDEO) {
                        mode = ExportMode.SINGLE_VIDEO
                    }
                    ModeOption("Separate clips", if (segments.size == 1) "1 file" else "${segments.size} files", mode == ExportMode.SEPARATE_CLIPS) {
                        mode = ExportMode.SEPARATE_CLIPS
                    }
                    Text(
                        "Video and audio keep their original quality. Scenes may therefore start or end up to about a second outside the chosen range.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { onExport(mode) }, modifier = Modifier.fillMaxWidth()) { Text("Start export") }
                }
                is ExportState.Running -> {
                    Text("Exporting", style = MaterialTheme.typography.titleLarge)
                    LinearProgressIndicator(progress = { export.progress }, modifier = Modifier.fillMaxWidth())
                    Text("${(export.progress * 100).toInt()}%. You can leave the app.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
                is ExportState.Done -> {
                    Text("Export finished", style = MaterialTheme.typography.titleLarge)
                    Text("Saved to your gallery in Movies/Autocutter.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { context.share(export.outputs) }) { Text("Share") }
                        TextButton(onClick = onDismiss) { Text("Close") }
                    }
                }
                is ExportState.Failed -> {
                    Text("Export failed", style = MaterialTheme.typography.titleLarge)
                    Text(export.message, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun ModeOption(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun Context.share(uris: List<Uri>) {
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    intent.setType("video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null))
}
