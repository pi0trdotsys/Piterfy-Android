package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyCoverShapeTest {
    @Test
    fun thumbnailsKeepTheUsersRadius() {
        // miniatura 52 dp przy gęstości 3 = 156 px: 8,5 % to 13 px, czyli prawie dokładnie ustawienie 12
        assertEquals(13, PiterfyCoverShape.radiusPx(156, 12))
        // mała miniatura nigdy nie ma mniej niż ustawienie użytkownika (aż do limitu 20 % boku)
        assertEquals(12, PiterfyCoverShape.radiusPx(96, 12))
        assertEquals(12, PiterfyCoverShape.radiusPx(60, 12))
    }

    @Test
    fun bigCoversRoundProportionally() {
        assertEquals(92, PiterfyCoverShape.radiusPx(1080, 12))
        assertTrue(PiterfyCoverShape.radiusPx(1080, 12) > PiterfyCoverShape.radiusPx(540, 12))
    }

    @Test
    fun radiusNeverExceedsTwentyPercentOfTheSideUnlessTheUserAsksForMore() {
        assertTrue(PiterfyCoverShape.radiusPx(300, 12) <= 60)
        assertEquals(30, PiterfyCoverShape.radiusPx(100, 30))   // ustawienie użytkownika wygrywa z limitem
    }

    @Test
    fun disabledRoundingStaysDisabled() {
        assertEquals(1, PiterfyCoverShape.radiusPx(1080, 1))
        assertEquals(0, PiterfyCoverShape.radiusPx(1080, 0))
        assertEquals(0, PiterfyCoverShape.radiusPx(1080, -5))
    }

    @Test
    fun unknownSizeFallsBackToTheSetting() {
        assertEquals(12, PiterfyCoverShape.radiusPx(0, 12))
    }

    @Test
    fun imageSizeFollowsThePlaceOnScreen() {
        // miniatura 52 dp @ 3x = 156 px → koszyk 256
        assertEquals(256, PiterfyCoverSize.pick(-1, 52, 3f))
        // 172 dp @ 3x = 516 → 768
        assertEquals(768, PiterfyCoverSize.pick(-1, 172, 3f))
        // 96 dp @ 2x = 192 → 256
        assertEquals(256, PiterfyCoverSize.pick(-1, 96, 2f))
        // 40 dp @ 2x = 80 → 128
        assertEquals(128, PiterfyCoverSize.pick(-1, 40, 2f))
    }

    @Test
    fun imageSizeNeverExceedsTheUsersChoice() {
        assertEquals(256, PiterfyCoverSize.pick(256, 172, 3f))
        assertEquals(256, PiterfyCoverSize.pick(1500, 52, 3f))
        assertEquals(128, PiterfyCoverSize.pick(128, 52, 3f))
    }

    @Test
    fun hugeOrUnknownTargetsKeepTheSetting() {
        assertEquals(-1, PiterfyCoverSize.pick(-1, 400, 3f))
        assertEquals(800, PiterfyCoverSize.pick(800, 400, 3f))
        assertEquals(-1, PiterfyCoverSize.pick(-1, 0, 3f))
        assertEquals(-1, PiterfyCoverSize.pick(-1, 52, 0f))
    }
}
