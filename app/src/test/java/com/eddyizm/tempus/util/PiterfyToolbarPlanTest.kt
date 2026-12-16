package com.eddyizm.tempus.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyToolbarPlanTest {
    @Test fun serverNamedLikeTheAppIsHidden() {
        assertFalse(PiterfyToolbarPlan.showServerLine("Piterfy", "Piterfy"))
        assertFalse(PiterfyToolbarPlan.showServerLine("piterfy", "Piterfy"))
        assertFalse(PiterfyToolbarPlan.showServerLine("  Piterfy ", "Piterfy"))
    }

    @Test fun missingOrBlankServerIsHidden() {
        assertFalse(PiterfyToolbarPlan.showServerLine(null, "Piterfy"))
        assertFalse(PiterfyToolbarPlan.showServerLine("", "Piterfy"))
        assertFalse(PiterfyToolbarPlan.showServerLine("   ", "Piterfy"))
    }

    @Test fun differentServerNameIsShown() {
        assertTrue(PiterfyToolbarPlan.showServerLine("Dom", "Piterfy"))
        assertTrue(PiterfyToolbarPlan.showServerLine("Piterfy Test", "Piterfy"))
    }

    @Test fun unknownAppNameStillShowsARealServer() {
        assertTrue(PiterfyToolbarPlan.showServerLine("Dom", null))
        assertTrue(PiterfyToolbarPlan.showServerLine("Dom", ""))
    }
}
