package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyLibraryPlan.Layout
import com.eddyizm.tempus.util.PiterfyLibraryPlan.Sort
import org.junit.Assert.assertEquals
import org.junit.Test

class PiterfyLibraryPrefsTest {
    @Test fun albumSortConstantsRoundTrip() {
        for (sort in listOf(Sort.NAME, Sort.ARTIST, Sort.YEAR, Sort.RANDOM, Sort.RECENTLY_ADDED, Sort.RECENTLY_PLAYED, Sort.MOST_PLAYED)) {
            assertEquals(sort, PiterfyLibraryPrefs.albumSortFromConstant(PiterfyLibraryPrefs.albumSortToConstant(sort)))
        }
        assertEquals(Sort.NAME, PiterfyLibraryPrefs.albumSortFromConstant(null))
        assertEquals(Sort.NAME, PiterfyLibraryPrefs.albumSortFromConstant("coś nieznanego"))
        // starsze, nieobsługiwane teraz porządki wracają do nazwy, a nie psują ekranu
        assertEquals(Sort.NAME, PiterfyLibraryPrefs.albumSortFromConstant(Constants.ALBUM_ORDER_BY_MOST_RECENTLY_STARRED))
    }

    @Test fun artistSortConstantsRoundTrip() {
        for (sort in listOf(Sort.NAME, Sort.RANDOM, Sort.ALBUM_COUNT)) {
            assertEquals(sort, PiterfyLibraryPrefs.artistSortFromConstant(PiterfyLibraryPrefs.artistSortToConstant(sort)))
        }
        assertEquals(Sort.NAME, PiterfyLibraryPrefs.artistSortFromConstant(null))
    }

    @Test fun layoutAndSortParsingAreForgiving() {
        assertEquals(Layout.LIST, PiterfyLibraryPrefs.parseLayout("LIST"))
        assertEquals(Layout.GRID, PiterfyLibraryPrefs.parseLayout("GRID"))
        assertEquals(Layout.GRID, PiterfyLibraryPrefs.parseLayout(null))
        assertEquals(Layout.GRID, PiterfyLibraryPrefs.parseLayout("list"))      // tylko zapis z aplikacji; obce wartości = siatka
        assertEquals(Sort.YEAR, PiterfyLibraryPrefs.parseSort("YEAR", Sort.NAME))
        assertEquals(Sort.NAME, PiterfyLibraryPrefs.parseSort("???", Sort.NAME))
        assertEquals(Sort.ALBUM_COUNT, PiterfyLibraryPrefs.parseSort(null, Sort.ALBUM_COUNT))
    }
}
