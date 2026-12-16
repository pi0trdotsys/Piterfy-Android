package com.eddyizm.tempus.util

/**
 * Piterfy: wykrywanie, że system (zwłaszcza nakładki producentów, jak HyperOS/MIUI) zabił aplikację w tle. Czysta logika bez Androida:
 * klasyfikacja powodu zakończenia procesu ([classify], wartości `ApplicationExitInfo.REASON_*`), dziennik zdarzeń ([KillEvent],
 * [encode]/[decode], [merge]) i reguła pokazania podpowiedzi ([shouldHint]). Czytanie `getHistoricalProcessExitReasons` i zapis
 * w SharedPreferences robi [PiterfyKillLog]; nic nie jest nigdzie wysyłane.
 */
object PiterfyBackgroundHealth {
    /** Rodzaj zakończenia procesu: tylko [SYSTEM_KILL] zlicza się do „system ubił aplikację”. */
    enum class Kind { NORMAL, FAULT, SYSTEM_KILL, UNKNOWN }

    // wartości android.app.ApplicationExitInfo.REASON_* (API 30+); własne stałe, żeby logika działała w testach JVM
    const val REASON_UNKNOWN = 0
    const val REASON_EXIT_SELF = 1
    const val REASON_SIGNALED = 2
    const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4
    const val REASON_CRASH_NATIVE = 5
    const val REASON_ANR = 6
    const val REASON_INITIALIZATION_FAILURE = 7
    const val REASON_PERMISSION_CHANGE = 8
    const val REASON_EXCESSIVE_RESOURCE_USAGE = 9
    const val REASON_USER_REQUESTED = 10
    const val REASON_USER_STOPPED = 11
    const val REASON_DEPENDENCY_DIED = 12
    const val REASON_OTHER = 13
    const val REASON_FREEZER = 14
    const val REASON_PACKAGE_STATE_CHANGE = 15
    const val REASON_PACKAGE_UPDATED = 16

    const val DAY_MS = 24L * 60 * 60 * 1000
    const val WINDOW_MS = 7 * DAY_MS          // „ostatnie zabicia” liczymy z tygodnia
    const val HINT_EVERY_MS = 14 * DAY_MS     // podpowiedź najwyżej raz na dwa tygodnie
    const val HINT_MIN_KILLS = 2
    const val MAX_EVENTS = 20

    /** Zdarzenie zakończenia procesu: kiedy, jaki powód (jak w `ApplicationExitInfo`) i czy wtedy grała muzyka. */
    data class KillEvent(val at: Long, val reason: Int, val wasPlaying: Boolean)

    @JvmStatic
    fun classify(reason: Int): Kind = when (reason) {
        REASON_EXIT_SELF, REASON_USER_REQUESTED, REASON_USER_STOPPED, REASON_PERMISSION_CHANGE,
        REASON_PACKAGE_STATE_CHANGE, REASON_PACKAGE_UPDATED -> Kind.NORMAL
        REASON_CRASH, REASON_CRASH_NATIVE, REASON_ANR, REASON_INITIALIZATION_FAILURE -> Kind.FAULT
        REASON_SIGNALED, REASON_LOW_MEMORY, REASON_EXCESSIVE_RESOURCE_USAGE, REASON_DEPENDENCY_DIED,
        REASON_OTHER, REASON_FREEZER -> Kind.SYSTEM_KILL
        else -> Kind.UNKNOWN
    }

    /** Ile razy system ubił aplikację w oknie [windowMs] kończącym się w [now]. */
    @JvmStatic
    @JvmOverloads
    fun systemKills(events: List<KillEvent>, now: Long, windowMs: Long = WINDOW_MS): Int =
        events.count { classify(it.reason) == Kind.SYSTEM_KILL && it.at <= now && now - it.at <= windowMs }

    /** Jak wyżej, ale tylko zabicia w trakcie odtwarzania. */
    @JvmStatic
    @JvmOverloads
    fun killsWhilePlaying(events: List<KillEvent>, now: Long, windowMs: Long = WINDOW_MS): Int =
        events.count { it.wasPlaying && classify(it.reason) == Kind.SYSTEM_KILL && it.at <= now && now - it.at <= windowMs }

    /** Który wariant zdania podsumowania pokazać (zdanie wybiera okno: liczba mnoga przez `plurals`). */
    enum class SummaryKind { NONE, IDLE_ONLY, SOME_PLAYING, ALL_PLAYING }

    /** Podsumowanie tygodnia: ile razy system zamknął aplikację i ile z tego w trakcie muzyki. */
    data class Summary(val kind: SummaryKind, val kills: Int, val whilePlaying: Int) {
        /** Rada o baterii ma sens tylko, gdy zamknięcia trafiały w muzykę. */
        val warrantsAdvice: Boolean get() = kind == SummaryKind.SOME_PLAYING || kind == SummaryKind.ALL_PLAYING
    }

    /** Wariant zdania i liczby do niego: brak zamknięć, żadne w trakcie muzyki, część w trakcie muzyki, wszystkie w trakcie muzyki. */
    @JvmStatic
    @JvmOverloads
    fun summary(events: List<KillEvent>, now: Long, windowMs: Long = WINDOW_MS): Summary {
        val kills = systemKills(events, now, windowMs)
        val playing = killsWhilePlaying(events, now, windowMs).coerceAtMost(kills)
        val kind = when {
            kills == 0 -> SummaryKind.NONE
            playing == 0 -> SummaryKind.IDLE_ONLY
            playing >= kills -> SummaryKind.ALL_PLAYING
            else -> SummaryKind.SOME_PLAYING
        }
        return Summary(kind, kills, playing)
    }

    /** Zdarzenia do listy w oknie: najnowsze [max], zwykłe zakończenia (bez ubicia przez system) osobno, bo nie liczą się do podsumowania. */
    @JvmStatic
    @JvmOverloads
    fun recent(events: List<KillEvent>, max: Int = 5): Pair<List<KillEvent>, List<KillEvent>> {
        val (normal, other) = events.sortedByDescending { it.at }.partition { classify(it.reason) == Kind.NORMAL }
        return other.take(max) to normal.take(max)
    }

    /**
     * Czy pokazać jednorazową podpowiedź: co najmniej [HINT_MIN_KILLS] zabicia w tygodniu, nie częściej niż co [HINT_EVERY_MS]
     * i tylko gdy jest co poradzić: aplikacja nie jest jeszcze wyłączona z optymalizacji baterii albo to nakładka z własnym „Autostartem”.
     */
    @JvmStatic
    fun shouldHint(events: List<KillEvent>, now: Long, lastHintAt: Long, ignoringBatteryOptimizations: Boolean, hasOemAutostart: Boolean): Boolean {
        if (systemKills(events, now) < HINT_MIN_KILLS) return false
        if (lastHintAt > 0 && now - lastHintAt < HINT_EVERY_MS) return false
        return !ignoringBatteryOptimizations || hasOemAutostart
    }

    /**
     * Dokłada nowe zdarzenia do dziennika: pomija te, które już są (ten sam czas i powód), sortuje od najnowszego i obcina do [max].
     * [flagWasPlaying] przypisuje się tylko najnowszemu nowemu zdarzeniu: flaga „grało” opisuje koniec poprzedniego procesu.
     */
    @JvmStatic
    @JvmOverloads
    fun merge(existing: List<KillEvent>, fresh: List<KillEvent>, flagWasPlaying: Boolean, max: Int = MAX_EVENTS): List<KillEvent> {
        val known = existing.map { it.at to it.reason }.toSet()
        val added = fresh.filter { (it.at to it.reason) !in known }.sortedByDescending { it.at }
        val marked = added.mapIndexed { i, e -> if (i == 0 && flagWasPlaying) e.copy(wasPlaying = true) else e }
        return (existing + marked).sortedByDescending { it.at }.take(max)
    }

    // ── zapis tekstowy (bez JSON, żeby działał w testach JVM): jedna linia „czas|powód|grało” na zdarzenie ──

    @JvmStatic
    fun encode(events: List<KillEvent>): String = events.joinToString("\n") { "${it.at}|${it.reason}|${if (it.wasPlaying) 1 else 0}" }

    /** Uszkodzone linie są pomijane (dziennik to tylko diagnostyka, nie może wywrócić startu). */
    @JvmStatic
    fun decode(text: String?): List<KillEvent> = text.orEmpty().lineSequence().mapNotNull { line ->
        val p = line.trim().split('|')
        val at = p.getOrNull(0)?.toLongOrNull()
        val reason = p.getOrNull(1)?.toIntOrNull()
        if (p.size == 3 && at != null && reason != null) KillEvent(at, reason, p[2] == "1") else null
    }.toList()

    /** Czy producent ma własny ekran „Autostart” (MIUI/HyperOS: Xiaomi, Redmi, POCO). */
    @JvmStatic
    fun isXiaomiFamily(manufacturer: String?, brand: String?): Boolean {
        val m = (manufacturer ?: "").lowercase()
        val b = (brand ?: "").lowercase()
        return listOf("xiaomi", "redmi", "poco").any { it in m || it in b }
    }
}
