package com.eddyizm.tempus.util

/**
 * Piterfy: jedna zasada „Kontynuuj”. Czysta logika bez Androida (testy jednostkowe).
 *
 * Wcześniej każde miejsce miało własną miarę: ekran główny uznawał za zaczęte od 5 s i skończone od 97%, lista odcinków od 10 s,
 * Android Auto od 5 s i ostatnich 10 s, strona od 95%, a sektory „Kontynuuj słuchanie” nie filtrowały wcale. Ten sam odcinek bywał
 * więc „do kontynuowania” w jednym miejscu i „skończony” w innym. Teraz wszędzie obowiązuje to samo, zgodne z serwerem:
 *
 *  - **zaczęte**: odsłuchane co najmniej [MIN_RESUME_MS] (krócej to przypadkowe dotknięcie);
 *  - **skończone**: do końca zostało nie więcej niż min([FINISHED_TAIL_MS], [FINISHED_TAIL_FRACTION] długości); to ta sama reguła,
 *    którą serwer zapisuje jako `completed` w bibliotece (`library_core.py`), więc telefon, strona i Android Auto zgadzają się
 *    co do tego, czy odcinek jest skończony; nieznana długość nie oznacza „skończony”;
 *  - **ukończony w bibliotece** (podcast oznaczony jako odsłuchany) nigdy nie wraca do „Kontynuuj”;
 *  - kolejność: od najświeższego odsłuchu; lista ma limit [DEFAULT_LIMIT], żeby półka nie rosła do 200 pozycji.
 *
 * Poranny przegląd ma własny próg „prawie skończony” (90%): to decyzja, czy odcinek jest wart włączenia do przeglądu, a nie czy
 * jest skończony, więc zostaje osobno (zob. [PiterfyMorningBriefPlan.UNFINISHED_BELOW]).
 */
object PiterfyContinue {
    /** Krótszy odsłuch nie jest wznowieniem. Tyle samo co wskaźnik postępu na liście odcinków. */
    const val MIN_RESUME_MS = 10_000L

    /** Skończony: do końca zostało nie więcej niż to (ms)… */
    const val FINISHED_TAIL_MS = 15_000L

    /** …albo ten ułamek długości, zależnie od tego, co mniejsze (krótkie odcinki). */
    const val FINISHED_TAIL_FRACTION = 0.05

    /** Ile pozycji pokazuje jedna półka „Kontynuuj”. */
    const val DEFAULT_LIMIT = 20

    /** Punkt wznowienia (podcast albo muzyka) niezależny od Androida; [completed] to „ukończony w bibliotece” (tylko podcasty). */
    data class Point(
        val id: String,
        val positionMs: Long,
        val durationMs: Long,
        val podcast: Boolean,
        val atMs: Long,
        val completed: Boolean = false,
    )

    /** Czy pozycja jest już na końcu: ta sama reguła co `completed` na serwerze. Nieznana długość (≤ 0) = nie skończony. */
    @JvmStatic
    fun finished(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        val remaining = durationMs - positionMs
        return remaining <= minOf(FINISHED_TAIL_MS.toDouble(), durationMs * FINISHED_TAIL_FRACTION)
    }

    /** Czy punkt wolno pokazać w „Kontynuuj”: zaczęty, nieskończony i nieukończony w bibliotece. */
    @JvmStatic
    fun isResumable(point: Point): Boolean =
        !point.completed && point.positionMs >= MIN_RESUME_MS && !finished(point.positionMs, point.durationMs)

    /**
     * Pozycja, od której zacząć odtwarzanie przy wznowieniu: zapisana, o ile jest sens wznawiać, inaczej 0 (od początku).
     * Używane przez Android Auto, gdzie punkt nie przechodzi przez [select].
     */
    @JvmStatic
    fun startPositionMs(savedMs: Long, durationMs: Long): Long =
        if (savedMs >= MIN_RESUME_MS && !finished(savedMs, durationMs)) savedMs else 0L

    /**
     * Punkty do pokazania: tylko wznawialne, od najświeższego, najwyżej [limit]. [podcast] zawęża do podcastów (true), muzyki
     * (false) albo bierze oba (null).
     */
    @JvmStatic
    @JvmOverloads
    fun select(points: List<Point>, podcast: Boolean? = null, limit: Int = DEFAULT_LIMIT): List<Point> =
        points.asSequence()
            .filter { podcast == null || it.podcast == podcast }
            .filter { isResumable(it) }
            .sortedByDescending { it.atMs }
            .take(limit.coerceAtLeast(0))
            .toList()
}
