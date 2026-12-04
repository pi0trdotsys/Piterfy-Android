package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyMorningBriefPlan.Candidate
import com.eddyizm.tempus.util.PiterfyMorningBriefPlan.Settings
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyMorningBriefPlanTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun ep(
        id: String,
        show: String? = "a:s1",
        minutes: Int = 20,
        agoHours: Long = 5,
        ready: Boolean = true,
        progress: Progress = Progress.NONE,
    ) = Candidate(id, show, "Odcinek $id", now - agoHours * hour, minutes * 60, ready, progress)

    private fun plan(
        list: List<Candidate>,
        favorites: Set<String> = emptySet(),
        settings: Settings = Settings(favoritesOnly = false, onePerShow = false, limitMin = 0),
    ) = PiterfyMorningBriefPlan.plan(list, favorites, settings, now)

    private fun ids(b: PiterfyMorningBriefPlan.Brief) = b.items.map { it.id }

    @Test fun shortestEpisodesComeFirst() {
        val brief = plan(listOf(ep("long", minutes = 60), ep("short", show = "a:s2", minutes = 10), ep("mid", show = "a:s3", minutes = 30)))
        assertEquals(listOf("short", "mid", "long"), ids(brief))
        assertEquals(100 * 60, brief.totalSec)
        assertEquals(100, brief.minutes)
    }

    @Test fun equalLengthsPreferTheNewerEpisodeThenTheId() {
        val brief = plan(listOf(
            ep("b", show = "a:s2", agoHours = 10), ep("a", show = "a:s1", agoHours = 10), ep("c", show = "a:s3", agoHours = 2),
        ))
        assertEquals(listOf("c", "a", "b"), ids(brief))
    }

    @Test fun onePerShowKeepsTheNewestAndSkipsTheOlderOnes() {
        val brief = plan(
            listOf(ep("old", minutes = 15, agoHours = 40), ep("new", minutes = 25, agoHours = 3), ep("other", show = "a:s2", minutes = 10)),
            settings = Settings(favoritesOnly = false, onePerShow = true, limitMin = 0),
        )
        assertEquals(listOf("other", "new"), ids(brief))
    }

    @Test fun onePerShowFallsBackToAnOlderEpisodeThatFitsTheLimit() {
        val brief = plan(
            listOf(ep("new", minutes = 90, agoHours = 3), ep("old", minutes = 25, agoHours = 30)),
            settings = Settings(favoritesOnly = false, onePerShow = true, limitMin = 45),
        )
        assertEquals(listOf("old"), ids(brief))
    }

    @Test fun anEpisodeThatDoesNotFitTheRemainingTimeIsSkipped() {
        val brief = plan(
            listOf(ep("a", show = "a:s1", minutes = 20), ep("b", show = "a:s2", minutes = 20), ep("c", show = "a:s3", minutes = 20)),
            settings = Settings(favoritesOnly = false, onePerShow = true, limitMin = 45),
        )
        assertEquals(listOf("a", "b"), ids(brief))
        assertEquals(40, brief.minutes)
    }

    @Test fun anEpisodeLongerThanTheLimitAloneGivesNoBrief() {
        val brief = plan(listOf(ep("huge", minutes = 120)), settings = Settings(favoritesOnly = false, onePerShow = true, limitMin = 30))
        assertTrue(brief.isEmpty)
        assertEquals(0, brief.minutes)
    }

    @Test fun unlimitedLimitTakesEverything() {
        val brief = plan(listOf(ep("a", minutes = 90), ep("b", show = "a:s2", minutes = 120)))
        assertEquals(2, brief.count)
    }

    @Test fun onlyFavoriteShowsWhenAskedAndKnown() {
        val list = listOf(ep("fav", show = "a:s1"), ep("other", show = "a:s2"), ep("nokey", show = null))
        val brief = plan(list, favorites = setOf("a:s1"), settings = Settings(favoritesOnly = true, onePerShow = false, limitMin = 0))
        assertEquals(listOf("fav"), ids(brief))
        assertFalse(brief.usedAllShows)
    }

    @Test fun withoutKnownFavoritesEveryShowIsUsedAndFlagged() {
        val list = listOf(ep("a", show = "a:s1"), ep("b", show = "a:s2"))
        val brief = plan(list, favorites = emptySet(), settings = Settings(favoritesOnly = true, onePerShow = false, limitMin = 0))
        assertEquals(2, brief.count)
        assertTrue(brief.usedAllShows)
    }

    @Test fun allShowsSwitchIgnoresFavorites() {
        val list = listOf(ep("fav", show = "a:s1"), ep("other", show = "a:s2"))
        val brief = plan(list, favorites = setOf("a:s1"), settings = Settings(favoritesOnly = false, onePerShow = false, limitMin = 0))
        assertEquals(2, brief.count)
        assertFalse(brief.usedAllShows)
    }

    @Test fun onlyRecentEpisodesWithinTheWindowCount() {
        val list = listOf(ep("fresh", agoHours = 70), ep("stale", show = "a:s2", agoHours = 80))
        assertEquals(listOf("fresh"), ids(plan(list)))                          // okno 3 dni = 72 h
        val wider = PiterfyMorningBriefPlan.plan(list, emptySet(), Settings(favoritesOnly = false, onePerShow = false, limitMin = 0, days = 4), now)
        assertEquals(2, wider.count)
    }

    @Test fun windowBoundaryIsInclusive() {
        assertTrue(PiterfyMorningBriefPlan.eligible(ep("edge", agoHours = 72), now, 3))
        assertFalse(PiterfyMorningBriefPlan.eligible(ep("late", agoHours = 73), now, 3))
    }

    @Test fun finishedStartedOrNotReadyEpisodesDropOut() {
        val list = listOf(
            ep("done", progress = Progress(0, 0, true)),
            ep("almost", show = "a:s2", progress = Progress(19 * 60_000L, 20 * 60_000L, false)),      // 95%
            ep("notready", show = "a:s3", ready = false),
            ep("ok", show = "a:s4"),
        )
        assertEquals(listOf("ok"), ids(plan(list)))
    }

    @Test fun startedEpisodesResumeAndCountOnlyTheRemainingTime() {
        val started = ep("started", show = "a:s2", minutes = 60, progress = Progress(40 * 60_000L, 60 * 60_000L, false))
        val brief = plan(listOf(started, ep("fresh", minutes = 30)))
        assertEquals(listOf("started", "fresh"), ids(brief))           // zostało 20 min wobec 30 min
        assertEquals(40 * 60_000L, brief.items[0].resumeMs)
        assertEquals(20 * 60, brief.items[0].remainingSec)
        assertEquals(0L, brief.items[1].resumeMs)
        assertEquals(50, brief.minutes)
    }

    @Test fun anAccidentalTapIsNotAResume() {
        val c = ep("tap", progress = Progress(4_000L, 20 * 60_000L, false))
        assertEquals(0L, PiterfyMorningBriefPlan.resumeMs(c))
        assertEquals(20 * 60, PiterfyMorningBriefPlan.remainingSec(c))
    }

    @Test fun durationComesFromTheLibraryWhenTheEpisodeDoesNotKnowIt() {
        val c = Candidate("x", "a:s1", "x", now - hour, 0, true, Progress(0L, 15 * 60_000L, false))
        assertEquals(15 * 60, PiterfyMorningBriefPlan.durationSec(c))
        assertEquals(listOf("x"), ids(plan(listOf(c))))
    }

    @Test fun episodesWithoutAnyKnownLengthAreSkipped() {
        assertTrue(plan(listOf(Candidate("x", "a:s1", "x", now - hour, 0, true))).isEmpty)
    }

    @Test fun episodesWithoutADateOrFromTheFutureAreSkipped() {
        assertTrue(plan(listOf(Candidate("nodate", "a:s1", "x", 0L, 600, true))).isEmpty)
        assertTrue(plan(listOf(Candidate("future", "a:s1", "x", now + 3 * day, 600, true))).isEmpty)
    }

    @Test fun duplicatesByIdAreCountedOnce() {
        val brief = plan(listOf(ep("a"), ep("a")))
        assertEquals(1, brief.count)
    }

    @Test fun showsWithoutAKeyAreEachTheirOwnShowForOnePerShow() {
        val list = listOf(ep("x", show = null, minutes = 10), ep("y", show = null, minutes = 12))
        val brief = plan(list, settings = Settings(favoritesOnly = false, onePerShow = true, limitMin = 0))
        assertEquals(listOf("x", "y"), ids(brief))
    }

    @Test fun theResultDoesNotDependOnTheInputOrder() {
        val list = listOf(ep("a", show = "a:s1", minutes = 20), ep("b", show = "a:s2", minutes = 10), ep("c", show = "a:s3", minutes = 20, agoHours = 1))
        assertEquals(ids(plan(list)), ids(plan(list.reversed())))
    }

    @Test fun limitsAreNormalized() {
        assertEquals(45, PiterfyMorningBriefPlan.normalizeLimit(999))
        assertEquals(0, PiterfyMorningBriefPlan.normalizeLimit(0))
        assertEquals(20, PiterfyMorningBriefPlan.normalizeLimit(20))
        assertEquals(listOf(20, 30, 45, 60, 0), PiterfyMorningBriefPlan.LIMITS_MIN)
    }

    @Test fun minutesRoundUpAndAreAtLeastOne() {
        val brief = plan(listOf(Candidate("tiny", "a:s1", "x", now - hour, 20, true)))
        assertEquals(1, brief.minutes)
        val two = plan(listOf(Candidate("a", "a:s1", "a", now - hour, 61, true)))
        assertEquals(2, two.minutes)
    }
}
