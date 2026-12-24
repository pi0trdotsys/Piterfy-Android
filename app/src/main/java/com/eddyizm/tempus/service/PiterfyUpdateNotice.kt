package com.eddyizm.tempus.service

import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.github.utils.PiterfyUpdateLogic
import com.eddyizm.tempus.github.utils.PiterfyUpdateManager
import com.eddyizm.tempus.github.utils.PiterfyUpdateWatch
import com.eddyizm.tempus.ui.activity.MainActivity
import java.util.Calendar

/** Piterfy: powiadomienie o nowej wersji. Niczego samo nie instaluje: pobieranie zaczyna użytkownik, a instalację potwierdza w oknie systemu. */
object PiterfyUpdateNotice {
    private const val CHANNEL = "piterfy_update"
    private const val NOTIFICATION = 72851

    /** Android ucina tekst powiadomienia po 1024 znakach. */
    private const val MAX_TEXT = 1000

    /** false bez zgody na powiadomienia albo po wyłączeniu ich w systemie (całych lub tego kanału). */
    fun allowed(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannelCompat(CHANNEL)?.importance != NotificationManagerCompat.IMPORTANCE_NONE
    }

    /** false, gdy system nie przyjął powiadomienia. */
    @SuppressLint("MissingPermission")                               // sprawdza allowed(), a odmowę w ostatniej chwili łapie catch
    fun show(context: Context, update: PiterfyUpdateLogic.Update, changes: List<PiterfyUpdateLogic.Changes>): Boolean {
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.update_notif_channel), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val title = context.getString(R.string.update_notif_title, update.version)
        val text = PiterfyUpdateWatch.summary(changes, MAX_TEXT) { context.resources.getQuantityString(R.plurals.update_notif_more, it, it) }
            .ifEmpty { context.getString(R.string.update_notif_text) }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text.replace('\n', ' '))
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(text))
            .setContentIntent(open(context, download = false))
            .addAction(0, context.getString(R.string.update_notif_action), open(context, download = true))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(PiterfyUpdateWatch.quietHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)))
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun clear(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFICATION)

    /** Osobne kody, bo same dodatki intentu nie rozróżniają PendingIntentów. */
    private fun open(context: Context, download: Boolean): PendingIntent = PendingIntent.getActivity(
        context, if (download) NOTIFICATION + 1 else NOTIFICATION,
        Intent(context, PiterfyUpdateOpenActivity::class.java)
            .putExtra(PiterfyUpdateOpenActivity.EXTRA_DOWNLOAD, download)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * Dotknięcie powiadomienia otwiera okno aktualizacji, a przycisk „Zaktualizuj” od razu zaczyna w nim pobieranie.
 * Osobna, nieeksportowana aktywność, żeby pobierania nie mogła zacząć inna aplikacja.
 */
class PiterfyUpdateOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PiterfyUpdateNotice.clear(this)                              // przycisk, inaczej niż dotknięcie, sam go nie zamyka
        PiterfyUpdateManager.requestDownload(intent.getBooleanExtra(EXTRA_DOWNLOAD, false))
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(PiterfyUpdateManager.EXTRA_OPEN_UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    companion object {
        const val EXTRA_DOWNLOAD = "download"
    }
}

/** Po aktualizacji powiadomienie o niej znika, a zadanie w tle zostaje zaplanowane, także zanim ktoś otworzy aplikację. */
class PiterfyUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) PiterfyUpdateJob.schedule(context)
    }
}
