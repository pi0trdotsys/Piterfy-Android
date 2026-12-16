package com.eddyizm.tempus.util

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import com.eddyizm.tempus.util.PiterfyPlaybackRetryPlan.Action
import com.eddyizm.tempus.util.PiterfyPlaybackRetryPlan.Kind
import com.eddyizm.tempus.util.PiterfyPlaybackRetryPlan.Resume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyPlaybackRetryPlanTest {
    private val plan = PiterfyPlaybackRetryPlan

    @Test
    fun networkAndTimeoutErrorsAreTransient() {
        listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_TIMEOUT,
        ).forEach { assertEquals("kod $it", Kind.TRANSIENT, plan.classify(it, null)) }
    }

    @Test
    fun badHttpStatusIsTransientOnlyForGatewayAndOverloadCodes() {
        val bad = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        listOf(408, 429, 502, 503, 504).forEach { assertEquals("HTTP $it", Kind.TRANSIENT, plan.classify(bad, it)) }
        listOf(400, 401, 403, 404, 410, 500, 501).forEach { assertEquals("HTTP $it", Kind.PERMANENT, plan.classify(bad, it)) }
        assertEquals("bez kodu nie zgadujemy", Kind.PERMANENT, plan.classify(bad, null))
    }

    @Test
    fun fileFormatAndDecoderErrorsArePermanent() {
        listOf(
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_UNSPECIFIED,
        ).forEach { assertEquals("kod $it", Kind.PERMANENT, plan.classify(it, null)) }
    }

    @Test
    fun delaysGrowAndRunOutAfterSixAttempts() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L), (0..5).map { plan.delayFor(it) })
        assertNull(plan.delayFor(6))
        assertEquals(6, plan.MAX_ATTEMPTS)
        assertEquals("ujemny numer traktujemy jak pierwszy", 1_000L, plan.delayFor(-3))
    }

    @Test
    fun transientErrorWithNetworkRetriesWithGrowingDelay() {
        assertEquals(Action.RetryIn(1_000), plan.decide(Kind.TRANSIENT, 0, playWhenReady = true, networkAvailable = true))
        assertEquals(Action.RetryIn(8_000), plan.decide(Kind.TRANSIENT, 3, playWhenReady = true, networkAvailable = true))
        assertEquals(Action.RetryIn(30_000), plan.decide(Kind.TRANSIENT, 5, playWhenReady = true, networkAvailable = true))
    }

    @Test
    fun givesUpWhenAttemptsAreExhausted() {
        assertEquals(Action.GiveUp, plan.decide(Kind.TRANSIENT, 6, playWhenReady = true, networkAvailable = true))
    }

    @Test
    fun permanentErrorIsNeverRetried() {
        listOf(true, false).forEach { net ->
            assertEquals(Action.GiveUp, plan.decide(Kind.PERMANENT, 0, playWhenReady = true, networkAvailable = net))
        }
    }

    @Test
    fun pausedPlayerIsNotWokenUp() {
        assertEquals(Action.GiveUp, plan.decide(Kind.TRANSIENT, 0, playWhenReady = false, networkAvailable = true))
        assertEquals(Action.GiveUp, plan.decide(Kind.TRANSIENT, 0, playWhenReady = false, networkAvailable = false))
    }

    @Test
    fun noNetworkWaitsWithoutSpendingAttempts() {
        // także przy wyczerpanych próbach: brak sieci nie jest winą serwera i nie kończy czekania
        assertEquals(Action.WaitForNetwork(30_000), plan.decide(Kind.TRANSIENT, 0, playWhenReady = true, networkAvailable = false))
        assertEquals(Action.WaitForNetwork(30_000), plan.decide(Kind.TRANSIENT, 6, playWhenReady = true, networkAvailable = false, waitedMs = 60_000))
    }

    @Test
    fun waitingForNetworkEndsAfterThirtyMinutes() {
        assertEquals(Action.WaitForNetwork(30_000), plan.decide(Kind.TRANSIENT, 0, true, false, waitedMs = plan.MAX_WAIT_MS - 1))
        assertEquals(Action.GiveUp, plan.decide(Kind.TRANSIENT, 0, true, false, waitedMs = plan.MAX_WAIT_MS))
    }

    @Test
    fun resumesOnlySameTrackStillWantedAndStillFailed() {
        val saved = Resume("song-1", 42_000, live = false)
        assertTrue(plan.canResume(saved, "song-1", playWhenReady = true, hasError = true))
        assertFalse("użytkownik spauzował", plan.canResume(saved, "song-1", playWhenReady = false, hasError = true))
        assertFalse("użytkownik wybrał inny utwór", plan.canResume(saved, "song-2", playWhenReady = true, hasError = true))
        assertFalse("odtwarzacz sam wrócił do pracy", plan.canResume(saved, "song-1", playWhenReady = true, hasError = false))
        assertFalse("kolejka opróżniona", plan.canResume(saved, null, playWhenReady = true, hasError = true))
        assertFalse("nie wiemy, który to utwór", plan.canResume(Resume(null, 5_000, false), null, true, true))
    }

    @Test
    fun seeksBackToSavedPositionExceptForLiveOrStart() {
        assertEquals(42_000L, plan.seekTarget(Resume("a", 42_000, live = false)))
        assertNull("radio na żywo", plan.seekTarget(Resume("a", 42_000, live = true)))
        assertNull("początek utworu", plan.seekTarget(Resume("a", 0, live = false)))
        assertNull("nieznana pozycja", plan.seekTarget(Resume("a", C.TIME_UNSET, live = false)))
    }

    @Test
    fun rebufferResumeStaysWithinBufferLimits() {
        assertEquals("zwykły bufor 60 s", 8_000, plan.rebufferResumeMs(60_000, 2_500))
        assertEquals("mały bufor minimalny nie jest przekraczany", 6_000, plan.rebufferResumeMs(6_000, 2_500))
        assertEquals("nigdy poniżej progu startu", 2_500, plan.rebufferResumeMs(2_500, 2_500))
        assertEquals("zdegenerowany bufor", 2_500, plan.rebufferResumeMs(1_000, 2_500))
    }
}
