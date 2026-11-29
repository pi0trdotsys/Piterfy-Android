package com.eddyizm.tempus.util

/**
 * Piterfy: kiedy pokazać szkielet (szare, delikatnie pulsujące prostokąty zamiast kręcącego się kółka albo pustej strony).
 * Czysta logika (bez Androida, testy jednostkowe).
 *
 * - szybkie ładowanie nie miga: szkielet pojawia się dopiero po [SHOW_AFTER_MS],
 * - raz pokazany zostaje co najmniej [MIN_VISIBLE_MS], żeby nie mignął na ułamek sekundy,
 * - gdy treść już jest (np. zapamiętana z dysku), szkieletu nie ma wcale,
 * - gdy serwer nie odpowiada (belka stanu to wyjaśnia) albo minęło [GIVE_UP_MS], szkielet znika, bo wiecznie „ładujące się”
 *   puste miejsce kłamie.
 */
object PiterfySkeletonPlan {
    const val SHOW_AFTER_MS = 150L
    const val MIN_VISIBLE_MS = 400L
    const val GIVE_UP_MS = 12_000L

    /** Co ile widok sprawdza, czy ma się pokazać albo schować. */
    const val TICK_MS = 120L

    /** Jedno przejście połysku po szkielecie. */
    const val SHIMMER_PERIOD_MS = 1300L

    /**
     * @param hasContent czy ekran ma już treść do pokazania
     * @param elapsedMs ile minęło od startu ładowania
     * @param shownForMs jak długo szkielet jest już widoczny (0, gdy jeszcze go nie pokazano)
     * @param stalled czy wiadomo, że ładowanie nie ruszy (brak sieci albo serwer nie odpowiada)
     */
    @JvmStatic
    fun visible(hasContent: Boolean, elapsedMs: Long, shownForMs: Long, stalled: Boolean): Boolean {
        // raz pokazany nie znika przed minimalnym czasem, chyba że ładowanie i tak nie ruszy
        if (shownForMs in 1 until MIN_VISIBLE_MS && !stalled && elapsedMs < GIVE_UP_MS) return true
        if (hasContent || stalled || elapsedMs >= GIVE_UP_MS) return false
        return elapsedMs >= SHOW_AFTER_MS
    }
}
