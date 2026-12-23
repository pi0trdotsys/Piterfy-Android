package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Układ poziomy. W poziomie aplikacja chowa dolną nawigację i paski systemowe (MainActivity.toggleBottomNavigationBarVisibilityOnOrientationChange),
 * więc listy zasłania tylko mini odtwarzacz; dolny margines z pionu (216dp) zajmowałby tam prawie połowę ekranu.
 */
class PiterfyLandscapeGuardTest {
    private fun file(path: String): File = listOf(File("src/$path"), File("app/src/$path")).first { it.exists() }
    private fun dimenDp(path: String, name: String): Int {
        val xml = file(path).readText(Charsets.UTF_8)
        val match = Regex("""<dimen name="$name">(\d+)dp</dimen>""").find(xml) ?: error("brak $name w $path")
        return match.groupValues[1].toInt()
    }

    @Test fun landscapeBottomPaddingClearsOnlyTheMiniPlayer() {
        val peek = dimenDp("main/res/values/dimens.xml", "bottom_sheet_peek_height")
        val portrait = dimenDp("main/res/values/dimens.xml", "global_padding_bottom")
        val landscape = dimenDp("main/res/values-land/dimens.xml", "global_padding_bottom")
        assertTrue("poziomy margines ($landscape dp) ma zmieścić mini odtwarzacz ($peek dp)", landscape >= peek)
        assertTrue("poziomy margines ($landscape dp) ma być wyraźnie mniejszy niż pionowy ($portrait dp)", landscape <= portrait / 2)
    }

    @Test fun landscapeHidesTheNavbarSoNoNavigationHeightIsReserved() {
        val source = file("main/java/com/eddyizm/tempus/ui/activity/MainActivity.java").readText(Charsets.UTF_8)
        val landscapeBranch = source.substringAfter("// Hide app navbar + hide system bars").substringBefore("}")
        assertTrue("w poziomie dolna nawigacja jest chowana", landscapeBranch.contains("setNavbarVisibility(false)"))
        assertTrue("w poziomie panel odtwarzacza ma wysokość mini paska (bez miejsca na dolną nawigację)", landscapeBranch.contains("setPeekHeight(miniPlayer)"))
    }

    @Test fun everyScreenListUsesTheSharedBottomPaddingSoTheLandscapeValueApplies() {
        val layouts = file("main/res/layout").listFiles { f -> f.name.startsWith("fragment_") && f.extension == "xml" }!!
        for (name in listOf("fragment_library.xml", "fragment_download.xml", "fragment_home_tab_piterfy_podcast.xml", "fragment_search.xml")) {
            val xml = layouts.first { it.name == name }.readText(Charsets.UTF_8)
            assertTrue("$name: dolny margines z @dimen/global_padding_bottom (a nie stała wartość)", xml.contains("@dimen/global_padding_bottom"))
            assertEquals("$name: bez stałego paddingBottom w dp o wartości pionowej", false, Regex("""paddingBottom="1[0-9]{2}dp"""").containsMatchIn(xml))
        }
    }
}
