package com.eddyizm.tempus.util

/**
 * Piterfy: decyzja, czy wolno wykonać przejście (czysta logika bez Androida, testy jednostkowe).
 *
 * `NavController.navigate(akcja)` rzuca `IllegalArgumentException` („action cannot be found from the current destination”), gdy
 * bieżący ekran nie zna już tej akcji. Dzieje się tak przy szybkim podwójnym stuknięciu: pierwsze przejście zmienia bieżący ekran od
 * razu, a drugie wciąż niesie akcję poprzedniego, i aplikacja się zamyka. Druga pułapka to przejście na ten sam ekran dwa razy
 * z rzędu (ekran otwiera się dwukrotnie i wymaga dwóch kliknięć „wstecz”).
 */
object PiterfyNavPlan {
    /** Takie samo żądanie (ten sam ekran źródłowy i akcja) w tym oknie to powtórzone stuknięcie, nie nowy zamiar. */
    const val DEBOUNCE_MS = 500L

    enum class Verdict {
        /** Wykonaj przejście. */
        GO,

        /** Brak kontrolera albo bieżącego ekranu (widok już zniszczony, graf jeszcze nieustawiony). */
        NO_SCREEN,

        /** Bieżący ekran nie zna tej akcji ani ekranu docelowego: przejście rzuciłoby wyjątek. */
        UNREACHABLE,

        /** To samo żądanie z tego samego ekranu przed chwilą już poszło. */
        DUPLICATE,
    }

    /**
     * @param hasScreen jest kontroler i jego bieżący ekran
     * @param reachable bieżący ekran zna akcję albo graf zna ekran o takim id
     * @param sameAsLast ekran źródłowy i akcja są takie same jak w ostatnim wykonanym przejściu
     * @param sinceLastMs ile milisekund minęło od ostatniego wykonanego przejścia (ujemne = zegar się cofnął: traktuj jak minęło dawno)
     */
    @JvmStatic
    fun verdict(hasScreen: Boolean, reachable: Boolean, sameAsLast: Boolean, sinceLastMs: Long): Verdict = when {
        !hasScreen -> Verdict.NO_SCREEN
        !reachable -> Verdict.UNREACHABLE
        sameAsLast && sinceLastMs in 0 until DEBOUNCE_MS -> Verdict.DUPLICATE
        else -> Verdict.GO
    }

    /** Klucz żądania: ekran źródłowy i akcja w jednej liczbie (do porównania z poprzednim). */
    @JvmStatic
    fun key(sourceId: Int, actionId: Int): Long = (sourceId.toLong() shl 32) or (actionId.toLong() and 0xffffffffL)
}
