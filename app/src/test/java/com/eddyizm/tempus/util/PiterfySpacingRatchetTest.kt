package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Zapadka na twarde odstępy w układach. Margines i dopełnienie mają iść z tokenów `@dimen/piterfy_space_*` (skala główna z
 * piterfy_tokens.xml i drobne stopnie z piterfy_spacing.xml). Przy wprowadzeniu skali ~1800 literałów `Ndp` zamieniono na tokeny;
 * zostało kilkadziesiąt wartości spoza skali (14, 22, 28, 30, 36, 40, 56, 64, 70, 75, 120, 260 dp), zapisanych w
 * `piterfy_dp_baseline.txt`. Liczba w żadnym układzie nie może wzrosnąć, a nowy układ nie może mieć twardego dp wcale.
 */
class PiterfySpacingRatchetTest {
    private fun resFile(path: String): File =
        listOf("src/main/res/$path", "app/src/main/res/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")

    private fun testFile(path: String): File =
        listOf("src/test/resources/$path", "app/src/test/resources/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")

    private fun layoutFiles(): List<File> {
        val res = resFile("values").parentFile
        return res.listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }!!
            .flatMap { dir -> dir.listFiles { f -> f.extension == "xml" }!!.toList() }
            .sortedBy { it.path }
    }

    private fun relative(file: File) = "${file.parentFile.name}/${file.name}"

    private val literal = Regex("""android:(?:layout_margin|padding)\w*="(-?\d+(?:\.\d+)?)dp"""")

    private fun literalCount(file: File) = literal.findAll(file.readText(Charsets.UTF_8)).count { it.groupValues[1].toDouble() != 0.0 }

    private fun baseline(): Map<String, Int> =
        testFile("piterfy_dp_baseline.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line -> line.substringBefore('\t') to line.substringAfter('\t').trim().toInt() }

    @Test fun hardcodedDpNeverGrowsInAnyLayout() {
        val allowed = baseline()
        val grew = layoutFiles().mapNotNull { file ->
            val now = literalCount(file)
            val max = allowed[relative(file)] ?: 0
            if (now > max) "${relative(file)}: $now twardych dp, dozwolone $max (użyj @dimen/piterfy_space_*)" else null
        }
        assertEquals("układy z nowymi twardymi odstępami", emptyList<String>(), grew)
    }

    @Test fun baselineIsNotStale() {
        // Gdy ktoś zamieni kolejne literały na tokeny, plik bazowy ma być zmniejszony (inaczej zapadka za długo zostawia luz).
        val files = layoutFiles().associateBy { relative(it) }
        val loose = baseline().filter { (path, max) -> (files[path]?.let(::literalCount) ?: 0) < max }
        assertEquals("zmniejsz liczby w piterfy_dp_baseline.txt do stanu rzeczywistego: $loose", emptyMap<String, Int>(), loose)
    }

    @Test fun everyReferencedSpacingTokenExists() {
        val defined = listOf("values/piterfy_tokens.xml", "values/piterfy_spacing.xml")
            .flatMap { Regex("""<dimen name="(piterfy_[a-z_0-9]+)"""").findAll(resFile(it).readText(Charsets.UTF_8)).map { m -> m.groupValues[1] }.toList() }
            .toSet()
        val missing = layoutFiles().flatMap { file ->
            Regex("""@dimen/(piterfy_[a-z_0-9]+)""").findAll(file.readText(Charsets.UTF_8))
                .map { it.groupValues[1] }.filter { it !in defined }.map { "${relative(file)}: @dimen/$it" }.toList()
        }
        assertEquals("układy odwołują się do nieistniejących tokenów", emptyList<String>(), missing)
    }

    @Test fun mainScaleIsStillTheOneInTheTokenFile() {
        // Skala główna (xs..xxl) jest pilnowana przez PiterfyTokenScaleTest; tu tylko upewniamy się, że drobne stopnie jej nie dublują.
        val tokens = resFile("values/piterfy_tokens.xml").readText(Charsets.UTF_8)
        val spacing = resFile("values/piterfy_spacing.xml").readText(Charsets.UTF_8)
        val main = Regex("""<dimen name="piterfy_space_(xs|s|m|l|xl|xxl)">(\d+)dp""").findAll(tokens).map { it.groupValues[2].toInt() }.toSet()
        val fine = Regex("""<dimen name="piterfy_space_(\w+)">(-?\d+)dp""").findAll(spacing).map { it.groupValues[2].toInt() }.toList()
        assertTrue("drobne stopnie nie mogą powtarzać wartości skali głównej: ${fine.filter { it in main }}", fine.none { it in main })
        assertEquals("drobne stopnie mają być unikalne", fine, fine.distinct())
    }
}
