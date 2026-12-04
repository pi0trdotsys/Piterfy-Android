package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyWidgetPlan.Kind
import com.eddyizm.tempus.util.PiterfyWidgetPlan.Layout
import com.eddyizm.tempus.util.PiterfyWidgetPlan.SleepStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyWidgetPlanTest {
    private fun chapters() = listOf(
        PiterfyChapters.Chapter(0L, 600_000L, "Wstęp"),
        PiterfyChapters.Chapter(600_000L, 1_800_000L, "Cła i handel światowy w nowej odsłonie rynkowej"),
        PiterfyChapters.Chapter(1_800_000L, 3_000_000L, "Sahara Zachodnia"),
    )

    // ── układ ──

    @Test fun layoutFollowsHeightThresholds() {
        assertEquals(Layout.COMPACT, PiterfyWidgetPlan.layoutFor(250, 64))
        assertEquals(Layout.MEDIUM, PiterfyWidgetPlan.layoutFor(250, 100))
        assertEquals(Layout.LARGE, PiterfyWidgetPlan.layoutFor(250, 160))
        assertEquals(Layout.EXPANDED, PiterfyWidgetPlan.layoutFor(250, 220))
        assertEquals(Layout.EXPANDED, PiterfyWidgetPlan.layoutFor(300, 400))
    }

    @Test fun narrowWidgetIsAlwaysSmall() {
        assertEquals(Layout.SMALL, PiterfyWidgetPlan.layoutFor(110, 110))
        assertEquals(Layout.SMALL, PiterfyWidgetPlan.layoutFor(149, 300))
        assertEquals(Layout.COMPACT, PiterfyWidgetPlan.layoutFor(150, 64))      // próg: 150 dp i więcej to już zwykły układ
    }

    @Test fun unknownWidthKeepsTheTallerLayouts() {
        // launcher bez rozmiaru (0) nie ma dawać najmniejszego układu
        assertEquals(Layout.MEDIUM, PiterfyWidgetPlan.layoutFor(0, 120))
        assertEquals(Layout.COMPACT, PiterfyWidgetPlan.layoutFor(0, 0))
    }

    @Test fun customThresholdsAreHonoured() {
        assertEquals(Layout.LARGE, PiterfyWidgetPlan.layoutFor(250, 90, mediumMin = 50, largeMin = 80, expandedMin = 200))
    }

    @Test fun onlyTheLargeLayoutsHaveTheChapterRow() {
        assertTrue(PiterfyWidgetPlan.hasChapterRow(Layout.LARGE))
        assertTrue(PiterfyWidgetPlan.hasChapterRow(Layout.EXPANDED))
        assertFalse(PiterfyWidgetPlan.hasChapterRow(Layout.MEDIUM))
        assertFalse(PiterfyWidgetPlan.hasChapterRow(Layout.SMALL))
    }

    // ── rozdział ──

    @Test fun chapterLineShowsNumberAndTitle() {
        assertEquals("1/3 · Wstęp", PiterfyWidgetPlan.chapterLine(Layout.LARGE, true, true, chapters(), 5_000L))
        assertEquals("3/3 · Sahara Zachodnia", PiterfyWidgetPlan.chapterLine(Layout.EXPANDED, true, true, chapters(), 2_000_000L))
    }

    @Test fun chapterLineShortensLongTitles() {
        val line = PiterfyWidgetPlan.chapterLine(Layout.LARGE, true, true, chapters(), 700_000L, maxChars = 30)!!
        assertTrue(line, line.endsWith("…"))
        assertTrue(line, line.startsWith("2/3 · Cła i handel"))
    }

    @Test fun chapterLineIsHiddenWhenNotWanted() {
        assertNull(PiterfyWidgetPlan.chapterLine(Layout.LARGE, false, true, chapters(), 0L))          // muzyka
        assertNull(PiterfyWidgetPlan.chapterLine(Layout.LARGE, true, false, chapters(), 0L))          // wyłączone w ustawieniach
        assertNull(PiterfyWidgetPlan.chapterLine(Layout.MEDIUM, true, true, chapters(), 0L))          // za mały układ
        assertNull(PiterfyWidgetPlan.chapterLine(Layout.LARGE, true, true, emptyList(), 0L))          // brak rozdziałów
    }

    @Test fun chapterLineBeforeTheFirstChapterIsHidden() {
        val late = listOf(PiterfyChapters.Chapter(30_000L, 100_000L, "Temat"))
        assertNull(PiterfyWidgetPlan.chapterLine(Layout.LARGE, true, true, late, 1_000L))
    }

    @Test fun chapterWithoutTitleShowsOnlyTheNumber() {
        val untitled = listOf(PiterfyChapters.Chapter(0L, 100_000L, "  "))
        assertEquals("1/1", PiterfyWidgetPlan.chapterLine(Layout.LARGE, true, true, untitled, 10L))
    }

    // ── skracanie ──

    @Test fun shortenKeepsShortTextAndCollapsesSpaces() {
        assertEquals("Raport o stanie świata", PiterfyWidgetPlan.shorten("  Raport   o stanie\nświata ", 40))
        assertEquals("", PiterfyWidgetPlan.shorten(null, 10))
    }

    @Test fun shortenCutsAtAWordBoundary() {
        assertEquals("Raport o stanie…", PiterfyWidgetPlan.shorten("Raport o stanie świata dzisiaj", 20))
    }

    @Test fun shortenCutsInsideAVeryLongWord() {
        val result = PiterfyWidgetPlan.shorten("Nieprawdopodobnie", 8)
        assertEquals(8, result.length)
        assertTrue(result.endsWith("…"))
    }

    @Test fun shortenNeverExceedsTheLimit() {
        for (max in 2..30) assertTrue(PiterfyWidgetPlan.shorten("Antropic, Nvidia, akcje i jeszcze trochę tekstu", max).length <= max)
    }

    // ── odświeżanie ──

    @Test fun progressIsRefreshedEveryFewSecondsOnlyWhilePlayingWithTheScreenOn() {
        assertTrue(PiterfyWidgetPlan.progressDue(0L, 10_000L, playing = true, screenOn = true))             // pierwsze
        assertFalse(PiterfyWidgetPlan.progressDue(10_000L, 12_000L, playing = true, screenOn = true))       // za wcześnie
        assertTrue(PiterfyWidgetPlan.progressDue(10_000L, 15_000L, playing = true, screenOn = true))
        assertFalse(PiterfyWidgetPlan.progressDue(0L, 99_000L, playing = false, screenOn = true))
        assertFalse(PiterfyWidgetPlan.progressDue(0L, 99_000L, playing = true, screenOn = false))
    }

    @Test fun progressRefreshSurvivesAClockGoingBackwards() {
        assertTrue(PiterfyWidgetPlan.progressDue(50_000L, 1_000L, playing = true, screenOn = true))
    }

    @Test fun updateIntervalIsNotEverySecond() {
        assertTrue(PiterfyWidgetPlan.UPDATE_EVERY_MS >= 3_000L)
    }

    // ── kolory ──

    @Test fun noCoverMeansSystemColors() {
        assertNull(PiterfyWidgetPlan.colors(null))
        assertNull(PiterfyWidgetPlan.colors(PiterfyPlayerPalette.DEFAULT))
    }

    @Test fun coverColorGivesOpaqueDarkBackgroundWithWhiteText() {
        val colors = PiterfyWidgetPlan.colors(0xFF3366AA.toInt())
        assertNotNull(colors)
        colors!!
        assertEquals(0xFF, colors.background ushr 24)
        assertEquals(0xFFFFFFFF.toInt(), colors.text)
        assertEquals(0xFFFFFFFF.toInt(), colors.icon)
        assertTrue("tekst drugorzędny jest półprzezroczysty", (colors.subtext ushr 24) in 0x80..0xE0)
        assertTrue(PiterfyCoverTheme.contrast(colors.text, colors.background) >= 4.5)
    }

    // ── sleep timer ──

    @Test fun sleepCycleGoesThroughAllSteps() {
        var step: SleepStep? = null
        val seen = mutableListOf<SleepStep>()
        step = PiterfyWidgetPlan.nextSleep(step, false)     // nic nie działało: zaczyna od 15 min
        seen += step
        repeat(4) { step = PiterfyWidgetPlan.nextSleep(step, true); seen += step!! }
        assertEquals(listOf(SleepStep.MIN_15, SleepStep.MIN_30, SleepStep.MIN_60, SleepStep.END_OF_TRACK, SleepStep.OFF), seen)
        assertEquals(SleepStep.MIN_15, PiterfyWidgetPlan.nextSleep(SleepStep.OFF, true))                  // po wyłączeniu cykl zaczyna się od nowa
    }

    @Test fun expiredTimerStartsOverFromFifteenMinutes() {
        assertEquals(SleepStep.MIN_15, PiterfyWidgetPlan.nextSleep(SleepStep.MIN_60, false))
        assertEquals(SleepStep.MIN_15, PiterfyWidgetPlan.nextSleep(null, true))
    }

    @Test fun sleepStepsAreStoredByOrdinal() {
        for (step in SleepStep.values()) assertEquals(step, PiterfyWidgetPlan.sleepStepOf(step.ordinal))
        assertNull(PiterfyWidgetPlan.sleepStepOf(99))
        assertNull(PiterfyWidgetPlan.sleepStepOf(-1))
    }

    @Test fun sleepStepMinutesMatchThePresets() {
        assertEquals(listOf(0, 15, 30, 60, 0), SleepStep.values().map { it.minutes })
        assertTrue(SleepStep.END_OF_TRACK.endOfTrack)
        assertFalse(SleepStep.MIN_30.endOfTrack)
    }

    @Test fun remainingTimeIsFormatted() {
        assertEquals("0:00", PiterfyWidgetPlan.formatRemaining(-5_000L))
        assertEquals("0:59", PiterfyWidgetPlan.formatRemaining(59_999L))
        assertEquals("12:30", PiterfyWidgetPlan.formatRemaining(750_000L))
        assertEquals("1:05:00", PiterfyWidgetPlan.formatRemaining(3_900_000L))
    }

    @Test fun captionReflectsTheTimerState() {
        assertEquals(Kind.OFF, PiterfyWidgetPlan.sleepCaption(false, false, 0L).kind)
        assertEquals(Kind.END_OF_TRACK, PiterfyWidgetPlan.sleepCaption(true, true, 0L).kind)
        val counting = PiterfyWidgetPlan.sleepCaption(true, false, 90_000L)
        assertEquals(Kind.COUNTDOWN, counting.kind)
        assertEquals("1:30", counting.remaining)
    }
}
