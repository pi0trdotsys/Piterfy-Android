package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyLibraryPlan.Entry
import com.eddyizm.tempus.util.PiterfyLibraryPlan.Filters
import com.eddyizm.tempus.util.PiterfyLibraryPlan.Sort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyLibraryPlanTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    private fun names(list: List<Entry>) = list.map { it.name }

    @Test fun lettersFoldDiacriticsAndGroupTheRestUnderHash() {
        assertEquals('A', PiterfyLibraryPlan.letterOf("Ąę Zespół"))
        assertEquals('L', PiterfyLibraryPlan.letterOf("Łona"))
        assertEquals('Z', PiterfyLibraryPlan.letterOf("Żubrówka"))
        assertEquals('O', PiterfyLibraryPlan.letterOf("Östersund"))
        assertEquals('O', PiterfyLibraryPlan.letterOf("Øystein"))
        assertEquals('S', PiterfyLibraryPlan.letterOf("Świetlicki"))
        assertEquals('#', PiterfyLibraryPlan.letterOf("2Pac"))
        assertEquals('#', PiterfyLibraryPlan.letterOf("???"))
        assertEquals('#', PiterfyLibraryPlan.letterOf("Кино"))
        assertEquals('#', PiterfyLibraryPlan.letterOf(null))
        assertEquals('#', PiterfyLibraryPlan.letterOf("   "))
    }

    @Test fun leadingPunctuationIsSkippedAndTheIsOptional() {
        assertEquals('W', PiterfyLibraryPlan.letterOf("(What's the Story) Morning Glory?"))
        assertEquals('B', PiterfyLibraryPlan.letterOf("The Beatles"))
        assertEquals('T', PiterfyLibraryPlan.letterOf("The Beatles", ignoreThe = false))
        assertEquals('T', PiterfyLibraryPlan.letterOf("The"))                      // samo „The” zostaje
        assertEquals("beatles", PiterfyLibraryPlan.sortKey("The Beatles"))
        assertEquals("the beatles", PiterfyLibraryPlan.sortKey("The Beatles", ignoreThe = false))
        assertEquals("theory", PiterfyLibraryPlan.sortKey("Theory"))                // „The” bez spacji nie jest rodzajnikiem
    }

    @Test fun foldHandlesCharactersNfdLeavesAlone() {
        assertEquals("lodz", PiterfyLibraryPlan.fold("Łódź"))
        assertEquals("strasse", PiterfyLibraryPlan.fold("Straße"))
        assertEquals("aeroskobing", PiterfyLibraryPlan.fold("Ærøskøbing"))
        assertEquals("zazolc", PiterfyLibraryPlan.fold("Zażółć"))
    }

    @Test fun nameSortIsAccentInsensitiveAndPutsHashFirst() {
        val e = listOf(
            Entry(0, "Żuk"), Entry(1, "zebra"), Entry(2, "Ąbc"), Entry(3, "10 cc"), Entry(4, "the Cure"), Entry(5, "Кино"), Entry(6, "Beck"),
        )
        // „10 cc” i „Кино” to „#” (cyfry przed pismem nie-łacińskim), potem Ąbc (a), Beck (b), the Cure (c), zebra, Żuk (z)
        val sorted = PiterfyLibraryPlan.sort(e, Sort.NAME)
        assertEquals(listOf("10 cc", "Кино", "Ąbc", "Beck", "the Cure", "zebra", "Żuk"), names(sorted))
    }

    @Test fun artistSortThenYearThenName() {
        val e = listOf(
            Entry(0, "Zeta", artist = "Beta", year = 2010), Entry(1, "Alfa", artist = "Beta", year = 2010),
            Entry(2, "Mid", artist = "Beta", year = 2001), Entry(3, "X", artist = "alpha", year = 2020),
        )
        assertEquals(listOf("X", "Mid", "Alfa", "Zeta"), names(PiterfyLibraryPlan.sort(e, Sort.ARTIST)))
    }

    @Test fun yearSortPutsUnknownYearLast() {
        val e = listOf(Entry(0, "a", year = 0), Entry(1, "b", year = 1999), Entry(2, "c", year = 1980))
        assertEquals(listOf("c", "b", "a"), names(PiterfyLibraryPlan.sort(e, Sort.YEAR)))
    }

    @Test fun recencyAndPlayCountSortsDescendWithNameTieBreak() {
        val e = listOf(
            Entry(0, "b", createdMs = 5, playedMs = 9, playCount = 3), Entry(1, "a", createdMs = 5, playedMs = 1, playCount = 3),
            Entry(2, "c", createdMs = 8, playedMs = 4, playCount = 10),
        )
        assertEquals(listOf("c", "a", "b"), names(PiterfyLibraryPlan.sort(e, Sort.RECENTLY_ADDED)))
        assertEquals(listOf("b", "c", "a"), names(PiterfyLibraryPlan.sort(e, Sort.RECENTLY_PLAYED)))
        assertEquals(listOf("c", "a", "b"), names(PiterfyLibraryPlan.sort(e, Sort.MOST_PLAYED)))
    }

    @Test fun albumCountSortDescends() {
        val e = listOf(Entry(0, "a", albumCount = 1), Entry(1, "b", albumCount = 7), Entry(2, "c", albumCount = 7))
        assertEquals(listOf("b", "c", "a"), names(PiterfyLibraryPlan.sort(e, Sort.ALBUM_COUNT)))
    }

    @Test fun randomIsDeterministicPerSeedAndKeepsEveryItem() {
        val e = (0 until 50).map { Entry(it, "n$it") }
        val a = PiterfyLibraryPlan.sort(e, Sort.RANDOM, seed = 7)
        val b = PiterfyLibraryPlan.sort(e, Sort.RANDOM, seed = 7)
        val c = PiterfyLibraryPlan.sort(e, Sort.RANDOM, seed = 8)
        assertEquals(a, b)
        assertTrue(a != c)
        assertEquals(e.map { it.ref }.toSet(), a.map { it.ref }.toSet())
    }

    @Test fun filtersCombineWithAnd() {
        val e = listOf(
            Entry(0, "a", genre = "Rock", starred = true, downloaded = true, createdMs = now - 2 * day),
            Entry(1, "b", genre = "rock", starred = true, downloaded = false, createdMs = now - 2 * day),
            Entry(2, "c", genre = "Jazz", starred = true, downloaded = true, createdMs = now - 90 * day),
            Entry(3, "d", genre = "Rock", starred = false, downloaded = true, createdMs = now - 2 * day),
        )
        assertEquals(listOf("a", "b", "c", "d"), names(PiterfyLibraryPlan.filter(e, Filters(), now)))
        assertEquals(listOf("a", "c", "d"), names(PiterfyLibraryPlan.filter(e, Filters(downloaded = true), now)))
        assertEquals(listOf("a", "c"), names(PiterfyLibraryPlan.filter(e, Filters(downloaded = true, starred = true), now)))
        assertEquals(listOf("a"), names(PiterfyLibraryPlan.filter(e, Filters(downloaded = true, starred = true, genre = "ROCK"), now)))
        assertEquals(listOf("a", "b", "d"), names(PiterfyLibraryPlan.filter(e, Filters(genre = "Rock"), now)))
        assertEquals(listOf("a", "b", "d"), names(PiterfyLibraryPlan.filter(e, Filters(recentlyAdded = true), now)))
        assertEquals(emptyList<String>(), names(PiterfyLibraryPlan.filter(e, Filters(starred = true, genre = "Jazz", recentlyAdded = true), now)))
    }

    @Test fun recentlyAddedBoundaryAndMissingDate() {
        val edge = Entry(0, "edge", createdMs = now - PiterfyLibraryPlan.RECENT_DAYS * day)
        val over = Entry(1, "over", createdMs = now - PiterfyLibraryPlan.RECENT_DAYS * day - 1)
        val none = Entry(2, "none", createdMs = 0)
        val f = Filters(recentlyAdded = true)
        assertTrue(PiterfyLibraryPlan.matches(edge, f, now))
        assertFalse(PiterfyLibraryPlan.matches(over, f, now))
        assertFalse(PiterfyLibraryPlan.matches(none, f, now))
    }

    @Test fun filterCountAndActive() {
        assertFalse(Filters().active)
        assertEquals(3, Filters(downloaded = true, genre = "x", recentlyAdded = true).count)
    }

    @Test fun genresAreMergedCaseInsensitivelyAndOrderedByCount() {
        val e = listOf(
            Entry(0, "a", genre = "Rock"), Entry(1, "b", genre = "rock"), Entry(2, "c", genre = "Jazz"), Entry(3, "d", genre = "  "),
            Entry(4, "e", genre = null), Entry(5, "f", genre = "Pop"), Entry(6, "g", genre = "Rock"),
        )
        val g = PiterfyLibraryPlan.genres(e)
        assertEquals(listOf("Rock", "Jazz", "Pop"), g.map { it.name })
        assertEquals(listOf(3, 1, 1), g.map { it.count })
    }

    @Test fun stopsListFirstPositionOfEachLetterInOrder() {
        val labels = listOf("2Pac", "50 Cent", "Abba", "Adele", "Beck", "Łona", "Zebra")
        val s = PiterfyLibraryPlan.stops(labels, Sort.NAME)
        assertEquals(listOf('#', 'A', 'B', 'L', 'Z'), s.map { it.letter })
        assertEquals(listOf(0, 2, 4, 5, 6), s.map { it.position })
    }

    @Test fun stopsAreEmptyForNonAlphabeticSortsAndForASingleLetter() {
        assertTrue(PiterfyLibraryPlan.stops(listOf("a", "b"), Sort.YEAR).isEmpty())
        assertTrue(PiterfyLibraryPlan.stops(listOf("a", "ab", "ac"), Sort.NAME).isEmpty())
        assertTrue(PiterfyLibraryPlan.stops(emptyList(), Sort.NAME).isEmpty())
    }

    @Test fun stopAtMapsFractionToStopAndClamps() {
        val s = PiterfyLibraryPlan.stops(listOf("a", "b", "c", "d"), Sort.NAME)
        assertEquals('A', PiterfyLibraryPlan.stopAt(s, 0f)!!.letter)
        assertEquals('B', PiterfyLibraryPlan.stopAt(s, 0.3f)!!.letter)
        assertEquals('D', PiterfyLibraryPlan.stopAt(s, 1f)!!.letter)
        assertEquals('D', PiterfyLibraryPlan.stopAt(s, 5f)!!.letter)
        assertEquals('A', PiterfyLibraryPlan.stopAt(s, -1f)!!.letter)
        assertNull(PiterfyLibraryPlan.stopAt(emptyList(), 0.5f))
    }

    @Test fun currentStopFollowsTheFirstVisibleItem() {
        val s = PiterfyLibraryPlan.stops(listOf("a", "a2", "b", "b2", "c"), Sort.NAME)
        assertEquals(0, PiterfyLibraryPlan.currentStop(s, 0))
        assertEquals(0, PiterfyLibraryPlan.currentStop(s, 1))
        assertEquals(1, PiterfyLibraryPlan.currentStop(s, 2))
        assertEquals(1, PiterfyLibraryPlan.currentStop(s, 3))
        assertEquals(2, PiterfyLibraryPlan.currentStop(s, 99))
    }

    @Test fun columnsGrowWithWidth() {
        assertEquals(1, PiterfyLibraryPlan.listColumns(360))
        assertEquals(2, PiterfyLibraryPlan.listColumns(600))
        assertEquals(2, PiterfyLibraryPlan.listColumns(800))
        assertEquals(3, PiterfyLibraryPlan.listColumns(960))
        assertEquals(2, PiterfyLibraryPlan.gridColumns(320))
        assertEquals(2, PiterfyLibraryPlan.gridColumns(360))
        assertEquals(4, PiterfyLibraryPlan.gridColumns(640))
        assertEquals(8, PiterfyLibraryPlan.gridColumns(5000))
        assertEquals(1, PiterfyLibraryPlan.columns(PiterfyLibraryPlan.Layout.LIST, 400))
        assertEquals(PiterfyLibraryPlan.Layout.LIST, PiterfyLibraryPlan.Layout.GRID.toggled())
    }

    @Test fun largeLibrariesSortQuickly() {
        val big = (0 until 6000).map { Entry(it, "Album ${(it * 7919) % 6000}", artist = "A${it % 300}", year = 1970 + it % 50) }
        val t = System.nanoTime()
        val sorted = PiterfyLibraryPlan.sort(big, Sort.NAME)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals(6000, sorted.size)
        assertTrue("sortowanie 6000 pozycji trwało $ms ms", ms < 2000)
    }
}
