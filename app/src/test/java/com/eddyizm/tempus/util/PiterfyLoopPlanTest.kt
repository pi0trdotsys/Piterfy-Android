package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyLoopPlan.Decision
import com.eddyizm.tempus.util.PiterfyLoopPlan.Kind
import com.eddyizm.tempus.util.PiterfyLoopPlan.Loop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyLoopPlanTest {
    private fun seg(startS: Double, endS: Double?, text: String) =
        PiterfyTranscriptModel.Segment((startS * 1000).toLong(), endS?.let { (it * 1000).toLong() }, text, null)

    // „Hola. ¿Qué tal estás hoy? Muy bien, gracias. Y tú”: zdania rozbite na krótkie segmenty jak w napisach
    private val transcript = PiterfyTranscriptModel.Transcript("es", true, listOf(
        seg(0.0, 1.5, "Hola."),                    // 0: zdanie 1
        seg(2.0, 3.5, "¿Qué tal"),                 // 1: zdanie 2 (początek)
        seg(3.5, 5.0, "estás hoy?"),               // 2: zdanie 2 (koniec)
        seg(6.0, 7.0, "Muy bien,"),                // 3: zdanie 3
        seg(7.0, 8.5, "gracias."),                 // 4: zdanie 3
        seg(9.0, 10.0, "Y tú"),                    // 5: zdanie 4 (bez kropki na końcu)
    ))

    @Test fun sentenceInTheMiddleSpansAllItsSegments() {
        val loop = PiterfyLoopPlan.sentenceRange(transcript, 2, "ep")!!
        assertEquals(2_000L, loop.startMs)
        assertEquals(5_000L, loop.endMs)
        assertEquals(Kind.SENTENCE, loop.kind)
        assertEquals(2, loop.number)
        assertEquals(1, loop.count)
        assertEquals(0, loop.maxRepeats)
        assertEquals("ep", loop.episodeId)
    }

    @Test fun anySegmentOfTheSentenceGivesTheSameRange() {
        val a = PiterfyLoopPlan.sentenceRange(transcript, 1, "ep")!!
        val b = PiterfyLoopPlan.sentenceRange(transcript, 2, "ep")!!
        assertEquals(a, b)
        val c = PiterfyLoopPlan.sentenceRange(transcript, 3, "ep")!!
        val d = PiterfyLoopPlan.sentenceRange(transcript, 4, "ep")!!
        assertEquals(c, d)
        assertEquals(3, c.number)
        assertEquals(6_000L, c.startMs)
        assertEquals(8_500L, c.endMs)
    }

    @Test fun firstAndLastSentence() {
        assertEquals(1, PiterfyLoopPlan.sentenceRange(transcript, 0, "ep")!!.number)
        assertEquals(0L, PiterfyLoopPlan.sentenceRange(transcript, 0, "ep")!!.startMs)
        val last = PiterfyLoopPlan.sentenceRange(transcript, 5, "ep")!!
        assertEquals(4, last.number)
        assertEquals(9_000L, last.startMs)
        assertEquals(10_000L, last.endMs)
    }

    @Test fun missingEndFallsBackToTheNextSegmentOrAnEstimate() {
        val t = PiterfyTranscriptModel.Transcript("es", true, listOf(seg(1.0, null, "Una frase sin final conocido.")))
        val loop = PiterfyLoopPlan.sentenceRange(t, 0, "ep")!!
        assertTrue(loop.endMs > loop.startMs + PiterfyLoopPlan.MIN_LENGTH_MS)
    }

    @Test fun sentenceWithoutPunctuationIsCappedInLengthAndSegments() {
        val long = PiterfyTranscriptModel.Transcript("es", true, (0 until 40).map { seg(it * 3.0, it * 3.0 + 2.5, "palabra $it") })
        val loop = PiterfyLoopPlan.sentenceRange(long, 20, "ep")!!
        assertTrue(loop.endMs - loop.startMs <= PiterfyLoopPlan.MAX_SENTENCE_MS)
        val inside = (0 until 40).count { it * 3_000L >= loop.startMs && it * 3_000L < loop.endMs }
        assertTrue(inside <= PiterfyLoopPlan.MAX_SENTENCE_SEGMENTS)
    }

    @Test fun untimedTranscriptAndBadIndexGiveNothing() {
        val untimed = PiterfyTranscriptModel.Transcript("es", false, listOf(seg(0.0, null, "Hola.")))
        assertNull(PiterfyLoopPlan.sentenceRange(untimed, 0, "ep"))
        assertNull(PiterfyLoopPlan.sentenceRange(transcript, -1, "ep"))
        assertNull(PiterfyLoopPlan.sentenceRange(transcript, 99, "ep"))
    }

    @Test fun onceKindCarriesTheRepeatLimit() {
        val loop = PiterfyLoopPlan.sentenceRange(transcript, 2, "ep", maxRepeats = 1, kind = Kind.ONCE)!!
        assertEquals(Kind.ONCE, loop.kind)
        assertEquals(1, loop.maxRepeats)
        assertTrue(PiterfyLoopPlan.finished(loop))                    // pierwsze odtworzenie to już komplet
    }

    // ── rozdziały ──

    private val chapters = listOf(
        PiterfyChapters.Chapter(0, 60_000, "Intro"),
        PiterfyChapters.Chapter(60_000, 180_000, "Tema"),
        PiterfyChapters.Chapter(180_000, 240_000, "Final"),
    )

    @Test fun chapterRangeForThePositionInsideIt() {
        val loop = PiterfyLoopPlan.chapterRange(chapters, 100_000, "ep")!!
        assertEquals(60_000L, loop.startMs)
        assertEquals(180_000L, loop.endMs)
        assertEquals(2, loop.number)
        assertEquals(Kind.CHAPTER, loop.kind)
        assertEquals(1, PiterfyLoopPlan.chapterRange(chapters, 0, "ep")!!.number)
        assertEquals(3, PiterfyLoopPlan.chapterRange(chapters, 239_000, "ep")!!.number)
    }

    @Test fun noChaptersNoLoop() {
        assertNull(PiterfyLoopPlan.chapterRange(emptyList(), 10, "ep"))
        assertNull(PiterfyLoopPlan.chapterRange(listOf(PiterfyChapters.Chapter(0, 100, "x")), 10, "ep"))   // za krótki
    }

    // ── decyzje ──

    private val loop = Loop("ep", Kind.SENTENCE, 10_000, 14_000, 3, 1, 0)

    @Test fun waitsWhileThereIsTimeLeft() {
        val d = PiterfyLoopPlan.decide(loop, 11_000, 1f) as Decision.Wait
        assertEquals(PiterfyLoopPlan.MAX_DELAY_MS, d.delayMs)        // do końca ponad 2,9 s: sprawdzamy co najwyżej co MAX
    }

    @Test fun delayShrinksNearTheEndAndScalesWithSpeed() {
        val normal = (PiterfyLoopPlan.decide(loop, 13_800, 1f) as Decision.Wait).delayMs
        val fast = (PiterfyLoopPlan.decide(loop, 13_800, 2f) as Decision.Wait).delayMs
        assertEquals(140L, normal)                                    // 14000 - 60 - 13800
        assertEquals(70L, fast)                                       // przy 2× ten sam odcinek mija dwa razy szybciej
        val tiny = (PiterfyLoopPlan.decide(loop, 13_935, 1f) as Decision.Wait).delayMs
        assertEquals(PiterfyLoopPlan.MIN_DELAY_MS, tiny)
    }

    @Test fun restartsAtOrPastTheEnd() {
        assertEquals(Decision.Restart, PiterfyLoopPlan.decide(loop, 13_940, 1f))
        assertEquals(Decision.Restart, PiterfyLoopPlan.decide(loop, 14_000, 1f))
        assertEquals(Decision.Restart, PiterfyLoopPlan.decide(loop, 20_000, 1f))
    }

    @Test fun nonsenseSpeedFallsBackToNormal() {
        val a = (PiterfyLoopPlan.decide(loop, 13_800, 0f) as Decision.Wait).delayMs
        val b = (PiterfyLoopPlan.decide(loop, 13_800, Float.NaN) as Decision.Wait).delayMs
        assertEquals(140L, a)
        assertEquals(140L, b)
    }

    @Test fun counterGrowsOnEveryRestart() {
        val again = PiterfyLoopPlan.restarted(PiterfyLoopPlan.restarted(loop))
        assertEquals(3, again.count)
        assertEquals(loop.startMs, again.startMs)
        assertFalse(PiterfyLoopPlan.finished(again))                  // pętla bez limitu nie kończy się sama
    }

    @Test fun finiteLoopEndsAfterItsRepeats() {
        val three = loop.copy(maxRepeats = 3)
        assertFalse(PiterfyLoopPlan.finished(three))
        assertFalse(PiterfyLoopPlan.finished(PiterfyLoopPlan.restarted(three)))
        assertTrue(PiterfyLoopPlan.finished(PiterfyLoopPlan.restarted(PiterfyLoopPlan.restarted(three))))
    }

    // ── ręczne przewinięcie ──

    @Test fun seekInsideTheLoopKeepsIt() {
        assertNotNull(PiterfyLoopPlan.afterUserSeek(loop, 12_000))
        assertNotNull(PiterfyLoopPlan.afterUserSeek(loop, 10_000 - PiterfyLoopPlan.SEEK_TOLERANCE_MS))
        assertNotNull(PiterfyLoopPlan.afterUserSeek(loop, 14_000 + PiterfyLoopPlan.SEEK_TOLERANCE_MS))
    }

    @Test fun seekOutsideTheLoopEndsIt() {
        assertNull(PiterfyLoopPlan.afterUserSeek(loop, 5_000))
        assertNull(PiterfyLoopPlan.afterUserSeek(loop, 14_000 + PiterfyLoopPlan.SEEK_TOLERANCE_MS + 1))
        assertNull(PiterfyLoopPlan.afterUserSeek(loop, 0))
    }

    @Test fun onceAndEstimateHelpers() {
        val once = PiterfyLoopPlan.once("ep", 5_000, 5_100)
        assertEquals(Kind.ONCE, once.kind)
        assertTrue(once.endMs - once.startMs >= PiterfyLoopPlan.MIN_LENGTH_MS)
        assertEquals(1, once.maxRepeats)
        assertEquals(0L, PiterfyLoopPlan.once("ep", -50, 10_000).startMs)
        assertEquals(1_000L + 2_000L, PiterfyLoopPlan.estimatedEndMs(1_000, "Hola."))                // krótkie: co najmniej 2 s
        assertEquals(0L + 12_000L, PiterfyLoopPlan.estimatedEndMs(0, "x".repeat(1_000)))            // długie: najwyżej 12 s
    }
}
