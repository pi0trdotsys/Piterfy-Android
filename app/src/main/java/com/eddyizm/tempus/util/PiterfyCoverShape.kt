package com.eddyizm.tempus.util

import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Piterfy: wspólne zasady wyglądu okładek (czysta logika, JVM). Jeden zestaw zaokrągleń dla miniatur, siatek i dużych
 * okładek oraz dobór rozmiaru pobieranego obrazu do miejsca, w którym okładka się pojawia.
 */
object PiterfyCoverShape {
    /** Zaokrąglenie jako ułamek boku: ta sama „krzywizna” na miniaturze 52 dp i na okładce pełnoekranowej. */
    const val RATIO = 0.085f
    /** Górna granica, żeby okładka nie zamieniała się w kółko. */
    const val MAX_RATIO = 0.2f

    /**
     * Promień zaokrąglenia (px) dla kafla o boku [sizePx]. [base] to ustawienie użytkownika (Wygląd → zaokrąglone rogi,
     * w px); nie schodzimy poniżej niego, więc miniatury wyglądają jak dotąd, a duże okładki są proporcjonalnie bardziej
     * zaokrąglone (dotąd 12 px na okładce 1000 px było prawie niewidoczne). Przy wyłączonych zaokrągleniach ([base] ≤ 1) — bez zmian.
     */
    @JvmStatic
    fun radiusPx(sizePx: Int, base: Int): Int {
        if (base <= 1 || sizePx <= 0) return base.coerceAtLeast(0)
        val proportional = (sizePx * RATIO).roundToInt()
        val cap = (sizePx * MAX_RATIO).roundToInt()
        return proportional.coerceAtLeast(base).coerceAtMost(cap.coerceAtLeast(base))
    }
}

/** Rozmiar okładki pobieranej z serwera (parametr `size` getCoverArt). */
object PiterfyCoverSize {
    private val BUCKETS = intArrayOf(128, 256, 384, 512, 768, 1024)

    /**
     * Wybiera bok obrazu do pobrania. [userSetting] to ustawienie jakości obrazów (−1 = oryginał), [targetDp] — bok miejsca
     * na ekranie (dp), [density] — gęstość ekranu. Zwraca najmniejszy z koszyków 128…1024 px, który pokrywa miejsce w pełnej
     * ostrości, ale nigdy więcej niż wybrał użytkownik (oszczędzanie danych). Zwraca [userSetting] bez zmian, gdy miejsce jest
     * nieznane albo większe niż 1024 px.
     */
    @JvmStatic
    fun pick(userSetting: Int, targetDp: Int, density: Float): Int {
        if (targetDp <= 0 || density <= 0f) return userSetting
        val needed = ceil(targetDp * density).toInt()
        val bucket = BUCKETS.firstOrNull { it >= needed } ?: return userSetting
        return if (userSetting > 0) min(userSetting, bucket) else bucket
    }
}
