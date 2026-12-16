package com.eddyizm.tempus.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyCoverRequestPlanTest {
    @Test
    fun musicFoldersNeverAskTheServerForCoverArt() {
        assertFalse(PiterfyCoverRequestPlan.fetchesFromServer(true, "Music Library"))
        assertFalse(PiterfyCoverRequestPlan.fetchesFromServer(true, "1"))
    }

    @Test
    fun missingOrBlankIdsNeverAskTheServer() {
        assertFalse(PiterfyCoverRequestPlan.fetchesFromServer(false, null))
        assertFalse(PiterfyCoverRequestPlan.fetchesFromServer(false, ""))
        assertFalse(PiterfyCoverRequestPlan.fetchesFromServer(false, "   "))
    }

    @Test
    fun realCoverIdsStillLoad() {
        assertTrue(PiterfyCoverRequestPlan.fetchesFromServer(false, "al-123"))
        assertTrue(PiterfyCoverRequestPlan.fetchesFromServer(false, "mf-9_abc"))
    }
}
