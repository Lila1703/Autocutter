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
    // The notification only shows progress; everything works the same without the permission.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { picker.launch(arrayOf("video/*")) }
    CenteredColumn {
        Text("Autocutter", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Finds the scenes with movement in long tripod recordings. The original stays untouched.",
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
        ) { Text("Select video") }
    }
}

@Composable
fun AnalyzingScreen(name: String, progress: Float, onCancel: () -> Unit) = CenteredColumn {
    Text("Looking for motion", style = MaterialTheme.typography.headlineSmall)
    Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    Text(
        "${(progress * 100).toInt()}%. You can leave the app or lock the screen.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = onCancel) { Text("Cancel") }
}

@Composable
private fun CenteredColumn(content: @Composable () -> Unit) = Scaffold { insets ->
    Column(
        Modifier.fillMaxSize().padding(insets).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) { content() }
}
