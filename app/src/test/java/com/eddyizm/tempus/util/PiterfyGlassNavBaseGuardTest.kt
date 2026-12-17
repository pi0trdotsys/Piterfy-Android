package com.eddyizm.tempus.util

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Strażnik: szkło dolnej nawigacji ma nieprzezroczystą podstawę. Bez niej ostra zawartość strony pod paskiem
 * (listy, tytuły) prześwitywała przez półprzezroczyste wypełnienie i nachodziła na podpisy nawigacji.
 */
class PiterfyGlassNavBaseGuardTest {
    private fun src(path: String): String {
        val f = listOf("", "app/", "../").map { File(it + path) }.first { it.exists() }
        return f.readText()
    }

    @Test fun navGlassIsInstalledWithOpaqueBase() {
        val glass = src("src/main/java/com/eddyizm/tempus/ui/components/PiterfyGlass.kt")
        val install = glass.substringAfter("fun install(").substringBefore("private fun navPill")
        assertTrue("install() musi włączać podstawę", install.contains("glass.opaqueBase = true"))
    }

    @Test fun drawableDrawsBaseBeforeBlurAndFill() {
        val d = src("src/main/java/com/eddyizm/tempus/ui/components/PiterfyGlassDrawable.kt")
        val draw = d.substringAfter("override fun draw(").substringBefore("private fun drawBackdropBlur")
        val base = draw.indexOf("if (opaqueBase)")
        assertTrue("brak rysowania podstawy", base >= 0)
        assertTrue("podstawa przed rozmyciem", base < draw.indexOf("drawBackdropBlur"))
        assertTrue("podstawa przed wypełnieniem", base < draw.indexOf("fill.color"))
    }
}
