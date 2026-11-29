package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfySeekBackPlan.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfySeekBackPlanTest {
    private val long = 90 * 60_000L          // odcinek 1,5 godziny
    private val t0 = 1_000_000L

    private fun seek(prev: Mark?, from: Long, to: Long, now: Long = t0, duration: Long = long, id: String = "ep") =
        PiterfySeekBackPlan.onUserSeek(prev, id, from, to, duration, now)

    @Test fun bigJumpInALongEpisodeRemembersTheOldPosition() {
        val mark = seek(null, 12 * 60_000L + 3_000, 45 * 60_000L + 10_000)!!
        assertEquals(723_000L, mark.fromMs)
        assertEquals(2_710_000L, mark.toMs)
        assertFalse(mark.swapped)
    }

    @Test fun smallJumpsAreIgnored() {
        assertNull(seek(null, 100_000, 120_000))                 // 20 s
        assertNull(seek(null, 100_000, 80_000))                  // -20 s
        assertNotNullJump(seek(null, 100_000, 130_000))          // dokładnie 30 s liczy się
    }

    @Test fun resumingASavedPositionFromTheStartIsNotAnAccidentalSeek() {
        // otwarcie odcinka: pozycja 0:00 → zapisane 1:28:29 to wznowienie, nie przewinięcie użytkownika
        assertNull(seek(null, 0, 88 * 60_000L + 29_000))
        assertNull(seek(null, 5_000, 88 * 60_000L + 29_000))
        assertNotNullJump(seek(null, 10_000, 88 * 60_000L))      // od 10 s liczy się jak zwykłe przewinięcie
    }

    private fun assertNotNullJump(mark: Mark?) = assertTrue(mark != null)

    @Test fun backwardsJumpsCountToo() {
        val mark = seek(null, 2_000_000, 600_000)!!
        assertEquals(2_000_000L, mark.fromMs)
        assertEquals(600_000L, mark.toMs)
    }

    @Test fun shortItemsNeverGetAHint() {
        assertNull(seek(null, 30_000, 200_000, duration = 9 * 60_000L))
        assertNull(seek(null, 30_000, 200_000, duration = 0))
        assertTrue(seek(null, 30_000, 200_000, duration = 10 * 60_000L) != null)   // dokładnie 10 min już tak (długi miks)
    }

    @Test fun aQuickSeriesKeepsTheOriginalPositionNotAnIntermediateOne() {
        // przeciąganie suwaka: kilka skoków co sekundę
        var mark = seek(null, 723_000, 1_500_000, now = t0)
        mark = seek(mark, 1_500_000, 2_200_000, now = t0 + 1_000)
        mark = seek(mark, 2_200_000, 2_710_000, now = t0 + 2_500)
        assertEquals(723_000L, mark!!.fromMs)                    // zawsze 12:03, nigdy pośrednie
        assertEquals(2_710_000L, mark.toMs)
        assertEquals(t0 + 2_500, mark.atMs)
    }

    @Test fun aSeriesIsABrokenOnceTheGapExceedsTheWindow() {
        val first = seek(null, 723_000, 2_710_000, now = t0)
        val later = seek(first, 2_710_000, 4_000_000, now = t0 + PiterfySeekBackPlan.SERIES_WINDOW_MS + 1)!!
        assertEquals(2_710_000L, later.fromMs)                   // nowa seria: wracamy do 45:10, nie do 12:03
        assertEquals(4_000_000L, later.toMs)
    }

    @Test fun seriesWindowIsMeasuredFromTheLastSeekOfTheSeries() {
        var mark = seek(null, 723_000, 1_500_000, now = t0)
        mark = seek(mark, 1_500_000, 2_000_000, now = t0 + 10_000)
        mark = seek(mark, 2_000_000, 2_500_000, now = t0 + 20_000)   // 20 s od początku, ale 10 s od ostatniego: ta sama seria
        assertEquals(723_000L, mark!!.fromMs)
    }

    @Test fun finetuningBackNextToTheOriginalCancelsTheHint() {
        val mark = seek(null, 723_000, 2_710_000, now = t0)
        val back = seek(mark, 2_710_000, 735_000, now = t0 + 2_000)     // wróciliśmy ręcznie w okolice 12:03 (12 s różnicy)
        assertNull(back)
    }

    @Test fun smallAdjustmentInsideASeriesKeepsTheMarkAndUpdatesTheLanding() {
        val mark = seek(null, 723_000, 2_710_000, now = t0)
        val tuned = seek(mark, 2_710_000, 2_725_000, now = t0 + 2_000)!!  // korekta o 15 s po dużym skoku
        assertEquals(723_000L, tuned.fromMs)
        assertEquals(2_725_000L, tuned.toMs)
    }

    @Test fun aSmallSeekLaterDoesNotDisturbAnExistingMark() {
        val mark = seek(null, 723_000, 2_710_000, now = t0)
        val same = seek(mark, 2_800_000, 2_820_000, now = t0 + 60_000)        // 20 s po upływie okna serii
        assertEquals(mark, same)
    }

    @Test fun marksOfOtherEpisodesDoNotJoinTheSeries() {
        val other = Mark("other", 100_000, 900_000, t0)
        val mark = PiterfySeekBackPlan.onUserSeek(other, "ep", 500_000, 2_000_000, long, t0 + 1_000)!!
        assertEquals("ep", mark.episodeId)
        assertEquals(500_000L, mark.fromMs)
    }

    @Test fun goingBackSwapsTheMarkSoItCanGoTheOtherWay() {
        val mark = Mark("ep", 723_000, 2_710_000, t0)
        val back = PiterfySeekBackPlan.swap(mark, t0 + 5_000)
        assertEquals(2_710_000L, back.fromMs)                    // „Do 45:10”
        assertEquals(723_000L, back.toMs)
        assertTrue(back.swapped)
        val again = PiterfySeekBackPlan.swap(back, t0 + 9_000)
        assertEquals(723_000L, again.fromMs)
        assertFalse(again.swapped)
    }

    @Test fun aNewSeekAfterGoingBackStartsAFreshSeriesNotAContinuation() {
        val swapped = PiterfySeekBackPlan.swap(Mark("ep", 723_000, 2_710_000, t0), t0)
        val next = seek(swapped, 723_000, 1_800_000, now = t0 + 2_000)!!
        assertEquals(723_000L, next.fromMs)
        assertFalse(next.swapped)
        assertEquals(1_800_000L, next.toMs)
    }

    @Test fun theHintClearsAfterAMinuteOfPlayback() {
        assertFalse(PiterfySeekBackPlan.shouldClear(59_999))
        assertTrue(PiterfySeekBackPlan.shouldClear(60_000))
    }

    // ── pamięć ──

    @Test fun keepsOnlyTheMostRecentEpisodes() {
        var list = emptyList<Mark>()
        for (i in 1..7) list = PiterfySeekBackPlan.put(list, Mark("ep$i", i * 1000L, i * 2000L, t0 + i))
        assertEquals(listOf("ep7", "ep6", "ep5", "ep4", "ep3"), list.map { it.episodeId })
        assertNull(PiterfySeekBackPlan.find(list, "ep1"))
        assertEquals(3000L, PiterfySeekBackPlan.find(list, "ep3")!!.fromMs)
    }

    @Test fun updatingAnEpisodeReplacesAndMovesItToTheFront() {
        var list = PiterfySeekBackPlan.put(emptyList(), Mark("a", 1, 2, t0))
        list = PiterfySeekBackPlan.put(list, Mark("b", 3, 4, t0))
        list = PiterfySeekBackPlan.put(list, Mark("a", 9, 10, t0 + 1))
        assertEquals(listOf("a", "b"), list.map { it.episodeId })
        assertEquals(9L, list[0].fromMs)
        assertEquals(listOf("a"), PiterfySeekBackPlan.remove(list, "b").map { it.episodeId })
    }

    @Test fun survivesAnEncodeDecodeRoundTripAndBadData() {
        val list = listOf(Mark("ep 1/ą", 723_000, 2_710_000, t0, true), Mark("ep2", 5, 6, t0 + 1))
        assertEquals(list, PiterfySeekBackPlan.decode(PiterfySeekBackPlan.encode(list)))
        assertTrue(PiterfySeekBackPlan.decode(null).isEmpty())
        assertTrue(PiterfySeekBackPlan.decode("to nie json").isEmpty())
        assertTrue(PiterfySeekBackPlan.decode("""{"nie":"lista"}""").isEmpty())
        assertEquals(1, PiterfySeekBackPlan.decode("""[{"id":"x","from":1,"to":2,"at":3,"swapped":false},{"id":"","from":1}]""").size)
    }

    @Test fun formatsTimesLikeChapters() {
        assertEquals("12:03", PiterfySeekBackPlan.clock(723_000))
        assertEquals("1:02:03", PiterfySeekBackPlan.clock(3_723_000))
    }
}
