package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik „bez przewijanych napisów w listach”. Napisy w wierszach i kafelkach (item_*) oraz w nagłówkach arkuszy dolnych
 * (bottom_sheet_*_dialog) mają się kończyć wielokropkiem. Przewijanie (marquee) ucinało początek tekstu („at. Kodak Black”), rozpraszało
 * i kosztowało klatki, gdy przewijało się wiele wierszy naraz. Pełny tytuł jest w menu długiego dotknięcia (nagłówek arkusza, do dwóch
 * linii). Przewijanie zostaje w odtwarzaczu (jeden główny tytuł) i w widżetach.
 */
class PiterfyMarqueeGuardTest {
    private fun layoutDir(): File =
        listOf("src/main/res/layout", "app/src/main/res/layout").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak res/layout")

    @Test fun rowsTilesAndSheetTitlesDoNotUseMarquee() {
        val offenders = layoutDir().listFiles { f ->
            f.extension == "xml" && (f.name.startsWith("item_") || (f.name.startsWith("bottom_sheet_") && f.name.endsWith("_dialog.xml")))
        }!!.filter { it.readText(Charsets.UTF_8).let { t -> t.contains("ellipsize=\"marquee\"") || t.contains("marqueeRepeatLimit") } }
            .map { it.name }.sorted()
        assertTrue("marquee w wierszach i arkuszach: $offenders", offenders.isEmpty())
    }

    @Test fun playerKeepsItsMainTitleMarquee() {
        val player = File(layoutDir(), "inner_fragment_player_controller_layout.xml").readText(Charsets.UTF_8)
        assertTrue("tytuł w odtwarzaczu to świadome wyjątek", player.contains("ellipsize=\"marquee\""))
    }
}
