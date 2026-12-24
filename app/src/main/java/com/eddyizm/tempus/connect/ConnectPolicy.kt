package com.eddyizm.tempus.connect

import androidx.annotation.StringRes
import com.eddyizm.tempus.R

/**
 * Piterfy: zasady wspólnego odtwarzania jak w Spotify, bez zależności od Androida (testy jednostkowe).
 * [owner] to identyfikator aktywnego urządzenia ze stanu serwera (null = nikt nie gra).
 */
object ConnectPolicy {
    /** Gra urządzenie, które ma sesję: pozostałe milkną. Gdy nikt jej nie ma (np. po utracie sieci), gramy dalej. */
    fun pauseLocal(owner: String?, me: String): Boolean = owner != null && owner != me

    /** Play na tym urządzeniu, gdy aktywne stoi na pauzie, przenosi sesję tutaj zamiast wyciszać. */
    fun takeOver(owner: String?, me: String, ownerPlaying: Boolean, pending: Boolean): Boolean =
        owner != null && owner != me && !ownerPlaying && !pending

    /** Włączenie odtwarzania, gdy nikt nie jest aktywny, czyni to urządzenie aktywnym. */
    fun adopt(owner: String?, pending: Boolean, playing: Boolean): Boolean = owner == null && !pending && playing

    /** Sesja przyszła z innego urządzenia (wtedy bierzemy jego pozycję), a nie dopiero co powstała u nas. */
    fun movedHere(previousOwner: String?, me: String): Boolean = previousOwner != null && previousOwner != me

    /** Aktywne urządzenie z pustym odtwarzaczem nie nadpisuje niepustej wspólnej kolejki. */
    fun keepSharedQueue(localCount: Int, owned: Boolean, sharedCount: Int): Boolean = localCount == 0 && owned && sharedCount > 0

    /** Kolejka z serwera do wznowienia tutaj: niepusta i inna niż ta, która już jest w odtwarzaczu. */
    fun resumeShared(shared: List<String>, local: List<String>): Boolean = shared.isNotEmpty() && shared != local

    /** Odmowa serwera po ludzku (napis z zasobów). „Chwilowo niedostępny” tylko wtedy, gdy ponowienie może pomóc. */
    @StringRes
    fun refusal(code: Int, reason: String): Int = when (reason) {
        "session_changed" -> R.string.connect_err_session_changed
        "transfer_pending" -> R.string.connect_err_transfer_pending
        "device_offline" -> R.string.connect_err_device_offline
        "choose_device" -> R.string.connect_err_choose_device
        "transfer_first" -> R.string.connect_err_transfer_first
        "queue_limit" -> R.string.connect_err_queue_limit
        "separate_queues" -> R.string.connect_err_separate_queues
        "library_tracks_only" -> R.string.connect_err_library_only
        "device_limit" -> R.string.connect_err_device_limit
        else -> when (code) {
            401 -> R.string.connect_err_sign_in
            400, 413 -> R.string.connect_err_bad_queue
            else -> R.string.connect_err_unavailable
        }
    }

    /** Na liście urządzeń pokazujemy tylko te, które potrafią grać. */
    fun canPlay(kind: String): Boolean = kind != "remote"
}
