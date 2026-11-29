package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyCoverArtTest {
    private val white = 0xFFFFFFFF.toInt()
    private val kinds = PiterfyCoverArt.Kind.values()
    private val modes = PiterfyCoverArt.Mode.values()

    @Test
    fun sameInputAlwaysGivesTheSameLook() {
        val a = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.ALBUM, "al-123", "Abbey Road", "The Beatles")
        val b = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.ALBUM, "al-123", "Abbey Road", "The Beatles")
        assertEquals(a.top, b.top)
        assertEquals(a.bottom, b.bottom)
        assertEquals(a.pattern, b.pattern)
        assertEquals(a.angle, b.angle)
        assertEquals(a.monogram, b.monogram)
        assertEquals(PiterfyCoverArt.shapes(a), PiterfyCoverArt.shapes(b))
    }

    @Test
    fun hashIsStableAcrossRuns() {
        // wartości z algorytmu FNV-1a: zmiana skrótu zmieniłaby wygląd wszystkich zapamiętanych okładek
        assertEquals(PiterfyCoverArt.hash("abc"), PiterfyCoverArt.hash("abc"))
        assertEquals(0x1A47E90B, PiterfyCoverArt.hash("abc"))
        assertTrue(PiterfyCoverArt.hash("") >= 0)
    }

    @Test
    fun differentIdsSpreadAcrossThePalette() {
        val tops = (0 until 300).map { PiterfyCoverArt.spec(PiterfyCoverArt.Kind.SONG, "id-$it", null).top }.toSet()
        assertTrue("za mało różnych kolorów: ${tops.size}", tops.size >= 10)
        val patterns = (0 until 300).map { PiterfyCoverArt.spec(PiterfyCoverArt.Kind.SONG, "id-$it", null).pattern }.toSet()
        assertTrue(patterns.size >= 2)
    }

    @Test
    fun musicAndPodcastsLookDifferentForTheSameSeed() {
        var differing = 0
        for (i in 0 until 40) {
            val song = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.SONG, "x$i", "Tytuł $i")
            val podcast = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.PODCAST, "x$i", "Tytuł $i")
            if (song.top != podcast.top || song.pattern != podcast.pattern) differing++
            assertEquals(PiterfyCoverArt.Glyph.NOTE, song.glyph)
            assertEquals(PiterfyCoverArt.Glyph.MIC, podcast.glyph)
        }
        assertEquals(40, differing)
    }

    @Test
    fun podcastsUseTheirOwnPatterns() {
        val patterns = (0 until 200).map { PiterfyCoverArt.spec(PiterfyCoverArt.Kind.PODCAST, "p$it", null).pattern }.toSet()
        assertTrue(patterns.all { it == PiterfyCoverArt.Pattern.BARS || it == PiterfyCoverArt.Pattern.RINGS })
        assertTrue(patterns.contains(PiterfyCoverArt.Pattern.BARS))
    }

    @Test
    fun inkIsReadableOnEveryPaletteKindAndMode() {
        for (kind in kinds) for (mode in modes) for (i in 0 until 120) {
            val spec = PiterfyCoverArt.spec(kind, "seed-$i", "Tytuł $i", null, mode)
            assertTrue("$kind/$mode/$i top", PiterfyCoverTheme.contrast(white, spec.top) >= 3.4)
            assertTrue("$kind/$mode/$i bottom", PiterfyCoverTheme.contrast(white, spec.bottom) >= 3.4)
            assertTrue("$kind/$mode/$i ink", PiterfyCoverTheme.contrast(spec.ink, spec.top) >= 3.0)
        }
    }

    @Test
    fun oledIsDarkerThanDarkAndDarkIsNotBrighterThanLight() {
        for (i in 0 until 60) {
            val light = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.ALBUM, "o$i", null, null, PiterfyCoverArt.Mode.LIGHT)
            val dark = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.ALBUM, "o$i", null, null, PiterfyCoverArt.Mode.DARK)
            val oled = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.ALBUM, "o$i", null, null, PiterfyCoverArt.Mode.OLED)
            assertTrue(PiterfyCoverTheme.luminance(oled.bottom) < PiterfyCoverTheme.luminance(dark.bottom))
            assertTrue(PiterfyCoverTheme.luminance(dark.bottom) <= PiterfyCoverTheme.luminance(light.bottom) + 1e-9)
            // OLED nie może być zupełnie czarny, bo kafel zniknąłby w tle
            assertNotEquals(0xFF000000.toInt(), oled.top)
        }
    }

    @Test
    fun seedFallsBackFromIdToTitleToKind() {
        assertEquals("ALBUM:id1", PiterfyCoverArt.seedOf(PiterfyCoverArt.Kind.ALBUM, "id1", "T", "A"))
        assertEquals("ALBUM:T|A", PiterfyCoverArt.seedOf(PiterfyCoverArt.Kind.ALBUM, null, " T ", "A"))
        assertEquals("ALBUM:T", PiterfyCoverArt.seedOf(PiterfyCoverArt.Kind.ALBUM, " ", "T", null))
        assertEquals("RADIO", PiterfyCoverArt.seedOf(PiterfyCoverArt.Kind.RADIO, null, null, null))
    }

    @Test
    fun monogramTakesInitialsOfFirstTwoWords() {
        assertEquals("ZI", PiterfyCoverArt.monogram("Zbrodnia i kara"))
        assertEquals("A", PiterfyCoverArt.monogram("Abbey"))
        assertEquals("AR", PiterfyCoverArt.monogram("Abbey Road"))
        assertEquals("AR", PiterfyCoverArt.monogram("The Abbey Road"))
        assertEquals("T", PiterfyCoverArt.monogram("The"))
        assertEquals("ŁŻ", PiterfyCoverArt.monogram("łódź żółta"))
        assertEquals("", PiterfyCoverArt.monogram(null))
        assertEquals("", PiterfyCoverArt.monogram("  ---  "))
        assertEquals("2", PiterfyCoverArt.monogram("2Pac"))
        assertEquals("EL", PiterfyCoverArt.monogram("«Easy» Languages"))
        assertEquals("中", PiterfyCoverArt.monogram("中文播客"))
    }

    @Test
    fun smallTilesKeepOnlyWhatFits() {
        val tiny = PiterfyCoverArt.elements(20, hasMonogram = true, hasGlyph = true)
        assertFalse(tiny.pattern || tiny.monogram || tiny.glyph)
        val small = PiterfyCoverArt.elements(60, hasMonogram = true, hasGlyph = true)
        assertTrue(small.pattern && small.monogram)
        assertFalse(small.glyph)
        val smallNoText = PiterfyCoverArt.elements(60, hasMonogram = false, hasGlyph = true)
        assertTrue(smallNoText.glyph && !smallNoText.monogram)
        val big = PiterfyCoverArt.elements(300, hasMonogram = true, hasGlyph = true)
        assertTrue(big.pattern && big.monogram && big.glyph)
        assertFalse(PiterfyCoverArt.elements(300, hasMonogram = false, hasGlyph = false).glyph)
    }

    @Test
    fun shapesStayInsideReasonableBoundsAndAreNotEmpty() {
        for (kind in kinds) for (i in 0 until 60) {
            val spec = PiterfyCoverArt.spec(kind, "s$i", null)
            val shapes = PiterfyCoverArt.shapes(spec)
            assertTrue("$kind/$i puste", shapes.isNotEmpty())
            for (shape in shapes) {
                assertTrue(shape.alpha in 0f..0.5f)
                when (shape) {
                    is PiterfyCoverArt.Shape.Ring -> {
                        assertTrue(shape.cx in -0.1f..1.1f && shape.cy in -0.1f..1.1f)
                        assertTrue(shape.r > 0f && shape.width > 0f)
                    }
                    is PiterfyCoverArt.Shape.Disc -> assertTrue(shape.cx in 0f..1f && shape.cy in 0f..1f && shape.r > 0f)
                    is PiterfyCoverArt.Shape.Band -> assertTrue(shape.width > 0f && shape.y1 >= shape.y0 - 1e-6f)
                }
            }
        }
    }

    @Test
    fun circleIsOptInAndArtistsAreNotCircularByDefault() {
        assertFalse(PiterfyCoverArt.spec(PiterfyCoverArt.Kind.ARTIST, "a", "Artysta").circle)
        assertTrue(PiterfyCoverArt.spec(PiterfyCoverArt.Kind.ARTIST, "a", "Artysta", null, PiterfyCoverArt.Mode.DARK, true).circle)
    }

    @Test
    fun hslConvertsKnownColours() {
        assertEquals(0xFFFF0000.toInt(), PiterfyCoverArt.hsl(0, 1.0, 0.5))
        assertEquals(0xFF00FF00.toInt(), PiterfyCoverArt.hsl(120, 1.0, 0.5))
        assertEquals(0xFF0000FF.toInt(), PiterfyCoverArt.hsl(240, 1.0, 0.5))
        assertEquals(0xFF808080.toInt(), PiterfyCoverArt.hsl(77, 0.0, 0.5))
        assertEquals(PiterfyCoverArt.hsl(30, 0.5, 0.4), PiterfyCoverArt.hsl(390, 0.5, 0.4))
    }

    @Test
    fun ambientColorMatchesTheTile() {
        val spec = PiterfyCoverArt.spec(PiterfyCoverArt.Kind.SONG, null, "Utwór", "Artysta", PiterfyCoverArt.Mode.DARK)
        assertEquals(spec.average, PiterfyCoverArt.ambientColor(PiterfyCoverArt.Kind.SONG, null, "Utwór", "Artysta", PiterfyCoverArt.Mode.DARK))
    }

    @Test
    fun paletteSizesAreAFewDozenAtMost() {
        assertTrue(PiterfyCoverArt.musicPaletteSize in 10..20)
        assertTrue(PiterfyCoverArt.podcastPaletteSize in 10..20)
    }
}
