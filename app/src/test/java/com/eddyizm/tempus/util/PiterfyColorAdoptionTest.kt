package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Układy nie wracają do kolorów wpisanych jako `#RRGGBB`. Kolory zależne od motywu to Material3 (`?attr/colorOnSurface` itd.),
 * a te o stałej wartości (na okładce, ściemnieniu albo stałej ciemnej powierzchni odtwarzacza i TV) są w `piterfy_fixed_colors.xml`.
 */
class PiterfyColorAdoptionTest {
    private fun resDir(): File =
        listOf("src/main/res", "app/src/main/res").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak katalogu res")

    private fun layoutFiles(): List<File> =
        resDir().listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }!!
            .flatMap { dir -> dir.listFiles { f -> f.extension == "xml" }!!.toList() }
            .sortedBy { it.path }

    @Test fun layoutsHaveNoHexColorLiterals() {
        val hex = Regex("""="#[0-9A-Fa-f]{3,8}"""")
        val bad = layoutFiles().flatMap { file ->
            hex.findAll(file.readText(Charsets.UTF_8)).map { "${file.parentFile.name}/${file.name}: ${it.value}" }.toList()
        }
        assertEquals("układy z kolorami #RRGGBB (użyj ?attr/... albo @color/piterfy_*)", emptyList<String>(), bad)
    }

    @Test fun everyReferencedPiterfyColorIsDefined() {
        val files = resDir().walkTopDown().filter { it.isFile && it.extension == "xml" }.toList()
        // <color name="..."> w values*/ oraz listy stanów koloru w color*/ (nazwa zasobu to nazwa pliku)
        val defined = files.filter { it.parentFile.name.startsWith("values") }
            .flatMap { Regex("""<color name="(\w+)"""").findAll(it.readText(Charsets.UTF_8)).map { m -> m.groupValues[1] } }.toSet() +
            files.filter { it.parentFile.name == "color" || it.parentFile.name.startsWith("color-") }.map { it.nameWithoutExtension }.toSet()
        val missing = layoutFiles().flatMap { file ->
            Regex("""@color/(piterfy_\w+)""").findAll(file.readText(Charsets.UTF_8)).map { it.groupValues[1] }
                .filter { it !in defined }.map { "${file.parentFile.name}/${file.name}: @color/$it" }.toList()
        }
        assertEquals("brak zasobów kolorów", emptyList<String>(), missing)
    }

    @Test fun fixedColorsAreOpaqueOrDeliberatelyTranslucent() {
        val xml = File(resDir(), "values/piterfy_fixed_colors.xml").readText(Charsets.UTF_8)
        val values = Regex("""<color name="(\w+)">(#[0-9A-Fa-f]{6,8})</color>""").findAll(xml).associate { it.groupValues[1] to it.groupValues[2] }
        assertTrue("plik kolorów stałych jest pusty", values.size >= 20)
        // Półprzezroczyste mogą być tylko ściemnienia i znaczniki na okładce (piterfy_media_*, piterfy_on_media_subtle); reszta ma alfa FF.
        val translucent = values.filter { (_, v) -> v.length == 9 && !v.startsWith("#FF", ignoreCase = true) }.keys
        val allowed = Regex("""piterfy_(media_\w+|on_media_subtle)""")
        assertEquals("półprzezroczyste kolory poza ściemnieniami okładki: ${translucent.filterNot { allowed.matches(it) }}",
            emptyList<String>(), translucent.filterNot { allowed.matches(it) })
    }
}
