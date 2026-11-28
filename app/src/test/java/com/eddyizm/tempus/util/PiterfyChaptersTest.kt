package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyChapters.Chapter
import com.eddyizm.tempus.util.PiterfyChapters.Raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyChaptersTest {
    private val fallback = { n: Int -> "Rozdział $n" }

    @Test fun buildsSortedChaptersWithEndsFromTheNextStart() {
        val list = PiterfyChapters.build(
            listOf(Raw(60_000, 120_000, "Główny temat"), Raw(0, 60_000, "Wstęp"), Raw(120_000, -1, "Pytania")), 300_000, fallback)
        assertEquals(
            listOf(Chapter(0, 60_000, "Wstęp"), Chapter(60_000, 120_000, "Główny temat"), Chapter(120_000, 300_000, "Pytania")), list)
    }

    @Test fun lastChapterEndsAtTheDurationOrItsOwnEnd() {
        val raw = listOf(Raw(0, 1000, "A"), Raw(1000, 5000, "B"))
        assertEquals(9000L, PiterfyChapters.build(raw, 9000, fallback).last().endMs)
        assertEquals(5000L, PiterfyChapters.build(raw, 0, fallback).last().endMs)
    }

    @Test fun needsAtLeastTwoChapters() {
        assertTrue(PiterfyChapters.build(emptyList(), 1000, fallback).isEmpty())
        assertTrue(PiterfyChapters.build(listOf(Raw(0, 1000, "Cały odcinek")), 1000, fallback).isEmpty())
    }

    @Test fun dropsInvalidStartsAndMergesDuplicates() {
        val list = PiterfyChapters.build(
            listOf(Raw(-5, 10, "Zły"), Raw(0, 10, ""), Raw(0, 10, "Tytuł"), Raw(10, 20, "B"), Raw(99_999, 100_000, "Za końcem")), 50_000, fallback)
        assertEquals(listOf("Tytuł", "B"), list.map { it.title })          // ten sam początek: zostaje wpis z tytułem
        assertEquals(listOf(0L, 10L), list.map { it.startMs })
    }

    @Test fun blankTitlesGetNumberedFallbacks() {
        val list = PiterfyChapters.build(listOf(Raw(0, 5, null), Raw(5, 9, "  "), Raw(9, 12, " C ")), 12, fallback)
        assertEquals(listOf("Rozdział 1", "Rozdział 2", "C"), list.map { it.title })
    }

    @Test fun indexAtFindsTheCurrentChapter() {
        val list = PiterfyChapters.build(listOf(Raw(0, 10, "A"), Raw(10_000, 20_000, "B"), Raw(20_000, 30_000, "C")), 30_000, fallback)
        assertEquals(0, PiterfyChapters.indexAt(list, 0))
        assertEquals(0, PiterfyChapters.indexAt(list, 9_999))
        assertEquals(1, PiterfyChapters.indexAt(list, 10_000))
        assertEquals(2, PiterfyChapters.indexAt(list, 99_999))
        assertEquals(-1, PiterfyChapters.indexAt(emptyList(), 5))
        val late = PiterfyChapters.build(listOf(Raw(5_000, 10_000, "A"), Raw(10_000, 20_000, "B")), 20_000, fallback)
        assertEquals(-1, PiterfyChapters.indexAt(late, 1_000))               // przed pierwszym rozdziałem
    }

    @Test fun formatsTimes() {
        assertEquals("0:00", PiterfyChapters.formatTime(0))
        assertEquals("1:05", PiterfyChapters.formatTime(65_000))
        assertEquals("59:59", PiterfyChapters.formatTime(3_599_999))
        assertEquals("1:00:00", PiterfyChapters.formatTime(3_600_000))
        assertEquals("2:03:04", PiterfyChapters.formatTime(7_384_000))
        assertEquals("0:00", PiterfyChapters.formatTime(-50))
    }

    @Test fun tickTimesSkipTheFirstChapterStart() {
        val list = PiterfyChapters.build(listOf(Raw(0, 10, "A"), Raw(10_000, 20_000, "B"), Raw(20_000, 30_000, "C")), 30_000, fallback)
        assertEquals(listOf(10_000L, 20_000L), PiterfyChapters.tickTimesMs(list).toList())
    }
}
