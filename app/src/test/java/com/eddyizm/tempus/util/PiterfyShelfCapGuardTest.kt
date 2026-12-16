package com.eddyizm.tempus.util

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Strażnik: okładki na półkach Biblioteki mają być ograniczone do tokenu piterfy_library_cover,
 * a adaptery biorą mniejszą z wartości (ustawienie „rozmiar kafelka” nadal działa); w .57 adaptery
 * ignorowały token i okładki zostawały na połowie ekranu. Podpis aktywnej nawigacji ma kolor tekstu, nie akcentu.
 */
class PiterfyShelfCapGuardTest {
    private fun src(path: String): String {
        val roots = listOf("", "app/", "../")
        val f = roots.map { File(it + path) }.first { it.exists() }
        return f.readText()
    }

    @Test fun libraryCapsShelfCovers() {
        val lib = src("src/main/java/com/eddyizm/tempus/ui/fragment/LibraryFragment.java")
        assertTrue(lib.contains("albumAdapter.setMaxCoverSizePx("))
        assertTrue(lib.contains("artistAdapter.setMaxCoverSizePx("))
        assertTrue(lib.contains("R.dimen.piterfy_library_cover"))
    }

    @Test fun adaptersTakeTheSmallerSize() {
        for (name in listOf("AlbumAdapter", "ArtistAdapter")) {
            val a = src("src/main/java/com/eddyizm/tempus/ui/adapter/$name.java")
            assertTrue("$name bez limitu", a.contains("Math.min(sizePx, maxCoverPx)"))
        }
    }

    @Test fun activeNavLabelUsesTextColor() {
        val text = src("src/main/res/color/piterfy_nav_item_text.xml")
        assertTrue(text.contains("android:state_checked=\"true\"") && text.contains("?attr/colorOnSurface\""))
        assertTrue(src("src/main/res/values/piterfy_styles.xml").contains("@color/piterfy_nav_item_text"))
    }
}
