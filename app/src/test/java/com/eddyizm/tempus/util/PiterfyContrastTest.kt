package com.eddyizm.tempus.util

import java.io.File
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kontrast WCAG 2.x kluczowych par kolorów w motywach: jasnym, ciemnym, OLED, w nakładkach wyglądu (piterfy_themes.xml, generowane przez
 * tools/appearance/generate.py) i w kolorach o stałej wartości. Tekst wymaga 4,5:1, granice i akcenty elementów interfejsu 3:1
 * (WCAG 1.4.3 i 1.4.11). Czyta pliki zasobów, bez Androida.
 */
class PiterfyContrastTest {
    private fun res(path: String): String {
        val file = listOf("src/main/res/$path", "app/src/main/res/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")
        return file.readText(Charsets.UTF_8)
    }

    private fun colors(xml: String): Map<String, String> =
        Regex("""<color name="(\w+)">(#[0-9A-Fa-f]{6,8})</color>""").findAll(xml).associate { it.groupValues[1] to it.groupValues[2] }

    private fun channel(c: Double) = if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun luminance(hex: String): Double {
        val h = hex.removePrefix("#").let { if (it.length == 8) it.substring(2) else it }
        val r = h.substring(0, 2).toInt(16) / 255.0
        val g = h.substring(2, 4).toInt(16) / 255.0
        val b = h.substring(4, 6).toInt(16) / 255.0
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)
    }

    private fun ratio(a: String, b: String): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private val text = 4.5
    private val ui = 3.0

    /** Pary Material3: (kolor pierwszego planu, kolor tła, wymagany kontrast). */
    private val material = listOf(
        Triple("onSurface", "surface", text), Triple("onBackground", "background", text),
        Triple("onSurfaceVariant", "surface", text), Triple("onSurfaceVariant", "surfaceVariant", text),
        Triple("onPrimary", "primary", text), Triple("onPrimaryContainer", "primaryContainer", text),
        Triple("onSecondary", "secondary", text), Triple("onSecondaryContainer", "secondaryContainer", text),
        Triple("onTertiary", "tertiary", text), Triple("onTertiaryContainer", "tertiaryContainer", text),
        Triple("onError", "error", text), Triple("onErrorContainer", "errorContainer", text),
        Triple("inverseOnSurface", "inverseSurface", text),
        Triple("primary", "surface", ui), Triple("outline", "surface", ui), Triple("error", "surface", ui),
    )

    @Test fun materialThemesMeetWcag() {
        val md = colors(res("values/colors.xml"))
        val failures = mutableListOf<String>()
        for (mode in listOf("light", "dark", "amoled")) {
            for ((fg, bg, need) in material) {
                val a = md["md_theme_${mode}_$fg"] ?: continue
                val b = md["md_theme_${mode}_$bg"] ?: continue
                val r = ratio(a, b)
                if (r < need) failures += "$mode $fg $a na $bg $b = ${"%.2f".format(r)} (wymagane $need)"
            }
        }
        assertEquals("pary poniżej progu kontrastu", emptyList<String>(), failures)
    }

    @Test fun warningColorsMeetWcagInEveryMode() {
        val md = colors(res("values/colors.xml"))
        val light = colors(res("values/piterfy_tokens_colors.xml"))
        val night = colors(res("values-night/piterfy_tokens_colors.xml"))
        val failures = mutableListOf<String>()
        for ((mode, tokens, surface) in listOf(
            Triple("light", light, md.getValue("md_theme_light_surface")),
            Triple("dark", night, md.getValue("md_theme_dark_surface")),
            Triple("amoled", night, md.getValue("md_theme_amoled_surface")),
        )) {
            val container = if (mode == "amoled") tokens.getValue("piterfy_warning_container_amoled") else tokens.getValue("piterfy_warning_container")
            val checks = listOf(
                Triple("on_warning na warning", tokens.getValue("piterfy_on_warning") to tokens.getValue("piterfy_warning"), text),
                Triple("on_warning_container na kontenerze", tokens.getValue("piterfy_on_warning_container") to container, text),
                Triple("warning na powierzchni", tokens.getValue("piterfy_warning") to surface, text),
            )
            for ((name, pair, need) in checks) {
                val r = ratio(pair.first, pair.second)
                if (r < need) failures += "$mode $name = ${"%.2f".format(r)} (wymagane $need)"
            }
        }
        assertEquals("kolory ostrzeżeń poniżej progu", emptyList<String>(), failures)
    }

    @Test fun appearanceThemesMeetWcag() {
        val xml = res("values/piterfy_themes.xml")
        val styles = Regex("""<style name="ThemeOverlay\.PiterfyTheme\.(\w+)"[^>]*>(.*?)</style>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).toList()
        assertTrue("brak motywów wyglądu", styles.size >= 15)
        val pairs = listOf(
            Triple("colorOnSurface", "colorSurface", text), Triple("colorOnSurfaceVariant", "colorSurface", text),
            Triple("colorOnPrimary", "colorPrimary", text), Triple("colorOnPrimaryContainer", "colorPrimaryContainer", text),
            Triple("colorOnSecondary", "colorSecondary", text), Triple("colorOnSecondaryContainer", "colorSecondaryContainer", text),
            Triple("colorPrimary", "colorSurface", ui), Triple("colorOutline", "colorSurface", ui),
        )
        val failures = mutableListOf<String>()
        for (style in styles) {
            val items = Regex("""<item name="(\w+)">(#[0-9A-Fa-f]{6})</item>""").findAll(style.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2] }
            for ((fg, bg, need) in pairs) {
                val a = items[fg] ?: continue
                val b = items[bg] ?: continue
                val r = ratio(a, b)
                if (r < need) failures += "${style.groupValues[1]}: $fg $a na $bg $b = ${"%.2f".format(r)} (wymagane $need)"
            }
        }
        assertEquals("motywy wyglądu poniżej progu (popraw tools/appearance/catalog.py i uruchom generate.py)", emptyList<String>(), failures)
    }

    @Test fun fixedColorsMeetWcag() {
        val fixed = colors(res("values/piterfy_fixed_colors.xml"))
        val checks = listOf(
            Triple("piterfy_on_accent", "piterfy_media_accent", text),
            Triple("piterfy_tv_on_accent", "piterfy_tv_accent", text),
            Triple("piterfy_tv_text_strong", "piterfy_tv_bg", text),
            Triple("piterfy_tv_text", "piterfy_tv_bg", text),
            Triple("piterfy_tv_text_muted", "piterfy_tv_bg", text),
            Triple("piterfy_tv_accent", "piterfy_tv_bg", text),
            Triple("piterfy_tv_buffered", "piterfy_tv_bg", ui),
        )
        val failures = checks.mapNotNull { (fg, bg, need) ->
            val r = ratio(fixed.getValue(fg), fixed.getValue(bg))
            if (r < need) "$fg na $bg = ${"%.2f".format(r)} (wymagane $need)" else null
        }
        assertEquals("kolory stałe poniżej progu", emptyList<String>(), failures)
    }

    @Test fun ratioMatchesKnownValues() {
        assertEquals(21.0, ratio("#000000", "#FFFFFF"), 0.01)
        assertEquals(1.0, ratio("#777777", "#777777"), 0.001)
        assertEquals(4.54, ratio("#767676", "#FFFFFF"), 0.02)  // klasyczny próg szarości dla tekstu na bieli
    }
}
