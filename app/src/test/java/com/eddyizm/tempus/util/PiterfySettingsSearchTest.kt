package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfySettingsSearch.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfySettingsSearchTest {
    private val fade = Entry("fade", "Płynne przejścia", "Następny utwór zaczyna grać pod wyciszanym końcem poprzedniego", "Odtwarzanie")
    private val skip = Entry("skip", "Pomijaj reklamy w podcastach", "Aplikacja pomija reklamy i prośby o wsparcie", "Podcasty")
    private val theme = Entry("theme", "Motyw", "Jasny, ciemny albo zgodny z systemem", "Wygląd")

    @Test fun foldKeepsLengthSoHighlightRangesStayValid() {
        val text = "Płynne ŻÓŁĆ Łódź ąęśźń ß Ø Café"
        assertEquals(text.length, PiterfySettingsSearch.fold(text).length)
        assertEquals("plynne zolc lodz aeszn s o cafe", PiterfySettingsSearch.fold(text))
    }

    @Test fun polishLettersFold() {
        assertEquals("plynne przejscia", PiterfySettingsSearch.fold("Płynne przejścia"))
        assertEquals("zolc lodz", PiterfySettingsSearch.fold("ŻÓŁĆ Łódź"))
        assertEquals("aesznzc", PiterfySettingsSearch.fold("ąęśźńżć"))
        assertEquals("", PiterfySettingsSearch.fold(null))
    }

    @Test fun otherLanguagesFold() {
        assertEquals("cafe uber", PiterfySettingsSearch.fold("Café Über"))
        assertEquals("senor", PiterfySettingsSearch.fold("Señor"))
    }

    @Test fun matchesWithoutDiacriticsAndInAnyCase() {
        assertNotNull(PiterfySettingsSearch.match("plynne", fade))
        assertNotNull(PiterfySettingsSearch.match("PŁYNNE", fade))
        assertNotNull(PiterfySettingsSearch.match("przejscia", fade))
    }

    @Test fun everyWordMustBePresent() {
        assertNotNull(PiterfySettingsSearch.match("pomijaj reklamy", skip))
        assertNotNull(PiterfySettingsSearch.match("reklamy podcastach", skip))
        assertNull(PiterfySettingsSearch.match("reklamy muzyka", skip))
    }

    @Test fun summaryAndGroupNameAlsoMatch() {
        val bySummary = PiterfySettingsSearch.match("wsparcie", skip)
        assertNotNull(bySummary)
        assertTrue(bySummary!!.onlyOutsideTitle)
        assertNotNull(PiterfySettingsSearch.match("wyglad", theme))        // nazwa grupy
        assertNotNull(PiterfySettingsSearch.match("wyglad motyw", theme))
    }

    @Test fun blankQueryMatchesNothing() {
        assertNull(PiterfySettingsSearch.match("", fade))
        assertNull(PiterfySettingsSearch.match("   ", fade))
        assertNull(PiterfySettingsSearch.match(null, fade))
        assertTrue(PiterfySettingsSearch.search("", listOf(fade, skip)).isEmpty())
    }

    @Test fun highlightRangesPointIntoTheOriginalTitle() {
        val ranges = PiterfySettingsSearch.highlight("plynne", "Płynne przejścia")
        assertEquals(listOf(0..5), ranges)
        val two = PiterfySettingsSearch.highlight("reklamy podcastach", "Pomijaj reklamy w podcastach")
        assertEquals(listOf(8..14, 18..27), two)
    }

    @Test fun overlappingAndRepeatedHitsAreMerged() {
        assertEquals(listOf(0..5), PiterfySettingsSearch.highlight("plyn plynne", "Płynne"))
        assertEquals(listOf(0..1, 3..4), PiterfySettingsSearch.highlight("ab", "ab ab"))
    }

    @Test fun searchKeepsIndexOrder() {
        val result = PiterfySettingsSearch.search("a", listOf(fade, skip, theme))
        assertEquals(listOf("fade", "skip", "theme"), result.map { it.id })
    }

    @Test fun tokensAreFoldedDistinctAndCapped() {
        assertEquals(listOf("plynne", "przejscia"), PiterfySettingsSearch.tokens("  Płynne   PRZEJŚCIA płynne "))
        assertEquals(PiterfySettingsSearch.MAX_TOKENS, PiterfySettingsSearch.tokens("a b c d e f g h i").size)
    }

    @Test fun noMatchOutsideAllFields() {
        assertFalse(PiterfySettingsSearch.search("zzzzz", listOf(fade, skip, theme)).isNotEmpty())
    }
}
