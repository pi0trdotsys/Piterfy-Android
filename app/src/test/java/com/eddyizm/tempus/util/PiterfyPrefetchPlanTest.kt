package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Test

class PiterfyPrefetchPlanTest {
    private fun count(
        userCount: Int = 0, enabled: Boolean = true, wifiOnly: Boolean = true, metered: Boolean = false,
        dataSaver: Boolean = false, powerSave: Boolean = false, offline: Boolean = false,
    ) = PiterfyPrefetchPlan.count(userCount, enabled, wifiOnly, metered, dataSaver, powerSave, offline)

    @Test fun byDefaultTheNextThreeTracksOnUnmeteredWifi() {
        assertEquals(3, count())
    }

    @Test fun theSwitchOffMeansNothingUnlessTheOldSettingAsksForMore() {
        assertEquals(0, count(enabled = false))
        assertEquals(5, count(userCount = 5, enabled = false))
    }

    @Test fun theOldSettingWinsWhenItIsHigher() {
        assertEquals(10, count(userCount = 10))
        assertEquals(3, count(userCount = 1))   // niższa niż domyślna nie zmniejsza przy włączonym przełączniku
    }

    @Test fun meteredNetworkIsLeftAloneWithTheWifiOnlyOption() {
        assertEquals(0, count(metered = true))
        assertEquals(0, count(userCount = 5, metered = true))
    }

    @Test fun meteredNetworkIsAllowedWhenTheUserTurnedWifiOnlyOffAndDataSaverIsOff() {
        assertEquals(3, count(metered = true, wifiOnly = false))
    }

    @Test fun dataSaverStopsItOnMeteredNetworkOnly() {
        assertEquals(0, count(metered = true, wifiOnly = false, dataSaver = true))
        assertEquals(3, count(metered = false, dataSaver = true))   // Oszczędzacz danych dotyczy sieci z pomiarem
    }

    @Test fun powerSaveLimitsItToOneTrack() {
        assertEquals(1, count(powerSave = true))
        assertEquals(1, count(userCount = 8, powerSave = true))
    }

    @Test fun nothingWithoutNetwork() {
        assertEquals(0, count(offline = true))
        assertEquals(0, count(userCount = 5, offline = true))
    }
}
