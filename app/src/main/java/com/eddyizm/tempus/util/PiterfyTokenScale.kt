package com.eddyizm.tempus.util

import kotlin.math.abs

/**
 * Piterfy: skala tokenów wyglądu jako czysta logika (testy JVM). Wartości muszą zgadzać się z `res/values/piterfy_tokens.xml`
 * (pilnuje tego PiterfyTokenScaleTest, który czyta plik zasobów), a czasy animacji z [PiterfyMotionPlan].
 *
 * Używaj `R.dimen.piterfy_*` w układach i [PiterfyTokens] w kodzie; [snapSpace] i [snapRadius] służą do przenoszenia liczb
 * „z głowy” (np. 10 dp) na najbliższy token.
 */
object PiterfyTokenScale {
    /** xs, s, m, l, xl, xxl (dp). */
    val SPACE_DP: List<Int> = listOf(4, 8, 12, 16, 24, 32)

    /** s, m, l, xl (dp); pełne zaokrąglenie to osobny token [RADIUS_FULL_DP]. */
    val RADIUS_DP: List<Int> = listOf(12, 16, 24, 28)
    const val RADIUS_FULL_DP = 999

    const val ELEVATION_FLAT_DP = 0
    const val ELEVATION_RAISED_DP = 2
    const val ELEVATION_OVERLAY_DP = 6
    const val STROKE_DP = 1
    const val TOUCH_MIN_DP = 48

    /** Czasy animacji: te same liczby co [PiterfyMotionPlan]. */
    val MOTION_MS: List<Long> = listOf(PiterfyMotionPlan.FAST_MS, PiterfyMotionPlan.NORMAL_MS, PiterfyMotionPlan.SLOW_MS)

    /** Najbliższy token odstępu dla [dp]; przy remisie wygrywa mniejszy. */
    @JvmStatic fun snapSpace(dp: Float): Int = nearest(SPACE_DP, dp)

    /** Najbliższy token promienia dla [dp]. */
    @JvmStatic fun snapRadius(dp: Float): Int = nearest(RADIUS_DP, dp)

    private fun nearest(scale: List<Int>, dp: Float): Int = scale.minByOrNull { abs(it - dp) } ?: scale.first()

    /** Czy [dp] leży na skali odstępów. */
    @JvmStatic fun isSpace(dp: Int): Boolean = dp == 0 || dp in SPACE_DP
}
