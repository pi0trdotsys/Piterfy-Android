package com.eddyizm.tempus.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Strażnik strony głównej: komentarz w tej samej linii co kod połknął w .57 wywołanie setTextAppearance kafelka „Statystyki”
 * (kafelek miał inną czcionkę niż reszta). Statystyki i Wrapped są drugorzędnym rzędem (sam kontur).
 */
class PiterfyHomePanelGuardTest {
    private val src: String = listOf("", "app/", "../").map { File(it + "src/main/java/com/eddyizm/tempus/ui/components/PiterfyHomePanel.java") }
        .first { it.exists() }.readText()

    @Test fun noCodeHidesBehindALineComment() {
        val offenders = src.lines().filter { line ->
            val i = line.indexOf("//")
            i > 0 && line.substring(0, i).isNotBlank() && Regex("""\b\w+\.set\w+\(""").containsMatchIn(line.substring(i)) && !line.contains("http")
        }
        assertTrue("kod w komentarzu na końcu linii: $offenders", offenders.isEmpty())
    }

    @Test fun everyShortcutButtonSetsItsTextAppearance() {
        for (name in listOf("dj", "discovery", "taste", "nerdStats", "wrapped")) {
            assertTrue("$name bez setTextAppearance", src.contains("$name.setTextAppearance("))
        }
    }

    @Test fun insightsRowIsQuiet() {
        assertTrue(src.contains("quietTile(nerdStats)") && src.contains("quietTile(wrapped)"))
        assertFalse("statystyki nie są już szklanym kafelkiem", src.contains("glassTile(nerdStats"))
    }
}
