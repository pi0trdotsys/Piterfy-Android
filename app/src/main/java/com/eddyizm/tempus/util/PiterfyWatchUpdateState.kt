package com.eddyizm.tempus.util

/** Piterfy: przebieg aktualizacji aplikacji na zegarku z telefonu (wspólny dla obu wariantów; wysyłanie jest tylko w `tempus`). */
data class PiterfyWatchUpdateState(
    val kind: Kind = Kind.IDLE,
    /** Wersja zegarka (UP_TO_DATE) albo wysyłana (DOWNLOADING, SENDING, SENT). */
    val version: String = "",
    val percent: Int = 0,
    /** Treść błędu (ERROR). */
    val message: String = "",
) {
    enum class Kind { IDLE, SEARCHING, NO_WATCH, WATCH_TOO_OLD, UP_TO_DATE, DOWNLOADING, SENDING, SENT, ERROR }

    val busy: Boolean get() = kind == Kind.SEARCHING || kind == Kind.DOWNLOADING || kind == Kind.SENDING
}
