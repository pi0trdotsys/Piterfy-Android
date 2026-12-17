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
        val layout = text("res/layout/fragment_library.xml")
        assertTrue("fragment_library.xml: poziomy wiersz chipów ma mieć zanikającą krawędź", layout.contains("""android:requiresFadingEdge="horizontal""""))
    }

    @Test fun podcastFilterRowWrapsInsteadOfHidingChips() {
        val layout = text("res/layout/fragment_home_tab_piterfy_podcast.xml")
        assertTrue("wiersz filtrów podcastów ma zawijać chipy (ChipGroup)", layout.contains("com.google.android.material.chip.ChipGroup"))
        assertFalse("wiersz filtrów podcastów nie może się przewijać poziomo", layout.contains("HorizontalScrollView"))
        val action = text("res/layout/piterfy_podcast_action_chip.xml")
        assertTrue(action.contains("@style/Widget.Piterfy.Chip"))
    }

    @Test fun libraryEmptyStateReadsVisibilityOnlyAndAsksNothingNew() {
        val source = text("java/com/eddyizm/tempus/ui/fragment/LibraryFragment.java")
        val start = source.indexOf("private void updateEmptyState()")
        assertTrue(start >= 0)
        val body = source.substring(start, source.indexOf("\n    }\n", start))
        assertTrue(body.contains("Screen.LIBRARY"))
        assertFalse("stan pustej biblioteki nie może wołać serwera", Regex("""libraryViewModel|refresh\w*Sample""").containsMatchIn(body))
    }

    @Test fun genreTilesUseTheSharedCardStyleAndPodcastHeaderHasNoSubtitle() {
        for (name in listOf("item_library_genre", "item_library_catalogue_genre")) {
            val layout = text("res/layout/$name.xml")
            assertTrue("$name: kafelek gatunku ma być MaterialCardView", layout.contains("com.google.android.material.card.MaterialCardView"))
            assertFalse("$name: bez pasków akcentu i cienia", layout.contains("cardElevation=\"2dp\""))
            assertTrue("$name: nazwa gatunku może zająć 2 linie", layout.contains("android:maxLines=\"2\""))
        }
        assertFalse("nagłówek podcastów nie ma już podtytułu", text("res/layout/fragment_home_tab_piterfy_podcast.xml").contains("piterfy_podcast_subtitle"))
    }

    @Test fun podcastHeaderScrollsAwayWithTheGridInsteadOfStayingPinned() {
        val layout = text("res/layout/fragment_home_tab_piterfy_podcast.xml")
        assertTrue("układ podcastów ma być CoordinatorLayout", layout.contains("<androidx.coordinatorlayout.widget.CoordinatorLayout"))
        assertTrue("nagłówek siedzi w AppBarLayout", layout.contains("<com.google.android.material.appbar.AppBarLayout"))
        val header = layout.substring(layout.indexOf("@+id/piterfy_podcast_header\""), layout.indexOf("</com.google.android.material.appbar.AppBarLayout>"))
        assertTrue("jeden kontener nagłówka ma flagę scroll (wtedy „Poranny przegląd” dokładany w kodzie też się chowa), a snap domyka go do pełnego pokazania lub schowania zamiast zostawiać w połowie", header.contains("app:layout_scrollFlags=\"scroll|snap\""))
        for (id in listOf("piterfy_podcast_filter_scroll", "piterfy_podcast_continue_title", "piterfy_podcast_continue", "piterfy_podcast_error"))
            assertTrue("$id jest w przewijanym nagłówku", header.contains("@+id/$id"))
        assertTrue("siatka (SwipeRefreshLayout) ma zachowanie przewijanej treści", layout.contains("app:layout_behavior=\"@string/appbar_scrolling_view_behavior\""))
    }
}
