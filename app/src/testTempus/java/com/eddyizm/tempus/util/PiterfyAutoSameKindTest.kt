package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Test

class PiterfyAutoSameKindTest {
    // odcinki zaczynają się od „e”
    private fun queue(items: List<String>, index: Int) = sameKindQueue(items, index) { it.startsWith("e") }

    @Test fun tappedSongPlaysWithMusicOnlyAndKeepsItsPlace() {
        assertEquals(listOf("a", "b", "c") to 1, queue(listOf("a", "e1", "b", "e2", "c"), 2))
    }

    @Test fun tappedEpisodePlaysWithEpisodesOnly() {
        assertEquals(listOf("e1", "e2") to 1, queue(listOf("a", "e1", "b", "e2", "c"), 3))
    }

    @Test fun repeatedSongKeepsTheTappedOccurrence() {
        assertEquals(listOf("a", "b", "a") to 2, queue(listOf("a", "e1", "b", "a"), 3))
    }

    @Test fun oneKindOrMissingIndexChangesNothing() {
        val music = listOf("a", "b")
        assertEquals(music to 1, queue(music, 1))
        assertEquals(music to -1, queue(music, -1))
        assertEquals(emptyList<String>() to 0, queue(emptyList(), 0))
    }
}
