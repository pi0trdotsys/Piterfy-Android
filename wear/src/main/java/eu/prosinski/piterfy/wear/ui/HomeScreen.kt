package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.data.AlbumListType
import eu.prosinski.piterfy.wear.graph

@Composable
fun HomeScreen(nav: NavController) {
    val context = LocalContext.current
    val player = context.graph.player
    val now by player.ui.collectAsState()
    LaunchedEffect(Unit) { player.connect() }
    val shared by context.graph.hub.ui.collectAsState()
    val elsewhere = shared.takeIf { it.error == null }?.state?.takeIf { it.hasOwner && it.owner != context.graph.hub.deviceId && it.current != null }
    val elsewhereTitle = elsewhere?.let { "${stringResource(R.string.remote_playing_on)} ${it.ownerDevice?.name.orEmpty()}" }.orEmpty()

    val title = stringResource(R.string.app_name)
    val nowPlaying = stringResource(R.string.home_now_playing)
    val cont = stringResource(R.string.home_continue)
    val later = stringResource(R.string.home_listen_later)
    val recent = stringResource(R.string.home_recent)
    val library = stringResource(R.string.home_library)
    val podcasts = stringResource(R.string.home_podcasts)
    val radio = stringResource(R.string.home_radio)
    val downloads = stringResource(R.string.home_downloads)
    val search = stringResource(R.string.home_search)
    val remote = stringResource(R.string.home_remote)
    val settings = stringResource(R.string.home_settings)

    val updateRow = rememberUpdateRow()

    ScreenList(title) { spec ->
        updateRow(spec)
        if (elsewhere != null) listRow(spec, elsewhereTitle, secondary = elsewhere.current?.title, icon = R.drawable.ic_cast) { nav.navigate(Routes.REMOTE) }
        if (now.hasTrack) listRow(spec, nowPlaying, secondary = now.title, icon = if (now.isPlaying) R.drawable.ic_pause else R.drawable.ic_play) { nav.navigate(Routes.NOW_PLAYING) }
        listRow(spec, cont, icon = R.drawable.ic_history) { nav.navigate(Routes.CONTINUE) }
        listRow(spec, later, icon = R.drawable.ic_bookmark) { nav.navigate(Routes.LISTEN_LATER) }
        listRow(spec, recent, icon = R.drawable.ic_album) { nav.navigate(Routes.albums(AlbumListType.Recent)) }
        listRow(spec, library, icon = R.drawable.ic_queue) { nav.navigate(Routes.LIBRARY) }
        listRow(spec, podcasts, icon = R.drawable.ic_mic) { nav.navigate(Routes.PODCASTS) }
        listRow(spec, radio, icon = R.drawable.ic_radio) { nav.navigate(Routes.RADIO) }
        listRow(spec, downloads, icon = R.drawable.ic_download) { nav.navigate(Routes.DOWNLOADS) }
        listRow(spec, search, icon = R.drawable.ic_search) { nav.navigate(Routes.SEARCH) }
        listRow(spec, remote, icon = R.drawable.ic_cast) { nav.navigate(Routes.REMOTE) }
        listRow(spec, settings, icon = R.drawable.ic_settings) { nav.navigate(Routes.SETTINGS) }
    }
}

@Composable
fun LibraryHubScreen(nav: NavController) {
    val newest = stringResource(R.string.library_newest)
    val frequent = stringResource(R.string.library_frequent)
    val random = stringResource(R.string.library_random)
    val alphabetical = stringResource(R.string.library_alphabetical)
    val artists = stringResource(R.string.library_artists)
    val playlists = stringResource(R.string.library_playlists)
    val starred = stringResource(R.string.library_starred)
    ScreenList(stringResource(R.string.home_library)) { spec ->
        listRow(spec, newest, icon = R.drawable.ic_album) { nav.navigate(Routes.albums(AlbumListType.Newest)) }
        listRow(spec, frequent, icon = R.drawable.ic_album) { nav.navigate(Routes.albums(AlbumListType.Frequent)) }
        listRow(spec, random, icon = R.drawable.ic_shuffle) { nav.navigate(Routes.albums(AlbumListType.Random)) }
        listRow(spec, alphabetical, icon = R.drawable.ic_album) { nav.navigate(Routes.albums(AlbumListType.AlphabeticalByName)) }
        listRow(spec, artists, icon = R.drawable.ic_person) { nav.navigate(Routes.ARTISTS) }
        listRow(spec, playlists, icon = R.drawable.ic_queue) { nav.navigate(Routes.PLAYLISTS) }
        listRow(spec, starred, icon = R.drawable.ic_star) { nav.navigate(Routes.STARRED) }
    }
}
