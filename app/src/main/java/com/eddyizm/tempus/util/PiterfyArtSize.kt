package com.eddyizm.tempus.util

/**
 * Piterfy: rozmiar okładki proszonej przez [com.eddyizm.tempus.provider.AlbumArtContentProvider]. Domyślnie okładki idą w oryginale (bywają
 * wielomegabajtowe), a ekran w samochodzie pokazuje je w kilkuset pikselach. Czysta logika bez Androida (testy jednostkowe).
 */
object PiterfyArtSize {
    /** Parametr adresu okładki z rozmiarem w pikselach. */
    const val PARAM = "s"
    const val MIN = 64
    const val MAX = 512

    /** Okładka „teraz gra” i powiadomienia: tyle najwyżej dekoduje SyncBitmapLoader. */
    const val PLAYER = 512

    private const val STEP = 64

    /** Rozmiar w dozwolonych granicach, w górę do wielokrotności 64 (mało wariantów = trafienia w pamięć podręczną); 0 = oryginał. */
    @JvmStatic
    fun normalize(px: Int): Int = if (px <= 0) 0 else ((px.coerceIn(MIN, MAX) + STEP - 1) / STEP) * STEP

    /** Wartość parametru z adresu (dostawca okładek jest publiczny, więc wartość może być dowolna); 0 = oryginał. */
    @JvmStatic
    fun parse(value: String?): Int = normalize(value?.toIntOrNull() ?: 0)

    /**
     * Rozmiar okładek na listach w samochodzie. [hintPx] to podpowiedź samochodu (0 = brak). Tryb lekki: domyślnie 256, najwyżej 320;
     * zwykły (siatki kafelków): domyślnie 384, najwyżej [MAX].
     */
    @JvmStatic
    fun forCar(hintPx: Int, light: Boolean): Int {
        val fallback = if (light) 256 else 384
        val top = if (light) 320 else MAX
        return normalize(if (hintPx <= 0) fallback else hintPx.coerceIn(128, top))
    }

    /** Ile okładek kolejki wczytać z wyprzedzeniem; pamięć ma 20 miejsc, więc większa liczba wypychałaby te potrzebne najwcześniej. */
    const val PREWARM = 16

    /** Które pozycje kolejki przygotować: od bieżącej, najwyżej [PREWARM]. */
    @JvmStatic
    fun prewarmRange(current: Int, count: Int): IntRange {
        if (count <= 0) return IntRange.EMPTY
        val from = current.coerceIn(0, count - 1)
        return from..minOf(from + PREWARM - 1, count - 1)
    }
}
