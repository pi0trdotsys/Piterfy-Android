package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyPlayerPaletteTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    private fun fill(color: Int, count: Int = 576) = IntArray(count) { color }

    @Test
    fun greyBlackAndWhiteCoversGiveDefault() {
        assertEquals(PiterfyPlayerPalette.DEFAULT, PiterfyPlayerPalette.dominant(fill(0xFF808080.toInt())))
        assertEquals(PiterfyPlayerPalette.DEFAULT, PiterfyPlayerPalette.dominant(fill(black)))
        assertEquals(PiterfyPlayerPalette.DEFAULT, PiterfyPlayerPalette.dominant(fill(white)))
        assertEquals(PiterfyPlayerPalette.DEFAULT, PiterfyPlayerPalette.dominant(IntArray(0)))
    }

    @Test
    fun dominantColourFollowsTheMostVividHue() {
        // 3/4 granatu, 1/4 czerwieni: wygrywa niebieski koszyk, a wynik jest ciemny i barwny
        val pixels = IntArray(576) { if (it % 4 == 0) 0xFFE02020.toInt() else 0xFF2040C0.toInt() }
        val color = PiterfyPlayerPalette.dominant(pixels)
        val hue = PiterfyCoverTheme.toHsv(color)[0]
        assertTrue("odcień $hue", hue in 200.0..250.0)
        assertEquals(0.32, PiterfyCoverTheme.toHsv(color)[2], 0.01)
        assertTrue(PiterfyCoverTheme.contrast(white, color) >= PiterfyCoverTheme.MIN_CONTRAST)
    }

    @Test
    fun saturationIsClampedAndTransparentPixelsIgnored() {
        val muted = PiterfyPlayerPalette.dominant(fill(0xFF907878.toInt()))   // nasycenie ~0,17 -> podniesione do 0,3
        assertEquals(0.3, PiterfyCoverTheme.toHsv(muted)[1], 0.02)
        val transparent = IntArray(576) { 0x10FF0000 }                       // prawie przezroczysta czerwień
        assertEquals(PiterfyPlayerPalette.DEFAULT, PiterfyPlayerPalette.dominant(transparent))
    }

    @Test
    fun backgroundAlwaysKeepsWhiteTextReadableAndOpaque() {
        for (c in intArrayOf(0xFFFFD400.toInt(), 0xFF7CFFB2.toInt(), 0xFFFFFFFF.toInt(), 0xFF000010.toInt(), 0x80FF0000.toInt(), 0xFF5A2D82.toInt())) {
            for (oled in booleanArrayOf(false, true)) {
                val bg = PiterfyPlayerPalette.background(c, oled)
                assertEquals(0xFF, bg ushr 24)
                assertTrue("kontrast ${PiterfyCoverTheme.contrast(white, bg)} dla $c oled=$oled",
                    PiterfyCoverTheme.contrast(white, bg) >= PiterfyCoverTheme.MIN_CONTRAST)
            }
        }
    }

    @Test
    fun oledIsDarkerAndHasTrueBlackBottom() {
        val c = 0xFF2040C0.toInt()
        val normal = PiterfyPlayerPalette.background(c, false)
        val oled = PiterfyPlayerPalette.background(c, true)
        assertTrue(PiterfyCoverTheme.luminance(oled) <= PiterfyCoverTheme.luminance(normal))
        assertEquals(0xFF000000.toInt(), PiterfyPlayerPalette.surface(true))
        assertEquals(PiterfyPlayerPalette.SURFACE, PiterfyPlayerPalette.surface(false))
    }

    @Test
    fun greyBackgroundIsNotTintedByOled() {
        val grey = PiterfyPlayerPalette.DEFAULT
        assertEquals(PiterfyPlayerPalette.background(grey, false), PiterfyPlayerPalette.background(grey, true))
    }

    @Test
    fun accentIsVisibleOnItsBackgroundButKeepsTheHue() {
        for (c in intArrayOf(0xFF2040C0.toInt(), 0xFF802020.toInt(), 0xFF207040.toInt(), PiterfyPlayerPalette.DEFAULT)) {
            val bg = PiterfyPlayerPalette.background(c)
            val accent = PiterfyPlayerPalette.accent(c, bg)
            assertTrue("kontrast akcentu ${PiterfyCoverTheme.contrast(accent, bg)}", PiterfyCoverTheme.contrast(accent, bg) >= 3.0)
            assertEquals(0xFF, accent ushr 24)
        }
        val blue = 0xFF2040C0.toInt()
        val hue = PiterfyCoverTheme.toHsv(PiterfyPlayerPalette.accent(blue, PiterfyPlayerPalette.background(blue)))[0]
        assertEquals(PiterfyCoverTheme.toHsv(blue)[0], hue, 12.0)
    }

    @Test
    fun playButtonTintKeepsBlackIconReadable() {
        assertEquals(white, PiterfyPlayerPalette.playTint(PiterfyPlayerPalette.DEFAULT))
        for (c in intArrayOf(0xFF2040C0.toInt(), 0xFFE02020.toInt(), 0xFFFFD400.toInt(), 0xFF00FF80.toInt(), 0xFF5A2D82.toInt())) {
            val tint = PiterfyPlayerPalette.playTint(c)
            assertTrue("kontrast ${PiterfyCoverTheme.contrast(black, tint)} dla $c", PiterfyCoverTheme.contrast(black, tint) >= 7.0)
            assertEquals(0xFF, tint ushr 24)
        }
    }

    @Test
    fun fadeBetweenTwoPaletteColoursNeverDropsBelowReadable() {
        val a = PiterfyPlayerPalette.background(0xFF2040C0.toInt())
        val b = PiterfyPlayerPalette.background(0xFFE0B020.toInt())
        for (i in 0..20) {
            val mid = PiterfyCoverTheme.fade(a, b, i / 20f)
            assertTrue(PiterfyCoverTheme.contrast(white, mid) >= PiterfyCoverTheme.MIN_CONTRAST)
        }
    }

    @Test
    fun lruKeepsRecentEntriesAndDropsOldest() {
        val lru = PiterfyAmbientCache.Lru(3)
        lru.put("a", 1); lru.put("b", 2); lru.put("c", 3)
        assertEquals(1, lru.get("a"))     // odczyt odświeża „a”, więc najstarsze jest teraz „b”
        lru.put("d", 4)
        assertNull(lru.get("b"))
        assertEquals(3, lru.size())
        assertEquals(1, lru.get("a"))
        assertEquals(4, lru.get("d"))
    }
}
