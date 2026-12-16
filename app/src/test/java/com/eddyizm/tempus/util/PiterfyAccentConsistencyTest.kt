package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Jeden kolor akcentu: elementy interaktywne (chipy, dolna nawigacja, awatar, serce, przełączniki) biorą kolor z motywu
 * (`?attr/colorPrimary`), a nie ze stałych zieleni. Wcześniej wybrany chip i aktywna zakładka były stale zielone, a przyciski
 * tekstowe i przełączniki szły za motywem (np. świątecznym czerwonym), więc na jednym ekranie były dwa akcenty.
 */
class PiterfyAccentConsistencyTest {
    private fun res(path: String): File =
        listOf("src/main/res/$path", "app/src/main/res/$path").map { File(it) }.firstOrNull { it.isFile } ?: error("brak $path")

    private fun text(path: String) = res(path).readText(Charsets.UTF_8).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")

    private val greens = Regex("""#(FF)?(1ED760|1DB954|A4EDC2|8BD5AC|65D46E)""", RegexOption.IGNORE_CASE)

    @Test fun accentSurfacesUseThemeColour() {
        val files = listOf(
            "drawable/piterfy_chip_bg.xml", "drawable/piterfy_avatar_bg.xml", "drawable/piterfy_heart_on.xml",
            "color/piterfy_nav_item.xml", "color/piterfy_chip_text.xml",
        )
        val bad = files.filter { greens.containsMatchIn(text(it)) }
        assertEquals("stałe zielenie zamiast ?attr/colorPrimary", emptyList<String>(), bad)
    }

    @Test fun selectedStatesPointAtPrimary() {
        assertTrue(text("drawable/piterfy_chip_bg.xml").contains("?attr/colorPrimary"))
        assertTrue(text("color/piterfy_nav_item.xml").contains("""android:color="?attr/colorPrimary" android:state_checked="true""""))
        assertTrue(text("color/piterfy_chip_text.xml").contains("?attr/colorOnPrimary"))
    }

    @Test fun settingsSwitchesAreMaterialSwitchWithSwitchWidgetId() {
        for (name in listOf("layout/preference_widget_switch.xml", "layout/preference_widget_switch_compat.xml")) {
            val xml = text(name)
            assertTrue("$name: MaterialSwitch", xml.contains("<com.google.android.material.materialswitch.MaterialSwitch"))
            assertTrue("$name: id switch_widget", xml.contains("""android:id="@android:id/switch_widget""""))
        }
    }
}
