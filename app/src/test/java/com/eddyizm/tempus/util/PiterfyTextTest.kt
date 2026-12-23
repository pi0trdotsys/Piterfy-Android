package com.eddyizm.tempus.util

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyTextTest {
    @Test fun lowercasingDoesNotDependOnThePhoneLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"))
            assertEquals("indie", PiterfyText.lower("INDIE"))
        } finally { Locale.setDefault(before) }
    }

    @Test fun missingNamesNeitherCrashNorMatch() {
        assertEquals("", PiterfyText.lower(null))
        assertEquals("#", PiterfyText.initial(null))
        assertEquals("#", PiterfyText.initial("  "))
        assertEquals("Ł", PiterfyText.initial("łąki łan"))
        assertTrue(PiterfyText.lower("Łąki Łan").contains("łan"))
    }
}
