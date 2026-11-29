package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyConnectionPlan.Banner
import com.eddyizm.tempus.util.PiterfyConnectionPlan.Snapshot
import com.eddyizm.tempus.util.PiterfyConnectionPlan.State
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyConnectionPlanTest {
    private val start = Snapshot()

    @Test fun oneFailureDoesNotLightTheBanner() {
        val s = PiterfyConnectionPlan.onRequest(start, ok = false, now = 1_000)
        assertEquals(State.ONLINE, s.state)
        assertEquals(1, s.failures)
    }

    @Test fun twoFailuresInARowMeanTheServerIsDown() {
        val a = PiterfyConnectionPlan.onRequest(start, false, 1_000)
        val b = PiterfyConnectionPlan.onRequest(a, false, 5_000)
        assertEquals(State.SERVER_DOWN, b.state)
    }

    @Test fun anAnswerPutsItRightBackOnline() {
        val down = PiterfyConnectionPlan.onRequest(PiterfyConnectionPlan.onRequest(start, false, 0), false, 1_000)
        assertEquals(State.SERVER_DOWN, down.state)
        val up = PiterfyConnectionPlan.onRequest(down, true, 2_000)
        assertEquals(Snapshot(State.ONLINE, true, 0, 0), up)
    }

    @Test fun anAnswerBetweenTwoFailuresResetsTheCount() {
        val a = PiterfyConnectionPlan.onRequest(start, false, 0)
        val ok = PiterfyConnectionPlan.onRequest(a, true, 1_000)
        val b = PiterfyConnectionPlan.onRequest(ok, false, 2_000)
        assertEquals(State.ONLINE, b.state)
        assertEquals(1, b.failures)
    }

    @Test fun staleFailuresDoNotAddUp() {
        val a = PiterfyConnectionPlan.onRequest(start, false, 0)
        val b = PiterfyConnectionPlan.onRequest(a, false, PiterfyConnectionPlan.STALE_FAILURE_MS + 1)
        assertEquals(State.ONLINE, b.state)
        assertEquals(1, b.failures)
    }

    @Test fun losingTheNetworkIsImmediate() {
        val s = PiterfyConnectionPlan.onNetwork(start, available = false)
        assertEquals(State.OFFLINE, s.state)
        assertFalse(s.networkAvailable)
    }

    @Test fun failuresWithoutNetworkStayOffline() {
        val off = PiterfyConnectionPlan.onNetwork(start, false)
        val s = PiterfyConnectionPlan.onRequest(PiterfyConnectionPlan.onRequest(off, false, 0), false, 1_000)
        assertEquals(State.OFFLINE, s.state)
    }

    @Test fun theNetworkComingBackClearsTheBannerAndTheFailures() {
        val down = PiterfyConnectionPlan.onRequest(PiterfyConnectionPlan.onRequest(start, false, 0), false, 1_000)
        val back = PiterfyConnectionPlan.onNetwork(down, true)
        assertEquals(Snapshot(), back)
    }

    @Test fun backoffDoublesAndStopsAtThirtySeconds() {
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L),
            (0..5).map { PiterfyConnectionPlan.backoffMs(it) })
        assertEquals(30_000L, PiterfyConnectionPlan.backoffMs(500))
        assertEquals(2_000L, PiterfyConnectionPlan.backoffMs(-3))
    }

    @Test fun bannerFollowsTheState() {
        assertEquals(Banner.OFFLINE, PiterfyConnectionPlan.banner(State.OFFLINE, true, 0, 0))
        assertEquals(Banner.SERVER_DOWN, PiterfyConnectionPlan.banner(State.SERVER_DOWN, true, 0, 0))
        assertEquals(Banner.HIDDEN, PiterfyConnectionPlan.banner(State.ONLINE, true, 0, 0))
    }

    @Test fun bannerSaysConnectedBrieflyThenHides() {
        assertEquals(Banner.RECOVERED, PiterfyConnectionPlan.banner(State.ONLINE, true, recoveredAt = 10_000, now = 10_500))
        assertEquals(Banner.HIDDEN, PiterfyConnectionPlan.banner(State.ONLINE, true, 10_000, 10_000 + PiterfyConnectionPlan.RECOVERED_SHOW_MS))
        // zegar cofnięty (np. zmiana czasu) nie zostawia belki na zawsze
        assertEquals(Banner.HIDDEN, PiterfyConnectionPlan.banner(State.ONLINE, true, 10_000, 5_000))
    }

    @Test fun theSwitchTurnsTheBannerOff() {
        assertEquals(Banner.HIDDEN, PiterfyConnectionPlan.banner(State.OFFLINE, false, 0, 0))
        assertEquals(Banner.HIDDEN, PiterfyConnectionPlan.banner(State.SERVER_DOWN, false, 0, 0))
        assertEquals(Banner.HIDDEN, PiterfyConnectionPlan.banner(State.ONLINE, false, 10_000, 10_100))
    }

    @Test fun onlyBadGatewayFamilyCountsAsAFailureCode() {
        assertTrue(PiterfyConnectionPlan.isFailureCode(502))
        assertTrue(PiterfyConnectionPlan.isFailureCode(503))
        assertTrue(PiterfyConnectionPlan.isFailureCode(504))
        assertFalse(PiterfyConnectionPlan.isFailureCode(200))
        assertFalse(PiterfyConnectionPlan.isFailureCode(401))
        assertFalse(PiterfyConnectionPlan.isFailureCode(404))
        assertFalse(PiterfyConnectionPlan.isFailureCode(500))
    }

    @Test fun cancellingARequestIsNotAnOutage() {
        assertTrue(PiterfyConnectionPlan.isCancellation(IOException("Canceled"), callCanceled = false))
        assertTrue(PiterfyConnectionPlan.isCancellation(IOException("Socket closed"), callCanceled = false))
        assertTrue(PiterfyConnectionPlan.isCancellation(IOException("whatever"), callCanceled = true))
        assertFalse(PiterfyConnectionPlan.isCancellation(SocketTimeoutException("timeout"), callCanceled = false))
        assertFalse(PiterfyConnectionPlan.isCancellation(IOException(), callCanceled = false))
    }

    @Test fun onlyTheServerInUseIsTracked() {
        assertTrue(PiterfyConnectionPlan.tracks("https://music.example.com/rest/ping.view?u=a", "https://music.example.com"))
        assertTrue(PiterfyConnectionPlan.tracks("https://music.example.com/rest/ping.view", "https://music.example.com/"))
        assertFalse(PiterfyConnectionPlan.tracks("http://192.168.1.5:4533/rest/ping.view", "https://music.example.com"))
        assertFalse(PiterfyConnectionPlan.tracks("https://localhost/rest/ping.view", "https://music.example.com"))
        assertFalse(PiterfyConnectionPlan.tracks("https://music.example.com/rest/ping.view", ""))
        assertFalse(PiterfyConnectionPlan.tracks("https://music.example.com/rest/ping.view", null))
    }
}
