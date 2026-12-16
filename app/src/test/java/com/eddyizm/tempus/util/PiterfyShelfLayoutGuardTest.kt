package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik drobnych poprawek układu: okładki na półkach Biblioteki biorą rozmiar z jednego tokenu (nie z twardych 172dp), wiersze poziome mają
 * zanikającą krawędź (widać, że da się przewinąć), a pusta Biblioteka ma własny stan bez nowych zapytań do serwera.
 */
class PiterfyShelfLayoutGuardTest {
    private fun text(path: String): String {
        val f = listOf("src/main/$path", "app/src/main/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")
        return f.readText(Charsets.UTF_8)
    }

    @Test fun shelfCoversUseTheTokenNotHardcodedSize() {
        for (name in listOf("item_library_album", "item_library_artist")) {
            val layout = text("res/layout/$name.xml")
            assertTrue("$name: okładka ma brać rozmiar z @dimen/piterfy_library_cover", layout.contains("@dimen/piterfy_library_cover"))
            assertFalse("$name: okładka nie może mieć twardego rozmiaru", Regex("""layout_(width|height)="172dp"""").containsMatchIn(layout))
        }
    }

    @Test fun phoneCoverIsSmallerThanTheOldOneAndTabletKeepsIt() {
        fun dp(path: String) = Regex("""piterfy_library_cover">(\d+)dp""").find(text(path))!!.groupValues[1].toInt()
        val phone = dp("res/values/piterfy_spacing.xml")
        val tablet = dp("res/values-sw600dp/piterfy_shelf.xml")
        assertTrue("okładka na telefonie ma być mniejsza niż dawne 172dp", phone < 172)
        assertEquals(172, tablet)
    }

    @Test fun horizontalRowsThatCanOverflowFadeTheirEdge() {
        for (path in listOf("res/layout/fragment_library.xml", "res/layout/fragment_home_tab_piterfy_podcast.xml")) {
            val layout = text(path)
            assertTrue("$path: poziomy wiersz chipów ma mieć zanikającą krawędź", layout.contains("""android:requiresFadingEdge="horizontal""""))
        }
    }

    @Test fun libraryEmptyStateReadsVisibilityOnlyAndAsksNothingNew() {
        val source = text("java/com/eddyizm/tempus/ui/fragment/LibraryFragment.java")
        val start = source.indexOf("private void updateEmptyState()")
        assertTrue(start >= 0)
        val body = source.substring(start, source.indexOf("\n    }\n", start))
        assertTrue(body.contains("Screen.LIBRARY"))
        assertFalse("stan pustej biblioteki nie może wołać serwera", Regex("""libraryViewModel|refresh\w*Sample""").containsMatchIn(body))
    }
}
