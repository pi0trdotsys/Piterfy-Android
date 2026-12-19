package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyNavPlan.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PiterfyNavPlanTest {
    private fun verdict(
        hasScreen: Boolean = true,
        reachable: Boolean = true,
        sameAsLast: Boolean = false,
        sinceLastMs: Long = Long.MAX_VALUE,
    ) = PiterfyNavPlan.verdict(hasScreen, reachable, sameAsLast, sinceLastMs)

    @Test fun normalRequestGoes() = assertEquals(Verdict.GO, verdict())

    @Test fun missingScreenIsReportedFirst() {
        assertEquals(Verdict.NO_SCREEN, verdict(hasScreen = false, reachable = false, sameAsLast = true, sinceLastMs = 0))
    }

    @Test fun unreachableActionIsSkippedInsteadOfThrowing() {
        assertEquals(Verdict.UNREACHABLE, verdict(reachable = false))
        assertEquals(Verdict.UNREACHABLE, verdict(reachable = false, sameAsLast = true, sinceLastMs = 10))
    }

    @Test fun repeatedRequestInsideTheWindowIsDuplicate() {
        assertEquals(Verdict.DUPLICATE, verdict(sameAsLast = true, sinceLastMs = 0))
        assertEquals(Verdict.DUPLICATE, verdict(sameAsLast = true, sinceLastMs = PiterfyNavPlan.DEBOUNCE_MS - 1))
    }

    @Test fun repeatedRequestAtOrAfterTheWindowGoesAgain() {
        assertEquals(Verdict.GO, verdict(sameAsLast = true, sinceLastMs = PiterfyNavPlan.DEBOUNCE_MS))
        assertEquals(Verdict.GO, verdict(sameAsLast = true, sinceLastMs = 10_000))
    }

    @Test fun differentRequestInsideTheWindowGoes() {
        assertEquals(Verdict.GO, verdict(sameAsLast = false, sinceLastMs = 5))
    }

    @Test fun backwardsClockIsTreatedAsLongAgo() {
        assertEquals(Verdict.GO, verdict(sameAsLast = true, sinceLastMs = -1))
        assertEquals(Verdict.GO, verdict(sameAsLast = true, sinceLastMs = Long.MIN_VALUE))
    }

    @Test fun keyDistinguishesSourceAndAction() {
        assertNotEquals(PiterfyNavPlan.key(1, 2), PiterfyNavPlan.key(2, 1))
        assertNotEquals(PiterfyNavPlan.key(1, 2), PiterfyNavPlan.key(1, 3))
        assertEquals(PiterfyNavPlan.key(7, 9), PiterfyNavPlan.key(7, 9))
    }

    @Test fun keyIsStableForNegativeAndLargeIds() {
        // id wygenerowane przez aapt mają ustawiony najwyższy bit (0x7f…): znak nie może zepsuć porównania
        assertNotEquals(PiterfyNavPlan.key(0x7f0a0001, 0x7f0b0002), PiterfyNavPlan.key(0x7f0b0002, 0x7f0a0001))
        assertNotEquals(PiterfyNavPlan.key(-1, 5), PiterfyNavPlan.key(5, -1))
        assertEquals(PiterfyNavPlan.key(0, 0), 0L)
    }
}
