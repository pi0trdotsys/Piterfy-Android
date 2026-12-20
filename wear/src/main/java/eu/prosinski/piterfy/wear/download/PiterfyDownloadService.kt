package eu.prosinski.piterfy.wear.download

import android.app.Notification
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.graph

/** Usługa pierwszoplanowa pobierania (typ dataSync) z powiadomieniem o postępie. */
@androidx.annotation.OptIn(UnstableApi::class)
class PiterfyDownloadService : DownloadService(NOTIFICATION_ID, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, CHANNEL_ID, R.string.download_channel, 0) {
    override fun getDownloadManager(): DownloadManager = graph.downloads.manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        DownloadNotificationHelper(this, CHANNEL_ID).buildProgressNotification(
            this, R.drawable.ic_download, null, null, downloads, notMetRequirements,
        )

    private companion object {
        const val NOTIFICATION_ID = 4711
        const val CHANNEL_ID = "piterfy_wear_downloads"
    }
}
