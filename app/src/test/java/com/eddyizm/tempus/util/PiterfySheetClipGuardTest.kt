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

    /** Szkło mini odtwarzacza jest półprzezroczyste: bez tego przebijały przez nie „Bezstratna” i BPM pełnego odtwarzacza (4.29.0-piterfy.80). */
    @Test fun fullPlayerIsNotDrawnUnderTheMiniPlayer() {
        val player = code("main/java/com/eddyizm/tempus/ui/fragment/PlayerBottomSheetFragment.java")
        val slide = player.substring(player.indexOf("public void onSheetSlide"))
        assertTrue("przycięcie przed lotem okładki", slide.indexOf("hideBodyUnderMini(slideOffset <= 0f)") in 0 until slide.indexOf("coverMorph.onSlide"))
        listOf("playerCanvasView", "playerCanvasVideo", "playerGlassBackdrop", "playerCanvasScrim", "player_body_layout", "sidePanel").forEach {
            assertTrue(it, player.substringAfter("private void hideBodyUnderMini").substringBefore("setClipBounds(").contains(it))
        }
        val source = code(glass)
        assertTrue(source.substring(source.indexOf("fun onSheetSlide"), source.indexOf("fun clipSheetUnderNav")).contains("glass.opaqueBase = true"))
    }

    @Test fun qualityLabelHasNoOwnBackground() {
        listOf("layout", "layout-land", "layout-sw600dp", "layout-sw600dp-land").forEach {
            val label = text("main/res/$it/inner_fragment_player_controller_layout.xml").substringAfter("@+id/player_media_bitrate\"").substringBefore("/>")
            assertFalse("$it: ciemny prostokąt na filmie i okładce", label.contains("android:background"))
        }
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
