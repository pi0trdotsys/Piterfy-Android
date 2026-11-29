package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyLyricsSyncTest {
    // ── parser LRC ──

    @Test fun parsesTimesFractionsRepeatedStampsAndOffset() {
        val parsed = PiterfyLyricsSync.parseLrc("[offset:+500]\n[ar:Test]\n[00:12.5][00:42.050]  Sample line  \n[00:05]Earlier\r\n[1:02:03]x")
        assertEquals(500, parsed.offset)
        // „[1:02:03]” to 1 min 02 s i ułamek po dwukropku „03” (setne sekundy → 30 ms), więc 62030
        assertEquals(listOf(5000, 12500, 42050, 62030), parsed.lines.map { it.start })
        assertEquals("Sample line", parsed.lines.first { it.start == 12500 }.text)
    }

    @Test fun keepsEmptyLinesAsInstrumentalGapsAndSortsStably() {
        val parsed = PiterfyLyricsSync.parseLrc("[00:08]Last\n[00:02]First\n[00:04]\n[00:04]Same time")
        assertEquals(listOf(2000, 4000, 4000, 8000), parsed.lines.map { it.start })
        assertEquals(listOf("First", "", "Same time", "Last"), parsed.lines.map { it.text })
    }

    @Test fun stripsEnhancedWordTimestamps() {
        val parsed = PiterfyLyricsSync.parseLrc("[00:01.00]<00:01.00>Hel<00:01.40>lo <00:01.80>world")
        assertEquals("Hello world", parsed.lines.single().text)
    }

    @Test fun ignoresTextWithoutTimestamps() {
        assertTrue(PiterfyLyricsSync.parseLrc("Plain text\nwithout stamps").lines.isEmpty())
        assertTrue(PiterfyLyricsSync.parseLrc("").lines.isEmpty())
        assertTrue(PiterfyLyricsSync.parseLrc(null).lines.isEmpty())
        assertTrue(PiterfyLyricsSync.parseLrc("   \n ").lines.isEmpty())
    }

    @Test fun twoDigitFractionsAreCentisecondsAndThreeDigitsAreMilliseconds() {
        assertEquals(1500, PiterfyLyricsSync.parseLrc("[00:01.5]a").lines.single().start)
        assertEquals(1050, PiterfyLyricsSync.parseLrc("[00:01.05]a").lines.single().start)
        assertEquals(1005, PiterfyLyricsSync.parseLrc("[00:01.005]a").lines.single().start)
        assertEquals(61000, PiterfyLyricsSync.parseLrc("[01:01]a").lines.single().start)
    }

    @Test fun embeddedLrcNeedsAtLeastTwoStampedLines() {
        assertTrue(PiterfyLyricsSync.looksLikeLrc("[00:01]a\n[00:05]b"))
        assertFalse(PiterfyLyricsSync.looksLikeLrc("[00:01]a"))
        assertFalse(PiterfyLyricsSync.looksLikeLrc("Just words"))
        assertFalse(PiterfyLyricsSync.looksLikeLrc(null))
    }

    @Test fun stripTagsLeavesPlainTextAndCleansLrcFallback() {
        assertEquals("[Chorus: x2]\nla la", PiterfyLyricsSync.stripTags("[Chorus: x2]\nla la"))
        assertEquals("one\n\ntwo", PiterfyLyricsSync.stripTags("[ar:A]\n[offset:100]\n[00:01.0]one\n[00:02.0]\n[00:03.0]<00:03.0>two"))
        assertEquals("", PiterfyLyricsSync.stripTags(null))
    }

    // ── bieżąca linia (wyszukiwanie binarne) ──

    private val starts = intArrayOf(2000, 4000, 8000, 12500)

    @Test fun activeIndexIsTheLastLineAlreadyStarted() {
        assertEquals(-1, PiterfyLyricsSync.activeIndex(starts, 0, 0))
        assertEquals(-1, PiterfyLyricsSync.activeIndex(starts, 1999, 0))
        assertEquals(0, PiterfyLyricsSync.activeIndex(starts, 2000, 0))
        assertEquals(0, PiterfyLyricsSync.activeIndex(starts, 3999, 0))
        assertEquals(1, PiterfyLyricsSync.activeIndex(starts, 4000, 0))
        assertEquals(2, PiterfyLyricsSync.activeIndex(starts, 11000, 0))
        assertEquals(3, PiterfyLyricsSync.activeIndex(starts, 999_999, 0))
        assertEquals(-1, PiterfyLyricsSync.activeIndex(IntArray(0), 5000, 0))
    }

    @Test fun positiveOffsetShowsALineSoonerAndNegativeLater() {
        assertEquals(0, PiterfyLyricsSync.activeIndex(starts, 1500, 500))
        assertEquals(-1, PiterfyLyricsSync.activeIndex(starts, 1500, 0))
        assertEquals(-1, PiterfyLyricsSync.activeIndex(starts, 2200, -500))
    }

    @Test fun backwardSeekGoesBackToAnEarlierLine() {
        assertEquals(3, PiterfyLyricsSync.activeIndex(starts, 13000, 0))
        assertEquals(1, PiterfyLyricsSync.activeIndex(starts, 5000, 0))
    }

    @Test fun duplicatedTimesPickTheLastOfThem() {
        assertEquals(2, PiterfyLyricsSync.activeIndex(intArrayOf(1000, 4000, 4000), 4000, 0))
    }

    @Test fun binarySearchAgreesWithALinearScanOnManyLines() {
        val big = IntArray(500) { it * 733 }
        val linear = { at: Long -> big.indexOfLast { it <= at } }
        for (position in listOf(0L, 1L, 732L, 733L, 5000L, 123_456L, 365_999L, 366_000L, 9_999_999L))
            assertEquals(linear(position), PiterfyLyricsSync.activeIndex(big, position, 0))
        for (position in 0L..400_000L step 997L)
            assertEquals(linear(position + 250), PiterfyLyricsSync.activeIndex(big, position, 250))
    }

    @Test fun seekTargetCompensatesTheOffsetAndNeverGoesNegative() {
        assertEquals(4000L, PiterfyLyricsSync.seekTarget(4000, 0))
        assertEquals(3500L, PiterfyLyricsSync.seekTarget(4000, 500))
        assertEquals(4500L, PiterfyLyricsSync.seekTarget(4000, -500))
        assertEquals(0L, PiterfyLyricsSync.seekTarget(300, 1000))
    }

    // ── wznawianie śledzenia ──

    @Test fun resumesOnlyWhenNotFollowingNotTouchingAndIdleLongEnough() {
        val delay = PiterfyLyricsSync.RESUME_MS
        assertFalse(PiterfyLyricsSync.shouldResume(true, false, 1000, 10_000, delay))          // już śledzi
        assertFalse(PiterfyLyricsSync.shouldResume(false, true, 1000, 10_000, delay))          // palec na liście
        assertFalse(PiterfyLyricsSync.shouldResume(false, false, 0, 10_000, delay))            // brak ruchu do odliczania
        assertFalse(PiterfyLyricsSync.shouldResume(false, false, 7000, 10_999, delay))         // jeszcze za wcześnie
        assertTrue(PiterfyLyricsSync.shouldResume(false, false, 7000, 11_000, delay))
        assertTrue(PiterfyLyricsSync.shouldResume(false, false, 1, 60_000, delay))
    }

    @Test fun televisionWaitsLongerBeforeResuming() {
        assertTrue(PiterfyLyricsSync.resumeDelayMs(true) > PiterfyLyricsSync.resumeDelayMs(false))
        assertEquals(4_000L, PiterfyLyricsSync.resumeDelayMs(false))
        assertFalse(PiterfyLyricsSync.shouldResume(false, false, 1000, 1000 + 5_000, PiterfyLyricsSync.resumeDelayMs(true)))
    }

    // ── rozmiar czcionki ──

    @Test fun sizeStepFromSettingsIsAlwaysValid() {
        assertEquals(2, PiterfyLyricsSync.stepFrom(null))
        assertEquals(2, PiterfyLyricsSync.stepFrom("abc"))
        assertEquals(2, PiterfyLyricsSync.stepFrom("9"))
        assertEquals(2, PiterfyLyricsSync.stepFrom("-1"))
        assertEquals(0, PiterfyLyricsSync.stepFrom("0"))
        assertEquals(4, PiterfyLyricsSync.stepFrom(" 4 "))
    }

    @Test fun stepsAreClampedAndScalesGrowMonotonically() {
        assertEquals(0, PiterfyLyricsSync.stepBy(0, -1))
        assertEquals(4, PiterfyLyricsSync.stepBy(4, 1))
        assertEquals(3, PiterfyLyricsSync.stepBy(2, 1))
        for (i in 1 until PiterfyLyricsSync.SCALES.size) assertTrue(PiterfyLyricsSync.SCALES[i] > PiterfyLyricsSync.SCALES[i - 1])
        assertEquals(1f, PiterfyLyricsSync.scale(PiterfyLyricsSync.DEFAULT_STEP, false), 0f)
    }

    @Test fun televisionTextIsBiggerAtEveryStep() {
        for (step in PiterfyLyricsSync.SCALES.indices)
            assertEquals(PiterfyLyricsSync.scale(step, false) * PiterfyLyricsSync.TV_BOOST, PiterfyLyricsSync.scale(step, true), 0.0001f)
        assertEquals(1f * PiterfyLyricsSync.TV_BOOST, PiterfyLyricsSync.scale(2, true), 0.0001f)
        assertEquals(PiterfyLyricsSync.scale(4, false), PiterfyLyricsSync.scale(99, false), 0f)   // poza zakresem: przycięte
    }
}
