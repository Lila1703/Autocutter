package de.linus.autocutter

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.linus.autocutter.ui.AnalyzingScreen
import de.linus.autocutter.ui.AutocutterTheme
import de.linus.autocutter.ui.PickScreen
import de.linus.autocutter.ui.ReviewScreen

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            AutocutterTheme {
                val screen by model.screen.collectAsStateWithLifecycle()
                when (val s = screen) {
                    is Screen.Pick -> PickScreen(s.error, model::open)
                    is Screen.Analyzing -> AnalyzingScreen(s.video.name, s.progress, model::cancelAnalysis)
                    is Screen.Review -> ReviewScreen(s, model)
                }
            }
        }
    }
}
