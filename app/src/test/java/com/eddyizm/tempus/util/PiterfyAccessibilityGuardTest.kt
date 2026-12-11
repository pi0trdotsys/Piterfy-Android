package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik dostępności układów (czyta XML, bez Androida; TalkBack i rozmiar czcionki 200% trzeba sprawdzić na urządzeniu):
 *  - każdy ImageView/ImageButton ma opis (`contentDescription`) albo jest ozdobny (`importantForAccessibility="no"`);
 *  - teksty z `android:textSize` nie mają stałej wysokości w dp (przy większej czcionce by się ucinały);
 *  - klikalny element o stałym rozmiarze poniżej 48 dp bez `minWidth`/`minHeight` musi być na liście wyjątków (`piterfy_touch_baseline.txt`);
 *  - każdy tekst `a11y_*` ma polskie tłumaczenie.
 */
class PiterfyAccessibilityGuardTest {
    private fun resDir(): File =
        listOf("src/main/res", "app/src/main/res").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak katalogu res")

    private fun testFile(path: String): File =
        listOf("src/test/resources/$path", "app/src/test/resources/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")

    private fun layoutFiles(): List<File> =
        resDir().listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }!!
            .flatMap { dir -> dir.listFiles { f -> f.extension == "xml" }!!.toList() }
            .sortedBy { it.path }

    private fun label(file: File) = "${file.parentFile.name}/${file.name}"

    /** Początkowe znaczniki elementów (`<Nazwa ... >`), z atrybutami, także rozłożonymi na wiele wierszy. */
    private fun startTags(file: File): List<Pair<String, String>> =
        Regex("""<([A-Za-z][\w.]*)(\s[^<>]*?)?/?>""", RegexOption.DOT_MATCHES_ALL).findAll(file.readText(Charsets.UTF_8))
            .filter { !it.value.startsWith("<!--") && !it.value.startsWith("</") }
            .map { it.groupValues[1].substringAfterLast('.') to it.groupValues[2] }.toList()

    private val imageTags = setOf("ImageView", "ImageButton", "ShapeableImageView", "FloatingActionButton", "AppCompatImageView", "AppCompatImageButton")

    @Test fun everyImageHasADescriptionOrIsDecorative() {
        val missing = layoutFiles().flatMap { file ->
            startTags(file).filter { (tag, attrs) ->
                tag in imageTags && !attrs.contains("android:contentDescription=") && !attrs.contains("""android:importantForAccessibility="no"""")
            }.map { (tag, attrs) -> "${label(file)}: <$tag ${Regex("""android:id="[^"]+"""").find(attrs)?.value.orEmpty()}>" }
        }
        assertEquals("ImageView/ImageButton bez opisu (dodaj android:contentDescription albo importantForAccessibility=\"no\")", emptyList<String>(), missing)
    }

    @Test fun textViewsDoNotHaveFixedDpHeight() {
        val textTags = setOf("TextView", "MaterialTextView", "Button", "MaterialButton", "EditText", "TextInputEditText", "AppCompatTextView")
        val fixed = Regex("""android:layout_height="\d+(?:\.\d+)?dp"""")
        val bad = layoutFiles().flatMap { file ->
            startTags(file).filter { (tag, attrs) -> tag in textTags && attrs.contains("android:textSize=") && fixed.containsMatchIn(attrs) }
                .map { (tag, attrs) -> "${label(file)}: <$tag ${Regex("""android:id="[^"]+"""").find(attrs)?.value.orEmpty()}>" }
        }
        assertEquals("teksty ze stałą wysokością (użyj wrap_content z minHeight, żeby rosły z rozmiarem czcionki)", emptyList<String>(), bad)
    }

    @Test fun smallClickableTargetsAreOnlyTheKnownExceptions() {
        val known = testFile("piterfy_touch_baseline.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.toSet()
        fun dp(value: String?) = value?.removeSuffix("dp")?.takeIf { value.endsWith("dp") }?.toDoubleOrNull()
        val now = layoutFiles().flatMap { file ->
            startTags(file).mapNotNull { (tag, attrs) ->
                val clickable = tag.endsWith("ImageButton") || attrs.contains("""android:clickable="true"""")
                if (!clickable) return@mapNotNull null
                fun attr(name: String) = Regex("""android:$name="([^"]*)"""").find(attrs)?.groupValues?.get(1)
                val w = dp(attr("layout_width"))
                val h = dp(attr("layout_height"))
                val small = (w != null && w < 48) || (h != null && h < 48)
                if (!small || attr("minWidth") != null || attr("minHeight") != null) return@mapNotNull null
                "${label(file)}#${attr("id")?.substringAfterLast('/') ?: "?"}"
            }
        }.toSet()
        val added = now - known
        assertEquals("nowe klikalne elementy poniżej 48 dp (zwiększ do @dimen/piterfy_touch_min albo dodaj minWidth/minHeight)", emptySet<String>(), added)
    }

    @Test fun everyA11yStringHasAPolishTranslation() {
        val en = File(resDir(), "values/piterfy_a11y.xml").readText(Charsets.UTF_8)
        val pl = File(resDir(), "values-pl/piterfy_a11y.xml").readText(Charsets.UTF_8)
        val key = Regex("""<string name="(a11y_\w+)"""")
        val enKeys = key.findAll(en).map { it.groupValues[1] }.toSet()
        val plKeys = key.findAll(pl).map { it.groupValues[1] }.toSet()
        assertTrue("brak tekstów a11y", enKeys.size >= 10)
        assertEquals("każdy tekst a11y_* ma polskie tłumaczenie", enKeys, plKeys)
    }

    @Test fun referencedA11yStringsExist() {
        val defined = File(resDir(), "values/piterfy_a11y.xml").readText(Charsets.UTF_8)
            .let { xml -> Regex("""<string name="(a11y_\w+)"""").findAll(xml).map { it.groupValues[1] }.toSet() }
        val missing = layoutFiles().flatMap { file ->
            Regex("""@string/(a11y_\w+)""").findAll(file.readText(Charsets.UTF_8)).map { it.groupValues[1] }
                .filter { it !in defined }.map { "${label(file)}: @string/$it" }.toList()
        }
        assertEquals("układy odwołują się do nieistniejących tekstów a11y", emptyList<String>(), missing)
    }
}
