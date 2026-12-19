package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Każdy arkusz od dołu (BottomSheetDialogFragment) ma w onStart wołać PiterfySheets.expand(dialog). Bez tego Material startuje arkusz
 * zwinięty do ~9/16 szerokości okna, a w poziomie widać wtedy tylko jego tytuł (zrzut „Do posłuchania” z wydania .64).
 */
class PiterfySheetGuardTest {
    private val sources: List<File> by lazy {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.exists() }
        root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
    }

    private fun sheetFragments() = sources.filter { Regex("""class \w+\s*:\s*BottomSheetDialogFragment\(\)""").containsMatchIn(it.readText(Charsets.UTF_8)) }

    @Test fun thereAreSheetFragmentsToCheck() {
        assertTrue("nie znaleziono żadnego arkusza (zmieniła się nazwa bazowej klasy?)", sheetFragments().size >= 4)
    }

    @Test fun everySheetFragmentExpandsItselfInOnStart() {
        val missing = sheetFragments().filter { file ->
            val text = file.readText(Charsets.UTF_8)
            val onStart = text.substringAfter("override fun onStart()", "").substringBefore("override fun onStop()").substringBefore("override fun onDestroyView()")
            !onStart.contains("PiterfySheets.expand(")
        }.map { it.name }
        assertEquals("arkusze bez PiterfySheets.expand(dialog) w onStart", emptyList<String>(), missing)
    }
}
