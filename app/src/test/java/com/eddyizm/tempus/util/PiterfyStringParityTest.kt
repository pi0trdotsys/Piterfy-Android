package com.eddyizm.tempus.util

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Spójność języka: (1) każdy tłumaczalny napis z `values` ma polski odpowiednik w `values-pl`, (2) wersja domyślna nie zawiera polskiego
 * tekstu (angielscy użytkownicy nie mają widzieć polskich opisów), (3) w polskich napisach jedno pojęcie ma jedną nazwę (glosariusz w
 * `docs/terminology.md`), czyli np. „utwór”, nie „piosenka”, i „audycja”, nie „kanał” podcastu.
 */
class PiterfyStringParityTest {
    private fun res(dir: String): File =
        listOf("src/main/res/$dir", "app/src/main/res/$dir").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak katalogu res/$dir")

    private class Entry(val kind: String, val name: String, val translatable: Boolean, val text: String)

    private fun load(dir: String): List<Entry> {
        val factory = DocumentBuilderFactory.newInstance()
        val out = ArrayList<Entry>()
        for (file in res(dir).listFiles { f -> f.extension == "xml" }!!.sortedBy { it.name }) {
            val doc = runCatching { factory.newDocumentBuilder().parse(file) }.getOrNull() ?: continue
            if (doc.documentElement.tagName != "resources") continue
            for (kind in listOf("string", "plurals", "string-array")) {
                val nodes = doc.getElementsByTagName(kind)
                for (i in 0 until nodes.length) {
                    val e = nodes.item(i) as Element
                    out.add(Entry(kind, e.getAttribute("name"), e.getAttribute("translatable") != "false", e.textContent))
                }
            }
        }
        return out
    }

    /**
     * Zasoby, które z natury nie mają tłumaczenia: tablice wartości i odwołań do innych napisów oraz skróty typu „A−/A+”.
     * Każdy wpis tutaj to decyzja; nowy napis bez polskiej wersji ma być przetłumaczony, a nie dopisany do tej listy.
     */
    private val noTranslationNeeded = setOf(
        "dark_theme_style_values", "piterfy_lyrics_size_entries", "piterfy_lyrics_size_values",
        "lyrics_size_smaller_label", "lyrics_size_larger_label",
    )

    @Test fun everyTranslatableStringHasAPolishCounterpart() {
        val pl = load("values-pl").map { it.kind to it.name }.toSet()
        val missing = load("values")
            .filter { it.translatable && it.name !in noTranslationNeeded }
            .filter { (it.kind to it.name) !in pl }
            .map { "${it.kind}:${it.name}" }
        assertEquals("napisy bez polskiego odpowiednika (dodaj do values-pl): $missing", emptyList<String>(), missing)
    }

    @Test fun polishResourcesHaveNoOrphans() {
        val base = load("values").map { it.kind to it.name }.toSet()
        val orphans = load("values-pl").filter { (it.kind to it.name) !in base }.map { "${it.kind}:${it.name}" }
        assertEquals("polskie napisy bez wersji domyślnej: $orphans", emptyList<String>(), orphans)
    }

    @Test fun defaultStringsAreNotPolish() {
        val polish = Regex("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")
        val offenders = load("values").filter { polish.containsMatchIn(it.text) }.map { it.name }
        assertEquals("polski tekst w wersji domyślnej (przenieś do values-pl, a w values daj angielski): $offenders", emptyList<String>(), offenders)
    }

    @Test fun glossaryIsRespectedInPolishStrings() {
        // pojęcie → zabroniony wariant (regex) i wyjątki (fragmenty tekstu, przy których wariant jest poprawny)
        data class Rule(val concept: String, val forbidden: Regex, val allowedWhenContains: List<String> = emptyList())
        val rules = listOf(
            Rule("utwór, nie „piosenka”", Regex("piosen", RegexOption.IGNORE_CASE)),
            Rule("audycja, nie „kanał” podcastu", Regex("kana[łl]", RegexOption.IGNORE_CASE), listOf("powiadomie")),
            Rule("wykonawca, nie „artysta”", Regex("artyst", RegexOption.IGNORE_CASE)),
            Rule("ulubione, nie „polubione”", Regex("polub", RegexOption.IGNORE_CASE), listOf("Spotify")),
            Rule("usuń, nie „skasuj”", Regex("skasuj", RegexOption.IGNORE_CASE)),
            Rule("ustawienia, nie „preferencje”", Regex("preferencj", RegexOption.IGNORE_CASE)),
            Rule("pobierz, nie „ściągnij”", Regex("ściągn", RegexOption.IGNORE_CASE)),
        )
        val violations = ArrayList<String>()
        for (entry in load("values-pl")) {
            for (rule in rules) {
                if (rule.forbidden.containsMatchIn(entry.text) && rule.allowedWhenContains.none { entry.text.contains(it, ignoreCase = true) }) {
                    violations.add("${entry.name}: ${rule.concept}")
                }
            }
        }
        assertEquals("łamie glosariusz (docs/terminology.md): $violations", emptyList<String>(), violations)
    }

    @Test fun glossaryDocumentExistsAndCoversTheMainTerms() {
        val doc = listOf("../docs/terminology.md", "docs/terminology.md").map { File(it) }.firstOrNull { it.isFile } ?: error("brak docs/terminology.md")
        val text = doc.readText(Charsets.UTF_8)
        for (term in listOf("Utwór", "Audycja", "Odcinek", "Pobrania", "Kolejka", "Ulubione", "Wykonawca", "Playlista")) {
            assertTrue("glosariusz nie opisuje pojęcia „$term”", text.contains(term))
        }
    }
}
