package com.eddyizm.tempus.ui.dialog

import android.content.Context
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyFeedback
import com.eddyizm.tempus.util.PiterfyWatchContract.Outcome
import com.eddyizm.tempus.util.PiterfyWatchSetup
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Piterfy: „Wyślij konto na zegarek”. Pytanie przed wysłaniem (adres, użytkownik i hasło opuszczają telefon), potem jedna wiadomość do
 * zegarków z aplikacją Piterfy. Zegarek i tak prosi o potwierdzenie u siebie. Komunikaty przez [PiterfyFeedback].
 */
object PiterfyWatchSetupDialog {
    @JvmStatic
    fun show(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.watch_setup_dialog_title)
            .setMessage(R.string.watch_setup_dialog_message)
            .setPositiveButton(R.string.watch_setup_send) { _, _ -> send(context) }
            .setNegativeButton(R.string.watch_setup_cancel, null)
            .show()
    }

    private fun send(context: Context) {
        PiterfyWatchSetup.send(context) { outcome ->
            val message = when (outcome) {
                Outcome.SENT -> R.string.watch_setup_sent
                Outcome.NO_WATCH -> R.string.watch_setup_no_watch
                Outcome.NOT_CONFIGURED -> R.string.watch_setup_not_configured
                Outcome.UNAVAILABLE -> R.string.watch_setup_unavailable
                Outcome.FAILED -> R.string.watch_setup_failed
            }
            if (outcome == Outcome.SENT) PiterfyFeedback.successLong(context, message) else PiterfyFeedback.infoLong(context, message)
        }
    }
}
