package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyStartupPlan.Settle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyStartupPlanTest {
    @Test fun withoutAPingInFlightTheQueueGoesInAtOnce() {
        assertTrue(PiterfyStartupPlan.installNow(pingsOutstanding = false, waitedMs = 0))
    }

    @Test fun aPingInFlightHoldsTheQueueOnlyForTheGracePeriod() {
        assertFalse(PiterfyStartupPlan.installNow(true, 0))
        assertFalse(PiterfyStartupPlan.installNow(true, PiterfyStartupPlan.GRACE_MS - 1))
        assertTrue(PiterfyStartupPlan.installNow(true, PiterfyStartupPlan.GRACE_MS))
        assertTrue(PiterfyStartupPlan.installNow(true, 10_000))
    }

    @Test fun graceCanBeOverriddenForTests() {
        assertTrue(PiterfyStartupPlan.installNow(true, 100, graceMs = 100))
        assertFalse(PiterfyStartupPlan.installNow(true, 99, graceMs = 100))
    }

    @Test fun theSourceIsPreparedOnlyWhenTheAddressIsSettled() {
        assertTrue(PiterfyStartupPlan.prepareOnInstall(pingsOutstanding = false))
        assertFalse(PiterfyStartupPlan.prepareOnInstall(pingsOutstanding = true))
    }

    @Test fun graceIsShorterThanTheSlowestPingButLongerThanAFastOne() {
        // zwykły ping w LAN to dziesiątki milisekund, domyślny limit pingu to 2 s
        assertTrue(PiterfyStartupPlan.GRACE_MS in 300..1500)
        assertTrue(PiterfyStartupPlan.POLL_MS < PiterfyStartupPlan.GRACE_MS)
    }

    @Test fun sameQueueAndSameAddressJustPrepares() {
        assertEquals(Settle.PREPARE, PiterfyStartupPlan.settle(listOf("a", "b"), listOf("a", "b"), "http://nas", "http://nas"))
    }

    @Test fun trailingSlashAndSpacesDoNotCountAsAnAddressChange() {
        assertEquals(Settle.PREPARE, PiterfyStartupPlan.settle(listOf("a"), listOf("a"), "http://nas/", " http://nas "))
        assertEquals(Settle.PREPARE, PiterfyStartupPlan.settle(listOf("a"), listOf("a"), null, ""))
    }

    @Test fun aMovedAddressRemapsTheStreamUrls() {
        assertEquals(Settle.REMAP, PiterfyStartupPlan.settle(listOf("a", "b"), listOf("a", "b"), "https://public.example", "http://192.168.1.5:4533"))
        assertEquals(Settle.REMAP, PiterfyStartupPlan.settle(listOf("a"), listOf("a"), null, "http://nas"))
    }

    @Test fun aQueueTheUserChangedIsLeftAlone() {
        assertEquals(Settle.NOTHING, PiterfyStartupPlan.settle(listOf("a", "b"), listOf("x"), "http://nas", "http://nas"))
        assertEquals(Settle.NOTHING, PiterfyStartupPlan.settle(listOf("a", "b"), emptyList(), "http://nas", "http://other"))
        assertEquals(Settle.NOTHING, PiterfyStartupPlan.settle(listOf("a", "b"), listOf("b", "a"), "http://nas", "http://nas"))
    }
}
