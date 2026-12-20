package eu.prosinski.piterfy.wear.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import eu.prosinski.piterfy.wear.MainActivity
import eu.prosinski.piterfy.wear.R

/**
 * Domyślne powiadomienie Media3 plus „Ongoing Activity”: dzięki temu odtwarzanie ma ikonę na tarczy zegarka
 * (dotknięcie wraca do ekranu „Teraz gra”), a powiadomienie dostaje przyciski sterowania z MediaSession.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class WearNotificationProvider(private val context: Context, private val open: PendingIntent) : MediaNotification.Provider {
    private val delegate = DefaultMediaNotificationProvider.Builder(context).build().apply { setSmallIcon(R.drawable.ic_play) }

    private val locusId = LocusIdCompat(LOCUS_ID)
    private var shortcutPublished = false

    // wcześnie, przed pierwszym powiadomieniem: rejestracja skrótu jest asynchroniczna
    init { publishShortcut() }

    /**
     * Launcher Wear OS pokazuje ikonę „trwającej aktywności” tylko wtedy, gdy zna skrót o tym samym LocusId
     * (samo `setTouchIntent` nie wystarcza; bez skrótu SysUI loguje „Couldn't find matching Shortcut”).
     */
    private fun publishShortcut() {
        if (shortcutPublished) return
        shortcutPublished = true
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            .putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
        val shortcut = ShortcutInfoCompat.Builder(context, LOCUS_ID)
            .setShortLabel(context.getString(R.string.home_now_playing))
            .setLocusId(locusId)
            .setIntent(intent)
            .build()
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }
    }

    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val base = delegate.createNotification(mediaSession, customLayout, actionFactory, onNotificationChangedCallback)
        val builder = NotificationCompat.Builder(context, base.notification)
        val title = mediaSession.player.mediaMetadata.title?.toString().orEmpty().ifEmpty { context.getString(R.string.app_name) }
        publishShortcut()
        OngoingActivity.Builder(context, base.notificationId, builder)
            .setLocusId(locusId)
            .setStaticIcon(R.drawable.ic_play)
            .setTouchIntent(open)
            .setStatus(Status.Builder().addTemplate(title).build())
            .build().apply(context)
        return MediaNotification(base.notificationId, builder.build())
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean =
        delegate.handleCustomCommand(session, action, extras)

    private companion object { const val LOCUS_ID = "piterfy_now_playing" }
}
