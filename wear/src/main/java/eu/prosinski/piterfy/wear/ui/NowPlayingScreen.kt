package eu.prosinski.piterfy.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.navigation.NavController
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.graph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * „Teraz gra”: tytuł, wykonawca, pasek postępu wzdłuż krawędzi okrągłego ekranu i sterowanie. W trybie ambient
 * zostaje czarne tło z tytułem, wykonawcą i czasem, bez przycisków i animacji.
 */
@Composable
fun NowPlayingScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    val player = g.player
    val now by player.ui.collectAsState()
    val ambient = LocalAmbient.current
    LaunchedEffect(Unit) { player.connect() }

    var position by remember { mutableLongStateOf(0L) }
    LaunchedEffect(now.isPlaying, ambient, now.mediaId) {
        while (true) {
            position = player.positionMs()
            delay(AmbientPolicy.tickMs(ambient))
        }
    }
    val progress = if (now.durationMs > 0) (position.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
    val scope = rememberCoroutineScope()
    val starredMessage = stringResource(R.string.now_starred)
    val feedback = rememberFeedback()

    if (ambient) {
        val (dx, dy) = AmbientPolicy.burnInOffset(System.currentTimeMillis() / 60_000)
        Column(
            Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 28.dp).offset(dx.dp, dy.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(now.title.ifEmpty { stringResource(R.string.now_nothing) }, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = Color.White)
            if (now.artist.isNotEmpty()) Text(now.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            if (!now.isLive && now.durationMs > 0) Text("${formatPosition(position)} / ${formatPosition(now.durationMs)}", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        if (now.durationMs > 0) {
            CircularProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxSize().padding(2.dp), startAngle = 290f, endAngle = 250f, strokeWidth = 5.dp)
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(now.title.ifEmpty { stringResource(R.string.now_nothing) }, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall)
            if (now.artist.isNotEmpty()) Text(now.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = player::previous, enabled = now.hasTrack, modifier = Modifier.size(40.dp)) {
                    Icon(painterResource(R.drawable.ic_previous), stringResource(R.string.now_previous))
                }
                FilledIconButton(onClick = player::playPause, enabled = now.hasTrack, modifier = Modifier.size(56.dp)) {
                    Icon(painterResource(if (now.isPlaying) R.drawable.ic_pause else R.drawable.ic_play), stringResource(if (now.isPlaying) R.string.now_pause else R.string.now_play), modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = player::next, enabled = now.hasNext, modifier = Modifier.size(40.dp)) {
                    Icon(painterResource(R.drawable.ic_next), stringResource(R.string.now_next))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = player::toggleShuffle, modifier = Modifier.size(34.dp)) {
                    Icon(painterResource(R.drawable.ic_shuffle), stringResource(R.string.action_shuffle), tint = if (now.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = player::cycleRepeat, modifier = Modifier.size(34.dp)) {
                    Icon(painterResource(R.drawable.ic_repeat), stringResource(R.string.now_repeat), tint = if (now.repeatMode != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { nav.navigate(Routes.QUEUE) }, modifier = Modifier.size(34.dp)) {
                    Icon(painterResource(R.drawable.ic_queue), stringResource(R.string.now_queue), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(
                    onClick = { if (now.mediaId.isNotEmpty() && !now.isLive) scope.launch { runCatching { g.library.setStarred(now.mediaId, true); feedback(starredMessage) } } },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_star), stringResource(R.string.now_star), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun QueueScreen(nav: NavController) {
    val g = LocalContext.current.graph
    val now by g.player.ui.collectAsState()
    val (items, current) = remember(now.mediaId, now.queueSize) { g.player.queue() }
    val empty = stringResource(R.string.queue_empty)
    ScreenList(stringResource(R.string.now_queue)) { spec ->
        if (items.isEmpty()) messageRow(empty) else items.forEachIndexed { index, item ->
            listRow(
                spec, item.mediaMetadata.title?.toString().orEmpty(), item.mediaMetadata.artist?.toString(),
                icon = if (index == current) R.drawable.ic_play else null,
            ) { g.player.playQueueIndex(index); nav.popBackStack() }
        }
    }
}
