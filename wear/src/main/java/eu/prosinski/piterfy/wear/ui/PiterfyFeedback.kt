package eu.prosinski.piterfy.wear.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Krótki komunikat nad treścią ekranu, tak jak `PiterfyFeedback` w aplikacji telefonu. */
object PiterfyFeedback {
    private val current = MutableStateFlow<Pair<Long, String>?>(null)
    val message get() = current

    @Suppress("UNUSED_PARAMETER")
    fun show(context: Context, text: String) { current.value = System.nanoTime() to text }
    fun clear() { current.value = null }
}

@Composable
fun FeedbackHost(content: @Composable () -> Unit) {
    val message by PiterfyFeedback.message.collectAsState()
    LaunchedEffect(message) {
        if (message != null) { delay(2200); PiterfyFeedback.clear() }
    }
    Box(Modifier.fillMaxSize()) {
        content()
        message?.let { (_, text) ->
            Text(
                text, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp, start = 24.dp, end = 24.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
