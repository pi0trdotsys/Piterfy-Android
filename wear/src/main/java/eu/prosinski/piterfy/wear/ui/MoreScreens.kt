package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.data.WearSettings
import eu.prosinski.piterfy.wear.download.DownloadPlanner
import eu.prosinski.piterfy.wear.download.DownloadedSong
import eu.prosinski.piterfy.wear.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun RadioScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    val loader = rememberLoader { g.library.radioStations() }
    val retry = stringResource(R.string.action_retry)
    val empty = stringResource(R.string.radio_empty)
    val errors = rememberErrorTexts()
    ScreenList(stringResource(R.string.home_radio)) { spec ->
        loadRows(spec, loader.state.value, retry, errors, loader.reload, empty, { it.isEmpty() }) { stations ->
            stations.forEach { station -> listRow(spec, station.name, icon = R.drawable.ic_radio) { playStation(context, nav, station) } }
        }
    }
}

@Composable
fun DownloadsScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    val songs by g.downloads.songs.collectAsState()
    var used by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) { g.downloads.refresh(); used++; delay(2000) }
    }
    val empty = stringResource(R.string.downloads_empty)
    val usedLabel = stringResource(R.string.downloads_used, DownloadPlanner.formatSize(remember(used) { g.downloads.usedBytes() }))
    val playAll = stringResource(R.string.action_play_all)
    val removed = stringResource(R.string.downloads_removed)
    val feedback = rememberFeedback()
    val done = songs.filter { it.state == DownloadedSong.State.DONE }
    val queued = stringResource(R.string.downloads_queued)
    val failed = stringResource(R.string.downloads_failed)
    ScreenList(stringResource(R.string.home_downloads)) { spec ->
        messageRow(usedLabel)
        if (songs.isEmpty()) messageRow(empty) else {
            if (done.isNotEmpty()) listRow(spec, playAll, icon = R.drawable.ic_play) { playSongs(context, nav, done.map { it.song }) }
            songs.forEach { d ->
                val status = when (d.state) {
                    DownloadedSong.State.DONE -> d.song.artist
                    DownloadedSong.State.DOWNLOADING -> "${d.percent}%"
                    DownloadedSong.State.QUEUED -> queued
                    DownloadedSong.State.FAILED -> failed
                }
                listRow(spec, d.song.title, status, icon = R.drawable.ic_download, onLongClick = {
                    g.downloads.remove(d.song.mediaId); feedback(removed)
                }) {
                    if (d.state == DownloadedSong.State.DONE) playSongs(context, nav, done.map { it.song }, done.indexOfFirst { it.song.id == d.song.id }.coerceAtLeast(0))
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(nav: NavController) {
    val context = LocalContext.current
    val g = context.graph
    val account by g.account.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    val settings = g.settings
    val qualityOriginal = stringResource(R.string.settings_quality_original)
    val quality = stringResource(R.string.settings_quality)
    val wifi = stringResource(R.string.settings_download_wifi)
    val on = stringResource(R.string.settings_on)
    val off = stringResource(R.string.settings_off)
    val limit = stringResource(R.string.settings_download_limit)
    val unlimited = stringResource(R.string.settings_unlimited)
    val signOut = stringResource(R.string.settings_sign_out)
    val signedAs = stringResource(R.string.settings_signed_in_as)
    val about = stringResource(R.string.settings_about, eu.prosinski.piterfy.wear.BuildConfig.VERSION_NAME)
    val offer by g.offer.collectAsState()
    LaunchedEffect(Unit) { g.refreshOffer() }
    val scope = rememberCoroutineScope()
    val feedback = rememberFeedback()
    val errors = rememberErrorTexts()
    val offerTitle = stringResource(R.string.offer_title)
    val offerDone = stringResource(R.string.offer_done)
    val bitrate = remember(version) { settings.maxBitRate }
    val wifiOnly = remember(version) { settings.downloadWifiOnly }
    val limitMb = remember(version) { settings.downloadLimitMb }
    ScreenList(stringResource(R.string.home_settings)) { spec ->
        listRow(spec, quality, if (bitrate == 0) qualityOriginal else "$bitrate kb/s", icon = R.drawable.ic_volume_up) {
            settings.maxBitRate = WearSettings.next(WearSettings.BITRATES, bitrate); version++
        }
        listRow(spec, wifi, if (wifiOnly) on else off, icon = R.drawable.ic_download) {
            g.downloads.applyWifiOnly(!wifiOnly); version++
        }
        listRow(spec, limit, if (limitMb == 0) unlimited else "$limitMb MB", icon = R.drawable.ic_download) {
            settings.downloadLimitMb = WearSettings.next(WearSettings.LIMITS_MB, limitMb); version++
        }
        offer?.takeIf { !it.needsPassword }?.let { o ->
            listRow(spec, offerTitle, "${o.user} · ${o.server.substringAfter("://")}", icon = R.drawable.ic_cast) {
                scope.launch {
                    try {
                        g.player.stop()
                        g.acceptOffer(o)
                        feedback(offerDone)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        feedback(errors(ErrorKind.of(e)))
                    }
                }
            }
        }
        account?.let { listRow(spec, signedAs, "${it.user} · ${it.serverUrl.substringAfter("://")}", icon = R.drawable.ic_person) { } }
        listRow(spec, signOut, icon = R.drawable.ic_delete) {
            g.player.stop()
            g.signOut()
            nav.navigate(Routes.LOGIN) { popUpTo(Routes.HOME) { inclusive = true } }
        }
        messageRow(about)
    }
}
