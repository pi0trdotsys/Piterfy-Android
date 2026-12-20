package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

/** Zielień Piterfy jako kolor główny; reszta schematu Material 3 dla Wear OS zostaje domyślna (ciemna, AMOLED). */
object PiterfyColors {
    val Green = Color(0xFF1DB954)
    val OnGreen = Color(0xFF00210C)
    val GreenContainer = Color(0xFF0E3B1F)
    val OnGreenContainer = Color(0xFFB7F5C8)
}

@Composable
fun PiterfyTheme(content: @Composable () -> Unit) {
    val scheme = ColorScheme().copy(
        primary = PiterfyColors.Green, onPrimary = PiterfyColors.OnGreen,
        primaryContainer = PiterfyColors.GreenContainer, onPrimaryContainer = PiterfyColors.OnGreenContainer,
        primaryDim = PiterfyColors.Green,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
