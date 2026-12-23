package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyArtSizeTest {
    @Test fun missingOrWrongSizeMeansTheOriginal() {
        listOf(null, "", "abc", "0", "-5", "99999999999").forEach { assertEquals("$it", 0, PiterfyArtSize.parse(it)) }
    }

    @Test fun sizeStaysInBoundsAndHasFewVariants() {
        assertEquals(64, PiterfyArtSize.parse("1"))
        assertEquals(256, PiterfyArtSize.parse("200"))
        assertEquals(256, PiterfyArtSize.parse("256"))
        assertEquals(512, PiterfyArtSize.parse("4000"))
        assertEquals(8, (1..5000).map { PiterfyArtSize.normalize(it) }.toSet().size)
    }

    @Test fun lightModeCapsWhatTheCarAsksFor() {
        assertEquals(256, PiterfyArtSize.forCar(0, true))
        assertEquals(320, PiterfyArtSize.forCar(800, true))
        assertEquals(128, PiterfyArtSize.forCar(48, true))
        assertEquals(384, PiterfyArtSize.forCar(0, false))
        assertEquals(512, PiterfyArtSize.forCar(800, false))
    }

    @Test fun prewarmsOnlyTheNearestCovers() {
        assertEquals(0..15, PiterfyArtSize.prewarmRange(0, 500))
        assertEquals(490..499, PiterfyArtSize.prewarmRange(490, 500))
        assertEquals(0..2, PiterfyArtSize.prewarmRange(-1, 3))
        assertEquals(2..2, PiterfyArtSize.prewarmRange(9, 3))
        assertTrue(PiterfyArtSize.prewarmRange(0, 0).isEmpty())
    }
}
