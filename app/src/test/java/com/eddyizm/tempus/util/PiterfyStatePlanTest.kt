package com.eddyizm.tempus.util

import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyStatePlan.Action
import com.eddyizm.tempus.util.PiterfyStatePlan.Kind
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
}
