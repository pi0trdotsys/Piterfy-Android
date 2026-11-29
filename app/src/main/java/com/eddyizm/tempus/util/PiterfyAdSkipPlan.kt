package com.eddyizm.tempus.util

/**
 * Piterfy: pomijanie reklam i zapowiedzi w podcastach. Czysta logika bez Androida (testy: PiterfyAdSkipPlanTest).
 *
 * Serwer podaje przedziały czasu odcinka z rodzajem (`sponsor`, `promo`, `intro`, `outro`) i pewnością 0–1. Plan odpowiada na jedno
 * pytanie: „czy przy tej pozycji odtwarzania trzeba teraz przeskoczyć na koniec przedziału?”. Odpowiedź zależy od tego, jak pozycja
 * się tu znalazła: przeskakujemy tylko wtedy, gdy odtwarzanie samo WESZŁO w przedział (albo ktoś przewinął dokładnie na jego początek,
 * np. następnym rozdziałem), a nie gdy użytkownik przewinął na środek reklamy lub wznowił odcinek w jej połowie: wtedy chciał
 * tego słuchać. Cofnięcie („Cofnij” po pominięciu) zapamiętuje przedział jako odrzucony i nie pomijamy go więcej w tym odcinku.
 */
object PiterfyAdSkipPlan {
    /** Domyślny próg pewności; niżej przedział jest ignorowany. */
    const val DEFAULT_CONFIDENCE = 0.8

    /** Krótszy przedział to na pewno pomyłka (nie warto przeskakiwać dla kilku sekund). */
    const val MIN_SEGMENT_MS = 4_000L

    /** Dłuższy pojedynczy przedział (np. cała połowa odcinka) to prawie na pewno błąd rozpoznania: nie pomijamy go. */
    const val MAX_SEGMENT_MS = 12 * 60_000L

    /** Jeśli wszystkie przedziały razem zajmują więcej niż tyle odcinka, dane są podejrzane i nie pomijamy nic. */
    const val MAX_TOTAL_FRACTION = 0.35

    /** Pozycja w tej odległości od początku przedziału liczy się jako wejście (też po przewinięciu, np. na następny rozdział). */
    const val ENTRY_WINDOW_MS = 2_000L

    /** Zapas przy ocenie, czy pozycja przesunęła się „normalnie” między kontrolami. */
    const val NATURAL_SLACK_MS = 1_500L

    /** Gdy do końca przedziału zostaje mniej, nie ma po co skakać. */
    const val MIN_REMAINING_MS = 1_500L

    /** Przedziały bliżej siebie niż to łączymy w jeden (reklama zaraz po reklamie to jeden skok). */
    const val MERGE_GAP_MS = 1_500L

    enum class Kind(val wire: String) {
        SPONSOR("sponsor"), PROMO("promo"), INTRO("intro"), OUTRO("outro");

        /** Reklama w sensie „treść, której zwykle nie chcesz” (w odróżnieniu od intro/outro). */
        val isAd: Boolean get() = this == SPONSOR || this == PROMO
    }

    data class Segment(val startMs: Long, val endMs: Long, val kind: Kind, val confidence: Double, val fromChapter: Boolean = false) {
        val lengthMs: Long get() = endMs - startMs
    }

    data class Settings(
        val enabled: Boolean = true,
        val includeIntroOutro: Boolean = false,
        val minConfidence: Double = DEFAULT_CONFIDENCE,
    )

    /** Rodzaj z napisu serwera (bez względu na wielkość liter); nieznany to null i przedział jest ignorowany. */
    @JvmStatic
    fun parseKind(value: String?): Kind? {
        val v = value?.trim()?.lowercase() ?: return null
        return Kind.values().firstOrNull { it.wire == v }
    }

    /**
     * Przedziały, które wolno pomijać przy [settings]: pewne, odpowiedniego rodzaju i długości, posortowane i scalone.
     * Przy podejrzanych danych (łącznie ponad [MAX_TOTAL_FRACTION] długości odcinka) zwraca pustą listę.
     * @param durationMs długość odcinka (0 = nieznana)
     */
    @JvmStatic
    fun eligible(segments: List<Segment>, settings: Settings, durationMs: Long): List<Segment> {
        if (!settings.enabled) return emptyList()
        val usable = segments
            .filter { it.confidence >= settings.minConfidence && it.endMs > it.startMs && it.startMs >= 0 }
            .filter { it.kind.isAd || settings.includeIntroOutro }
            .filter { it.lengthMs in MIN_SEGMENT_MS..MAX_SEGMENT_MS }
            .sortedBy { it.startMs }
        val merged = ArrayList<Segment>()
        for (s in usable) {
            val last = merged.lastOrNull()
            if (last != null && s.startMs <= last.endMs + MERGE_GAP_MS) {
                merged[merged.size - 1] = last.copy(
                    endMs = maxOf(last.endMs, s.endMs),
                    confidence = minOf(last.confidence, s.confidence),
                    fromChapter = last.fromChapter && s.fromChapter,
                )
            } else merged.add(s)
        }
        val result = merged.filter { it.lengthMs <= MAX_SEGMENT_MS }
        if (durationMs > 0 && result.sumOf { it.lengthMs } > durationMs * MAX_TOTAL_FRACTION) return emptyList()
        return result
    }

    /** Stan pomijania jednego odcinka: ostatnia znana pozycja i przedziały odrzucone przez „Cofnij”. */
    class State {
        /** Pozycja przy poprzedniej kontroli; -1, gdy nieznana (początek odcinka, po pauzie albo przewinięciu). */
        var lastPositionMs: Long = -1L
        private val declined = HashSet<Long>()

        fun decline(startMs: Long) { declined.add(startMs) }
        fun isDeclined(startMs: Long) = startMs in declined

        /** Pozycja nieznana: następna kontrola nie wie, skąd odtwarzanie przyszło (pauza, przewinięcie). */
        fun forgetPosition() { lastPositionMs = -1L }

        /** Nowy odcinek: czyścimy wszystko. */
        fun reset() { lastPositionMs = -1L; declined.clear() }
    }

    sealed class Decision {
        object None : Decision()

        /** Przeskocz na [toMs]; [skippedMs] to długość pominiętego fragmentu (do podpisu „Pominięto reklamę (0:45)”). */
        data class Skip(val segment: Segment, val toMs: Long, val skippedMs: Long) : Decision()
    }

    /**
     * Jedna kontrola pozycji.
     * @param segments wynik [eligible]
     * @param positionMs bieżąca pozycja odtwarzania
     * @param playing czy odtwarzanie trwa (w pauzie niczego nie ruszamy)
     * @param speed prędkość odtwarzania (pozycja przesuwa się tyle razy szybciej niż zegar)
     * @param elapsedMs czas zegarowy od poprzedniej kontroli
     * @param durationMs długość odcinka (0 = nieznana)
     */
    @JvmStatic
    fun decide(
        segments: List<Segment>,
        state: State,
        positionMs: Long,
        playing: Boolean,
        speed: Float,
        elapsedMs: Long,
        durationMs: Long,
    ): Decision {
        val previous = state.lastPositionMs
        if (!playing) {
            state.forgetPosition()
            return Decision.None
        }
        state.lastPositionMs = positionMs
        val segment = segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - MIN_REMAINING_MS } ?: return Decision.None
        if (state.isDeclined(segment.startMs)) return Decision.None

        val nearStart = positionMs - segment.startMs <= ENTRY_WINDOW_MS
        val maxJump = (elapsedMs.coerceAtLeast(0L) * speed.coerceAtLeast(0.1f)).toLong() + NATURAL_SLACK_MS
        val enteredNaturally = previous in 0..segment.startMs && positionMs - previous <= maxJump
        if (!nearStart && !enteredNaturally) return Decision.None   // użytkownik sam jest w środku: nie ruszamy

        val to = if (durationMs > 0) minOf(segment.endMs, durationMs) else segment.endMs
        if (to - positionMs < MIN_REMAINING_MS) return Decision.None
        return Decision.Skip(segment, to, to - positionMs)
    }

    /** Za ile milisekund zegara warto sprawdzić pozycję następnym razem: dokładniej tuż przed początkiem przedziału. */
    @JvmStatic
    fun nextCheckDelayMs(segments: List<Segment>, positionMs: Long, speed: Float, regularMs: Long = 500L, minMs: Long = 60L): Long {
        val next = segments.firstOrNull { it.startMs > positionMs } ?: return regularMs
        val clockMs = ((next.startMs - positionMs) / speed.coerceAtLeast(0.1f)).toLong()
        return clockMs.coerceIn(minMs, regularMs)
    }

    /**
     * Przedział, który pokrywa co najmniej połowę rozdziału [startMs]–[endMs] (rozdział bez znanego końca: jego początek leży w przedziale);
     * służy do oznaczenia rozdziału „Reklama” na liście. null, gdy żaden.
     */
    @JvmStatic
    fun covering(segments: List<Segment>, startMs: Long, endMs: Long): Segment? {
        val length = endMs - startMs
        return segments.firstOrNull { s ->
            if (length <= 0L) startMs >= s.startMs && startMs < s.endMs
            else (minOf(endMs, s.endMs) - maxOf(startMs, s.startMs)) * 2 >= length
        }
    }

    /** Łączny czas pominięty → (godziny, minuty) do podpisu w ustawieniach; (0, 0), gdy nic. Poniżej minuty liczymy jako 1 min. */
    @JvmStatic
    fun totalParts(totalMs: Long): Pair<Int, Int> {
        if (totalMs <= 0L) return 0 to 0
        val minutes = maxOf(1L, (totalMs + 30_000L) / 60_000L)
        return (minutes / 60).toInt() to (minutes % 60).toInt()
    }

    /** Podpis: „0:45”, „1:05”, „1:02:03”. */
    @JvmStatic
    fun formatLength(ms: Long): String = PiterfyChapters.formatTime(ms)
}
