package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.material3.lazy.TransformationSpec
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.data.ContinueList
import eu.prosinski.piterfy.wear.data.EpisodeProgress
import eu.prosinski.piterfy.wear.data.ListenLaterList
import eu.prosinski.piterfy.wear.data.PodcastChannel
import eu.prosinski.piterfy.wear.data.Song
import eu.prosinski.piterfy.wear.graph
import eu.prosinski.piterfy.wear.playback.QueueEntry
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private data class PodcastData(val channels: List<PodcastChannel>, val progress: Map<String, EpisodeProgress>)

/** Kanały i postęp odcinków; brak postępu (serwer Piterfy niedostępny) nie przeszkadza w przeglądaniu. */
private suspend fun loadPodcasts(g: eu.prosinski.piterfy.wear.Graph): PodcastData = coroutineScope {
    val channels = async { g.library.podcasts() }
    val progress = async { try { g.progress.refresh() } catch (_: Exception) { g.progress.cached } }
    PodcastData(channels.await(), progress.await())
}

@Composable
fun PodcastsScreen(nav: NavController) {
    val g = LocalContext.current.graph
    val loader = rememberLoader { loadPodcasts(g) }
    val retry = stringResource(R.string.action_retry)
    val empty = stringResource(R.string.podcasts_empty)
    val errors = rememberErrorTexts()
    ScreenList(stringResource(R.string.home_podcasts)) { spec ->
        loadRows(spec, loader.state.value, retry, errors, loader.reload, empty, { it.channels.isEmpty() }) { data ->
            data.channels.forEach { channel ->
                listRow(spec, channel.title, channel.episodes.size.takeIf { it > 0 }?.toString(), coverUrl = g.library.coverUrl(channel.coverArt, 80)) {
                    nav.navigate(Routes.podcast(channel.id))
                }
            }
        }
    }
}

@Composable
private fun rememberEpisodeTexts() = listOf(
    stringResource(R.string.action_retry), stringResource(R.string.episodes_empty), stringResource(R.string.episode_played),
    stringResource(R.string.listen_later_added), stringResource(R.string.listen_later_exists),
)

private fun TransformingLazyColumnScope.episodeRows(
    spec: TransformationSpec, episodes: List<Song>, progress: Map<String, EpisodeProgress>, played: String,
    g: eu.prosinski.piterfy.wear.Graph, onPlay: (Int) -> Unit, onLater: (Song) -> Unit,
) {
    episodes.forEachIndexed { index, episode ->
        val state = ContinueList.label(progress[episode.id], ::formatPosition, played)
        val line = listOfNotNull(formatDuration(episode.durationSec).ifEmpty { null }, state).joinToString(" · ")
        listRow(spec, episode.title, line, coverUrl = g.library.coverUrl(episode.coverArt, 80), onLongClick = { onLater(episode) }, onClick = { onPlay(index) })
    }
}

@Composable
fun PodcastScreen(nav: NavController, id: String) {
    val context = LocalContext.current
    val g = context.graph
    val loader = rememberLoader(id) { loadPodcasts(g) }
    val (retry, empty, played, added, exists) = rememberEpisodeTexts()
    val errors = rememberErrorTexts()
    val feedback = rememberFeedback()
    ScreenList(null) { spec ->
        loadRows(spec, loader.state.value, retry, errors, loader.reload, empty, { d -> d.channels.none { it.id == id && it.episodes.isNotEmpty() } }) { data ->
            val channel = data.channels.first { it.id == id }
            listRow(spec, channel.title, null, coverUrl = g.library.coverUrl(channel.coverArt, 80)) { }
            episodeRows(spec, channel.episodes, data.progress, played, g, { playSongs(context, nav, channel.episodes, it) }) { song ->
                feedback(if (g.listenLater.add(song) == ListenLaterList.Status.ADDED) added else exists)
            }
        }
    }
}

@Composable
fun ContinueScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    val loader = rememberLoader { loadPodcasts(g).let { it to ContinueList.pick(it.channels.flatMap { c -> c.episodes }, it.progress) } }
    val (retry, _, played, added, exists) = rememberEpisodeTexts()
    val empty = stringResource(R.string.continue_empty)
    val errors = rememberErrorTexts()
    val feedback = rememberFeedback()
    ScreenList(stringResource(R.string.home_continue)) { spec ->
        loadRows(spec, loader.state.value, retry, errors, loader.reload, empty, { it.second.isEmpty() }) { (data, episodes) ->
            episodeRows(spec, episodes, data.progress, played, g, { playSongs(context, nav, episodes, it) }) { song ->
                feedback(if (g.listenLater.add(song) == ListenLaterList.Status.ADDED) added else exists)
            }
        }
    }
}

@Composable
fun ListenLaterScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    var version by remember { mutableIntStateOf(0) }
    val list = remember(version) { g.listenLater.load() }
    val loader = rememberLoader(version) { try { g.progress.refresh() } catch (_: Exception) { g.progress.cached } }
    val empty = stringResource(R.string.listen_later_empty)
    val hint = stringResource(R.string.listen_later_hint)
    val played = stringResource(R.string.episode_played)
    val removed = stringResource(R.string.listen_later_removed)
    val feedback = rememberFeedback()
    val progress = (loader.state.value as? LoadState.Ready)?.data ?: g.progress.cached
    ScreenList(stringResource(R.string.home_listen_later)) { spec ->
        if (list.isEmpty()) messageRow(empty) else {
            messageRow(hint)
            list.forEachIndexed { index, episode ->
                val state = ContinueList.label(progress[episode.id], ::formatPosition, played)
                val line = listOfNotNull(episode.channelTitle.ifEmpty { null }, formatDuration(episode.durationSec).ifEmpty { null }, state).joinToString(" · ")
                listRow(spec, episode.title, line, coverUrl = g.library.coverUrl(episode.coverArt, 80), onLongClick = {
                    g.listenLater.remove(episode.id); version++; feedback(removed)
                }) { playSongs(context, nav, list, index) }
            }
        }
    }
}

/** Krótki komunikat dla użytkownika: tekst nad treścią ekranu (PiterfyFeedback). */
@Composable
fun rememberFeedback(): (String) -> Unit {
    val context = LocalContext.current
    return remember { { message -> PiterfyFeedback.show(context, message) } }
}
