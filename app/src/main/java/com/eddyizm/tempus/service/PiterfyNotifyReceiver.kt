package com.eddyizm.tempus.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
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
                    Toast.makeText(app, if (ok) app.getString(R.string.notify_muted_toast, name) else app.getString(R.string.notify_mute_failed),
                        Toast.LENGTH_SHORT).show()
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
