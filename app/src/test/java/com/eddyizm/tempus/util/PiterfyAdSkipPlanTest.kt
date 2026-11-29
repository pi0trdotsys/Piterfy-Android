package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyAdSkipPlan.Decision
import com.eddyizm.tempus.util.PiterfyAdSkipPlan.Kind
import com.eddyizm.tempus.util.PiterfyAdSkipPlan.Segment
import com.eddyizm.tempus.util.PiterfyAdSkipPlan.Settings
import com.eddyizm.tempus.util.PiterfyAdSkipPlan.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyAdSkipPlanTest {
    private val duration = 3_600_000L
    private val ad = Segment(600_000, 645_000, Kind.SPONSOR, 0.9)      // reklama 10:00–10:45
    private val on = Settings()

    private fun eligible(vararg s: Segment, settings: Settings = on, duration: Long = this.duration) =
        PiterfyAdSkipPlan.eligible(s.toList(), settings, duration)

    private fun tick(segments: List<Segment>, state: State, position: Long, playing: Boolean = true, speed: Float = 1f, elapsed: Long = 500L) =
        PiterfyAdSkipPlan.decide(segments, state, position, playing, speed, elapsed, duration)

    // ── które przedziały wolno pomijać ──

    @Test fun keepsConfidentSponsorsAndPromosAndDropsTheRest() {
        val list = eligible(
            ad,
            Segment(1_000_000, 1_030_000, Kind.PROMO, 0.85),
            Segment(1_500_000, 1_530_000, Kind.SPONSOR, 0.79),      // za mała pewność
            Segment(0, 20_000, Kind.INTRO, 0.99),                    // intro domyślnie nie
            Segment(2_000_000, 2_002_000, Kind.SPONSOR, 0.95),       // za krótki (2 s)
        )
        assertEquals(listOf(600_000L, 1_000_000L), list.map { it.startMs })
    }

    @Test fun introAndOutroOnlyWhenAsked() {
        val intro = Segment(0, 20_000, Kind.INTRO, 0.99)
        val outro = Segment(3_540_000, 3_590_000, Kind.OUTRO, 0.99)
        assertTrue(eligible(intro, outro).isEmpty())
        assertEquals(2, eligible(intro, outro, settings = Settings(includeIntroOutro = true)).size)
    }

    @Test fun disabledSkipsNothing() {
        assertTrue(eligible(ad, settings = Settings(enabled = false)).isEmpty())
    }

    @Test fun customThresholdIsRespected() {
        val shaky = Segment(100_000, 140_000, Kind.SPONSOR, 0.7)
        assertTrue(eligible(shaky).isEmpty())
        assertEquals(1, eligible(shaky, settings = Settings(minConfidence = 0.6)).size)
    }

    @Test fun adjacentSegmentsMergeIntoOneSkip() {
        val list = eligible(
            Segment(600_000, 630_000, Kind.SPONSOR, 0.9),
            Segment(630_500, 660_000, Kind.PROMO, 0.85),
        )
        assertEquals(1, list.size)
        assertEquals(600_000L, list[0].startMs)
        assertEquals(660_000L, list[0].endMs)
        assertEquals(0.85, list[0].confidence, 1e-9)
    }

    @Test fun overlongSingleSegmentIsRejected() {
        assertTrue(eligible(Segment(0, 20 * 60_000L, Kind.SPONSOR, 0.99)).isEmpty())
    }

    @Test fun suspiciouslyLargeTotalDisablesEverything() {
        // 3 × 10 min z 1 godziny = 50 % odcinka: to na pewno błąd rozpoznania
        val list = eligible(
            Segment(100_000, 700_000, Kind.SPONSOR, 0.99),
            Segment(1_000_000, 1_600_000, Kind.SPONSOR, 0.99),
            Segment(2_000_000, 2_600_000, Kind.SPONSOR, 0.99),
        )
        assertTrue(list.isEmpty())
    }

    @Test fun parseKindIsCaseInsensitiveAndRejectsUnknown() {
        assertEquals(Kind.PROMO, PiterfyAdSkipPlan.parseKind(" Promo "))
        assertNull(PiterfyAdSkipPlan.parseKind("ad"))
        assertNull(PiterfyAdSkipPlan.parseKind(null))
    }

    // ── kiedy skakać ──

    @Test fun skipsWhenPlaybackEntersTheSegmentNaturally() {
        val segments = eligible(ad)
        val state = State()
        assertTrue(tick(segments, state, 599_500) is Decision.None)
        val decision = tick(segments, state, 600_200)
        assertTrue(decision is Decision.Skip)
        decision as Decision.Skip
        assertEquals(645_000L, decision.toMs)
        assertEquals(44_800L, decision.skippedMs)
        assertEquals(600_000L, decision.segment.startMs)
    }

    @Test fun doesNotSkipWhenTheUserSeekedIntoTheMiddle() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 100_000)                         // wcześniejsza kontrola
        assertTrue(tick(segments, state, 620_000) is Decision.None)   // skok o 520 s = przewinięcie
        assertTrue(tick(segments, state, 620_500) is Decision.None)   // dalej jesteśmy w środku
    }

    @Test fun doesNotSkipWhenResumingInTheMiddleWithUnknownPosition() {
        val segments = eligible(ad)
        val state = State()                                    // pozycja nieznana: start odcinka albo po pauzie
        assertTrue(tick(segments, state, 620_000) is Decision.None)
    }

    @Test fun skipsWhenSeekedToTheStartOfTheSegment() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 100_000)
        assertTrue(tick(segments, state, 600_000) is Decision.Skip)   // np. „następny rozdział” trafia na reklamę
    }

    @Test fun skipsWhenTheEpisodeStartsOnTheAd() {
        val intro = Segment(0, 30_000, Kind.SPONSOR, 0.95)
        val state = State()
        assertTrue(tick(eligible(intro), state, 300) is Decision.Skip)
    }

    @Test fun doesNotSkipWhilePausedAndForgetsThePosition() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 599_800)
        assertTrue(tick(segments, state, 600_100, playing = false) is Decision.None)
        assertEquals(-1L, state.lastPositionMs)
    }

    @Test fun fastPlaybackStillCountsAsNaturalEntry() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 598_000, speed = 3f)
        // przy 3× w 500 ms pozycja przesuwa się o 1,5 s: 598 000 → 600 100 (2,1 s) mieści się w tolerancji z zapasem
        assertTrue(tick(segments, state, 600_100, speed = 3f) is Decision.Skip)
    }

    @Test fun slowThreadStallDoesNotBreakNaturalEntry() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 597_000)
        // 6 s zegara między kontrolami (blokada wątku): pozycja przesunęła się o 6,5 s, to nadal normalne odtwarzanie
        val decision = tick(segments, state, 603_500, elapsed = 6_000)
        assertTrue(decision is Decision.Skip)
        assertEquals(41_500L, (decision as Decision.Skip).skippedMs)
        // a taki sam skok bez blokady zegara to przewinięcie: nie ruszamy
        val other = State()
        tick(segments, other, 597_000)
        assertTrue(tick(segments, other, 603_500, elapsed = 500) is Decision.None)
    }

    @Test fun declinedSegmentIsNeverSkippedAgain() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 599_800)
        state.decline(600_000)
        state.forgetPosition()
        assertTrue(tick(segments, state, 600_000) is Decision.None)
        tick(segments, state, 599_900)
        assertTrue(tick(segments, state, 600_200) is Decision.None)
    }

    @Test fun skipDoesNotLoopAfterLanding() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 599_900)
        assertTrue(tick(segments, state, 600_300) is Decision.Skip)
        state.forgetPosition()
        assertTrue(tick(segments, state, 645_000) is Decision.None)
        assertTrue(tick(segments, state, 645_500) is Decision.None)
    }

    @Test fun doesNotJumpForTheLastFewMilliseconds() {
        val segments = eligible(ad)
        val state = State()
        tick(segments, state, 644_000)
        assertTrue(tick(segments, state, 644_000 + 100) is Decision.None)   // do końca 0,9 s < MIN_REMAINING
    }

    @Test fun skipTargetIsClampedToTheDuration() {
        val tail = Segment(3_570_000, 3_700_000, Kind.OUTRO, 0.99)
        val state = State()
        val segments = PiterfyAdSkipPlan.eligible(listOf(tail), Settings(includeIntroOutro = true), 0)
        val decision = PiterfyAdSkipPlan.decide(segments, state, 3_570_200, true, 1f, 500, duration)
        decision as Decision.Skip
        assertEquals(duration, decision.toMs)
    }

    // ── czas następnej kontroli i pomocnicze ──

    @Test fun nextCheckGetsPreciseJustBeforeASegment() {
        val segments = eligible(ad)
        assertEquals(500L, PiterfyAdSkipPlan.nextCheckDelayMs(segments, 100_000, 1f))
        assertEquals(300L, PiterfyAdSkipPlan.nextCheckDelayMs(segments, 599_700, 1f))
        assertEquals(150L, PiterfyAdSkipPlan.nextCheckDelayMs(segments, 599_700, 2f))
        assertEquals(60L, PiterfyAdSkipPlan.nextCheckDelayMs(segments, 599_990, 1f))
        assertEquals(500L, PiterfyAdSkipPlan.nextCheckDelayMs(segments, 700_000, 1f))
    }

    @Test fun coveringMarksChaptersInsideAds() {
        val segments = eligible(ad)
        assertEquals(ad, PiterfyAdSkipPlan.covering(segments, 600_000, 645_000))
        assertEquals(ad, PiterfyAdSkipPlan.covering(segments, 590_000, 640_000))     // ponad połowa w reklamie
        assertNull(PiterfyAdSkipPlan.covering(segments, 500_000, 640_000))           // reklama to mniej niż połowa
        assertEquals(ad, PiterfyAdSkipPlan.covering(segments, 610_000, 610_000))     // rozdział bez końca: liczy się początek
        assertNull(PiterfyAdSkipPlan.covering(segments, 0, 100_000))
    }

    @Test fun formatsTheSkippedLength() {
        assertEquals("0:45", PiterfyAdSkipPlan.formatLength(45_000))
        assertEquals("1:05", PiterfyAdSkipPlan.formatLength(65_000))
    }

    @Test fun totalSkippedTimeIsSplitIntoHoursAndMinutes() {
        assertEquals(0 to 0, PiterfyAdSkipPlan.totalParts(0))
        assertEquals(0 to 0, PiterfyAdSkipPlan.totalParts(-5))
        assertEquals(0 to 1, PiterfyAdSkipPlan.totalParts(20_000))              // poniżej minuty liczymy jako 1 min
        assertEquals(0 to 45, PiterfyAdSkipPlan.totalParts(45 * 60_000L))
        assertEquals(3 to 12, PiterfyAdSkipPlan.totalParts((3 * 60 + 12) * 60_000L + 10_000))
    }
}
