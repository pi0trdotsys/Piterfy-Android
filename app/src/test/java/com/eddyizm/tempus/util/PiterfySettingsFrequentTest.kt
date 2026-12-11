package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfySettingsFrequentTest {
    private val all = PiterfySettingsFrequent.DEFAULT_KEYS.toSet() + setOf("scrobbling", "replay_gain_mode", "logout", "rounded_corner")

    @Test fun withoutHistoryTheDefaultOrderIsKept() {
        assertEquals(PiterfySettingsFrequent.DEFAULT_KEYS, PiterfySettingsFrequent.pick(all, emptyMap()))
    }

    @Test fun keysThatDoNotExistOnTheScreenAreSkipped() {
        val available = setOf("theme", "language")
        assertEquals(listOf("theme", "language"), PiterfySettingsFrequent.pick(available, emptyMap()))
    }

    @Test fun anOftenChangedOptionOvertakesTheDefaults() {
        val picked = PiterfySettingsFrequent.pick(all, mapOf("scrobbling" to 5))
        assertEquals("scrobbling", picked.first())
        assertTrue("theme" in picked)
    }

    @Test fun aSingleChangeAlreadyBeatsTheBonusOfTheLastDefault() {
        val picked = PiterfySettingsFrequent.pick(all, mapOf("rounded_corner" to 1), limit = 3)
        assertEquals("rounded_corner", picked.first())
    }

    @Test fun actionsAndAccountEntriesNeverShowUp() {
        val picked = PiterfySettingsFrequent.pick(all, mapOf("logout" to 99))
        assertFalse("logout" in picked)
    }

    @Test fun limitIsRespectedAndResultIsDeterministic() {
        val counts = mapOf("scrobbling" to 3, "replay_gain_mode" to 3, "rounded_corner" to 3)
        val a = PiterfySettingsFrequent.pick(all, counts, limit = 4)
        val b = PiterfySettingsFrequent.pick(all, counts, limit = 4)
        assertEquals(4, a.size)
        assertEquals(a, b)
        // remis między nieznanymi domyślnie rozstrzyga alfabet
        assertEquals(listOf("replay_gain_mode", "rounded_corner", "scrobbling"), a.take(3))
    }

    @Test fun zeroLimitGivesNothing() {
        assertTrue(PiterfySettingsFrequent.pick(all, emptyMap(), limit = 0).isEmpty())
    }

    @Test fun defaultsAreRealSettingsKeys() {
        val known = PiterfySettingsGroups.assignedKeys()
        // klucze dodane w kodzie (np. piterfy_cache_usage) też są w tabeli grup; sprawdzamy, że nie wymyśliliśmy żadnego z powietrza
        for (key in PiterfySettingsFrequent.DEFAULT_KEYS) assertTrue("nieznany klucz domyślny: $key", key in known)
    }
}
