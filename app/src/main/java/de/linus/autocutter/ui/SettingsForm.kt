package de.linus.autocutter.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import de.linus.autocutter.analysis.DetectionSettings
import java.math.BigDecimal
import java.math.RoundingMode

/** Einstellungen als Zahlenfelder; neu berechnet wird erst mit „Übernehmen“. */
@Composable
fun SettingsForm(
    settings: DetectionSettings,
    defaults: DetectionSettings,
    onApply: (DetectionSettings) -> Unit,
    onSaveDefaults: (DetectionSettings) -> Unit,
) {
    val focus = LocalFocusManager.current
    var sensitivity by rememberSaveable(settings.sensitivity) { mutableStateOf(formatNumber(settings.sensitivity * 100.0)) }
    var padding by rememberSaveable(settings.paddingUs) { mutableStateOf(formatNumber(settings.paddingUs / 1e6)) }
    var gap by rememberSaveable(settings.mergeGapUs) { mutableStateOf(formatNumber(settings.mergeGapUs / 1e6)) }
    val entered = parseSettings(sensitivity, padding, gap)

    fun apply() {
        if (entered == null) return
        focus.clearFocus()
        if (entered != settings) onApply(entered)
    }

    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Empfindlichkeit", "%", sensitivity, parseNumber(sensitivity, MAX_PERCENT) == null, ImeAction.Next, ::apply) { sensitivity = it }
            NumberField("Vor-/Nachlauf", "s", padding, parseNumber(padding, MAX_SECONDS) == null, ImeAction.Next, ::apply) { padding = it }
            NumberField("Pausen bis", "s", gap, parseNumber(gap, MAX_SECONDS) == null, ImeAction.Done, ::apply) { gap = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = ::apply, enabled = entered != null && entered != settings) { Text("Übernehmen") }
            TextButton(
                onClick = { focus.clearFocus(); entered?.let(onSaveDefaults) },
                enabled = entered != null && entered != defaults,
            ) { Text(if (entered == defaults) "Ist Standard" else "Als Standard speichern") }
        }
    }
}

@Composable
private fun RowScope.NumberField(
    label: String,
    unit: String,
    value: String,
    isError: Boolean,
    action: ImeAction,
    onDone: () -> Unit,
    onChange: (String) -> Unit,
) {
    var selection by remember { mutableStateOf(TextRange(value.length)) }
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    // Beim Antippen alles markieren, damit die Eingabe den alten Wert ersetzt statt aus 0 eine 30 zu machen.
    LaunchedEffect(focused) { selection = if (focused) TextRange(0, value.length) else TextRange(value.length) }
    OutlinedTextField(
        value = TextFieldValue(value, selection),
        onValueChange = {
            selection = it.selection
            if (it.text != value) onChange(it.text)
        },
        modifier = Modifier.weight(1f),
        label = { Text(label, maxLines = 1) },
        suffix = { Text(unit) },
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = action),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        interactionSource = interactions,
    )
}

private const val MAX_PERCENT = 100
private const val MAX_SECONDS = 600

/** Liefert null, solange eine der Eingaben keine gültige Zahl im erlaubten Bereich ist. */
internal fun parseSettings(sensitivity: String, padding: String, gap: String): DetectionSettings? {
    return DetectionSettings(
        sensitivity = (parseNumber(sensitivity, MAX_PERCENT) ?: return null).toFloat() / 100f,
        paddingUs = ((parseNumber(padding, MAX_SECONDS) ?: return null) * MICROS).toLong(),
        mergeGapUs = ((parseNumber(gap, MAX_SECONDS) ?: return null) * MICROS).toLong(),
    )
}

/** Versteht Komma und Punkt. */
private fun parseNumber(text: String, max: Int): BigDecimal? =
    text.trim().replace(',', '.').toBigDecimalOrNull()?.takeIf { it.signum() >= 0 && it <= BigDecimal(max) }

/** 40.0 → "40", 1.5 → "1,5" */
internal fun formatNumber(value: Double): String =
    BigDecimal(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',')

private val MICROS = BigDecimal(1_000_000)
