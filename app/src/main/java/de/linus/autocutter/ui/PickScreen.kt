package de.linus.autocutter.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun PickScreen(error: String?, onPicked: (Uri) -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onPicked) }
    // Die Benachrichtigung zeigt nur den Fortschritt; ohne Erlaubnis geht es genauso weiter.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { picker.launch(arrayOf("video/*")) }
    CenteredColumn {
        Text("Autocutter", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Findet in langen Stativaufnahmen die Szenen, in denen sich etwas bewegt. Das Original bleibt unverändert.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        Button(
            onClick = {
                if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else picker.launch(arrayOf("video/*"))
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Video auswählen") }
    }
}

@Composable
fun AnalyzingScreen(name: String, progress: Float, onCancel: () -> Unit) = CenteredColumn {
    Text("Bewegung wird gesucht", style = MaterialTheme.typography.headlineSmall)
    Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    Text(
        "${(progress * 100).toInt()} %. Du kannst die App verlassen oder den Bildschirm sperren.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = onCancel) { Text("Abbrechen") }
}

@Composable
private fun CenteredColumn(content: @Composable () -> Unit) = Scaffold { insets ->
    Column(
        Modifier.fillMaxSize().padding(insets).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) { content() }
}
