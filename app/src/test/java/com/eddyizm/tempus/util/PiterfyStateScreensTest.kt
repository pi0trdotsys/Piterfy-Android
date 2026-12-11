package com.eddyizm.tempus.util

import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyStatePlan.Action
import com.eddyizm.tempus.util.PiterfyStatePlan.Kind
import com.eddyizm.tempus.util.PiterfyStatePlan.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ekrany stanów dodane przy ujednolicaniu pustych sekcji (karty Podcasty i Radio, wyszukiwanie stacji, wybór playlisty). */
class PiterfyStateScreensTest {
    private fun empty(screen: Screen, online: Boolean = true) = PiterfyStatePlan.decide(false, false, null, online, screen)

    @Test fun emptyHomeSectionsOfferToHideThemWhileOnline() {
        for (screen in listOf(Screen.PODCAST_CHANNELS, Screen.RADIO_STATIONS)) {
            val spec = empty(screen)
            assertEquals(Kind.EMPTY, spec.kind)
            assertEquals(Action.HIDE_SECTION, spec.action)
            assertTrue(spec.action.labelRes != 0)
        }
    }

    @Test fun offlineEmptySectionRetriesInsteadOfClaimingNothingIsThere() {
        // bez sieci „nie dodano audycji” byłoby nieprawdą: lista po prostu się nie załadowała
        for (screen in listOf(Screen.PODCAST_CHANNELS, Screen.RADIO_STATIONS, Screen.PLAYLIST_CHOOSER, Screen.RADIO_SEARCH)) {
            val spec = empty(screen, online = false)
            assertEquals("$screen", Kind.OFFLINE, spec.kind)
            assertEquals("$screen", Action.RETRY, spec.action)
        }
    }

    @Test fun dialogsStatesHaveNoActionOfTheirOwn() {
        // okno ma własne przyciski (Utwórz, Szukaj): pusty stan tylko tłumaczy
        assertEquals(Action.NONE, empty(Screen.RADIO_SEARCH).action)
        assertEquals(Action.NONE, empty(Screen.PLAYLIST_CHOOSER).action)
    }

    @Test fun newScreensKeepTheirOwnTexts() {
        val titles = listOf(Screen.PODCAST_CHANNELS, Screen.RADIO_STATIONS, Screen.RADIO_SEARCH, Screen.PLAYLIST_CHOOSER).map { empty(it).title }
        assertEquals(titles.size, titles.toSet().size)
        assertNotEquals(R.string.piterfy_state_podcast_shows_title, empty(Screen.PODCAST_CHANNELS).title)
        assertNotEquals(R.string.piterfy_state_playlists_title, empty(Screen.PLAYLIST_CHOOSER).title)
    }

    @Test fun loadingKeepsTheScreensIconAndNeverShowsAnAction() {
        val loading = PiterfyStatePlan.decide(false, true, null, true, Screen.RADIO_SEARCH)
        assertEquals(Kind.LOADING, loading.kind)
        assertEquals(Action.NONE, loading.action)
    }
}
