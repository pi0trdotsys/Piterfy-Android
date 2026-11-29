package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyDjModel.Features
import com.eddyizm.tempus.util.PiterfyDjPlan.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyDjPlanTest {
    private val long = 240_000L

    private fun f(bpm: Double? = 128.0, key: String? = "8A", energy: Double? = 0.6, bpmConf: Double = 0.9, keyConf: Double = 0.8,
                  intro: Double = 0.0, outro: Double = 0.0) = Features(bpm, bpmConf, key, keyConf, energy, intro, outro)

    private fun plan(a: Features?, b: Features?, max: Long = 8000, aLen: Long = long, bLen: Long = long) = PiterfyDjPlan.transition(a, b, max, aLen, bLen)

    @Test fun noFeaturesMeansNoPlan() {
        assertNull(plan(null, f()))
        assertNull(plan(f(), null))
        assertNull(plan(null, null))
        // cechy bez niczego pewnego (ani tempa, ani tonacji, ani energii, ani ciszy): też dotychczasowe zachowanie
        val empty = f(bpm = null, key = null, energy = null)
        assertNull(plan(empty, empty))
    }

    @Test fun tooShortTracksGiveNoPlan() {
        assertNull(plan(f(), f(), aLen = 800, bLen = long))
    }

    @Test fun matchingTempoAndKeyGetBeatQuantisedLongFade() {
        val p = plan(f(128.0, "8A"), f(130.0, "9A"), max = 8000)!!
        assertEquals(Kind.LONG, p.kind)
        assertTrue(p.beatAligned)
        assertEquals(Math.round(16 * 60_000.0 / 128.0), p.durationMs)      // 16 uderzeń = 7,5 s mieści się w 8 s
    }

    @Test fun beatLengthFallsBackToEightAndFourBeats() {
        assertEquals(Math.round(8 * 60_000.0 / 128.0), plan(f(128.0), f(128.0), max = 5000)!!.durationMs)   // 8 uderzeń = 3,75 s
        assertEquals(Math.round(4 * 60_000.0 / 128.0), plan(f(128.0), f(128.0), max = 2000)!!.durationMs)   // 4 uderzenia = 1,875 s
        assertEquals(1000L, plan(f(60.0), f(60.0), max = 1000)!!.durationMs)                                // 4 uderzenia = 4 s: za długo, zostaje limit
    }

    @Test fun halfAndDoubleTimeAreBeatMatched() {
        val p = plan(f(70.0), f(140.0))!!
        assertTrue(p.beatAligned)
    }

    @Test fun planNeverExceedsTheUsersSettingOrHalfOfTheTracks() {
        assertTrue(plan(f(), f(), max = 3000)!!.durationMs <= 3000)
        assertTrue(plan(f(), f(), max = 8000, aLen = 6000)!!.durationMs <= 3000)
        assertTrue(plan(f(), f(), max = 8000, bLen = 5000)!!.durationMs <= 2500)
    }

    @Test fun harmonicKeysAloneKeepTheFullFade() {
        val p = plan(f(bpm = 100.0, key = "5A"), f(bpm = 128.0, key = "5B"), max = 6000)!!      // tempa różne, tonacje względne
        // tempa się nie zgadzają (bpmClash), ale tonacje pasują: zostaje pełna długość
        assertEquals(Kind.NORMAL, p.kind)
        assertEquals(6000L, p.durationMs)
        assertFalse(p.beatAligned)
    }

    @Test fun clashingKeysOrTemposShortenTheFade() {
        val p = plan(f(bpm = 100.0, key = "1A", energy = 0.5), f(bpm = 128.0, key = "7B", energy = 0.55), max = 8000)!!
        assertEquals(Kind.SHORT, p.kind)
        assertEquals(3200L, p.durationMs)                      // 40 % limitu
        assertTrue(p.durationMs >= 1200)
    }

    @Test fun shortFadeNeverBelowTwelveHundredUnlessTheLimitIsSmaller() {
        val p = plan(f(bpm = 100.0, key = "1A"), f(bpm = 128.0, key = "7B"), max = 2000)!!
        assertEquals(Kind.SHORT, p.kind)
        assertEquals(1200L, p.durationMs)
        assertEquals(1000L, plan(f(bpm = 100.0, key = "1A"), f(bpm = 128.0, key = "7B"), max = 1000)!!.durationMs)
    }

    @Test fun bigEnergyJumpWithoutMatchShortensTheFade() {
        val p = plan(f(bpm = null, key = null, energy = 0.1), f(bpm = null, key = null, energy = 0.9), max = 8000)!!
        assertEquals(Kind.SHORT, p.kind)
    }

    @Test fun everythingClashingBecomesAHardCut() {
        val p = plan(f(bpm = 100.0, key = "1A", energy = 0.1), f(bpm = 128.0, key = "7B", energy = 0.9), max = 8000)!!
        assertEquals(Kind.HARD_CUT, p.kind)
        assertEquals(300L, p.durationMs)
        assertFalse(p.beatAligned)
    }

    @Test fun lowConfidenceNeverBeatMatchesAndNeverClashes() {
        // tempa pasują, ale pewność niska: żadnego dopasowania do uderzeń, żadnego skracania z powodu tempa
        val p = plan(f(bpm = 128.0, bpmConf = 0.2, key = null, energy = 0.5), f(bpm = 128.0, bpmConf = 0.2, key = null, energy = 0.5))!!
        assertFalse(p.beatAligned)
        assertEquals(8000L, p.durationMs)
        // tempa się różnią, ale pewność niska: nie traktujemy tego jako konfliktu
        val q = plan(f(bpm = 100.0, bpmConf = 0.3, key = null, energy = 0.5), f(bpm = 170.0, bpmConf = 0.3, key = null, energy = 0.5))!!
        assertEquals(Kind.NORMAL, q.kind)
        assertEquals(8000L, q.durationMs)
    }

    @Test fun lowKeyConfidenceIsIgnored() {
        val p = plan(f(bpm = null, key = "1A", keyConf = 0.2, energy = 0.5), f(bpm = null, key = "7B", keyConf = 0.2, energy = 0.5))!!
        assertEquals(Kind.NORMAL, p.kind)
    }

    @Test fun quietOutroAndIntroAreSkipped() {
        val p = plan(f(outro = 5.0), f(intro = 3.0))!!
        assertEquals(4000L, p.tailMs)                          // 80 % ciszy na końcu
        assertEquals(2100L, p.introMs)                         // 70 % ciszy na początku
    }

    @Test fun skippedPartsAreCapped() {
        val p = plan(f(outro = 30.0), f(intro = 30.0))!!
        assertEquals(6000L, p.tailMs)
        assertEquals(4000L, p.introMs)
        val short = plan(f(outro = 30.0), f(intro = 30.0), aLen = 20_000, bLen = 20_000)!!
        assertTrue(short.tailMs <= 5000)                       // najwyżej ćwierć utworu
        assertTrue(short.introMs <= 5000)
    }

    @Test fun smallSilenceIsNotWorthSkipping() {
        val p = plan(f(outro = 1.0), f(intro = 1.0))!!
        assertEquals(0L, p.tailMs)
        assertEquals(0L, p.introMs)
    }

    @Test fun onlySilenceInformationStillGivesAPlan() {
        val bare = Features(null, 0.0, null, 0.0, null, 1.0, 5.0)
        val p = plan(bare, bare.copy(introS = 3.0, outroS = 0.0))
        assertNotNull(p)
        assertTrue(p!!.tailMs > 0)
        assertEquals(8000L, p.durationMs)
    }

    @Test fun beatMillisHelper() {
        assertEquals(7500L, PiterfyDjPlan.beatMillis(128.0, 10_000))
        assertEquals(3750L, PiterfyDjPlan.beatMillis(128.0, 7000))
        assertEquals(1875L, PiterfyDjPlan.beatMillis(128.0, 3000))
        assertEquals(1500L, PiterfyDjPlan.beatMillis(128.0, 1500))
        assertEquals(5000L, PiterfyDjPlan.beatMillis(0.0, 5000))
    }
}
