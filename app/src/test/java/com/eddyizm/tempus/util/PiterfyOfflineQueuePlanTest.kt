package com.eddyizm.tempus.util

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyOfflineQueuePlanTest {
    private fun next(playable: List<Boolean>, current: Int, all: Boolean = false, one: Boolean = false) =
        PiterfyOfflineQueuePlan.nextPlayable(playable, current, all, one)

    @Test fun skipsToTheNextDownloadedTrack() {
        assertEquals(2, next(listOf(false, false, true, true), 0))
        assertEquals(3, next(listOf(true, false, false, true), 1))
    }

    @Test fun aPlayableCurrentTrackIsNotSkipped() {
        assertNull(next(listOf(true, true), 0))
    }

    @Test fun nothingPlayableAfterTheCurrentOneStopsAtTheEnd() {
        assertNull(next(listOf(true, false, false), 1))
    }

    @Test fun repeatAllWrapsAround() {
        assertEquals(0, next(listOf(true, false, false), 1, all = true))
        assertEquals(1, next(listOf(false, true, false), 2, all = true))
    }

    @Test fun repeatOneKeepsTheTrackTheUserWants() {
        assertNull(next(listOf(false, true), 0, one = true))
    }

    @Test fun nothingAvailableAtAllLeavesTheQueueAlone() {
        assertNull(next(listOf(false, false, false), 1, all = true))
    }

    @Test fun badInputIsHarmless() {
        assertNull(next(emptyList(), 0))
        assertNull(next(listOf(false, true), -1))
        assertNull(next(listOf(false, true), 2))
    }

    @Test fun onlyNetworkErrorsTriggerASkip() {
        assertTrue(PiterfyOfflineQueuePlan.isNetworkFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(PiterfyOfflineQueuePlan.isNetworkFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertTrue(PiterfyOfflineQueuePlan.isNetworkFailure(PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
        assertTrue(PiterfyOfflineQueuePlan.isNetworkFailure(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(PiterfyOfflineQueuePlan.isNetworkFailure(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertFalse(PiterfyOfflineQueuePlan.isNetworkFailure(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
    }
}
