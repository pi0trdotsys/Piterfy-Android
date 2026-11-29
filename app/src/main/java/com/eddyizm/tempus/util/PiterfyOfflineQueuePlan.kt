package com.eddyizm.tempus.util

import androidx.media3.common.PlaybackException

/**
 * Piterfy: odtwarzanie tego, co da się zagrać bez serwera. Czysta logika (bez Androida, testy jednostkowe).
 *
 * Gdy brakuje sieci albo serwer nie odpowiada, a bieżący utwór nie ma lokalnego źródła (pobrany, w pamięci podręcznej), zamiast
 * ciszy odtwarzacz przeskakuje do najbliższego utworu kolejki, który da się zagrać. Nie rusza powtarzania jednego utworu
 * (użytkownik chce właśnie ten) ani kolejki, w której nic nie jest dostępne (wtedy zostaje stan „offline” na belce).
 */
object PiterfyOfflineQueuePlan {
    /**
     * Indeks następnego utworu do zagrania albo null.
     *
     * @param playable dla każdego utworu kolejki: czy ma lokalne źródło
     * @param current indeks bieżącego utworu
     * @param repeatAll czy po ostatnim utworze kolejka zaczyna się od początku
     * @param repeatOne czy włączone jest powtarzanie jednego utworu
     */
    @JvmStatic
    fun nextPlayable(playable: List<Boolean>, current: Int, repeatAll: Boolean, repeatOne: Boolean): Int? {
        if (repeatOne || playable.isEmpty() || current !in playable.indices) return null
        if (playable[current]) return null   // bieżący utwór da się zagrać: to nie jego wina
        for (i in current + 1 until playable.size) if (playable[i]) return i
        if (repeatAll) for (i in 0 until current) if (playable[i]) return i
        return null
    }

    /** Błędy, przy których przeskok ma sens: problemy sieci, nie uszkodzony plik czy brak uprawnień. */
    @JvmStatic
    fun isNetworkFailure(errorCode: Int): Boolean = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        -> true
        else -> false
    }
}
