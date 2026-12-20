package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import eu.prosinski.piterfy.wear.data.AlbumListType
import eu.prosinski.piterfy.wear.graph

/** Trasy ekranów. Identyfikatory z serwera (mogą zawierać `/`) są kodowane w adresie trasy. */
object Routes {
    const val HOME = "home"
    const val LOGIN = "login"
    const val LIBRARY = "library"
    const val ALBUMS = "albums/{type}"
    const val ALBUM = "album/{id}"
    const val ARTISTS = "artists"
    const val ARTIST = "artist/{id}"
    const val PLAYLISTS = "playlists"
    const val PLAYLIST = "playlist/{id}"
    const val STARRED = "starred"
    const val SEARCH = "search"
    const val PODCASTS = "podcasts"
    const val PODCAST = "podcast/{id}"
    const val CONTINUE = "continue"
    const val LISTEN_LATER = "listen_later"
    const val RADIO = "radio"
    const val DOWNLOADS = "downloads"
    const val NOW_PLAYING = "now_playing"
    const val QUEUE = "queue"
    const val REMOTE = "remote"
    const val SETTINGS = "settings"

    fun albums(type: AlbumListType) = "albums/${type.name}"
    fun album(id: String) = "album/${encode(id)}"
    fun artist(id: String) = "artist/${encode(id)}"
    fun playlist(id: String) = "playlist/${encode(id)}"
    fun podcast(id: String) = "podcast/${encode(id)}"

    /** Kodowanie procentowe argumentu trasy (czysta funkcja; Navigation sama dekoduje przy odczycie). */
    fun encode(id: String): String = buildString {
        id.toByteArray(Charsets.UTF_8).forEach { b ->
            val c = b.toInt() and 0xFF
            if (c.toChar().let { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' || it == '~' }) append(c.toChar())
            else append('%').append("%02X".format(c))
        }
    }
}

private val idArg = listOf(navArgument("id") { type = NavType.StringType })

@Composable
fun PiterfyNavHost(openNowPlaying: Int = 0, navController: NavHostController = rememberSwipeDismissableNavController()) {
    val context = LocalContext.current
    val account by context.graph.account.collectAsState()
    val start = if (account == null) Routes.LOGIN else Routes.HOME
    LaunchedEffect(openNowPlaying) { if (openNowPlaying > 0 && account != null) navController.navigate(Routes.NOW_PLAYING) { launchSingleTop = true } }

    SwipeDismissableNavHost(navController = navController, startDestination = start) {
        composable(Routes.LOGIN) { LoginScreen(onDone = { navController.navigate(Routes.HOME) { popUpTo(Routes.LOGIN) { inclusive = true } } }) }
        composable(Routes.HOME) { HomeScreen(navController) }
        composable(Routes.LIBRARY) { LibraryHubScreen(navController) }
        composable(Routes.ALBUMS, arguments = listOf(navArgument("type") { type = NavType.StringType })) {
            val type = runCatching { AlbumListType.valueOf(it.arguments?.getString("type").orEmpty()) }.getOrDefault(AlbumListType.Recent)
            AlbumsScreen(navController, type)
        }
        composable(Routes.ALBUM, arguments = idArg) { AlbumScreen(navController, it.arguments?.getString("id").orEmpty()) }
        composable(Routes.ARTISTS) { ArtistsScreen(navController) }
        composable(Routes.ARTIST, arguments = idArg) { ArtistScreen(navController, it.arguments?.getString("id").orEmpty()) }
        composable(Routes.PLAYLISTS) { PlaylistsScreen(navController) }
        composable(Routes.PLAYLIST, arguments = idArg) { PlaylistScreen(navController, it.arguments?.getString("id").orEmpty()) }
        composable(Routes.STARRED) { StarredScreen(navController) }
        composable(Routes.SEARCH) { SearchScreen(navController) }
        composable(Routes.PODCASTS) { PodcastsScreen(navController) }
        composable(Routes.PODCAST, arguments = idArg) { PodcastScreen(navController, it.arguments?.getString("id").orEmpty()) }
        composable(Routes.CONTINUE) { ContinueScreen(navController) }
        composable(Routes.LISTEN_LATER) { ListenLaterScreen(navController) }
        composable(Routes.RADIO) { RadioScreen(navController) }
        composable(Routes.DOWNLOADS) { DownloadsScreen(navController) }
        composable(Routes.NOW_PLAYING) { NowPlayingScreen(navController) }
        composable(Routes.QUEUE) { QueueScreen(navController) }
        composable(Routes.REMOTE) { RemoteScreen() }
        composable(Routes.SETTINGS) { SettingsScreen(navController) }
    }
}
