package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyConnectionPlan.State
import com.eddyizm.tempus.util.PiterfyErrorExplainer.Kind
import com.eddyizm.tempus.util.PiterfyErrorExplainer.Source
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Jeden komunikat o połączeniu: kiedy belka stanu już go mówi, pasek błędu go nie powtarza ([PiterfyConnectionPlan.coveredByBanner]). */
class PiterfyBannerCoverageTest {
    private fun covered(kind: Kind, source: Source = Source.LIST, state: State = State.ONLINE, banner: Boolean = true) =
        PiterfyConnectionPlan.coveredByBanner(kind, source, state, banner)

    @Test fun noInternetIsAlwaysSaidByTheBanner() {
        for (state in State.values()) assertTrue("OFFLINE przy $state", covered(Kind.OFFLINE, state = state))
    }

    @Test fun deadServerIsCoveredOnlyWhenTheBannerSaysSo() {
        for (kind in listOf(Kind.UNREACHABLE, Kind.SERVER_PROBLEM)) {
            assertTrue("$kind przy SERVER_DOWN", covered(kind, state = State.SERVER_DOWN))
            // pojedyncza porażka, której belka jeszcze nie zgłosiła: użytkownik potrzebuje konkretnego komunikatu
            assertFalse("$kind przy ONLINE", covered(kind, state = State.ONLINE))
            assertFalse("$kind przy OFFLINE", covered(kind, state = State.OFFLINE))
        }
    }

    @Test fun problemsTheBannerDoesNotDescribeAlwaysShow() {
        val others = Kind.values().filter { it != Kind.OFFLINE && it != Kind.UNREACHABLE && it != Kind.SERVER_PROBLEM }
        for (kind in others) for (state in State.values()) assertFalse("$kind przy $state", covered(kind, state = state))
    }

    @Test fun sourceConnectIsAnAnswerToTheUsersActionSoItAlwaysShows() {
        for (kind in Kind.values()) for (state in State.values()) assertFalse("$kind/$state", covered(kind, Source.CONNECT, state))
    }

    @Test fun withTheBannerSwitchedOffTheErrorBarSpeaksForItself() {
        for (kind in Kind.values()) for (state in State.values()) assertFalse("$kind/$state", covered(kind, state = state, banner = false))
    }

    @Test fun everySourceOtherThanConnectIsCovered() {
        for (source in Source.values().filter { it != Source.CONNECT }) {
            assertTrue("$source", covered(Kind.OFFLINE, source))
            assertTrue("$source", covered(Kind.UNREACHABLE, source, State.SERVER_DOWN))
        }
    }
}
