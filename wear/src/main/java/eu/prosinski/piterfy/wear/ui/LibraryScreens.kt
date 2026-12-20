package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.material3.lazy.TransformationSpec
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.data.Album
import eu.prosinski.piterfy.wear.data.AlbumListType
import eu.prosinski.piterfy.wear.data.Song
import eu.prosinski.piterfy.wear.graph

/** Teksty pól wspólnych dla list; wyliczane w kompozycji. */
private class Texts(
    val retry: String, val empty: String, val playAll: String, val shuffle: String, val downloadAll: String,
    val errors: (ErrorKind) -> String,
)

@Composable
private fun rememberTexts() = Texts(
    stringResource(R.string.action_retry), stringResource(R.string.list_empty), stringResource(R.string.action_play_all),
    stringResource(R.string.action_shuffle), stringResource(R.string.action_download_all), rememberErrorTexts(),
)

private fun albumLine(album: Album) = listOf(album.artist, album.year.takeIf { it > 0 }?.toString().orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")

private fun TransformingLazyColumnScope.songRows(
    spec: TransformationSpec, songs: List<Song>, onPlay: (Int) -> Unit, library: eu.prosinski.piterfy.wear.data.Library, showArtist: Boolean = true,
) {
    songs.forEachIndexed { index, song ->
        listRow(
            spec, song.title,
            secondary = listOf(if (showArtist) song.artist else "", formatDuration(song.durationSec)).filter { it.isNotEmpty() }.joinToString(" · "),
            coverUrl = library.coverUrl(song.coverArt, 80), onClick = { onPlay(index) },
        )
    }
}

@Composable
fun AlbumsScreen(nav: NavController, type: AlbumListType) {
    val library = LocalContext.current.graph.library
    val texts = rememberTexts()
    val loader = rememberLoader(type) { library.albums(type, size = 50) }
    val title = stringResource(when (type) {
        AlbumListType.Newest -> R.string.library_newest
        AlbumListType.Recent -> R.string.home_recent
        AlbumListType.Frequent -> R.string.library_frequent
        AlbumListType.Random -> R.string.library_random
        AlbumListType.AlphabeticalByName -> R.string.library_alphabetical
        AlbumListType.Starred -> R.string.library_starred
    })
    ScreenList(title) { spec ->
        loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it.isEmpty() }) { albums ->
            albums.forEach { album ->
                listRow(spec, album.name, albumLine(album), coverUrl = library.coverUrl(album.coverArt, 80)) { nav.navigate(Routes.album(album.id)) }
            }
        }
    }
}

@Composable
fun AlbumScreen(nav: NavController, id: String) {
    val context = LocalContext.current
    val g = context.graph
    val texts = rememberTexts()
    val loader = rememberLoader(id) { g.library.albumSongs(id) }
    ScreenList(null) { spec ->
        loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it.isEmpty() }) { songs ->
            listRow(spec, texts.playAll, icon = R.drawable.ic_play) { playSongs(context, nav, songs) }
            listRow(spec, texts.shuffle, icon = R.drawable.ic_shuffle) { playSongs(context, nav, songs, shuffle = true) }
            listRow(spec, texts.downloadAll, icon = R.drawable.ic_download) {
                songs.forEach { g.downloads.download(it, g.library.streamUrl(it.mediaId)) }
            }
            songRows(spec, songs, { playSongs(context, nav, songs, it) }, g.library, showArtist = false)
        }
    }
}

@Composable
fun ArtistsScreen(nav: NavController) {
    val library = LocalContext.current.graph.library
    val texts = rememberTexts()
    val loader = rememberLoader { library.artists() }
    ScreenList(stringResource(R.string.library_artists)) { spec ->
        loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it.isEmpty() }) { artists ->
            artists.forEach { artist ->
                listRow(spec, artist.name, artist.albumCount.takeIf { it > 0 }?.toString(), icon = R.drawable.ic_person) { nav.navigate(Routes.artist(artist.id)) }
            }
        }
    }
}

@Composable
fun ArtistScreen(nav: NavController, id: String) {
    val library = LocalContext.current.graph.library
    val texts = rememberTexts()
    val loader = rememberLoader(id) { library.artistAlbums(id) }
    ScreenList(null) { spec ->
        loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it.isEmpty() }) { albums ->
            albums.forEach { album ->
                listRow(spec, album.name, albumLine(album), coverUrl = library.coverUrl(album.coverArt, 80)) { nav.navigate(Routes.album(album.id)) }
            }
        }
    }
}

@Composable
fun PlaylistsScreen(nav: NavController) {
    val library = LocalContext.current.graph.library
    val texts = rememberTexts()
    val loader = rememberLoader { library.playlists() }
    ScreenList(stringResource(R.string.library_playlists)) { spec ->
        loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it.isEmpty() }) { lists ->
            lists.forEach { list ->
                listRow(spec, list.name, list.songCount.takeIf { it > 0 }?.toString(), icon = R.drawable.ic_queue) { nav.navigate(Routes.playlist(list.id)) }
            }
        }
    }
}

@Composable
fun PlaylistScreen(nav: NavController, id: String) {
    val context = LocalContext.current
    val g = context.graph
    val texts = rememberTexts()
    val loader = rememberLoader(id) { g.library.playlistSongs(id) }
    ScreenList(null) { spec ->
        loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it.isEmpty() }) { songs ->
            listRow(spec, texts.playAll, icon = R.drawable.ic_play) { playSongs(context, nav, songs) }
            listRow(spec, texts.shuffle, icon = R.drawable.ic_shuffle) { playSongs(context, nav, songs, shuffle = true) }
            songRows(spec, songs, { playSongs(context, nav, songs, it) }, g.library)
        }
    }
}

@Composable
fun StarredScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    val texts = rememberTexts()
    val loader = rememberLoader { g.library.starred() }
    ScreenList(stringResource(R.string.library_starred)) { spec ->
        loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it.songs.isEmpty() && it.albums.isEmpty() && it.artists.isEmpty() }) { starred ->
            if (starred.songs.isNotEmpty()) {
                listRow(spec, texts.playAll, icon = R.drawable.ic_play) { playSongs(context, nav, starred.songs) }
                listRow(spec, texts.shuffle, icon = R.drawable.ic_shuffle) { playSongs(context, nav, starred.songs, shuffle = true) }
                songRows(spec, starred.songs, { playSongs(context, nav, starred.songs, it) }, g.library)
            }
            starred.albums.forEach { album -> listRow(spec, album.name, albumLine(album), coverUrl = g.library.coverUrl(album.coverArt, 80)) { nav.navigate(Routes.album(album.id)) } }
            starred.artists.forEach { artist -> listRow(spec, artist.name, icon = R.drawable.ic_person) { nav.navigate(Routes.artist(artist.id)) } }
        }
    }
}

@Composable
fun SearchScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    val texts = rememberTexts()
    var query by remember { mutableStateOf("") }
    val ask = rememberTextInput(stringResource(R.string.search_hint)) { query = it.trim() }
    val loader = rememberLoader(query) { if (query.isEmpty()) null else g.library.search(query) }
    val hint = stringResource(R.string.search_hint)
    ScreenList(stringResource(R.string.home_search)) { spec ->
        listRow(spec, query.ifEmpty { hint }, icon = R.drawable.ic_search, onClick = ask)
        if (query.isNotEmpty()) {
            loadRows(spec, loader.state.value, texts.retry, texts.errors, loader.reload, texts.empty, { it == null || it.isEmpty }) { result ->
                result ?: return@loadRows
                result.artists.forEach { artist -> listRow(spec, artist.name, icon = R.drawable.ic_person) { nav.navigate(Routes.artist(artist.id)) } }
                result.albums.forEach { album -> listRow(spec, album.name, albumLine(album), coverUrl = g.library.coverUrl(album.coverArt, 80)) { nav.navigate(Routes.album(album.id)) } }
                songRows(spec, result.songs, { playSongs(context, nav, result.songs, it) }, g.library)
            }
        }
    }
}
