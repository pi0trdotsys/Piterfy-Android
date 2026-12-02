package com.eddyizm.tempus.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.AssetLinkUtil
import com.eddyizm.tempus.util.PiterfyNotifyModel
import com.eddyizm.tempus.util.PiterfyNotifyModel.Group
import com.eddyizm.tempus.util.PiterfyNotifyPlan.Notice

/**
 * Piterfy: pokazywanie powiadomień o nowościach. Trzy kanały systemowe (odcinki, albumy, odkrycia), żeby każdą grupę dało się wyciszyć
 * osobno w ustawieniach Androida. Dotknięcie otwiera cel przez ten sam link `tempo://asset/...`, co udostępnianie w aplikacji
 * (odcinek otwiera się jak utwór: z opcją odtwarzania), akcja „Odtwórz” gra od razu ([PiterfyNotifyActions]), a „Wycisz” wysyła
 * wyciszenie audycji albo wykonawcy na serwer ([PiterfyNotifyReceiver]) bez otwierania aplikacji.
 */
object PiterfyNotifier {
    private const val ID_SINGLE_BASE = 73_000
    private const val ID_SINGLE_SPAN = 50_000
    private const val ID_BUNDLE_BASE = 74_000
    private const val ID_DIGEST = 74_010
    private const val ID_TEST = 74_020

    fun channelId(group: Group) = "piterfy_news_" + group.key

    @JvmStatic
    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        fun channel(group: Group, name: Int, description: Int, importance: Int) {
            manager.createNotificationChannel(NotificationChannel(channelId(group), context.getString(name), importance)
                .apply { this.description = context.getString(description) })
        }
        channel(Group.EPISODE, R.string.notify_channel_episode, R.string.notify_channel_episode_desc, NotificationManager.IMPORTANCE_DEFAULT)
        channel(Group.ALBUM, R.string.notify_channel_album, R.string.notify_channel_album_desc, NotificationManager.IMPORTANCE_DEFAULT)
        channel(Group.DISCOVERY, R.string.notify_channel_discovery, R.string.notify_channel_discovery_desc, NotificationManager.IMPORTANCE_LOW)
    }

    /** Czy system pozwala na powiadomienia (na Androidzie 13+ także zgoda POST_NOTIFICATIONS). */
    @JvmStatic
    fun allowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Pokazuje [notices]; zwraca ich liczbę albo -1, gdy system blokuje powiadomienia. */
    @JvmStatic
    fun show(context: Context, notices: List<Notice>): Int {
        if (!allowed(context)) return -1
        ensureChannels(context)
        var shown = 0
        for (notice in notices) if (post(context, notice)) shown++
        return shown
    }

    /** Próbne powiadomienie z ustawień: pokazuje, jak będą wyglądać, bez ruchu na serwerze. */
    @JvmStatic
    fun showTest(context: Context): Boolean {
        if (!allowed(context)) return false
        ensureChannels(context)
        val item = PiterfyNotifyModel.Item("test", Group.EPISODE, context.getString(R.string.notify_test_title),
            context.getString(R.string.notify_test_text), 0L, null)
        return post(context, Notice.Single(item), ID_TEST)
    }

    @JvmStatic
    fun cancel(context: Context, id: Int) {
        NotificationManagerCompat.from(context).cancel(id)
    }

    private fun post(context: Context, notice: Notice, forcedId: Int? = null): Boolean {
        val single = when (notice) {
            is Notice.Single -> notice.item
            else -> notice.items.singleOrNull()                    // zbiorcze z jednym zdarzeniem wygląda jak zwykłe
        }
        val builder: NotificationCompat.Builder
        val id: Int
        if (single != null) {
            id = forcedId ?: (ID_SINGLE_BASE + (single.id.hashCode() and 0x7FFFFFFF) % ID_SINGLE_SPAN)
            builder = base(context, single.group)
                .setContentTitle(single.title)
                .setContentText(single.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(single.text.ifEmpty { single.title }))
                .setContentIntent(open(context, id, single.target))
            single.target?.let { target ->
                // wydanie z radaru spoza biblioteki ma id „radar:<id Deezera>”: nie ma czego odtworzyć
                if (!target.id.startsWith(RADAR_PREFIX) && (target.type == "episode" || target.type == "album" || target.type == "playlist")) {
                    builder.addAction(0, context.getString(R.string.notify_action_play), play(context, id, target))
                }
                target.muteSubject()?.let { (type, name) ->
                    val label = if (type == "show") R.string.notify_action_mute_show else R.string.notify_action_mute_artist
                    builder.addAction(0, context.getString(label), mute(context, id, type, name))
                }
            }
        } else {
            val items = notice.items
            val group = (notice as? Notice.Bundle)?.group ?: items.first().group
            id = forcedId ?: if (notice is Notice.Bundle) ID_BUNDLE_BASE + group.ordinal else ID_DIGEST
            val title = when (notice) {
                is Notice.Bundle -> context.getString(bundleTitle(group), items.size)
                else -> context.getString(R.string.notify_digest, items.size)
            }
            val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
            items.takeLast(6).reversed().forEach { style.addLine(it.title) }
            if (items.size > 6) style.setSummaryText(context.getString(R.string.notify_more, items.size - 6))
            builder = base(context, group)
                .setContentTitle(title)
                .setContentText(items.takeLast(3).reversed().joinToString(" · ") { it.title })
                .setStyle(style)
                .setNumber(items.size)
                .setContentIntent(open(context, id, null))
        }
        return try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
            true
        } catch (_: SecurityException) {
            false                                                  // zgoda cofnięta w trakcie
        }
    }

    private fun bundleTitle(group: Group) = when (group) {
        Group.EPISODE -> R.string.notify_bundle_episode
        Group.ALBUM -> R.string.notify_bundle_album
        Group.DISCOVERY -> R.string.notify_bundle_discovery
    }

    private fun base(context: Context, group: Group) =
        NotificationCompat.Builder(context, channelId(group))
            .setSmallIcon(R.drawable.ic_piterfy_news)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)

    private fun launch(context: Context): Intent? = context.packageManager.getLaunchIntentForPackage(context.packageName)

    private fun open(context: Context, id: Int, target: PiterfyNotifyModel.Target?): PendingIntent? {
        val intent = launch(context) ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // zdarzenia radaru (id „radar:…”) nie mają odpowiednika w Navidrome: dotknięcie tylko otwiera aplikację
        if (target != null && !target.id.startsWith(RADAR_PREFIX)) intent.data = AssetLinkUtil.buildUri(target.linkType(), target.id)
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun play(context: Context, id: Int, target: PiterfyNotifyModel.Target): PendingIntent? {
        val intent = launch(context) ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setAction(PiterfyNotifyActions.ACTION_PLAY)
            .putExtra(PiterfyNotifyActions.EXTRA_TYPE, target.linkType())
            .putExtra(PiterfyNotifyActions.EXTRA_ID, target.id)
        return PendingIntent.getActivity(context, id + 1_000_000, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun mute(context: Context, id: Int, type: String, name: String): PendingIntent {
        val intent = Intent(context, PiterfyNotifyReceiver::class.java)
            .setAction(PiterfyNotifyReceiver.ACTION_MUTE)
            .putExtra(PiterfyNotifyReceiver.EXTRA_TYPE, type)
            .putExtra(PiterfyNotifyReceiver.EXTRA_NAME, name)
            .putExtra(PiterfyNotifyReceiver.EXTRA_NOTIFICATION, id)
        return PendingIntent.getBroadcast(context, id + 2_000_000, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}

private const val RADAR_PREFIX = "radar:"
