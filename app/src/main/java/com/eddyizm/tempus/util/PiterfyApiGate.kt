package com.eddyizm.tempus.util

/**
 * Piterfy: wyłącznik awaryjny zapytań do usługi Piterfy (/piterfy-api/), taki sam jak bramka w status-core.js na stronie.
 *
 * [PiterfyRadarClient.call] jest zsynchronizowane, więc gdy serwer nie odpowiada, każde kolejne zapytanie (Dlaczego polecone,
 * Radar, Powiadomienia, Transkrypcje…) czekało na swoją kolej po 5–15 s przekroczenia czasu. Bramka po [THRESHOLD] porażkach z rzędu
 * (błąd sieci albo 502/503/504) otwiera się na 30 s (potem 1, 2, 5 min) i w tym czasie odrzuca zapytania od razu. Po przerwie
 * przepuszcza próbę: jedna porażka otwiera ją ponownie, pierwszy sukces zamyka. Czysta logika, zegar podawany z zewnątrz.
 */
class PiterfyApiGate {
    private var fails = 0
    private var trips = 0
    private var openUntil = 0L

    @Synchronized
    fun allows(now: Long): Boolean = now >= openUntil

    @Synchronized
    fun success() { fails = 0; trips = 0; openUntil = 0L }

    @Synchronized
    fun failure(now: Long) {
        fails++
        if (fails >= (if (trips > 0) 1 else THRESHOLD)) {
            openUntil = now + STEPS_MS[minOf(trips, STEPS_MS.size - 1)]
            trips++
            fails = 0
        }
    }

    /** Ile jeszcze potrwa przerwa (0, gdy bramka przepuszcza zapytania). */
    @Synchronized
    fun waitMs(now: Long): Long = maxOf(0L, openUntil - now)

    @Synchronized
    fun reset() = success()

    companion object {
        const val THRESHOLD = 3
        val STEPS_MS = longArrayOf(30_000, 60_000, 120_000, 300_000)

        /** Czy odpowiedź świadczy o tym, że usługi nie ma (Caddy odpowiada 502/503/504, gdy discover nie działa). */
        @JvmStatic
        fun isOutage(code: Int) = code == 502 || code == 503 || code == 504
    }
}
