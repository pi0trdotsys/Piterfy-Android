package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Zapadka na `notifyDataSetChanged()`. To wywołanie przebudowuje każdy widoczny wiersz i gasi animacje, więc listy mają się odświeżać
 * różnicowo ([PiterfyDiff.update], `ListAdapter`/`AsyncListDiffer`) albo punktowo (`notifyItem*`). Zostały miejsca, gdzie pełne
 * odświeżenie jest uzasadnione (zmiana typu widoku całej listy, wiersze zależne od stanu spoza listy) i inne, jeszcze nieprzerobione:
 * ich liczba w każdym pliku jest zapisana w `piterfy_notify_baseline.txt`. Liczba w żadnym pliku nie może wzrosnąć, a nowy plik nie może
 * mieć jej wcale. Sam [PiterfyDiff] jest wyłączony: to tam żyje jedyne dozwolone wejście awaryjne (lista za duża na liczenie różnicy).
 */
class PiterfyNotifyRatchetTest {
    private fun testFile(path: String): File =
        listOf("src/test/resources/$path", "app/src/test/resources/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")

    private fun mainDir(): File =
        listOf("src/main/java", "app/src/main/java").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak app/src/main/java")

    private val call = Regex("""\bnotifyDataSetChanged\s*\(""")

    /** Wywołania poza komentarzami (`//`, `/** … */`, `* …`). */
    private fun callCount(file: File): Int = file.readLines(Charsets.UTF_8).count { raw ->
        val line = raw.trim()
        !(line.startsWith("//") || line.startsWith("*") || line.startsWith("/*")) && call.containsMatchIn(line)
    }

    private fun counts(): Map<String, Int> {
        val root = mainDir()
        return root.walkTopDown().filter { it.isFile && (it.extension == "java" || it.extension == "kt") }
            .filter { it.name != "PiterfyDiff.kt" }
            .map { it.relativeTo(root).path to callCount(it) }
            .filter { it.second > 0 }
            .sortedBy { it.first }.toMap()
    }

    private fun baseline(): Map<String, Int> =
        testFile("piterfy_notify_baseline.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line -> line.substringBefore('\t') to line.substringAfter('\t').trim().toInt() }

    @Test fun fullRefreshCallsNeverGrow() {
        val allowed = baseline()
        val grew = counts().mapNotNull { (path, now) ->
            val max = allowed[path] ?: 0
            if (now > max) "$path: $now wywołań notifyDataSetChanged, dozwolone $max (użyj PiterfyDiff.update albo notifyItem*)" else null
        }
        assertEquals("pliki z nowymi pełnymi odświeżeniami", emptyList<String>(), grew)
    }

    @Test fun baselineIsNotStale() {
        // Po zamianie kolejnych wywołań na odświeżanie różnicowe zmniejsz liczby w pliku bazowym (inaczej zapadka zostawia luz).
        val now = counts()
        val loose = baseline().filter { (path, max) -> (now[path] ?: 0) < max }
        assertEquals("zmniejsz liczby w piterfy_notify_baseline.txt do stanu rzeczywistego: $loose", emptyMap<String, Int>(), loose)
    }
}
