package com.eddyizm.tempus.util

import android.content.Context
import com.eddyizm.tempus.util.PiterfyWatchContract.Outcome
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable

/**
 * Piterfy: wysyłanie konta na zegarek przez Data Layer (wariant `tempus`; `degoogled` ma pustą wersję bez usług Google).
 * Jedna wiadomość do każdego osiągalnego zegarka z aplikacją Piterfy ([PiterfyWatchContract.CAPABILITY]). Wywołanie z wątku głównego.
 */
object PiterfyWatchSetup {
    @JvmStatic fun isAvailable(): Boolean = true

    @JvmStatic
    fun send(context: Context, onResult: (Outcome) -> Unit) {
        val server = Preferences.getServer()
        val user = Preferences.getUser()
        if (!PiterfyWatchContract.canSend(server, user)) return onResult(Outcome.NOT_CONFIGURED)
        val payload = PiterfyWatchContract.encode(server!!, user!!, Preferences.getPassword())
        val app = context.applicationContext
        runCatching {
            Wearable.getCapabilityClient(app)
                .getCapability(PiterfyWatchContract.CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { info ->
                    val nodes = info.nodes
                    if (nodes.isEmpty()) return@addOnSuccessListener onResult(Outcome.NO_WATCH)
                    var pending = nodes.size
                    var delivered = 0
                    for (node in nodes) {
                        Wearable.getMessageClient(app).sendMessage(node.id, PiterfyWatchContract.PATH, payload)
                            .addOnSuccessListener { delivered++ }
                            .addOnCompleteListener { if (--pending == 0) onResult(if (delivered > 0) Outcome.SENT else Outcome.FAILED) }
                    }
                }
                .addOnFailureListener { onResult(Outcome.FAILED) }
        }.onFailure { onResult(Outcome.FAILED) }
    }
}
