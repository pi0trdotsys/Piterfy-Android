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

    /** Kolejka z serwera do wznowienia tutaj: niepusta i inna niż ta, która już jest w odtwarzaczu. */
    fun resumeShared(shared: List<String>, local: List<String>): Boolean = shared.isNotEmpty() && shared != local

    /** Odmowa serwera po ludzku. „Chwilowo niedostępny” tylko wtedy, gdy ponowienie może pomóc. */
    fun refusal(code: Int, reason: String): String = when (reason) {
        "session_changed" -> "Kolejka się zmieniła. Spróbuj ponownie."
        "transfer_pending" -> "Trwa przenoszenie odtwarzania."
        "device_offline" -> "Urządzenie jest teraz niedostępne."
        "choose_device" -> "Najpierw wybierz urządzenie."
        "transfer_first" -> "Najpierw przenieś odtwarzanie na to urządzenie."
        "queue_limit" -> "Connect obsługuje kolejki do 500 utworów."
        "separate_queues" -> "Podcasty i muzyka mają osobne kolejki. Nie dodano."
        "library_tracks_only" -> "Connect przenosi tylko utwory z biblioteki."
        "device_limit" -> "Na tym koncie jest już zbyt wiele urządzeń. Spróbuj za chwilę."
        else -> when (code) {
            401 -> "Zaloguj się ponownie w Piterfy."
            400, 413 -> "Connect nie przyjął tej kolejki. Włącz inną, aby znów widzieć urządzenia."
            else -> "Connect jest chwilowo niedostępny."
        }
    }

    /** Na liście urządzeń pokazujemy tylko te, które potrafią grać. */
    fun canPlay(kind: String): Boolean = kind != "remote"
}
