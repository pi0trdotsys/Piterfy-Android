package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Cand
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Config
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Prepared
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Show
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Sources
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.STAGE_CONTINUE
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.STAGE_MIX
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.STAGE_PODCAST
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.STAGE_QUEUE
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.STAGE_STARRED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyOfflinePrepPlanTest {
    private val mb = PiterfyOfflinePrepPlan.MB
    private fun track(id: String, size: Long = 5 * mb) = Cand(id, size)
    private fun episode(id: String, played: Boolean = false, size: Long = 30 * mb) = Cand(id, size, podcast = true, played = played)
    private fun cfg(budgetMb: Long, max: Int = 40) = Config(budgetMb * mb, max)
    private val nothing: (String) -> Boolean = { false }

    @Test fun stagesComeInPriorityOrder() {
        val src = Sources(
            queue = listOf(track("q1"), track("q2")),
            continueItems = listOf(track("c1")),
            shows = listOf(Show("s1", 3, listOf(episode("e1"), episode("e2")))),
            mix = listOf(track("m1")),
            starred = listOf(track("f1")),
        )
        val plan = PiterfyOfflinePrepPlan.plan(src, emptyList(), nothing, cfg(2048))
        assertEquals(listOf("q1", "q2", "c1", "e1", "e2", "m1", "f1"), plan.picks.map { it.id })
        assertEquals(
            listOf(STAGE_QUEUE, STAGE_QUEUE, STAGE_CONTINUE, STAGE_PODCAST, STAGE_PODCAST, STAGE_MIX, STAGE_STARRED),
            plan.picks.map { it.stage },
        )
    }

    @Test fun queueIsLimitedToTheNextTracks() {
        val queue = (1..30).map { track("q$it") }
        val plan = PiterfyOfflinePrepPlan.plan(Sources(queue = queue), emptyList(), nothing, Config(2048 * mb, queueAhead = 15))
        assertEquals(15, plan.picks.size)
        assertEquals("q15", plan.picks.last().id)
    }

    @Test fun anIdAppearsOnlyOnceAndKeepsItsHighestStage() {
        val src = Sources(queue = listOf(track("a")), continueItems = listOf(track("a"), track("b")), starred = listOf(track("b")))
        val plan = PiterfyOfflinePrepPlan.plan(src, emptyList(), nothing, cfg(2048))
        assertEquals(listOf("a" to STAGE_QUEUE, "b" to STAGE_CONTINUE), plan.picks.map { it.id to it.stage })
    }

    @Test fun downloadedAndRequestedItemsAreSkipped() {
        val src = Sources(queue = listOf(track("have"), track("asked"), track("new")))
        val plan = PiterfyOfflinePrepPlan.plan(src, emptyList(), { it == "have" || it == "asked" }, cfg(2048))
        assertEquals(listOf("new"), plan.picks.map { it.id })
    }

    @Test fun playedEpisodesAreSkippedEverywhere() {
        val src = Sources(
            queue = listOf(episode("done", played = true)),
            continueItems = listOf(episode("heard", played = true), episode("started")),
            shows = listOf(Show("s", 1, listOf(episode("old", played = true), episode("e1"), episode("e2"), episode("e3")))),
        )
        val ids = PiterfyOfflinePrepPlan.plan(src, emptyList(), nothing, cfg(2048)).picks.map { it.id }
        assertEquals(listOf("started", "e1", "e2"), ids)   // dwa najnowsze nieodsłuchane odcinki audycji
    }

    @Test fun onlyTheMostListenedShowsCount() {
        val shows = (1..8).map { Show("s$it", it, listOf(episode("e$it"))) }
        val ids = PiterfyOfflinePrepPlan.plan(Sources(shows = shows), emptyList(), nothing, cfg(2048)).picks.map { it.id }
        assertEquals(listOf("e8", "e7", "e6", "e5", "e4"), ids)
    }

    @Test fun showRankingBreaksTiesByIdAndIgnoresEmptyShows() {
        val ranked = PiterfyOfflinePrepPlan.rankedShows(
            listOf(Show("b", 2, listOf(episode("x"))), Show("a", 2, listOf(episode("y"))), Show("z", 9, emptyList())),
        )
        assertEquals(listOf("a", "b"), ranked.map { it.id })
    }

    @Test fun runIsCappedAtTheMaximumNumberOfItems() {
        val src = Sources(queue = (1..15).map { track("q$it") }, mix = (1..20).map { track("m$it") })
        val plan = PiterfyOfflinePrepPlan.plan(src, emptyList(), nothing, cfg(8192, max = 20))
        assertEquals(20, plan.picks.size)
    }

    @Test fun anItemBiggerThanTheWholeBudgetIsSkipped() {
        val src = Sources(queue = listOf(track("huge", 600 * mb), track("ok")))
        val plan = PiterfyOfflinePrepPlan.plan(src, emptyList(), nothing, cfg(512))
        assertEquals(listOf("ok"), plan.picks.map { it.id })
        assertEquals(1, plan.skippedForBudget)
    }

    @Test fun budgetStopsLowerPriorityItemsWithoutEvictingProtectedOnes() {
        // 100 MB limitu, 20 MB już przygotowane (chronione, bo to kolejka), potem 5 utworów po 30 MB
        val prepared = listOf(Prepared("q0", 1, 20 * mb))
        val src = Sources(queue = listOf(track("q0", 20 * mb)) + (1..5).map { track("q$it", 30 * mb) })
        val plan = PiterfyOfflinePrepPlan.plan(src, prepared, { it == "q0" }, cfg(100))
        assertEquals(listOf("q1", "q2"), plan.picks.map { it.id })       // 20 + 30 + 30 = 80; trzeci (110 MB) się nie mieści
        assertTrue(plan.evict.isEmpty())
        assertEquals(3, plan.skippedForBudget)
    }

    @Test fun oldestUnprotectedPreparedFilesAreEvictedForHigherPriorityItems() {
        val prepared = listOf(Prepared("old1", 10, 40 * mb), Prepared("old2", 20, 40 * mb), Prepared("keep", 5, 10 * mb))
        val src = Sources(queue = listOf(track("keep", 10 * mb), track("next", 60 * mb)))
        val plan = PiterfyOfflinePrepPlan.plan(src, prepared, { it == "keep" }, cfg(100))
        // 90 MB zajęte, potrzeba 60 MB przy 100 MB limitu: trzeba zwolnić 50 MB → oba stare pliki (najstarszy pierwszy)
        assertEquals(listOf("next"), plan.picks.map { it.id })
        assertEquals(listOf("old1", "old2"), plan.evict)
        assertFalse("keep" in plan.evict)
        assertEquals(10 * mb + 60 * mb, plan.usedAfter)
    }

    @Test fun nothingIsEvictedWhenEvictingWouldNotHelp() {
        val prepared = listOf(Prepared("old", 1, 10 * mb), Prepared("q", 2, 80 * mb))
        val src = Sources(queue = listOf(track("q", 80 * mb), track("big", 95 * mb)))
        val plan = PiterfyOfflinePrepPlan.plan(src, prepared, { it == "q" }, cfg(100))
        assertTrue(plan.picks.isEmpty())
        assertTrue(plan.evict.isEmpty())     // po usunięciu „old” nadal 80 + 95 > 100, więc nic nie ruszamy
        assertEquals(1, plan.skippedForBudget)
    }

    @Test fun starredNeedsPlentyOfFreeSpaceAndNeverEvicts() {
        val tight = PiterfyOfflinePrepPlan.plan(
            Sources(queue = listOf(track("q", 60 * mb)), starred = listOf(track("f", 30 * mb))),
            emptyList(), nothing, cfg(100),
        )
        assertEquals(listOf("q"), tight.picks.map { it.id })                 // po q zostaje 40 MB, po f tylko 10 MB (< 25 %)
        val roomy = PiterfyOfflinePrepPlan.plan(
            Sources(queue = listOf(track("q", 40 * mb)), starred = listOf(track("f", 30 * mb))),
            emptyList(), nothing, cfg(100),
        )
        assertEquals(listOf("q", "f"), roomy.picks.map { it.id })            // po obu zostaje 30 MB (≥ 25 %)
        val prepared = listOf(Prepared("old", 1, 50 * mb))
        val noEvict = PiterfyOfflinePrepPlan.plan(Sources(starred = listOf(track("f", 40 * mb))), prepared, nothing, cfg(100))
        assertTrue(noEvict.picks.isEmpty())
        assertTrue(noEvict.evict.isEmpty())
    }

    @Test fun loweringTheBudgetTrimsTheOldestUnprotectedFiles() {
        val prepared = listOf(Prepared("a", 1, 60 * mb), Prepared("b", 2, 60 * mb), Prepared("c", 3, 60 * mb))
        val plan = PiterfyOfflinePrepPlan.plan(Sources(), prepared, nothing, cfg(100))
        assertEquals(listOf("a", "b"), plan.evict)          // zostaje 60 MB ≤ 100 MB
        assertEquals(60 * mb, plan.usedAfter)
    }

    @Test fun loweringTheBudgetLeavesProtectedFilesAlone() {
        val prepared = listOf(Prepared("a", 1, 60 * mb), Prepared("b", 2, 60 * mb))
        val plan = PiterfyOfflinePrepPlan.plan(Sources(queue = listOf(track("a", 60 * mb), track("b", 60 * mb))), prepared, { true }, cfg(100))
        assertTrue(plan.evict.isEmpty())
    }

    @Test fun reconcileDropsOnlyVanishedFilesAfterTheGracePeriod() {
        val now = 10 * PiterfyOfflinePrepPlan.GRACE_MS
        val prepared = listOf(
            Prepared("here", now - 5 * PiterfyOfflinePrepPlan.GRACE_MS, mb),
            Prepared("asked", now - 5 * PiterfyOfflinePrepPlan.GRACE_MS, mb),
            Prepared("fresh", now - 1000, mb),
            Prepared("gone", now - 5 * PiterfyOfflinePrepPlan.GRACE_MS, mb),
        )
        val r = PiterfyOfflinePrepPlan.reconcile(prepared, { it == "here" }, { it == "asked" }, now)
        assertEquals(listOf("here", "asked", "fresh"), r.kept.map { it.id })
        assertEquals(listOf("gone"), r.dropped)
    }

    @Test fun estimateUsesSizeThenBitrateThenDurationThenDefaults() {
        assertEquals(7L, PiterfyOfflinePrepPlan.estimateBytes(7L, 200, 320, false))
        assertEquals(200L * 320 * 125, PiterfyOfflinePrepPlan.estimateBytes(null, 200, 320, false))
        assertEquals(200L * 16_000, PiterfyOfflinePrepPlan.estimateBytes(0L, 200, null, false))
        assertEquals(PiterfyOfflinePrepPlan.TRACK_BYTES, PiterfyOfflinePrepPlan.estimateBytes(null, null, null, false))
        assertEquals(PiterfyOfflinePrepPlan.EPISODE_BYTES, PiterfyOfflinePrepPlan.estimateBytes(null, 0, 0, true))
    }

    @Test fun indexRoundTripsAndSurvivesGarbage() {
        val items = listOf(Prepared("a", 1, 100), Prepared("b|c", 2, 200))
        assertEquals(items, PiterfyOfflinePrepPlan.decode(PiterfyOfflinePrepPlan.encode(items)))
        assertEquals(emptyList<Prepared>(), PiterfyOfflinePrepPlan.decode(null))
        assertEquals(emptyList<Prepared>(), PiterfyOfflinePrepPlan.decode(""))
        assertEquals(listOf(Prepared("ok", 5, 6)), PiterfyOfflinePrepPlan.decode("zepsuty\nx\ty\tz\n\t1\t2\nok\t5\t6\n-1"))
    }

    @Test fun addingReplacesAndCapsTheIndex() {
        val base = listOf(Prepared("a", 1, 10), Prepared("b", 2, 10))
        val merged = PiterfyOfflinePrepPlan.withAdded(base, listOf(Prepared("a", 9, 12), Prepared("c", 5, 10)))
        assertEquals(listOf("b", "c", "a"), merged.map { it.id })
        assertEquals(12L, merged.last().bytes)
        val capped = PiterfyOfflinePrepPlan.withAdded(base, listOf(Prepared("c", 5, 10)), max = 2)
        assertEquals(listOf("b", "c"), capped.map { it.id })            // zostają dwa najnowsze
        assertEquals(listOf("b"), PiterfyOfflinePrepPlan.without(base, listOf("a")).map { it.id })
    }

    @Test fun featuredMixesFollowTheHour() {
        assertEquals(listOf("Poranek", "W drodze"), PiterfyOfflinePrepPlan.featuredMixes(7))
        assertEquals(listOf("Skupienie", "W drodze"), PiterfyOfflinePrepPlan.featuredMixes(12))
        assertEquals(listOf("W drodze", "Wieczór"), PiterfyOfflinePrepPlan.featuredMixes(17))
        assertEquals(listOf("Wieczór", "Skupienie"), PiterfyOfflinePrepPlan.featuredMixes(22))
        assertEquals(listOf("Wieczór", "Skupienie"), PiterfyOfflinePrepPlan.featuredMixes(3))
        assertEquals(listOf("Wieczór", "Skupienie"), PiterfyOfflinePrepPlan.featuredMixes(99))   // poza zakresem: jak noc
    }

    @Test fun budgetSettingNormalisesToAllowedValues() {
        assertEquals(512, PiterfyOfflinePrepPlan.normalizeBudgetMb(0))
        assertEquals(512, PiterfyOfflinePrepPlan.normalizeBudgetMb(300))
        assertEquals(8192, PiterfyOfflinePrepPlan.normalizeBudgetMb(100_000))
        assertEquals(1024, PiterfyOfflinePrepPlan.normalizeBudgetMb(1000))
        assertEquals(2048L * mb, PiterfyOfflinePrepPlan.budgetBytes(2048))
    }
}
