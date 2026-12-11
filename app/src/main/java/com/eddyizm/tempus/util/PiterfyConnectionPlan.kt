package com.eddyizm.tempus.util

import java.io.IOException

/**
 * Piterfy: stan połączenia z serwerem i belka „offline / serwer nie odpowiada”. Czysta logika (bez Androida, testy
 * jednostkowe): maszyna stanów, ponawianie z odstępem rosnącym wykładniczo oraz decyzja, co belka pokazuje.
 *
 * Stan to jedno z trzech: ONLINE, OFFLINE (telefon nie ma sieci) albo SERVER_DOWN (sieć jest, ale serwer nie odpowiada).
 * Jedna chwilowa porażka żądania nie zapala belki: serwer musi zawieść [FAILURES_TO_FLAG] razy z rzędu (w oknie
 * [STALE_FAILURE_MS]), a pierwsza udana odpowiedź gasi ją od razu. Brak sieci zgłasza system, więc działa natychmiast.
 */
object PiterfyConnectionPlan {
    enum class State { ONLINE, OFFLINE, SERVER_DOWN }

    /** Ile porażek z rzędu uznaje serwer za niedostępny. */
    const val FAILURES_TO_FLAG = 2

    /** Porażki starsze niż to nie sumują się z nową (serwer mógł się w międzyczasie podnieść). */
    const val STALE_FAILURE_MS = 60_000L

    /** Po powrocie połączenia belka jeszcze chwilę mówi „połączono”, potem znika. */
    const val RECOVERED_SHOW_MS = 1_800L

    /** Odstępy ponawiania pingu, gdy nie jest dobrze: 2, 4, 8, 16 s, potem co 30 s. */
    private const val BACKOFF_BASE_MS = 2_000L
    private const val BACKOFF_MAX_MS = 30_000L

    data class Snapshot(
        val state: State = State.ONLINE,
        val networkAvailable: Boolean = true,
        val failures: Int = 0,
        val lastFailureAt: Long = 0L,
    )

    /** Co mówi belka: nic, brak sieci, serwer nie odpowiada albo chwilowe „połączono”. */
    enum class Banner { HIDDEN, OFFLINE, SERVER_DOWN, RECOVERED }

    /** System zgłasza dostępność sieci. Powrót sieci zeruje porażki: belka znika, a ping sprawdzi, czy serwer żyje. */
    @JvmStatic
    fun onNetwork(s: Snapshot, available: Boolean): Snapshot =
        if (available) Snapshot(State.ONLINE, true, 0, 0L)
        else s.copy(state = State.OFFLINE, networkAvailable = false)

    /** Wynik żądania do serwera: [ok] to odpowiedź (cokolwiek poza 502–504), nie-[ok] to wyjątek sieciowy albo 502–504. */
    @JvmStatic
    fun onRequest(s: Snapshot, ok: Boolean, now: Long): Snapshot {
        if (ok) return Snapshot(State.ONLINE, true, 0, 0L)
        val failures = if (s.failures > 0 && now - s.lastFailureAt <= STALE_FAILURE_MS) s.failures + 1 else 1
        val state = when {
            !s.networkAvailable -> State.OFFLINE
            failures >= FAILURES_TO_FLAG -> State.SERVER_DOWN
            else -> s.state
        }
        return s.copy(state = state, failures = failures, lastFailureAt = now)
    }

    /** Odstęp przed kolejną próbą pingu (numer próby od 0). */
    @JvmStatic
    fun backoffMs(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 10)
        return (BACKOFF_BASE_MS shl shift).coerceAtMost(BACKOFF_MAX_MS)
    }

    /**
     * Belka: [enabled] to przełącznik z ustawień; [recoveredAt] to chwila ostatniego powrotu do ONLINE po awarii (0, gdy
     * nie było).
     */
    @JvmStatic
    fun banner(state: State, enabled: Boolean, recoveredAt: Long, now: Long): Banner = when {
        !enabled -> Banner.HIDDEN
        state == State.OFFLINE -> Banner.OFFLINE
        state == State.SERVER_DOWN -> Banner.SERVER_DOWN
        recoveredAt > 0 && now - recoveredAt in 0 until RECOVERED_SHOW_MS -> Banner.RECOVERED
        else -> Banner.HIDDEN
    }

    /**
     * Czy błąd, który właśnie wpadł do [PiterfyErrorBus], jest już powiedziany belką stanu, więc pasek błędu byłby drugim, dublującym
     * komunikatem o tym samym. [bannerShown] to przełącznik belki w ustawieniach. Błędy z samego łączenia ([PiterfyErrorExplainer.Source.CONNECT],
     * np. ekran logowania) pokazują się zawsze: to odpowiedź na akcję użytkownika, nie tło. Brak internetu pokrywa belka zawsze; „serwer nie
     * odpowiada” i „serwer ma kłopot” tylko wtedy, gdy belka mówi właśnie [State.SERVER_DOWN] (inaczej to pojedyncza porażka, której belka
     * jeszcze nie zgłosiła, i konkretny komunikat o niej jest użytkownikowi potrzebny). Pozostałe rodzaje (certyfikat, logowanie, uprawnienia,
     * brak miejsca…) belka nie opisuje, więc zostają.
     */
    @JvmStatic
    fun coveredByBanner(
        kind: PiterfyErrorExplainer.Kind,
        source: PiterfyErrorExplainer.Source,
        state: State,
        bannerShown: Boolean,
    ): Boolean {
        if (!bannerShown || source == PiterfyErrorExplainer.Source.CONNECT) return false
        return when (kind) {
            PiterfyErrorExplainer.Kind.OFFLINE -> true
            PiterfyErrorExplainer.Kind.UNREACHABLE, PiterfyErrorExplainer.Kind.SERVER_PROBLEM -> state == State.SERVER_DOWN
            else -> false
        }
    }

    /** 502, 503 i 504 z serwera (zwykle zwrotne proxy bez działającej aplikacji) liczą się jak porażka. */
    @JvmStatic
    fun isFailureCode(code: Int): Boolean = code in 502..504

    /** Przerwanie żądania przez samą aplikację nie świadczy o awarii serwera. */
    @JvmStatic
    fun isCancellation(e: IOException, callCanceled: Boolean): Boolean =
        callCanceled || e.message.equals("Canceled", ignoreCase = true) || e.message.equals("Socket closed", ignoreCase = true)

    /** Czy żądanie pod [url] dotyczy używanego teraz serwera (żądania do innego adresu, np. próba adresu lokalnego, nie liczą się). */
    @JvmStatic
    fun tracks(url: String?, inUseAddress: String?): Boolean = ConnectionUtil.isUnderAddress(url, inUseAddress)
}
