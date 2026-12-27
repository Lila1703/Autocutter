package de.linus.autocutter.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Colors = darkColorScheme(
    primary = Color(0xFF7FE3C4),
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF12513F),
    onPrimaryContainer = Color(0xFFB5F5DF),
    secondary = Color(0xFFF2B95F),
    onSecondary = Color(0xFF412D00),
    secondaryContainer = Color(0xFF2C3B36),
    onSecondaryContainer = Color(0xFFCFE0D9),
    background = Color(0xFF101413),
    onBackground = Color(0xFFE0E4E1),
    surface = Color(0xFF101413),
    onSurface = Color(0xFFE0E4E1),
    surfaceContainerLow = Color(0xFF18201D),
    surfaceContainer = Color(0xFF1C2522),
    surfaceContainerHigh = Color(0xFF212B28),
    outline = Color(0xFF7F8D87),
    outlineVariant = Color(0xFF3D4A45),
    surfaceVariant = Color(0xFF26302D),
    onSurfaceVariant = Color(0xFFB4C0BB),
)

/** Immer dunkel, damit das Videobild im Vordergrund steht. */
@Composable
fun AutocutterTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)

/** 65 s → "1:05", 3725 s → "1:02:05" */
fun formatTime(us: Long): String {
    val total = us / 1_000_000
    val h = total / 3600
    val m = total / 60 % 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
