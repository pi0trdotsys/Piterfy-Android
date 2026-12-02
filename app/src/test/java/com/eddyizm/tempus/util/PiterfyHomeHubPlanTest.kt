package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyHomePlan.Episode
import com.eddyizm.tempus.util.PiterfyHomePlan.Hub
import com.eddyizm.tempus.util.PiterfyHomePlan.Resume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyHomeHubPlanTest {
    private fun resume(id: String, pos: Long, dur: Long, podcast: Boolean, at: Long) = Resume(id, pos, dur, podcast, at)

    // ── układ ──

    @Test fun defaultOrderIsFixed() {
        assertEquals(listOf(Hub.CONTINUE, Hub.NEW_EPISODES, Hub.MIX_OF_DAY, Hub.DISCOVERIES, Hub.MORE), PiterfyHomePlan.defaultHub().order)
    }

    @Test fun layoutRoundTrips() {
        val layout = PiterfyHomePlan.toggle(PiterfyHomePlan.move(PiterfyHomePlan.defaultHub(), Hub.DISCOVERIES, -2), Hub.NEW_EPISODES)
        assertEquals(layout, PiterfyHomePlan.decodeHub(PiterfyHomePlan.encodeHub(layout)))
    }

    @Test fun decodeToleratesGarbageDuplicatesAndMissingKeys() {
        val layout = PiterfyHomePlan.decodeHub("mix, nope ,!mix,continue")
        assertEquals(listOf(Hub.MIX_OF_DAY, Hub.CONTINUE, Hub.NEW_EPISODES, Hub.DISCOVERIES, Hub.MORE), layout.order)
        assertTrue(layout.hidden.isEmpty())                     // powtórzona sekcja liczy się raz (pierwszy zapis)
        assertEquals(PiterfyHomePlan.defaultHub(), PiterfyHomePlan.decodeHub(null))
        assertEquals(PiterfyHomePlan.defaultHub(), PiterfyHomePlan.decodeHub(""))
    }

    @Test fun moveStaysInsideTheList() {
        val layout = PiterfyHomePlan.defaultHub()
        assertEquals(layout, PiterfyHomePlan.move(layout, Hub.CONTINUE, -1))
        assertEquals(layout, PiterfyHomePlan.move(layout, Hub.MORE, 1))
        assertEquals(Hub.NEW_EPISODES, PiterfyHomePlan.move(layout, Hub.CONTINUE, 1).order.first())
    }

    @Test fun emptySectionsAndHiddenSectionsDisappear() {
        val layout = PiterfyHomePlan.toggle(PiterfyHomePlan.defaultHub(), Hub.MIX_OF_DAY)
        val shown = PiterfyHomePlan.visibleHub(layout) { it == Hub.CONTINUE || it == Hub.MIX_OF_DAY }
        assertEquals(listOf(Hub.CONTINUE, Hub.MORE), shown)      // mix ukryty, reszta pusta; MORE zostaje
        val hiddenMore = PiterfyHomePlan.toggle(layout, Hub.MORE)
        assertEquals(listOf(Hub.CONTINUE), PiterfyHomePlan.visibleHub(hiddenMore) { it == Hub.CONTINUE })
    }

    // ── wznowienie ──

    @Test fun newestResumeIsPrimaryAndTheOtherKindIsSecondary() {
        val pick = PiterfyHomePlan.pickResume(listOf(
            resume("album-1", 60_000, 200_000, false, 100),
            resume("ep-1", 600_000, 3_600_000, true, 300),
            resume("ep-2", 900_000, 3_600_000, true, 200),
            resume("album-2", 30_000, 180_000, false, 250),
        ))
        assertEquals("ep-1", pick.primary?.id)
        assertEquals("album-2", pick.secondary?.id)             // najświeższy przeciwnego rodzaju, nie drugi odcinek
    }

    @Test fun shortAndFinishedPointsAreSkipped() {
        val pick = PiterfyHomePlan.pickResume(listOf(
            resume("a", 2_000, 200_000, false, 500),               // za krótko
            resume("b", 195_000, 200_000, false, 400),             // 97,5%: prawie skończony
            resume("c", 50_000, 0, true, 100),                     // nieznana długość nie wyklucza
        ))
        assertEquals("c", pick.primary?.id)
        assertNull(pick.secondary)
    }

    @Test fun noUsablePointsGivesNothing() {
        val pick = PiterfyHomePlan.pickResume(emptyList())
        assertNull(pick.primary)
        assertNull(pick.secondary)
    }

    // ── miks dnia ──

    @Test fun firstMixIsFeaturedAndTheRestAreChips() {
        assertEquals(Pair(0, listOf(1, 2)), PiterfyHomePlan.featuredMix(listOf("Poranek", "Chill Mix", "Dark Mix")))
        assertEquals(Pair(0, emptyList<Int>()), PiterfyHomePlan.featuredMix(listOf("Poranek")))
        assertEquals(Pair<Int?, List<Int>>(null, emptyList()), PiterfyHomePlan.featuredMix(emptyList()))
    }

    // ── szerokość ──

    @Test fun columnsFollowTheWidth() {
        assertEquals(1, PiterfyHomePlan.columns(360, false))
        assertEquals(1, PiterfyHomePlan.columns(411, false))
        assertEquals(2, PiterfyHomePlan.columns(700, false))
        assertEquals(3, PiterfyHomePlan.columns(900, false))
        assertEquals(2, PiterfyHomePlan.columns(800, true))
        assertEquals(2, PiterfyHomePlan.columns(520, true))     // telefon w poziomie
        assertEquals(1, PiterfyHomePlan.columns(400, true))
        assertEquals(8, PiterfyHomePlan.episodeLimit(1))
        assertEquals(6, PiterfyHomePlan.episodeLimit(2))
        assertEquals(9, PiterfyHomePlan.episodeLimit(3))
    }

    // ── nowe odcinki ──

    private fun ep(id: String, show: String?, at: Long, ready: Boolean = true, done: Boolean = false) = Episode(id, show, at, ready, done)

    @Test fun favoriteShowsComeFirstThenNewest() {
        val picked = PiterfyHomePlan.pickEpisodes(listOf(
            ep("e1", "Raport", 100), ep("e2", "Inny", 500), ep("e3", "Raport", 300), ep("e4", "Trzeci", 400),
        ), setOf("Raport"), 10)
        assertEquals(listOf("e3", "e1", "e2", "e4"), picked.map { it.id })
    }

    @Test fun notReadyAndFinishedEpisodesAreDropped() {
        val picked = PiterfyHomePlan.pickEpisodes(listOf(
            ep("a", "X", 1, ready = false), ep("b", "X", 2, done = true), ep("c", "X", 3), ep("d", null, 4),
        ), setOf("X"), 10)
        assertEquals(listOf("c", "d"), picked.map { it.id })
        assertFalse(picked.any { it.id == "a" || it.id == "b" })
    }

    @Test fun episodeListRespectsTheLimit() {
        val many = (1..20).map { ep("e$it", "S", it.toLong()) }
        assertEquals(6, PiterfyHomePlan.pickEpisodes(many, setOf("S"), 6).size)
        assertEquals("e20", PiterfyHomePlan.pickEpisodes(many, setOf("S"), 6).first().id)
    }
}
