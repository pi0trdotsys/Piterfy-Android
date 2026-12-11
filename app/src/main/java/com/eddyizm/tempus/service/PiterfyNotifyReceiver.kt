package com.eddyizm.tempus.service

import android.content.BroadcastReceiver
import com.eddyizm.tempus.util.PiterfyFeedback
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyNotifyClient
import com.eddyizm.tempus.util.PiterfyNotifyModel
import com.eddyizm.tempus.util.PiterfyNotifyStore

/**
 * Piterfy: akcja „Wycisz tę audycję / tego wykonawcę” z powiadomienia. Wysyła wyciszenie na serwer bez otwierania aplikacji
 * (serwer przestaje wtedy podawać zdarzenia tej audycji albo tego wykonawcy), usuwa powiadomienie i zapamiętuje wyciszenie lokalnie.
 */
class PiterfyNotifyReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_MUTE = "com.eddyizm.tempus.action.NOTIFY_MUTE"
        const val EXTRA_TYPE = "pf_notify_mute_type"
        const val EXTRA_NAME = "pf_notify_mute_name"
        const val EXTRA_NOTIFICATION = "pf_notify_mute_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MUTE) return
        val type = intent.getStringExtra(EXTRA_TYPE)?.takeIf { it == "show" || it == "artist" } ?: return
        val name = intent.getStringExtra(EXTRA_NAME)?.takeIf { it.isNotBlank() } ?: return
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION, 0)
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                val ok = PiterfyNotifyClient.postSync(PiterfyNotifyModel.muteBody(type, name, true)) is PiterfyNotifyModel.ActionResult.Ok
                if (ok) {
                    PiterfyNotifyStore.rememberMute(app, type, name, true)
                    PiterfyNotifier.cancel(app, notificationId)
                }
                Handler(Looper.getMainLooper()).post {
                    if (ok) PiterfyFeedback.success(app, app.getString(R.string.notify_muted_toast, name)) else PiterfyFeedback.error(app, R.string.notify_mute_failed)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
