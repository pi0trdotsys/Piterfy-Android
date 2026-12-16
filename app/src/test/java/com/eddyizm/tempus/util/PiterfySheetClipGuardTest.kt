package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik przycięcia panelu odtwarzacza pod dolną nawigacją. Pierwsza wersja (4.29.0-piterfy.55) siedziała w `onSheetSlide`, który
 * kończy się bez szkła i gdy fragmentu odtwarzacza jeszcze nie ma w panelu, więc po starcie aplikacji nigdy się nie wykonywała, a przez
 * półprzezroczystą nawigację nadal przebijały napisy pełnego odtwarzacza (zweryfikowane na telefonie zrzutem hierarchii widoków).
 */
class PiterfySheetClipGuardTest {
    private fun text(path: String): String {
        val f = listOf("src/$path", "app/src/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")
        return f.readText(Charsets.UTF_8)
    }

    private fun code(path: String) = text(path).replace(Regex("/\\*[\\s\\S]*?\\*/"), "").replace(Regex("//.*"), "")
    private val glass = "main/java/com/eddyizm/tempus/ui/components/PiterfyGlass.kt"
    private val main = "main/java/com/eddyizm/tempus/ui/activity/MainActivity.java"

    private fun clipFunction(): String {
        val source = code(glass)
        val start = source.indexOf("fun clipSheetUnderNav")
        assertTrue("brak clipSheetUnderNav", start >= 0)
        val end = source.indexOf("fun relaxBackground", start)
        return source.substring(start, if (end > start) end else source.length)
    }

    @Test fun clipDoesNotDependOnGlassOrOnThePlayerFragment() {
        val body = clipFunction()
        assertFalse("przycięcie nie może zależeć od ustawienia szkła", body.contains("glassEnabled") || body.contains("plan("))
        assertFalse("przycięcie nie może czekać na fragment odtwarzacza", body.contains("player_header_layout"))
        assertTrue("przycina cały panel, nie jego wnętrze", body.contains("sheet.clipBounds"))
    }

    @Test fun clipIsNotCalledFromTheGlassOnlySlideHandler() {
        val source = code(glass)
        val start = source.indexOf("fun onSheetSlide")
        val end = source.indexOf("fun clipSheetUnderNav", start)
        assertTrue(start >= 0 && end > start)
        assertFalse("onSheetSlide kończy się bez szkła: nie wolno tam wołać przycięcia", source.substring(start, end).contains("clipSheetUnderNav"))
    }

    @Test fun activityRunsTheClipBeforeEveryFrameAndRemovesItOnDestroy() {
        val source = code(main)
        assertTrue(source.contains("addOnPreDrawListener(sheetClipListener)"))
        assertTrue(source.contains("PiterfyGlass.clipSheetUnderNav(bottomSheetView, bind.bottomNavigation)"))
        assertTrue("słuchacz ma być zdejmowany w onDestroy", source.contains("removeOnPreDrawListener(sheetClipListener)"))
    }
}
