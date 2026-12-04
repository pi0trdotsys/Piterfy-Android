package com.eddyizm.tempus.util

import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyStatePlan.Action
import com.eddyizm.tempus.util.PiterfyStatePlan.Kind
import com.eddyizm.tempus.util.PiterfyStatePlan.Narrowing
import com.eddyizm.tempus.util.PiterfyStatePlan.Screen
import com.eddyizm.tempus.util.PiterfyStatePlan.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyStatePlanTest {
    private fun failure(source: PiterfyErrorExplainer.Source = PiterfyErrorExplainer.Source.LIST, status: Int? = null, online: Boolean = true) =
        PiterfyErrorExplainer.explain(PiterfyErrorExplainer.Failure(source, httpStatus = status, online = online))

    @Test fun contentNeverGetsCoveredByAState() {
        // błąd odświeżania albo ładowanie nad istniejącą treścią nie zasłaniają listy
        val spec = PiterfyStatePlan.decide(true, true, failure(status = 503), false, Screen.SEARCH)
        assertEquals(Kind.CONTENT, spec.kind)
        assertFalse(spec.visible)
    }

    @Test fun loadingOnlyWithoutContentAndWithoutFailure() {
        val spec = PiterfyStatePlan.decide(false, true, null, true, Screen.PLAYLISTS)
        assertEquals(Kind.LOADING, spec.kind)
        assertEquals(Action.NONE, spec.action)
        assertTrue(spec.visible)
    }

    @Test fun emptyUsesTheScreensOwnTextAndAction() {
        val search = PiterfyStatePlan.decide(false, false, null, true, Screen.SEARCH)
        assertEquals(Kind.EMPTY, search.kind)
        assertEquals(R.string.piterfy_state_search_title, search.title)
        assertEquals(Action.CLEAR_SEARCH, search.action)
        val downloads = PiterfyStatePlan.decide(false, false, null, true, Screen.DOWNLOADS)
        assertEquals(R.string.piterfy_state_downloads_title, downloads.title)
        assertEquals(Action.BROWSE_LIBRARY, downloads.action)
        val queue = PiterfyStatePlan.decide(false, false, null, true, Screen.QUEUE)
        assertEquals(Action.NONE, queue.action)
    }

    @Test fun everyScreenHasItsOwnEmptyTexts() {
        val titles = Screen.values().map { it.emptyTitle }
        assertEquals("tytuły pustych stanów muszą się różnić", titles.size, titles.toSet().size)
        val messages = Screen.values().map { it.emptyMessage }
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test fun noNetworkOnAScreenThatNeedsItIsOffline() {
        val spec = PiterfyStatePlan.decide(false, false, null, false, Screen.ALBUM)
        assertEquals(Kind.OFFLINE, spec.kind)
        assertEquals(Tone.WARNING, spec.tone)
        assertEquals(Action.RETRY, spec.action)
        assertEquals(R.string.piterfy_err_offline_title, spec.title)
    }

    @Test fun localScreensStayEmptyOfflineToo() {
        // pobrane, kolejka i historia nie potrzebują sieci: „pusto” zostaje „pusto”
        for (screen in listOf(Screen.DOWNLOADS, Screen.QUEUE, Screen.HISTORY)) {
            assertEquals(screen.name, Kind.EMPTY, PiterfyStatePlan.decide(false, false, null, false, screen).kind)
        }
    }

    @Test fun networkFailureBecomesOfflineWithRetry() {
        val spec = PiterfyStatePlan.decide(false, false, failure(online = false), false, Screen.SEARCH)
        assertEquals(Kind.OFFLINE, spec.kind)
        assertEquals(Action.RETRY, spec.action)
    }

    @Test fun otherFailuresUseTheExplainerTextAndCode() {
        val why = failure(status = 503)
        val spec = PiterfyStatePlan.decide(false, false, why, true, Screen.PLAYLISTS)
        assertEquals(Kind.ERROR, spec.kind)
        assertEquals(Tone.ERROR, spec.tone)
        assertEquals(why.titleRes, spec.title)
        assertEquals(why.hintRes, spec.message)
        assertEquals(why.code, spec.code)
        assertEquals(PiterfyStatePlan.actionOf(why.action), spec.action)
    }

    @Test fun failureWinsOverLoadingFlag() {
        // ładowanie, które już się nie udało, nie może zostać szkieletem
        val spec = PiterfyStatePlan.decide(false, true, failure(status = 500), true, Screen.SEARCH)
        assertEquals(Kind.ERROR, spec.kind)
    }

    @Test fun everyExplainerActionHasAStateAction() {
        for (a in PiterfyErrorExplainer.Action.values()) {
            val mapped = PiterfyStatePlan.actionOf(a)
            assertEquals(a == PiterfyErrorExplainer.Action.NONE, mapped == Action.NONE)
            if (a != PiterfyErrorExplainer.Action.NONE) assertEquals(a.labelRes, mapped.labelRes)
        }
    }

    @Test fun onlyVisibleStatesNeedAnIllustrationAndTitle() {
        for (screen in Screen.values()) {
            val empty = PiterfyStatePlan.decide(false, false, null, true, screen)
            assertNotEquals(0, empty.icon)
            assertNotEquals(0, empty.title)
            assertNotEquals(0, empty.message)
        }
        val content = PiterfyStatePlan.decide(true, false, null, true, Screen.QUEUE)
        assertEquals(0, content.title)
        assertNull(content.code)
    }

    @Test fun actionsWithoutALabelAreOnlyNone() {
        for (a in Action.values()) assertEquals(a == Action.NONE, a.labelRes == 0)
    }

    // ── zawężenie filtrami i szukaniem (strona główna, podcasty, biblioteka, ustawienia) ──

    @Test fun narrowingIsDerivedFromFiltersAndSearch() {
        assertEquals(Narrowing.NONE, Narrowing.of(false, false))
        assertEquals(Narrowing.FILTERS, Narrowing.of(true, false))
        assertEquals(Narrowing.SEARCH, Narrowing.of(false, true))
        assertEquals(Narrowing.BOTH, Narrowing.of(true, true))
        assertFalse(Narrowing.NONE.active)
        assertTrue(Narrowing.FILTERS.active && Narrowing.SEARCH.active && Narrowing.BOTH.active)
    }

    @Test fun filterWithoutResultsOffersClearFiltersAndIsNotTheScreensOwnEmpty() {
        val spec = PiterfyStatePlan.decideNarrowed(false, false, null, true, Screen.LIBRARY_ALBUMS, Narrowing.FILTERS, 0)
        assertEquals(Kind.EMPTY, spec.kind)
        assertEquals(Action.CLEAR_FILTERS, spec.action)
        assertEquals(R.string.piterfy_state_filtered_title, spec.title)
        assertEquals(R.string.piterfy_state_filtered_message, spec.message)
        assertNotEquals(Screen.LIBRARY_ALBUMS.emptyTitle, spec.title)
    }

    @Test fun aMoreSpecificFilterMessageReplacesTheGenericOne() {
        val spec = PiterfyStatePlan.decideNarrowed(false, false, null, true, Screen.PODCAST_EPISODES, Narrowing.FILTERS, R.string.piterfy_show_empty_unplayed)
        assertEquals(R.string.piterfy_show_empty_unplayed, spec.message)
        assertEquals(Action.CLEAR_FILTERS, spec.action)
        // przy samym szukaniu i przy obu naraz wskazówka z ekranu nie ma sensu
        val both = PiterfyStatePlan.decideNarrowed(false, false, null, true, Screen.PODCAST_EPISODES, Narrowing.BOTH, R.string.piterfy_show_empty_unplayed)
        assertEquals(R.string.piterfy_state_filtered_search_message, both.message)
    }

    @Test fun searchWithoutResultsOffersClearSearch() {
        val spec = PiterfyStatePlan.decideNarrowed(false, false, null, true, Screen.LIBRARY_ARTISTS, Narrowing.SEARCH, 0)
        assertEquals(Kind.EMPTY, spec.kind)
        assertEquals(Action.CLEAR_SEARCH, spec.action)
        assertEquals(R.string.piterfy_state_search_title, spec.title)
    }

    @Test fun bothFiltersAndSearchFirstOffersToClearTheFilters() {
        val spec = PiterfyStatePlan.decideNarrowed(false, false, null, true, Screen.LIBRARY_ALBUMS, Narrowing.BOTH, 0)
        assertEquals(Action.CLEAR_FILTERS, spec.action)
        assertEquals(R.string.piterfy_state_filtered_search_message, spec.message)
    }

    @Test fun narrowedEmptyDoesNotBecomeOfflineBecauseTheDataIsHere() {
        // brak sieci: lista pusta po filtrze to nadal „nic nie pasuje”, bo to filtr chowa dane, a nie brak połączenia
        val spec = PiterfyStatePlan.decideNarrowed(false, false, null, false, Screen.PODCAST_SHOWS, Narrowing.FILTERS, R.string.piterfy_no_downloaded_podcasts)
        assertEquals(Kind.EMPTY, spec.kind)
        assertEquals(R.string.piterfy_no_downloaded_podcasts, spec.message)
        // a bez zawężenia ten sam ekran bez sieci jest offline
        assertEquals(Kind.OFFLINE, PiterfyStatePlan.decide(false, false, null, false, Screen.PODCAST_SHOWS).kind)
    }

    @Test fun narrowingNeverCoversContentLoadingOrFailure() {
        assertEquals(Kind.CONTENT, PiterfyStatePlan.decideNarrowed(true, false, null, true, Screen.LIBRARY_ALBUMS, Narrowing.FILTERS, 0).kind)
        assertEquals(Kind.LOADING, PiterfyStatePlan.decideNarrowed(false, true, null, true, Screen.LIBRARY_ALBUMS, Narrowing.FILTERS, 0).kind)
        val failed = PiterfyStatePlan.decideNarrowed(false, false, failure(status = 503), true, Screen.LIBRARY_ALBUMS, Narrowing.SEARCH, 0)
        assertEquals(Kind.ERROR, failed.kind)
        val offline = PiterfyStatePlan.decideNarrowed(false, false, failure(online = false), false, Screen.LIBRARY_ALBUMS, Narrowing.FILTERS, 0)
        assertEquals(Kind.OFFLINE, offline.kind)
    }

    @Test fun decideIsDecideNarrowedWithoutNarrowing() {
        for (screen in Screen.values()) for (online in listOf(true, false)) {
            assertEquals(PiterfyStatePlan.decide(false, false, null, online, screen),
                PiterfyStatePlan.decideNarrowed(false, false, null, online, screen, Narrowing.NONE, 0))
        }
    }

    @Test fun newMainScreensHaveTheirOwnEmptyStateAndTheRightAction() {
        val shows = PiterfyStatePlan.decide(false, false, null, true, Screen.PODCAST_SHOWS)
        assertEquals(Action.REFRESH, shows.action)
        val home = PiterfyStatePlan.decide(false, false, null, true, Screen.HOME)
        assertEquals(Action.BROWSE_LIBRARY, home.action)
        val settings = PiterfyStatePlan.decide(false, false, null, false, Screen.SETTINGS_SEARCH)
        assertEquals("ustawienia są lokalne: bez sieci nadal „nic nie pasuje”", Kind.EMPTY, settings.kind)
        assertEquals(Action.CLEAR_SEARCH, settings.action)
        // pusta audycja bez sieci to brak internetu (odcinki mogły się nie wczytać), ale zawężenie filtrem zostaje „nic nie pasuje”
        assertEquals(Kind.OFFLINE, PiterfyStatePlan.decide(false, false, null, false, Screen.PODCAST_EPISODES).kind)
        assertEquals(Kind.EMPTY, PiterfyStatePlan.decideNarrowed(false, false, null, false, Screen.PODCAST_EPISODES, Narrowing.FILTERS, 0).kind)
    }

    @Test fun checkingIsALoadingStateWithItsOwnTitle() {
        val spec = PiterfyStatePlan.checking(Screen.PODCAST_EPISODES, R.string.piterfy_show_empty_probe)
        assertEquals(Kind.LOADING, spec.kind)
        assertEquals(R.string.piterfy_show_empty_probe, spec.title)
        assertEquals(Action.NONE, spec.action)
        assertTrue(spec.visible)
    }

    @Test fun everyActionOfANarrowedStateHasALabel() {
        for (n in listOf(Narrowing.FILTERS, Narrowing.SEARCH, Narrowing.BOTH)) {
            val spec = PiterfyStatePlan.decideNarrowed(false, false, null, true, Screen.LIBRARY_ALBUMS, n, 0)
            assertNotEquals(n.name, 0, spec.action.labelRes)
            assertNotEquals(0, spec.icon)
            assertNotEquals(0, spec.title)
            assertNotEquals(0, spec.message)
        }
    }

    @Test fun homeWaitsOnlyWhileOnlineAndNothingFailed() {
        assertTrue(PiterfyStatePlan.homeLoading(0L, online = true, failed = false))
        assertTrue(PiterfyStatePlan.homeLoading(PiterfyStatePlan.HOME_SETTLE_MS - 1, online = true, failed = false))
        // po limicie czasu pusta strona jest naprawdę pusta
        assertFalse(PiterfyStatePlan.homeLoading(PiterfyStatePlan.HOME_SETTLE_MS, online = true, failed = false))
        // bez sieci i po porażce stan wchodzi od razu, bez czekania na limit
        assertFalse(PiterfyStatePlan.homeLoading(0L, online = false, failed = false))
        assertFalse(PiterfyStatePlan.homeLoading(0L, online = true, failed = true))
    }

    @Test fun homeStateFollowsTheSameRulesAsOtherScreens() {
        fun home(hasContent: Boolean, elapsed: Long, online: Boolean, failed: Boolean) =
            PiterfyStatePlan.decide(hasContent || PiterfyStatePlan.homeLoading(elapsed, online, failed), false,
                if (failed) failure(status = 503) else null, online, Screen.HOME)
        assertEquals("treść zawsze wygrywa", Kind.CONTENT, home(true, 60_000L, true, true).kind)
        assertEquals("ładowanie zostawia miejsce szkieletowi ekranu", Kind.CONTENT, home(false, 1_000L, true, false).kind)
        assertEquals(Kind.EMPTY, home(false, PiterfyStatePlan.HOME_SETTLE_MS, true, false).kind)
        assertEquals(Kind.OFFLINE, home(false, 0L, false, false).kind)
        assertEquals(Kind.ERROR, home(false, 0L, true, true).kind)
        assertEquals(Action.RETRY, home(false, 0L, true, true).action)
    }
}
