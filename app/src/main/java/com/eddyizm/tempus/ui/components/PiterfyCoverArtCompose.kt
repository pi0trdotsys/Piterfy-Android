package com.eddyizm.tempus.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import com.eddyizm.tempus.util.PiterfyCoverArt
import com.eddyizm.tempus.util.Preferences

/**
 * Piterfy: zastępcza okładka ([PiterfyCoverArtDrawable]) w Compose. Zaokrąglenia zostawia rodzicowi (`clip`), żeby pasowała
 * do reszty karty odtwarzacza, a kolory dobiera do motywu (jasny / ciemny / OLED).
 */
@Composable
fun PiterfyCoverArtFill(
    kind: PiterfyCoverArt.Kind,
    id: String?,
    title: String?,
    subtitle: String? = null,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val context = LocalContext.current
    val drawable = remember(kind, id, title, subtitle) {
        PiterfyCoverArtDrawable.create(context, kind, id, title, subtitle, 0, Preferences.isDarkThemeBlack())
    }
    Canvas(modifier = modifier) {
        drawIntoCanvas { canvas ->
            drawable.setBounds(0, 0, size.width.toInt(), size.height.toInt())
            drawable.draw(canvas.nativeCanvas)
        }
    }
}
