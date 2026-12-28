package dev.foliozero.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.foliozero.app.ui.FolioZeroApp

/**
 * FolioZero — offlinefähige OCR/HTR-App für historische Schriften.
 * Einstiegspunkt; die gesamte UI lebt in [FolioZeroApp] (Compose, Material 3).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // OpenCV ist optional (Quad-Erkennung in der Scan-Pipeline):
        // Fehlt die Native-Lib, läuft die App unverändert weiter.
        try {
            org.opencv.android.OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            android.util.Log.w("FolioZero", "OpenCV nicht geladen: ${t.message}")
        }
        enableEdgeToEdge()
        setContent {
            FolioZeroTheme {
                FolioZeroApp()
            }
        }
    }
}

/** Sepia-/Pergament-Anmutung, ruhige Material-3-Farben (Dark/Light automatisch). */
@Composable
fun FolioZeroTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) {
        darkColorScheme(
            primary = Color(0xFFD8B98A),
            secondary = Color(0xFFB7A88F),
            background = Color(0xFF171310),
            surface = Color(0xFF211C17),
            onSurface = Color(0xFFF0E6D6),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF6B4F2A),
            secondary = Color(0xFF7A6A4F),
            background = Color(0xFFFAF5EC),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF2A2118),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
