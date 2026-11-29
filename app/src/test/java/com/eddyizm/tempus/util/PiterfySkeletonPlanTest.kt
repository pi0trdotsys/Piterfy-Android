package com.eddyizm.tempus.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfySkeletonPlanTest {
    private fun visible(hasContent: Boolean = false, elapsed: Long, shown: Long = 0, stalled: Boolean = false) =
        PiterfySkeletonPlan.visible(hasContent, elapsed, shown, stalled)

    @Test fun aFastLoadNeverShowsASkeleton() {
        assertFalse(visible(elapsed = 0))
        assertFalse(visible(elapsed = PiterfySkeletonPlan.SHOW_AFTER_MS - 1))
        assertFalse(visible(hasContent = true, elapsed = 100))
    }

    @Test fun aSlowLoadShowsOneAfterTheDelay() {
        assertTrue(visible(elapsed = PiterfySkeletonPlan.SHOW_AFTER_MS))
        assertTrue(visible(elapsed = 3_000, shown = 2_850))
    }

    @Test fun contentHidesItAfterTheMinimumVisibleTime() {
        assertTrue(visible(hasContent = true, elapsed = 200, shown = 50))       // dopiero co się pokazał: zostaje
        assertTrue(visible(hasContent = true, elapsed = 600, shown = PiterfySkeletonPlan.MIN_VISIBLE_MS - 1))
        assertFalse(visible(hasContent = true, elapsed = 900, shown = PiterfySkeletonPlan.MIN_VISIBLE_MS))
    }

    @Test fun anOutageHidesItEvenBeforeTheMinimumTime() {
        // szkielet obiecuje treść, której nie będzie; belka stanu wyjaśnia dlaczego
        assertFalse(visible(elapsed = 2_000, shown = 100, stalled = true))
        assertFalse(visible(elapsed = 500, stalled = true))
    }

    @Test fun itGivesUpAfterTheLimit() {
        assertFalse(visible(elapsed = PiterfySkeletonPlan.GIVE_UP_MS, shown = 9_000))
        assertTrue(visible(elapsed = PiterfySkeletonPlan.GIVE_UP_MS - 1, shown = 9_000))
    }

    @Test fun timingsAreSensible() {
        assertTrue(PiterfySkeletonPlan.SHOW_AFTER_MS in 80..400)
        assertTrue(PiterfySkeletonPlan.MIN_VISIBLE_MS >= PiterfySkeletonPlan.SHOW_AFTER_MS)
        assertTrue(PiterfySkeletonPlan.TICK_MS < PiterfySkeletonPlan.SHOW_AFTER_MS)
    }
}
