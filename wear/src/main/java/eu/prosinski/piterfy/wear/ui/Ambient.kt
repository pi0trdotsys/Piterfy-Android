package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.compositionLocalOf

/** Czy ekran jest w trybie ambient (przyciemniony, odświeżany raz na minutę). Ustawia go MainActivity. */
val LocalAmbient = compositionLocalOf { false }

/** Reguły rysowania w trybie ambient (czyste funkcje, testowane jednostkowo). */
object AmbientPolicy {
    /** W ambient pozycja odświeża się raz na minutę (system i tak budzi aplikację najwyżej tak często). */
    const val TICK_MS = 60_000L
    const val ACTIVE_TICK_MS = 1_000L

    fun tickMs(ambient: Boolean) = if (ambient) TICK_MS else ACTIVE_TICK_MS

    /**
     * Ochrona przed wypaleniem OLED: w ambient treść jest przesuwana o kilka pikseli co minutę.
     * Zwraca przesunięcie w dp dla minuty [minute] (stała, deterministyczna sekwencja).
     */
    fun burnInOffset(minute: Long): Pair<Int, Int> {
        val step = (minute % 4).toInt()
        return when (step) { 0 -> 0 to 0; 1 -> 2 to 1; 2 -> 0 to 2; else -> -2 to 1 }
    }
}
