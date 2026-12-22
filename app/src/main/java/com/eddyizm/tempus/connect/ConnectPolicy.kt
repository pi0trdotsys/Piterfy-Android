package com.eddyizm.tempus.connect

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

    /** Na liście urządzeń pokazujemy tylko te, które potrafią grać. */
    fun canPlay(kind: String): Boolean = kind != "remote"
}
