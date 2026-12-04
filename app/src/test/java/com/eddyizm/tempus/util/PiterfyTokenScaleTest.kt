package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Skala tokenów w kodzie ([PiterfyTokenScale]) musi zgadzać się z zasobami (`piterfy_tokens.xml`) i z motywami. */
class PiterfyTokenScaleTest {
    private fun res(path: String): String {
        // Gradle uruchamia testy w katalogu modułu (app); na wszelki wypadek obsługujemy też katalog główny repozytorium
        val candidates = listOf("src/main/res/$path", "app/src/main/res/$path")
        val file = candidates.map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku zasobów: $path")
        return file.readText(Charsets.UTF_8)
    }

    private fun dimens(xml: String): Map<String, Int> =
        Regex("""<dimen name="(piterfy_[a-z_]+)">(\d+)dp</dimen>""").findAll(xml).associate { it.groupValues[1] to it.groupValues[2].toInt() }

    private val tokens get() = res("values/piterfy_tokens.xml")

    @Test fun spacingMatchesTheScale() {
        val d = dimens(tokens)
        val xml = listOf("xs", "s", "m", "l", "xl", "xxl").map { d["piterfy_space_$it"] }
        assertEquals(PiterfyTokenScale.SPACE_DP, xml)
    }

    @Test fun radiiMatchTheScale() {
        val d = dimens(tokens)
        assertEquals(PiterfyTokenScale.RADIUS_DP, listOf("s", "m", "l", "xl").map { d["piterfy_radius_$it"] })
        assertEquals(PiterfyTokenScale.RADIUS_FULL_DP, d["piterfy_radius_full"])
    }

    @Test fun elevationStrokeAndTouchMatch() {
        val d = dimens(tokens)
        assertEquals(PiterfyTokenScale.ELEVATION_FLAT_DP, d["piterfy_elevation_flat"])
        assertEquals(PiterfyTokenScale.ELEVATION_RAISED_DP, d["piterfy_elevation_raised"])
        assertEquals(PiterfyTokenScale.ELEVATION_OVERLAY_DP, d["piterfy_elevation_overlay"])
        assertEquals(PiterfyTokenScale.STROKE_DP, d["piterfy_stroke"])
        assertEquals(PiterfyTokenScale.TOUCH_MIN_DP, d["piterfy_touch_min"])
    }

    @Test fun motionDurationsMatchThePlan() {
        val ints = Regex("""<integer name="piterfy_motion_([a-z]+)">(\d+)</integer>""").findAll(tokens)
            .associate { it.groupValues[1] to it.groupValues[2].toLong() }
        assertEquals(PiterfyTokenScale.MOTION_MS, listOf(ints["fast"], ints["normal"], ints["slow"]))
    }

    @Test fun scalesAreStrictlyAscending() {
        assertEquals(PiterfyTokenScale.SPACE_DP, PiterfyTokenScale.SPACE_DP.sorted().distinct())
        assertEquals(PiterfyTokenScale.RADIUS_DP, PiterfyTokenScale.RADIUS_DP.sorted().distinct())
    }

    @Test fun snappingPicksTheNearestToken() {
        assertEquals(8, PiterfyTokenScale.snapSpace(9f))
        assertEquals(8, PiterfyTokenScale.snapSpace(10f))      // remis: wygrywa mniejszy token
        assertEquals(16, PiterfyTokenScale.snapSpace(17f))
        assertEquals(24, PiterfyTokenScale.snapSpace(22f))
        assertEquals(32, PiterfyTokenScale.snapSpace(99f))
        assertEquals(4, PiterfyTokenScale.snapSpace(0f))
        assertEquals(16, PiterfyTokenScale.snapRadius(18f))
        assertEquals(24, PiterfyTokenScale.snapRadius(25f))
        assertTrue(PiterfyTokenScale.isSpace(16))
        assertTrue(PiterfyTokenScale.isSpace(0))
        assertTrue(!PiterfyTokenScale.isSpace(10))
    }

    @Test fun everyAppThemeDefinesTheSemanticColors() {
        for (path in listOf("values/styles.xml", "values-v35/styles.xml", "values-night/styles.xml", "values-night-v35/styles.xml")) {
            val appTheme = res(path).substringAfter("<style name=\"AppTheme\"").substringBefore("</style>")
            for (attr in listOf("piterfyColorWarning", "piterfyColorOnWarning", "piterfyColorWarningContainer", "piterfyColorOnWarningContainer", "piterfyColorMuted")) {
                assertTrue("$path: brak $attr w AppTheme", appTheme.contains("name=\"$attr\""))
            }
        }
    }

    @Test fun amoledOverlayDarkensTheWarningContainer() {
        val overlay = res("values-night/styles.xml").substringAfter("<style name=\"AppTheme.Amoled.SurfacesOnly\"").substringBefore("</style>")
        assertTrue(overlay.contains("piterfyColorWarningContainer"))
    }

    @Test fun warningColorsExistForLightAndDark() {
        for (path in listOf("values/piterfy_tokens_colors.xml", "values-night/piterfy_tokens_colors.xml")) {
            val xml = res(path)
            for (name in listOf("piterfy_warning", "piterfy_on_warning", "piterfy_warning_container", "piterfy_on_warning_container", "piterfy_warning_container_amoled")) {
                assertTrue("$path: brak $name", xml.contains("name=\"$name\""))
            }
        }
    }
}
