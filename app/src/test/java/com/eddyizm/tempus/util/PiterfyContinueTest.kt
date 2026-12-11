package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyContinue.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyContinueTest {
    private fun point(id: String, position: Long, duration: Long, podcast: Boolean = true, at: Long = 1, completed: Boolean = false) =
        Point(id, position, duration, podcast, at, completed)

    @Test fun finishedFollowsTheServerRule() {
        // duży odcinek: liczy się 15 s, mały: 5%
        assertTrue(PiterfyContinue.finished(3_585_000, 3_600_000))    // dokładnie 15 s do końca
        assertFalse(PiterfyContinue.finished(3_584_000, 3_600_000))
        assertTrue(PiterfyContinue.finished(190_000, 200_000))        // 5% z 200 s = 10 s
        assertFalse(PiterfyContinue.finished(189_000, 200_000))
        assertTrue(PiterfyContinue.finished(250_000, 200_000))        // pozycja za końcem
    }

    @Test fun unknownDurationIsNeverFinished() {
        assertFalse(PiterfyContinue.finished(500_000, 0))
        assertFalse(PiterfyContinue.finished(0, -1))
    }

    @Test fun theConstantsMatchTheServer() {
        // library_core.py: remaining <= min(15000, duration * .05); zmiana tu wymaga zmiany tam i w continue-core.js
        assertEquals(15_000L, PiterfyContinue.FINISHED_TAIL_MS)
        assertEquals(0.05, PiterfyContinue.FINISHED_TAIL_FRACTION, 1e-12)
        assertEquals(10_000L, PiterfyContinue.MIN_RESUME_MS)
        assertEquals(PiterfyContinue.MIN_RESUME_MS, PiterfyPodcastLibrary.MIN_SHOWN_MS)
    }

    @Test fun shortListensAreNotResumePoints() {
        assertFalse(PiterfyContinue.isResumable(point("a", 9_999, 600_000)))
        assertTrue(PiterfyContinue.isResumable(point("b", 10_000, 600_000)))
    }

    @Test fun finishedEpisodeDisappearsFromTheList() {
        val points = listOf(point("done", 3_590_000, 3_600_000, at = 9), point("mid", 600_000, 3_600_000, at = 5))
        assertEquals(listOf("mid"), PiterfyContinue.select(points).map { it.id })
    }

    @Test fun episodeCompletedInTheLibraryNeverComesBack() {
        val points = listOf(point("played", 600_000, 3_600_000, at = 9, completed = true), point("open", 600_000, 3_600_000, at = 5))
        assertEquals(listOf("open"), PiterfyContinue.select(points).map { it.id })
    }

    @Test fun newestFirstAndCapped() {
        val points = (1..30).map { point("p$it", 60_000, 600_000, at = it.toLong()) }
        val picked = PiterfyContinue.select(points)
        assertEquals(PiterfyContinue.DEFAULT_LIMIT, picked.size)
        assertEquals("p30", picked.first().id)
        assertEquals("p11", picked.last().id)
        assertEquals(3, PiterfyContinue.select(points, limit = 3).size)
        assertTrue(PiterfyContinue.select(points, limit = 0).isEmpty())
    }

    @Test fun filtersByType() {
        val points = listOf(point("ep", 60_000, 600_000, podcast = true, at = 2), point("song", 60_000, 300_000, podcast = false, at = 1))
        assertEquals(listOf("ep"), PiterfyContinue.select(points, podcast = true).map { it.id })
        assertEquals(listOf("song"), PiterfyContinue.select(points, podcast = false).map { it.id })
        assertEquals(listOf("ep", "song"), PiterfyContinue.select(points).map { it.id })
    }

    @Test fun startPositionIsZeroUnlessWorthResuming() {
        assertEquals(0L, PiterfyContinue.startPositionMs(3_000, 600_000))
        assertEquals(0L, PiterfyContinue.startPositionMs(9_999, 0))
        assertEquals(300_000L, PiterfyContinue.startPositionMs(300_000, 600_000))
        assertEquals(0L, PiterfyContinue.startPositionMs(590_000, 600_000))     // do końca 10 s ≤ 15 s
        assertEquals(120_000L, PiterfyContinue.startPositionMs(120_000, 0))     // nieznana długość
    }

    @Test fun theOldFiveSecondRuleIsGone() {
        // sprzed zmiany ekran główny wznawiał od 5 s, a lista odcinków od 10 s; teraz wszędzie 10 s
        assertTrue(PiterfyContinue.select(listOf(point("x", 7_000, 600_000))).isEmpty())
        val pick = PiterfyHomePlan.pickResume(listOf(PiterfyHomePlan.Resume("x", 7_000, 600_000, true, 1)))
        assertEquals(null, pick.primary)
    }

    @Test fun homePlanUsesTheSameRule() {
        val pick = PiterfyHomePlan.pickResume(listOf(
            PiterfyHomePlan.Resume("fin", 3_590_000, 3_600_000, true, 9),       // koniec: pominięty
            PiterfyHomePlan.Resume("ep", 600_000, 3_600_000, true, 5),
            PiterfyHomePlan.Resume("song", 60_000, 300_000, false, 4),
        ))
        assertEquals("ep", pick.primary?.id)
        assertEquals("song", pick.secondary?.id)
    }
}
