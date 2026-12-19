package com.eddyizm.tempus.util

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Strona audycji podcastowej w poziomie. Telefon ma tam ~400dp wysokości, a stały nagłówek (okładka, „Odtwórz”, filtry, sortowanie) zabierał
 * ok. 70% i lista odcinków miała półtora wiersza (zrzut z wydania .65). Wariant poziomy zwija nagłówek razem z listą; telewizor zostaje
 * przy układzie bazowym, żeby pilot zawsze dochodził do filtrów.
 */
class PiterfyShowPaneLandscapeGuardTest {
    private fun res(path: String): File = listOf(File("src/main/res/$path"), File("app/src/main/res/$path")).first { it.exists() }

    private fun parse(path: String): Document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(res(path))

    private fun elements(doc: Document): List<Element> {
        val all = doc.getElementsByTagName("*")
        return (0 until all.length).map { all.item(it) as Element }
    }

    private fun ids(doc: Document): Set<String> = elements(doc).map { it.getAttribute("android:id") }.filter { it.startsWith("@+id/") }.toSet()

    private val base = "layout/piterfy_show_list_pane.xml"
    private val landscape = "layout-land/piterfy_show_list_pane.xml"
    private val television = "layout-land-television/piterfy_show_list_pane.xml"

    @Test fun everyVariantKeepsEveryIdOfTheBaseLayout() {
        // jedna klasa powiązań (list.piterfyShowEpisodes itd.): brakujący id staje się nullem i wywala NPE przy pierwszym użyciu
        for (path in listOf(landscape, television)) {
            val missing = ids(parse(base)) - ids(parse(path))
            assertEquals("$path: id z układu bazowego, których brakuje", emptySet<String>(), missing)
        }
    }

    @Test fun landscapeHeaderScrollsAwayWithTheList() {
        val doc = parse(landscape)
        // korzeń musi być tym samym typem co w układzie bazowym (patrz PiterfyLayoutVariantStateGuardTest); koordynator siedzi w środku
        assertEquals(parse(base).documentElement.tagName, doc.documentElement.tagName)
        assertTrue(elements(doc).any { it.tagName == "androidx.coordinatorlayout.widget.CoordinatorLayout" })
        val bar = elements(doc).single { it.tagName == "com.google.android.material.appbar.AppBarLayout" }
        val children = (0 until bar.childNodes.length).map { bar.childNodes.item(it) }.filterIsInstance<Element>()
        assertEquals("AppBarLayout ma jeden element nagłówka (całość przewija się razem)", 1, children.size)
        assertTrue("nagłówek ma flagę scroll", children.single().getAttribute("app:layout_scrollFlags").split('|').contains("scroll"))
    }

    @Test fun landscapeEpisodeListSitsInAFrameWithTheScrollingBehavior() {
        val doc = parse(landscape)
        val list = elements(doc).single { it.getAttribute("android:id") == "@+id/piterfy_show_episodes" }
        val frame = list.parentNode as Element
        assertEquals("FrameLayout", frame.tagName)   // PiterfyStateView.twin dokłada widok stanu jako rodzeństwo listy
        assertEquals("@string/appbar_scrolling_view_behavior", frame.getAttribute("app:layout_behavior"))
        assertEquals("match_parent", frame.getAttribute("android:layout_height"))
    }

    @Test fun headerBlocksAreInsideTheCollapsingBarNotBelowIt() {
        val doc = parse(landscape)
        val bar = elements(doc).single { it.tagName == "com.google.android.material.appbar.AppBarLayout" }
        for (id in listOf("piterfy_show_header_cover", "piterfy_show_title", "piterfy_show_play", "piterfy_show_filters", "piterfy_show_sort")) {
            var node = elements(doc).single { it.getAttribute("android:id") == "@+id/$id" }.parentNode
            var inside = false
            while (node != null) { if (node === bar) inside = true; node = node.parentNode }
            assertTrue("$id ma być w nagłówku, który się zwija", inside)
        }
    }

    @Test fun televisionKeepsTheFixedBaseLayout() {
        assertEquals("LinearLayout", parse(television).documentElement.tagName)
        assertTrue("telewizor bez zwijanego nagłówka", elements(parse(television)).none { it.tagName.endsWith("AppBarLayout") })
    }

    @Test fun portraitBaseLayoutIsUntouched() {
        assertEquals("LinearLayout", parse(base).documentElement.tagName)
    }
}
