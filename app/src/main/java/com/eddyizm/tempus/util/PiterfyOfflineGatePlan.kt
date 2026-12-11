package com.eddyizm.tempus.util

import androidx.annotation.StringRes
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyConnectionPlan.State

/**
 * Piterfy: które akcje wymagają połączenia i kiedy są chwilowo niedostępne. Czysta logika (testy JVM); stosuje ją
 * [PiterfyOfflineGate]: akcja jest wyszarzona z krótkim „dlaczego” zamiast znikać albo kończyć się błędem. Ta sama zasada jest na
 * stronie (`data-pf-needs-net`).
 *
 * Wyszarzenie nie wyłącza kontrolki: dotknięcie nadal coś robi, tyle że zamiast akcji pokazuje powód (czytnik ekranu dostaje ten sam opis).
 */
object PiterfyOfflineGatePlan {
    /**
     * Co potrzebuje sieci. [needsServer] mówi, czy wystarczy sam internet (radio internetowe gra prosto ze stacji), czy trzeba też
     * działającego serwera Piterfy/Subsonic (miksy, DJ, podcasty, pobieranie, udostępnianie).
     */
    enum class Need(val needsServer: Boolean, @StringRes val reason: Int) {
        RADIO(false, R.string.piterfy_gate_need_radio),
        MIX(true, R.string.piterfy_gate_need_mix),
        PODCAST_REFRESH(true, R.string.piterfy_gate_need_podcast_refresh),
        DOWNLOAD(true, R.string.piterfy_gate_need_download),
        SHARE(true, R.string.piterfy_gate_need_share),
    }

    /** Czy akcja [need] jest teraz niedostępna przy stanie połączenia [state]. */
    @JvmStatic
    fun blocked(state: State, need: Need): Boolean = when (state) {
        State.ONLINE -> false
        State.OFFLINE -> true
        State.SERVER_DOWN -> need.needsServer
    }
}
