package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyDjModel.Camelot
import com.eddyizm.tempus.util.PiterfyDjModel.Features
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyDjModelTest {
    private val sample = """
        {"v":1,"features":{
          "a":{"bpm":128.0,"bpm_conf":0.9,"key":"8A","key_conf":0.7,"energy":0.72,"intro_s":2.5,"outro_s":4.0},
          "b":{"bpm":null,"bpm_conf":0.0,"key":null,"key_conf":0.0,"energy":0.3,"intro_s":0,"outro_s":0},
          "c":{"bpm":10.0,"key":"13Z","energy":null},
          "d":"nie obiekt"},
         "pending":["p1","p2",""]}
    """.trimIndent()

    @Test fun parsesFeaturesAndPending() {
        val batch = PiterfyDjModel.parseBatch(200, sample)!!
        assertEquals(setOf("a", "b"), batch.features.keys)             // c: poza zakresem i zła tonacja, bez energii = nic; d: nie obiekt
        assertEquals(setOf("p1", "p2"), batch.pending)
        val a = batch.features.getValue("a")
        assertEquals(128.0, a.bpm!!, 0.0)
        assertEquals("8A", a.key)
        assertEquals(0.72, a.energy!!, 0.0)
        assertEquals(2.5, a.introS, 0.0)
        assertEquals(4.0, a.outroS, 0.0)
        assertNull(batch.features.getValue("b").bpm)
    }

    @Test fun clampsAndDefaultsValues() {
        val body = """{"v":1,"features":{"x":{"bpm":120,"key":"3b","energy":1.7,"intro_s":-4,"outro_s":900}},"pending":[]}"""
        val f = PiterfyDjModel.parseBatch(200, body)!!.features.getValue("x")
        assertEquals(1.0, f.energy!!, 0.0)
        assertEquals(1.0, f.bpmConf, 0.0)         // bez pewności w odpowiedzi: ufamy wartości
        assertEquals("3B", f.key)
        assertEquals(0.0, f.introS, 0.0)
        assertEquals(120.0, f.outroS, 0.0)
    }

    @Test fun badResponsesAreNull() {
        assertNull(PiterfyDjModel.parseBatch(404, sample))
        assertNull(PiterfyDjModel.parseBatch(200, "nie json"))
        assertNull(PiterfyDjModel.parseBatch(200, null))
        assertNull(PiterfyDjModel.parseBatch(200, """{"v":2,"features":{}}"""))
        assertNull(PiterfyDjModel.parseBatch(200, "[1,2]"))
        assertNotNull(PiterfyDjModel.parseBatch(200, """{"v":1}"""))         // brak pól to pusta, ale poprawna odpowiedź
    }

    @Test fun requestBodyDeduplicatesAndCaps() {
        assertEquals("""{"ids":["a","b"]}""", PiterfyDjModel.requestBody(listOf("a", "", "b", "a")))
        val many = (1..300).map { "id$it" }
        val body = PiterfyDjModel.requestBody(many)
        assertEquals(PiterfyDjModel.MAX_IDS, Regex("\"id\\d+\"").findAll(body).count())
    }

    @Test fun retryDelaysGrowThenStop() {
        assertEquals(15_000L, PiterfyDjModel.retryDelayMs(0))
        assertEquals(60_000L, PiterfyDjModel.retryDelayMs(1))
        assertEquals(300_000L, PiterfyDjModel.retryDelayMs(2))
        assertNull(PiterfyDjModel.retryDelayMs(3))
    }

    @Test fun camelotParsingAndLabel() {
        assertEquals(Camelot(8, true), Camelot.parse("8a"))
        assertEquals(Camelot(12, false), Camelot.parse(" 12B "))
        assertNull(Camelot.parse("13A"))
        assertNull(Camelot.parse("0B"))
        assertNull(Camelot.parse("8C"))
        assertNull(Camelot.parse(null))
        assertEquals("5B", Camelot(5, false).label())
    }

    @Test fun keyDistanceFollowsTheWheel() {
        assertEquals(0, PiterfyDjModel.keyDistance("8A", "8A"))
        assertEquals(1, PiterfyDjModel.keyDistance("8A", "9A"))      // sąsiad
        assertEquals(1, PiterfyDjModel.keyDistance("8A", "7A"))
        assertEquals(1, PiterfyDjModel.keyDistance("8A", "8B"))      // względna (moll ↔ dur)
        assertEquals(2, PiterfyDjModel.keyDistance("8A", "9B"))      // po przekątnej
        assertEquals(1, PiterfyDjModel.keyDistance("12A", "1A"))     // koło się zamyka
        assertEquals(6, PiterfyDjModel.keyDistance("1A", "7A"))
        assertEquals(7, PiterfyDjModel.keyDistance("1A", "7B"))
        assertNull(PiterfyDjModel.keyDistance("8A", null))
        assertNull(PiterfyDjModel.keyDistance("zły", "8A"))
    }

    @Test fun bpmCompatibility() {
        assertTrue(PiterfyDjModel.bpmCompatible(128.0, 128.0))
        assertTrue(PiterfyDjModel.bpmCompatible(128.0, 132.0))        // ≈3 %
        assertFalse(PiterfyDjModel.bpmCompatible(128.0, 140.0))       // ≈9 %
        assertTrue(PiterfyDjModel.bpmCompatible(70.0, 140.0))         // połowa
        assertTrue(PiterfyDjModel.bpmCompatible(140.0, 70.0))
        assertFalse(PiterfyDjModel.bpmCompatible(100.0, 150.0))
        assertFalse(PiterfyDjModel.bpmCompatible(0.0, 120.0))
    }

    @Test fun bpmDistanceFoldsOctaves() {
        assertEquals(0.0, PiterfyDjModel.bpmDistance(120.0, 120.0), 1e-9)
        assertEquals(0.0, PiterfyDjModel.bpmDistance(60.0, 120.0), 1e-9)
        assertEquals(1.0, PiterfyDjModel.bpmDistance(100.0, 100.0 * Math.sqrt(2.0)), 1e-6)   // pół oktawy: najdalej
        assertTrue(PiterfyDjModel.bpmDistance(120.0, 126.0) < PiterfyDjModel.bpmDistance(120.0, 150.0))
        assertEquals(1.0, PiterfyDjModel.bpmDistance(0.0, 120.0), 0.0)
    }

    @Test fun badgeNeedsConfidence() {
        val sure = Features(128.4, 0.9, "8A", 0.8, 0.5, 0.0, 0.0)
        assertEquals("128 BPM · 8A", sure.badge())
        assertEquals("128 BPM", sure.copy(keyConf = 0.1).badge())
        assertEquals("8A", sure.copy(bpmConf = 0.2).badge())
        assertNull(sure.copy(bpmConf = 0.2, keyConf = 0.1).badge())
        assertNull(Features(null, 0.0, null, 0.0, 0.5, 0.0, 0.0).badge())
    }
}
