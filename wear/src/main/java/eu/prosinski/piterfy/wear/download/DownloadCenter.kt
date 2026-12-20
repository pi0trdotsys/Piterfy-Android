package eu.prosinski.piterfy.wear.download

import android.app.Application
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import eu.prosinski.piterfy.wear.Graph
import eu.prosinski.piterfy.wear.data.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors

/** Pobrany (lub pobierany) utwór: metadane zapisane w żądaniu pobrania, żeby lista działała bez sieci. */
data class DownloadedSong(val song: Song, val state: State, val percent: Int) {
    enum class State { QUEUED, DOWNLOADING, DONE, FAILED }
}

/** Pobieranie offline na pamięć zegarka: Media3 `DownloadManager` + usługa pierwszoplanowa. */
@androidx.annotation.OptIn(UnstableApi::class)
class DownloadCenter(private val app: Application, private val graph: Graph) {
    private val items = MutableStateFlow<List<DownloadedSong>>(emptyList())
    val songs: StateFlow<List<DownloadedSong>> get() = items

    val manager: DownloadManager by lazy {
        DownloadManager(app, graph.databaseProvider, graph.downloadCache, OkHttpDataSource.Factory(graph.http), Executors.newFixedThreadPool(2)).also {
            it.maxParallelDownloads = 2
            it.requirements = requirementsFor(graph.settings.downloadWifiOnly)
            it.addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) = refresh()
                override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) = refresh()
                override fun onIdle(downloadManager: DownloadManager) = refresh()
            })
        }
    }

    fun refresh() {
        val cursor = manager.downloadIndex.getDownloads()
        val list = buildList {
            while (cursor.moveToNext()) {
                val d = cursor.download
                val song = DownloadMeta.decode(d.request.data) ?: continue
                add(DownloadedSong(song, stateOf(d), d.percentDownloaded.toInt().coerceIn(0, 100)))
            }
        }
        cursor.close()
        items.value = list.sortedBy { it.song.title.lowercase() }
    }

    fun isDownloaded(mediaId: String): Boolean = manager.downloadIndex.getDownload(mediaId)?.state == Download.STATE_COMPLETED

    /** Zwraca false, gdy limit miejsca nie pozwala na kolejny utwór. */
    fun download(song: Song, url: String): Boolean {
        val limitBytes = graph.settings.downloadLimitMb * 1024L * 1024L
        if (!DownloadPlanner.fits(graph.downloadCache.cacheSpace, limitBytes, DownloadPlanner.estimateBytes(song.durationSec))) return false
        val request = DownloadRequest.Builder(song.mediaId, Uri.parse(url))
            .setCustomCacheKey(song.mediaId).setData(DownloadMeta.encode(song)).build()
        DownloadService.sendAddDownload(app, PiterfyDownloadService::class.java, request, false)
        return true
    }

    fun remove(mediaId: String) {
        DownloadService.sendRemoveDownload(app, PiterfyDownloadService::class.java, mediaId, false)
    }

    fun applyWifiOnly(wifiOnly: Boolean) {
        graph.settings.downloadWifiOnly = wifiOnly
        manager.requirements = requirementsFor(wifiOnly)
    }

    fun usedBytes(): Long = graph.downloadCache.cacheSpace

    private fun requirementsFor(wifiOnly: Boolean) =
        Requirements(if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)

    private fun stateOf(d: Download) = when (d.state) {
        Download.STATE_COMPLETED -> DownloadedSong.State.DONE
        Download.STATE_DOWNLOADING -> DownloadedSong.State.DOWNLOADING
        Download.STATE_FAILED -> DownloadedSong.State.FAILED
        else -> DownloadedSong.State.QUEUED
    }
}
