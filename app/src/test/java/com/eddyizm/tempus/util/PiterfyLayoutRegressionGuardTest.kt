package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik dwóch usterek układu widocznych na zrzutach ekranu z wydania .50:
 *  - na stronie Podcasty wiersz „Pobrane / Subskrypcje / Transkrypcje / Do posłuchania” nie mieścił się w jednej linii,
 *    więc ostatni przycisk zawijał się litera po literze,
 *  - na ekranie głównym kafelki w jednym rzędzie miały różną wysokość (dwie linie tekstu), a rzędy nie miały odstępu.
 * Nie mierzy pikseli (do tego trzeba urządzenia), tylko pilnuje konstrukcji, która te usterki wywołała.
 */
class PiterfyLayoutRegressionGuardTest {
    private fun file(path: String): File =
        listOf("src/$path", "app/src/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")

    private fun text(path: String) = file(path).readText(Charsets.UTF_8)

    @Test fun podcastFilterRowWrapsChipsInsteadOfHidingThemOffScreen() {
        val xml = text("main/res/layout/fragment_home_tab_piterfy_podcast.xml")
        val groupStart = xml.indexOf("<com.google.android.material.chip.ChipGroup")
        val subscriptions = xml.indexOf("@+id/piterfy_podcast_subscriptions")
        val groupEnd = xml.indexOf("</com.google.android.material.chip.ChipGroup>")
        assertTrue("wiersz filtrów ma być w ChipGroup (zawija chipy do drugiego wiersza)", groupStart in 0 until subscriptions && subscriptions < groupEnd)
        assertFalse("wiersz filtrów nie może się przewijać poziomo (ostatni chip był poza ekranem)", xml.contains("<HorizontalScrollView"))
        val subscriptionsTag = xml.substring(xml.lastIndexOf('<', subscriptions), xml.indexOf("/>", subscriptions))
        assertTrue("Subskrypcje ma być chipem", subscriptionsTag.contains("Widget.Piterfy.Chip"))
    }

    @Test fun buttonsAddedToThePodcastRowAreChipsFromTheSharedLayout() {
        for (path in listOf(
            "main/java/com/eddyizm/tempus/ui/components/PiterfyPodcastControls.kt",
            "main/java/com/eddyizm/tempus/ui/dialog/PiterfyTranscriptSearchSheet.kt",
        )) {
            val source = text(path)
            assertTrue("$path: chip ma pochodzić ze wspólnego layoutu", source.contains("R.layout.piterfy_podcast_action_chip"))
            assertFalse("$path: dokładany element nie może wrócić do przycisku tekstowego", source.contains("borderlessButtonStyle"))
        }
    }

    @Test fun homeTilesInOneRowShareTheSameHeightAndSectionsAreSpaced() {
        val java = text("main/java/com/eddyizm/tempus/ui/components/PiterfyHomePanel.java")
        for (name in listOf("discoveryParams", "nerdParams")) {
            assertTrue("$name ma wypełniać wysokość rzędu", java.contains("LayoutParams $name = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1)"))
        }
        assertEquals("kafelki w rzędach mają MATCH_PARENT", 2, Regex("""addView\((taste|wrapped), new LayoutParams\(0, LayoutParams\.MATCH_PARENT, 1\)\)""")
            .findAll(java.replace("shortcuts.addView", "addView").replace("insights.addView", "addView")).count())
        assertTrue("rząd skrótów ma odstęp od przycisku DJ", java.contains("shortcutsParams.topMargin = space(PiterfyTokens.Space.S)"))
        assertTrue("kafelki albumów mają odstęp od rzędu statystyk", java.contains("tilesParams.topMargin = space(PiterfyTokens.Space.S)"))
    }
}
