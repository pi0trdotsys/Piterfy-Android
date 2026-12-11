package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyConnectionPlan.State
import com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyOfflineGatePlanTest {
    @Test fun nothingIsBlockedWhileOnline() {
        for (need in Need.values()) assertFalse("$need przy sieci", PiterfyOfflineGatePlan.blocked(State.ONLINE, need))
    }

    @Test fun everythingIsBlockedWithoutNetwork() {
        for (need in Need.values()) assertTrue("$need bez sieci", PiterfyOfflineGatePlan.blocked(State.OFFLINE, need))
    }

    @Test fun deadServerBlocksOnlyWhatTalksToTheServer() {
        for (need in Need.values()) {
            assertEquals("$need przy martwym serwerze", need.needsServer, PiterfyOfflineGatePlan.blocked(State.SERVER_DOWN, need))
        }
    }

    @Test fun internetRadioNeedsOnlyTheInternet() {
        // stacje grają prosto z internetu: martwy serwer Piterfy im nie przeszkadza
        assertFalse(Need.RADIO.needsServer)
        assertFalse(PiterfyOfflineGatePlan.blocked(State.SERVER_DOWN, Need.RADIO))
        assertTrue(PiterfyOfflineGatePlan.blocked(State.OFFLINE, Need.RADIO))
    }

    @Test fun mixesDownloadsPodcastsAndSharingNeedTheServer() {
        for (need in listOf(Need.MIX, Need.PODCAST_REFRESH, Need.DOWNLOAD, Need.SHARE)) assertTrue("$need", need.needsServer)
    }

    @Test fun everyNeedExplainsItselfWithItsOwnReason() {
        val reasons = Need.values().map { it.reason }
        assertTrue(reasons.all { it != 0 })
        assertEquals("powody muszą się różnić, żeby użytkownik wiedział, czego brakuje", reasons.size, reasons.toSet().size)
        assertNotEquals(Need.MIX.reason, Need.DOWNLOAD.reason)
    }
}
