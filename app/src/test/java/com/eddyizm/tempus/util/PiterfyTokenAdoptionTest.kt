package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik tokenów na ekranach głównych (strona główna, podcasty, biblioteka, ustawienia): układy nie wracają do twardych odstępów,
 * rozmiarów tekstu i kolorów, a każdy token, do którego się odwołują, naprawdę istnieje. Czyta pliki zasobów i źródeł tak jak
 * [PiterfyTokenScaleTest]; to test tekstu, bez Androida.
 */
class PiterfyTokenAdoptionTest {
    private fun file(path: String): File {
        val candidates = listOf("src/main/$path", "app/src/main/$path")
        return candidates.map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")
    }

    private fun text(path: String) = file(path).readText(Charsets.UTF_8)

    /** Układy z ekranów głównych, w których odstępy, tekst i kolory mają iść z tokenów. */
    private val screenLayouts = listOf(
        "res/layout/fragment_home_tab_piterfy_podcast.xml",
        "res/layout/fragment_piterfy_podcast_show.xml",
        "res/layout-w600dp/fragment_piterfy_podcast_show.xml",
        "res/layout/item_piterfy_episode.xml",
        "res/layout/item_piterfy_show.xml",
        "res/layout/piterfy_show_list_pane.xml",
        "res/layout/view_piterfy_episode_detail.xml",
        "res/layout/piterfy_settings_group_header.xml",
        "res/layout/item_search_hit.xml",
        "res/layout/item_library_catalogue_album_row.xml",
        "res/layout/item_library_catalogue_artist_row.xml",
        "res/layout/fragment_album_catalogue.xml",
        "res/layout/fragment_artist_catalogue.xml",
        "res/layout/fragment_playlist_catalogue.xml",
    )

    private val tokensXml get() = text("res/values/piterfy_tokens.xml")
    private val attrsXml get() = text("res/values/piterfy_attrs.xml")

    @Test fun spacingAttributesUseTokensNotRawDp() {
        val raw = Regex("""android:(padding\w*|layout_margin\w*)="(\d+(?:\.\d+)?)dp"""")
        for (layout in screenLayouts) {
            val bad = raw.findAll(text(layout)).filter { it.groupValues[2].toDouble() != 0.0 }.map { it.value }.toList()
            assertTrue("$layout ma twarde odstępy zamiast @dimen/piterfy_space_*: $bad", bad.isEmpty())
        }
    }

    @Test fun textSizesAndColorsComeFromTheTheme() {
        val size = Regex("""android:textSize="[^"]+"""")
        val color = Regex("""android:(textColor|background|tint)="#[0-9A-Fa-f]{3,8}"""")
        for (layout in screenLayouts) {
            val xml = text(layout)
            assertEquals("$layout ma twardy rozmiar tekstu (użyj TextAppearance.Piterfy.*)", emptyList<String>(), size.findAll(xml).map { it.value }.toList())
            assertEquals("$layout ma twardy kolor (użyj ?attr/...)", emptyList<String>(), color.findAll(xml).map { it.value }.toList())
        }
    }

    @Test fun referencedTokensExist() {
        val dimens = Regex("""<dimen name="([a-z_]+)"""").findAll(tokensXml).map { it.groupValues[1] }.toSet()
        val styles = Regex("""<style name="([\w.]+)"""").findAll(tokensXml).map { it.groupValues[1].replace('.', '_') }.toSet()
        val attrs = Regex("""<attr name="(\w+)"""").findAll(attrsXml).map { it.groupValues[1] }.toSet()
        for (layout in screenLayouts + listOf("res/drawable/piterfy_show_badge.xml")) {
            val xml = text(layout)
            for (m in Regex("""@dimen/(piterfy_\w+)""").findAll(xml)) assertTrue("$layout: brak @dimen/${m.groupValues[1]}", m.groupValues[1] in dimens)
            for (m in Regex("""@style/((?:Widget|TextAppearance)\.Piterfy[\w.]*)""").findAll(xml)) {
                assertTrue("$layout: brak @style/${m.groupValues[1]}", m.groupValues[1].replace('.', '_') in styles)
            }
            for (m in Regex("""\?attr/(piterfy\w+)""").findAll(xml)) assertTrue("$layout: brak ?attr/${m.groupValues[1]}", m.groupValues[1] in attrs)
        }
    }

    @Test fun everyStateStringExistsInEnglishAndPolish() {
        val en = text("res/values/piterfy_states.xml")
        val pl = text("res/values-pl/piterfy_states.xml")
        val key = Regex("""<string name="(piterfy_state_[a-z_]+)"""")
        val enKeys = key.findAll(en).map { it.groupValues[1] }.toSet()
        val plKeys = key.findAll(pl).map { it.groupValues[1] }.toSet()
        assertEquals("każdy tekst stanu ma polskie tłumaczenie", enKeys, plKeys)
        assertTrue(enKeys.containsAll(listOf(
            "piterfy_state_home_title", "piterfy_state_podcast_shows_title", "piterfy_state_podcast_episodes_title",
            "piterfy_state_library_albums_title", "piterfy_state_library_artists_title", "piterfy_state_settings_search_title",
            "piterfy_state_filtered_title", "piterfy_state_action_clear_filters", "piterfy_state_action_refresh",
        )))
    }

    @Test fun homePanelHasNoStrayHardcodedColors() {
        // dozwolone: fallbacki w PiterfyTokens.color(...), biały tekst na ściemnionej okładce (ON_SCRIM), maska alfa z koloru motywu,
        // ściemnienie okładki miksu i stały fiolet kafelka „Ulubione”
        val allowed = listOf("PiterfyTokens.color(", "ON_SCRIM", "0x00FFFFFF", "0xB3000000", "0x00000000", "0xFF5B2EEA")
        val source = text("java/com/eddyizm/tempus/ui/components/PiterfyHomePanel.java").lines()
        val stray = source.withIndex().filter { (_, line) ->
            (Regex("""0x[0-9A-Fa-f]{8}""").containsMatchIn(line) || line.contains("Color.WHITE") || line.contains("Color.BLACK")) &&
                allowed.none { line.contains(it) }
        }.map { (i, line) -> "${i + 1}: ${line.trim()}" }
        assertEquals("PiterfyHomePanel ma twarde kolory poza wyjątkami", emptyList<String>(), stray)
    }
}
