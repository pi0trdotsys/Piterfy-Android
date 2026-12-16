package com.eddyizm.tempus.util

import androidx.media3.common.C
import androidx.media3.common.PlaybackException

/**
 * Piterfy: odporność odtwarzania na zmianę i zrywanie sieci. Czysta logika (bez Androida, testy jednostkowe); stan i zegar trzyma
 * serwis odtwarzania.
 *
 * Wcześniej jedyną reakcją na błąd sieci było jedno `prepare()` z odstępem 5 s, a gdy i ono padło, kolejka stawała w ciszy
 * (Wi‑Fi → LTE, tunel, restart serwera przy wdrożeniu). Teraz:
 * - błąd przejściowy (sieć, przekroczenie czasu, 408/429/502/503/504) jest ponawiany z narastającym odstępem
 *   ([DELAYS_MS]: 1, 2, 4, 8, 15, 30 s), od tego samego miejsca utworu, najwyżej [MAX_ATTEMPTS] razy;
 * - gdy sieci nie ma wcale, nie zużywamy prób: czekamy na jej powrót (maksymalnie [MAX_WAIT_MS]) i wznawiamy od razu;
 * - błąd trwały (401/403/404, zły format, uszkodzony plik) nie jest ponawiany: sprawa trafia do zwykłej obsługi
 *   ([PiterfyErrorExplainer], pasek z akcją);
 * - nic nie budzi odtwarzania, które użytkownik zatrzymał albo zmienił na inny utwór ([canResume]).
 */
object PiterfyPlaybackRetryPlan {
    enum class Kind { TRANSIENT, PERMANENT }

    /** Co zrobić z błędem. [RetryIn] zużywa próbę; [WaitForNetwork] nie (czekamy na [NETWORK_POLL_MS] albo na sygnał sieci). */
    sealed class Action {
        data class RetryIn(val delayMs: Long) : Action()
        data class WaitForNetwork(val pollMs: Long) : Action()
        /** Nie ponawiamy: zwykła obsługa błędu (pasek z „Spróbuj ponownie”, ewentualny przeskok). */
        object GiveUp : Action()
    }

    /** Miejsce, do którego wracamy po ponowieniu. */
    data class Resume(val mediaId: String?, val positionMs: Long, val live: Boolean)

    val DELAYS_MS = longArrayOf(1_000, 2_000, 4_000, 8_000, 15_000, 30_000)
    val MAX_ATTEMPTS: Int get() = DELAYS_MS.size
    const val NETWORK_POLL_MS = 30_000L
    const val MAX_WAIT_MS = 30 * 60_000L

    /** Statusy HTTP, po których warto spróbować znowu: serwer się restartuje, jest przeciążony albo odpowiedział za późno. */
    private val TRANSIENT_HTTP = setOf(408, 429, 502, 503, 504)

    /** [httpStatus] to kod z `InvalidResponseCodeException`, jeśli odpowiedź była zła (inaczej null). */
    @JvmStatic
    fun classify(errorCode: Int, httpStatus: Int?): Kind = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_TIMEOUT -> Kind.TRANSIENT
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            if (httpStatus != null && httpStatus in TRANSIENT_HTTP) Kind.TRANSIENT else Kind.PERMANENT   // 401/403/404/410 i 500 nie miną same
        else -> Kind.PERMANENT
    }

    /**
     * @param attempt ile ponowień już wykonano w tej serii błędów (0 przy pierwszym błędzie)
     * @param playWhenReady czy użytkownik chce słuchać (po pauzie nie ponawiamy)
     * @param networkAvailable czy urządzenie ma jakąkolwiek sieć (serwer może mimo to nie odpowiadać: to zwykłe ponowienie)
     * @param waitedMs jak długo już czekamy na powrót sieci w tej serii
     */
    @JvmStatic
    fun decide(kind: Kind, attempt: Int, playWhenReady: Boolean, networkAvailable: Boolean, waitedMs: Long = 0L): Action {
        if (kind == Kind.PERMANENT || !playWhenReady) return Action.GiveUp
        if (!networkAvailable) return if (waitedMs >= MAX_WAIT_MS) Action.GiveUp else Action.WaitForNetwork(NETWORK_POLL_MS)
        return delayFor(attempt)?.let { Action.RetryIn(it) } ?: Action.GiveUp
    }

    /** Odstęp przed ponowieniem o numerze [attempt] (od 0) albo null, gdy limit prób wyczerpany. */
    @JvmStatic
    fun delayFor(attempt: Int): Long? = DELAYS_MS.getOrNull(attempt.coerceAtLeast(0))

    /**
     * Czy po odczekaniu wolno jeszcze wznowić: odtwarzacz nadal stoi z błędem, użytkownik chce słuchać i nie przeszedł do innego utworu
     * (jego wybór ma pierwszeństwo przed naszym ponowieniem).
     */
    @JvmStatic
    fun canResume(saved: Resume, currentMediaId: String?, playWhenReady: Boolean, hasError: Boolean): Boolean =
        hasError && playWhenReady && saved.mediaId != null && saved.mediaId == currentMediaId

    /** Pozycja do `seekTo` przed ponownym `prepare()`; null, gdy zostawiamy to odtwarzaczowi (transmisja na żywo, początek utworu). */
    @JvmStatic
    fun seekTarget(saved: Resume): Long? =
        if (saved.live || saved.positionMs == C.TIME_UNSET || saved.positionMs <= 0L) null else saved.positionMs

    /**
     * Bufor, po którym odtwarzanie rusza po przerwie na doładowanie. Domyślne 5 s przy niestabilnej sieci wraca do przerwy co chwilę;
     * 8 s daje trochę zapasu, ale nigdy więcej niż bufor minimalny ([minBufferMs], ustawienie użytkownika) i nie mniej niż
     * [bufferForPlaybackMs] (DefaultLoadControl wymaga obu zależności).
     */
    @JvmStatic
    fun rebufferResumeMs(minBufferMs: Int, bufferForPlaybackMs: Int): Int =
        REBUFFER_RESUME_MS.coerceAtLeast(bufferForPlaybackMs).coerceAtMost(minBufferMs.coerceAtLeast(bufferForPlaybackMs))

    const val REBUFFER_RESUME_MS = 8_000
}
