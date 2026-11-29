package com.eddyizm.tempus.util

import android.os.SystemClock

/**
 * Piterfy: prośba „otwórz transkrypcję odcinka od tego momentu” (przycisk „Tekst” przy rozdziale w Spisie treści).
 * Przekazujemy ją dwoma kanałami, a ekran transkrypcji bierze to, co mu wygodniejsze:
 *  1. argument fragmentu ekranu tekstu pod kluczem [ARG_OPEN_AT_MS] (Long, ms od początku odcinka), ustawiany tuż po przełączeniu na stronę tekstu;
 *  2. ten obiekt: [consume] oddaje czas dla odcinka (raz) albo null, gdy nikt o nic nie prosił lub prośba jest starsza niż [MAX_AGE_MS].
 * Ekran transkrypcji ma przewinąć tekst do segmentu zawierającego ten czas i go podświetlić, bez przewijania samego utworu.
 */
object PiterfyTranscriptJump {
    /** Klucz argumentu ekranu transkrypcji: Long, ms od początku odcinka. */
    const val ARG_OPEN_AT_MS = "pf_open_at_ms"

    /** Prośba starsza niż to jest nieaktualna (ktoś wszedł na ekran tekstu inną drogą). */
    const val MAX_AGE_MS = 15_000L

    private class Request(val episodeId: String, val atMs: Long, val createdAt: Long)

    @Volatile private var pending: Request? = null

    @JvmStatic
    fun request(episodeId: String, atMs: Long) {
        pending = Request(episodeId, atMs.coerceAtLeast(0L), SystemClock.elapsedRealtime())
    }

    /** Oddaje czas (ms) dla odcinka [episodeId] i kasuje prośbę; null, gdy brak, dotyczy innego odcinka albo jest nieaktualna. */
    @JvmStatic
    fun consume(episodeId: String?): Long? {
        val request = pending ?: return null
        pending = null
        if (episodeId == null || request.episodeId != episodeId) return null
        if (SystemClock.elapsedRealtime() - request.createdAt > MAX_AGE_MS) return null
        return request.atMs
    }
}
