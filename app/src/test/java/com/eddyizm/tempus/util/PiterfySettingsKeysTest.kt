package com.eddyizm.tempus.util

import com.eddyizm.tempus.ui.components.PiterfySettingsLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Porządkowanie Ustawień nie może zgubić ani zmienić żadnego klucza preferencji ani jego wartości domyślnej (zapisane ustawienia
 * użytkowników). Migawka z 4.29.0-piterfy.43 leży w `src/test/resources/settings_keys_snapshot.txt`; nowe wpisy są dozwolone.
 */
class PiterfySettingsKeysTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"
    private val appNs = "http://schemas.android.com/apk/res-auto"
    private val knownCategories = setOf(
        "@string/settings_title_general", "@string/settings_title_ui", "@string/settings_title_sound", "@string/settings_title_players",
        "@string/settings_title_playlist", "@string/settings_title_data", "@string/settings_title_transcoding", "@string/settings_title_misc")

    private data class Pref(val type: String, val key: String, val default: String, val topCategory: String)

    private fun attr(e: Element, name: String): String =
        e.getAttributeNS(androidNs, name).ifEmpty { e.getAttributeNS(appNs, name) }

    private fun xmlPrefs(): List<Pref> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(File("src/main/res/xml/global_preferences.xml"))
        val result = ArrayList<Pref>()
        fun walk(element: Element, top: String) {
            val children = element.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i) as? Element ?: continue
                val tag = child.tagName.substringAfterLast('.')
                if (tag == "PreferenceCategory" || tag == "ClickablePreferenceCategory") {
                    walk(child, top)
                } else {
                    val key = attr(child, "key")
                    if (key.isNotEmpty()) result.add(Pref(tag, key, attr(child, "defaultValue"), top))
                }
            }
        }
        val root = doc.documentElement
        val tops = root.childNodes
        for (i in 0 until tops.length) {
            val top = tops.item(i) as? Element ?: continue
            walk(top, attr(top, "title").ifEmpty { attr(top, "key") })
        }
        return result
    }

    private fun snapshot(): List<List<String>> =
        File("src/test/resources/settings_keys_snapshot.txt").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('|') }

    @Test fun noKeyOrDefaultFromTheSnapshotIsLostOrChanged() {
        val now = xmlPrefs().associateBy { it.key }
        val missing = ArrayList<String>()
        val changed = ArrayList<String>()
        for (line in snapshot()) {
            val (type, key, default) = line
            val pref = now[key]
            if (pref == null) missing.add(key)
            else if (pref.type != type || pref.default != default) changed.add("$key: $type|$default -> ${pref.type}|${pref.default}")
        }
        assertTrue("brakujące klucze: $missing", missing.isEmpty())
        assertTrue("zmienione typy lub wartości domyślne: $changed", changed.isEmpty())
        assertTrue("migawka powinna mieć ponad 80 kluczy", snapshot().size > 80)
    }

    @Test fun keysAreUniqueInTheXml() {
        val keys = xmlPrefs().map { it.key }
        assertEquals("zduplikowane klucze: ${keys.groupBy { it }.filter { it.value.size > 1 }.keys}", keys.size, keys.toSet().size)
    }

    @Test fun everyKeyInTheCategoriesWeReorderHasAGroup() {
        val unassigned = xmlPrefs()
            .filter { it.topCategory in knownCategories }
            .filter { PiterfySettingsGroups.groupOfKey(it.key) == null }
            .map { it.key }
        assertTrue("klucze bez grupy (dopisz je do PiterfySettingsGroups): $unassigned", unassigned.isEmpty())
    }

    @Test fun groupTableOnlyNamesKeysThatExist() {
        val keys = xmlPrefs().map { it.key }.toSet()
        // klucze z tabeli, których nie ma w XML, mogą pochodzić z opcji dodawanych w kodzie albo być po prostu literówką; lista wyjątków
        // jest pusta, więc literówka od razu zawiedzie test
        val codeOnly = setOf<String>()
        val unknown = PiterfySettingsGroups.assignedKeys().filter { it !in keys && it !in codeOnly }
        assertTrue("klucze z tabeli grup, których nie ma w global_preferences.xml: $unknown", unknown.isEmpty())
    }

    @Test fun summaryKeysExistInTheXml() {
        val keys = xmlPrefs().map { it.key }.toSet()
        val unknown = PiterfySettingsLayout.summaryKeys().filter { it !in keys }
        assertTrue("opisy dla kluczy, których nie ma w XML: $unknown", unknown.isEmpty())
    }

    @Test fun summaryStringsExistInBothLanguagesForEveryKey() {
        fun names(path: String): Set<String> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))
            val nodes = doc.getElementsByTagName("string")
            return (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("name") }.toSet()
        }
        val en = names("src/main/res/values/piterfy_settings.xml")
        val pl = names("src/main/res/values-pl/piterfy_settings.xml")
        assertEquals("EN i PL muszą mieć te same nazwy", en, pl)
        for (key in PiterfySettingsLayout.summaryKeys()) assertTrue("brak ps_sum_$key", "ps_sum_$key" in en)
        for (group in PiterfySettingsGroups.ORDER) {
            assertTrue("brak tytułu grupy ${group.id}", "ps_group_${group.id}" in en)
            assertTrue("brak opisu grupy ${group.id}", "ps_group_${group.id}_summary" in en)
        }
    }

    @Test fun switchAndTextPreferencesWithoutSummaryAreCoveredByOurSummaries() {
        // przy ListPreference z useSimpleSummaryProvider opis jest bieżącą wartością; dla pozostałych opcji w kategoriach, które
        // porządkujemy, brak opisu jest dozwolony tylko dla przycisków akcji o oczywistej nazwie
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(File("src/main/res/xml/global_preferences.xml"))
        val nodes = doc.getElementsByTagName("*")
        val without = ArrayList<String>()
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            val tag = e.tagName.substringAfterLast('.')
            if (tag != "SwitchPreference") continue
            val key = attr(e, "key")
            if (key.isNotEmpty() && attr(e, "summary").isEmpty() && key !in PiterfySettingsLayout.summaryKeys()) without.add(key)
        }
        assertTrue("przełączniki bez żadnego opisu: $without", without.isEmpty())
    }
}
