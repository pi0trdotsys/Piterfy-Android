package com.eddyizm.tempus.util

import androidx.media3.common.Player
import com.eddyizm.tempus.util.PiterfyListenPolicy.End
import com.eddyizm.tempus.util.PiterfyListenPolicy.Listen
import com.eddyizm.tempus.util.PiterfyListenPolicy.Outcome
import com.eddyizm.tempus.util.PiterfyListenPolicy.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyListenPolicyTest {
    private val day = 86_400_000L
    private val t0 = 20_000L * day
    private val four = 240_000L   // czteroipółminutowy utwór: 20% = 48 s, więc próg pominięcia to 30 s

    private fun listen(id: String = "a", artist: String = "art", played: Long, duration: Long = four, end: End = End.MANUAL) =
        Listen(id, artist, played, duration, end)

    // ── klasyfikacja ──

    @Test fun manualStopBeforeThirtySecondsIsASkip() {
        assertEquals(Outcome.SKIP, PiterfyListenPolicy.classify(listen(played = 5_000)))
        assertEquals(Outcome.SKIP, PiterfyListenPolicy.classify(listen(played = 29_999)))
        assertEquals(Outcome.NEITHER, PiterfyListenPolicy.classify(listen(played = 30_000)))
    }

    @Test fun shortTracksUseTwentyPercentOfTheirLength() {
        // 60 s: 20% = 12 s, mniej niż 30 s
        assertEquals(Outcome.SKIP, PiterfyListenPolicy.classify(listen(played = 11_999, duration = 60_000)))
        assertEquals(Outcome.NEITHER, PiterfyListenPolicy.classify(listen(played = 12_000, duration = 60_000)))
    }

    @Test fun unknownDurationUsesThirtySecondsAndOnlyNaturalEndCompletes() {
        assertEquals(Outcome.SKIP, PiterfyListenPolicy.classify(listen(played = 10_000, duration = 0)))
        assertEquals(Outcome.NEITHER, PiterfyListenPolicy.classify(listen(played = 200_000, duration = 0)))
        assertEquals(Outcome.COMPLETED, PiterfyListenPolicy.classify(listen(played = 200_000, duration = 0, end = End.AUTO)))
    }

    @Test fun naturalEndOrEightyPercentIsCompleted() {
        assertEquals(Outcome.COMPLETED, PiterfyListenPolicy.classify(listen(played = four, end = End.AUTO)))
        assertEquals(Outcome.COMPLETED, PiterfyListenPolicy.classify(listen(played = 192_000)))        // 80% i ręczny koniec
        assertEquals(Outcome.NEITHER, PiterfyListenPolicy.classify(listen(played = 191_999)))
    }

    @Test fun naturalEndIsNeverASkipEvenIfShort() {
        assertEquals(Outcome.COMPLETED, PiterfyListenPolicy.classify(listen(played = 1_000, duration = 2_000, end = End.AUTO)))
    }

    // ── skąd wiemy, że odsłuch się skończył ──

    @Test fun discontinuityKindsMapToEnds() {
        assertEquals(End.AUTO, PiterfyListenPolicy.endFromDiscontinuity("a", "b", Player.DISCONTINUITY_REASON_AUTO_TRANSITION))
        assertEquals(End.MANUAL, PiterfyListenPolicy.endFromDiscontinuity("a", "b", Player.DISCONTINUITY_REASON_SEEK))
    }

    @Test fun repeatOneAndSeeksInsideATrackAreNotTheEndOfAListen() {
        assertNull(PiterfyListenPolicy.endFromDiscontinuity("a", "a", Player.DISCONTINUITY_REASON_AUTO_TRANSITION))   // REPEAT_MODE_ONE
        assertNull(PiterfyListenPolicy.endFromDiscontinuity("a", "a", Player.DISCONTINUITY_REASON_SEEK))
    }

    @Test fun removalsAndOtherReasonsAreIgnored() {
        assertNull(PiterfyListenPolicy.endFromDiscontinuity("a", "b", Player.DISCONTINUITY_REASON_REMOVE))
        assertNull(PiterfyListenPolicy.endFromDiscontinuity("a", "b", Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT))
        assertNull(PiterfyListenPolicy.endFromDiscontinuity("a", "b", Player.DISCONTINUITY_REASON_INTERNAL))
        assertNull(PiterfyListenPolicy.endFromDiscontinuity(null, "b", Player.DISCONTINUITY_REASON_SEEK))
        assertNull(PiterfyListenPolicy.endFromDiscontinuity("a", null, Player.DISCONTINUITY_REASON_SEEK))
        assertNull(PiterfyListenPolicy.endFromDiscontinuity("", "b", Player.DISCONTINUITY_REASON_SEEK))
    }

    // ── pominięte utwory ──

    @Test fun skippedSongsAreRememberedForThirtyDays() {
        val state = PiterfyListenPolicy.record(State(), listen(id = "x", played = 3_000), t0)
        assertEquals(setOf("x"), PiterfyListenPolicy.skippedIds(state, t0 + 29 * day))
        assertTrue(PiterfyListenPolicy.skippedIds(state, t0 + 30 * day).isEmpty())
    }

    @Test fun completedAndHalfListenedSongsAreNotMarkedSkipped() {
        var state = PiterfyListenPolicy.record(State(), listen(id = "c", played = four, end = End.AUTO), t0)
        state = PiterfyListenPolicy.record(state, listen(id = "h", played = 100_000), t0)
        assertTrue(PiterfyListenPolicy.skippedIds(state, t0).isEmpty())
    }

    // ── wyciszanie wykonawcy ──

    @Test fun oneSkipQuietsAnArtistForThreeDays() {
        val state = PiterfyListenPolicy.record(State(), listen(id = "1", artist = "daft punk", played = 4_000), t0)
        assertEquals(0.6, PiterfyListenPolicy.artistFactor(state, "daft punk", t0 + 2 * day), 1e-9)
        assertEquals(1.0, PiterfyListenPolicy.artistFactor(state, "daft punk", t0 + 3 * day), 1e-9)
        assertEquals(1.0, PiterfyListenPolicy.artistFactor(state, "justice", t0), 1e-9)
    }

    @Test fun twoSkipsInARowQuietAnArtistForFourteenDaysFromTheLastSkip() {
        var state = PiterfyListenPolicy.record(State(), listen(id = "1", artist = "ac", played = 4_000), t0)
        state = PiterfyListenPolicy.record(state, listen(id = "2", artist = "ac", played = 2_000), t0 + 5 * day)
        assertEquals(0.15, PiterfyListenPolicy.artistFactor(state, "ac", t0 + 5 * day), 1e-9)
        assertEquals(0.15, PiterfyListenPolicy.artistFactor(state, "ac", t0 + 5 * day + 13 * day), 1e-9)
        assertEquals(1.0, PiterfyListenPolicy.artistFactor(state, "ac", t0 + 5 * day + 14 * day), 1e-9)
    }

    @Test fun aCompletedListenClearsTheSuppression() {
        var state = PiterfyListenPolicy.record(State(), listen(id = "1", artist = "ac", played = 4_000), t0)
        state = PiterfyListenPolicy.record(state, listen(id = "2", artist = "ac", played = four, end = End.AUTO), t0 + 1)
        assertEquals(1.0, PiterfyListenPolicy.artistFactor(state, "ac", t0 + 2), 1e-9)
        // po wyczyszczeniu kolejne pominięcie liczy się od jednego
        state = PiterfyListenPolicy.record(state, listen(id = "3", artist = "ac", played = 1_000), t0 + 3)
        assertEquals(0.6, PiterfyListenPolicy.artistFactor(state, "ac", t0 + 4), 1e-9)
    }

    @Test fun aNeutralListenDoesNotClearTheStreak() {
        var state = PiterfyListenPolicy.record(State(), listen(id = "1", artist = "ac", played = 4_000), t0)
        state = PiterfyListenPolicy.record(state, listen(id = "2", artist = "ac", played = 100_000), t0 + 1)   // ani pominięcie, ani ukończenie
        state = PiterfyListenPolicy.record(state, listen(id = "3", artist = "ac", played = 4_000), t0 + 2)
        assertEquals(0.15, PiterfyListenPolicy.artistFactor(state, "ac", t0 + 3), 1e-9)
    }

    @Test fun skipsOfAnotherArtistDoNotCountForTheStreak() {
        var state = PiterfyListenPolicy.record(State(), listen(id = "1", artist = "a", played = 4_000), t0)
        state = PiterfyListenPolicy.record(state, listen(id = "2", artist = "b", played = 4_000), t0 + 1)
        assertEquals(0.6, PiterfyListenPolicy.artistFactor(state, "a", t0 + 2), 1e-9)
        assertEquals(0.6, PiterfyListenPolicy.artistFactor(state, "b", t0 + 2), 1e-9)
    }

    @Test fun emptyArtistKeyIsHarmless() {
        val state = PiterfyListenPolicy.record(State(), listen(id = "1", artist = "", played = 4_000), t0)
        assertTrue(state.artists.isEmpty())
        assertEquals(setOf("1"), state.skipped.keys)
    }

    // ── wyniki poleconych i częstotliwość ──

    @Test fun recommendedSongsProduceOutcomesOnceAndOnlyWhenListened() {
        var state = PiterfyListenPolicy.markRecommended(State(), listOf("r1", "r2"), t0)
        state = PiterfyListenPolicy.record(state, listen(id = "other", played = 1_000), t0)       // nie polecony: bez wyniku
        assertTrue(state.outcomes.isEmpty())
        state = PiterfyListenPolicy.record(state, listen(id = "r1", played = 2_000), t0)
        state = PiterfyListenPolicy.record(state, listen(id = "r2", played = four, end = End.AUTO), t0)
        assertEquals(listOf(Outcome.SKIP, Outcome.COMPLETED), state.outcomes)
        state = PiterfyListenPolicy.record(state, listen(id = "r1", played = 2_000), t0 + 1)       // drugi raz: już rozliczony
        assertEquals(2, state.outcomes.size)
        assertTrue(state.recommended.isEmpty())
    }

    @Test fun onlyTheLastSixOutcomesAreKept() {
        var state = PiterfyListenPolicy.markRecommended(State(), (1..8).map { "r$it" }, t0)
        for (i in 1..8) {
            val skip = i <= 2
            state = PiterfyListenPolicy.record(state, listen(id = "r$i", played = if (skip) 1_000 else four, end = if (skip) End.MANUAL else End.AUTO), t0)
        }
        assertEquals(6, state.outcomes.size)
        assertTrue(state.outcomes.all { it == Outcome.COMPLETED })
    }

    @Test fun cadenceFollowsTheSkipRate() {
        val c = Outcome.COMPLETED; val s = Outcome.SKIP; val n = Outcome.NEITHER
        assertEquals(3, PiterfyListenPolicy.nextEvery(emptyList()))
        assertEquals(5, PiterfyListenPolicy.nextEvery(listOf(s, c, s, c)))                 // 50%
        assertEquals(5, PiterfyListenPolicy.nextEvery(listOf(s)))
        assertEquals(3, PiterfyListenPolicy.nextEvery(listOf(s, c, c, c)))                 // 25%
        assertEquals(2, PiterfyListenPolicy.nextEvery(listOf(c, c, c, c)))
        assertEquals(2, PiterfyListenPolicy.nextEvery(listOf(c, c, c, c, c, c)))           // 0%
        assertEquals(3, PiterfyListenPolicy.nextEvery(listOf(c, c, c)))                    // za mało próbek na „częściej”
        assertEquals(2, PiterfyListenPolicy.nextEvery(listOf(c, n, c, c)))                 // „ani, ani” liczy się jako próbka bez pominięcia
        assertEquals(3, PiterfyListenPolicy.nextEvery(listOf(c, c, c, c, c, s)))           // 1/6 = 16,7% > 15%
    }

    @Test fun cadenceLooksOnlyAtTheLastSixOutcomes() {
        val old = List(10) { Outcome.SKIP }
        assertEquals(2, PiterfyListenPolicy.nextEvery(old + List(6) { Outcome.COMPLETED }))
    }

    // ── rozmiar i zapis ──

    @Test fun stateIsBoundedAndKeepsNewestEntries() {
        var skipped = emptyMap<String, Long>()
        for (i in 0 until 400) skipped = skipped + ("id$i" to t0 + i)
        var artists = emptyMap<String, PiterfyListenPolicy.ArtistState>()
        for (i in 0 until 300) artists = artists + ("ar$i" to PiterfyListenPolicy.ArtistState(1, t0 + i))
        val pruned = PiterfyListenPolicy.prune(State(skipped, artists), t0 + 1_000)
        assertEquals(300, pruned.skipped.size)
        assertEquals(200, pruned.artists.size)
        assertTrue("id399" in pruned.skipped && "id99" !in pruned.skipped)
        assertTrue("ar299" in pruned.artists && "ar99" !in pruned.artists)
    }

    @Test fun staleEntriesAreDropped() {
        val state = State(skipped = mapOf("old" to t0, "new" to t0 + 29 * day),
            artists = mapOf("oldA" to PiterfyListenPolicy.ArtistState(2, t0), "newA" to PiterfyListenPolicy.ArtistState(1, t0 + 20 * day)))
        val pruned = PiterfyListenPolicy.prune(state, t0 + 31 * day)
        assertEquals(setOf("new"), pruned.skipped.keys)
        assertEquals(setOf("newA"), pruned.artists.keys)
    }

    @Test fun encodeDecodeRoundTrips() {
        val state = State(
            skipped = mapOf("s1" to 100L, "s2" to 200L),
            artists = mapOf("daft punk" to PiterfyListenPolicy.ArtistState(2, 300L)),
            recommended = mapOf("r1" to 400L),
            outcomes = listOf(Outcome.SKIP, Outcome.COMPLETED, Outcome.NEITHER),
        )
        assertEquals(state, PiterfyListenPolicy.decode(PiterfyListenPolicy.encode(state)))
        assertEquals(State(), PiterfyListenPolicy.decode(PiterfyListenPolicy.encode(State())))
    }

    @Test fun decodeSurvivesGarbage() {
        assertEquals(State(), PiterfyListenPolicy.decode(null))
        assertEquals(State(), PiterfyListenPolicy.decode(""))
        val state = PiterfyListenPolicy.decode("śmieci\nS\tok\t10\nS\tzly\tnie-liczba\nA\tx\tabc\t1\nA\tbrak\nO\tSXC?\nZ\twhat\nR\t\t5\n")
        assertEquals(mapOf("ok" to 10L), state.skipped)
        assertTrue(state.artists.isEmpty())
        assertTrue(state.recommended.isEmpty())
        assertEquals(listOf(Outcome.SKIP, Outcome.COMPLETED), state.outcomes)
    }

    @Test fun tabsAndNewlinesInIdsCannotBreakTheFormat() {
        val state = State(skipped = mapOf("a\tb\nc" to 1L))
        val back = PiterfyListenPolicy.decode(PiterfyListenPolicy.encode(state))
        assertEquals(mapOf("a b c" to 1L), back.skipped)
    }

    @Test fun recordWithEmptyIdChangesNothing() {
        val state = State(skipped = mapOf("x" to t0))
        assertEquals(state, PiterfyListenPolicy.record(state, listen(id = "", played = 1_000), t0))
        assertFalse(PiterfyListenPolicy.skippedIds(state, t0).isEmpty())
    }
}
