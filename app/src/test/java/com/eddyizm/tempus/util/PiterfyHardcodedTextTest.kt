package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Napis wpisany w kod albo w układ widać w jednym języku niezależnie od ustawień telefonu. Każdy tekst dla użytkownika ma iść z zasobów
 * (`values` i `values-pl`), a w kodzie z polskimi znakami mogą zostać tylko dane: nazwy playlist z serwera, komendy głosowe, nazwy stacji.
 */
class PiterfyHardcodedTextTest {
    private val polish = Regex("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")
    private val literal = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")

    /** Plik → dlaczego polskie znaki są tam danymi, a nie napisem na ekranie. */
    private val data = mapOf(
        "PiterfyGeneratedArt.kt" to "nazwy playlist z serwera",
        "PiterfyContextPlan.kt" to "nazwy playlist z serwera",
        "PiterfyOfflinePrepPlan.kt" to "nazwy playlist z serwera",
        "PiterfyAutoPlaylists.kt" to "nazwy playlist z serwera",
        "PiterfyAutoSearch.kt" to "komendy głosowe",
        "PiterfyRadioCatalog.java" to "nazwy stacji radiowych",
        "PiterfyStatsFormat.kt" to "skróty miesięcy, wybierane po języku",
        "PiterfyDjPlan.kt" to "powody przejść do dziennika",
        "PiterfyRadarClient.kt" to "treść wyjątku, niewyświetlana",
    )

    private fun dirs(vararg names: String): List<File> =
        names.flatMap { listOf(File("src/$it"), File("app/src/$it")) }.filter { it.isDirectory }

    @Test fun codeHasNoPolishTexts() {
        val roots = dirs("main/java", "tempus/java", "degoogled/java")
        check(roots.isNotEmpty()) { "brak katalogów z kodem" }
        val offenders = roots.flatMap { it.walkTopDown().toList() }.filter { it.extension in setOf("kt", "java") && it.name !in data }
            .flatMap { file ->
                file.readLines().withIndex().filter { (_, line) ->
                    val code = line.trim()
                    !code.startsWith("//") && !code.startsWith("*") && !code.startsWith("/*") && !line.contains("Log.") &&
                        literal.findAll(line).any { polish.containsMatchIn(it.groupValues[1]) }
                }.map { "${file.name}:${it.index + 1}" }
            }
        assertEquals("polski tekst w kodzie (przenieś do values i values-pl): $offenders", emptyList<String>(), offenders)
    }

    @Test fun layoutsAndMenusUseResources() {
        val attribute = Regex("(?:android|app):(?:text|title|hint|contentDescription|summary)=\"([^@?\"][^\"]*)\"")
        val offenders = dirs("main/res").flatMap { it.walkTopDown().toList() }
            .filter { it.extension == "xml" && !it.parentFile.name.startsWith("values") }
            .flatMap { file -> attribute.findAll(file.readText()).map { it.groupValues[1] }.filter { polish.containsMatchIn(it) }.map { "${file.name}: $it" } }
        assertEquals("polski tekst w układzie (przenieś do values i values-pl): $offenders", emptyList<String>(), offenders)
    }
}
