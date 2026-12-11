package com.eddyizm.tempus.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyJobPlanTest {
    private val hour = 60 * 60 * 1000L
    private val unmetered = 2 // JobInfo.NETWORK_TYPE_UNMETERED; stała z androida jest tu tylko atrapą

    private fun same(
        periodic: Boolean = true, interval: Long = hour, network: Int = unmetered, persisted: Boolean = true, storage: Boolean = true,
        wantedInterval: Long = hour, wantedNetwork: Int = unmetered, wantedStorage: Boolean = true,
    ) = PiterfyJobPlan.sameSchedule(periodic, interval, network, persisted, storage, wantedInterval, wantedNetwork, wantedStorage)

    @Test fun identicalJobIsKeptSoThePeriodIsNotReset() {
        assertTrue(same())
    }

    @Test fun changedIntervalReplacesTheJob() {
        assertFalse(same(interval = 15 * 60 * 1000L))
    }

    @Test fun changedNetworkRequirementReplacesTheJob() {
        assertFalse(same(network = 1))
    }

    @Test fun jobThatIsNotPersistedIsReplacedSoItSurvivesReboots() {
        assertFalse(same(persisted = false))
    }

    @Test fun oneShotJobIsNeverTakenForThePeriodicOne() {
        assertFalse(same(periodic = false))
    }

    @Test fun storageRequirementIsPartOfTheComparison() {
        assertFalse(same(storage = false))
        assertFalse(same(wantedStorage = false))
    }
}
