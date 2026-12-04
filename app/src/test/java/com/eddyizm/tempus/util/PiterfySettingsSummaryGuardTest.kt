package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik po awarii 4.29.0-piterfy.45: porządkowanie ustawień wstawiało dostawcę opisu (`summaryProvider`) do opcji z listą, a kod
 * ustawień (język, folder biblioteki, pamięć podręczna) sam woła `setSummary` na tych opcjach. Przy ustawionym dostawcy `setSummary` rzuca
 * IllegalStateException („Preference already has a SummaryProvider set”) i ekran ustawień się wywalał. Układ ustawień ma więc dokładać
 * wyłącznie statyczny opis. Test czyta źródło, bo wyjątek powstaje w bibliotece Androida, której tu nie uruchamiamy.
 */
class PiterfySettingsSummaryGuardTest {
    private fun source(): String {
        val path = "main/java/com/eddyizm/tempus/ui/components/PiterfySettingsLayout.kt"
        val file = listOf("src/$path", "app/src/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")
        return file.readText(Charsets.UTF_8)
    }

    @Test fun layoutNeverAssignsASummaryProvider() {
        val code = source().lines().filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") }
        assertFalse(
            "PiterfySettingsLayout nie może ustawiać summaryProvider (zob. awaria .45)",
            code.any { Regex("""summaryProvider\s*=(?!=)""").containsMatchIn(it) || it.contains("setSummaryProvider") }
        )
    }

    @Test fun layoutOnlySetsAStaticSummaryWhenThereIsNoProvider() {
        val text = source()
        assertTrue(text.contains("pref.summaryProvider == null"))
        assertTrue(text.contains("pref.summary = "))
    }
}
