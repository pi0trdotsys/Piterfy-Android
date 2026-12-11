package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik komunikatów: jedyne miejsce z `Toast.makeText` to zapas w [PiterfyFeedback]. Reszta aplikacji woła pomocnika, dzięki
 * czemu każdy komunikat ma ten sam czas, kotwicę nad odtwarzaczem, ogłaszanie przez TalkBack i (gdzie trzeba) „Cofnij” albo
 * „Spróbuj ponownie”. Dodatkowo sprawdza czasy wyświetlania.
 */
class PiterfyFeedbackGuardTest {
    private fun mainJava(): File =
        listOf("src/main/java", "app/src/main/java").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak katalogu źródeł")

    @Test fun toastMakeTextLivesOnlyInTheFeedbackHelper() {
        val offenders = mainJava().walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") && it.name != "PiterfyFeedback.kt" }
            .filter { Regex("""\bToast\.makeText\s*\(""").containsMatchIn(it.readText(Charsets.UTF_8)) }
            .map { it.name }.toList()
        assertEquals("Toast.makeText tylko w PiterfyFeedback.kt; reszta ma wołać PiterfyFeedback.info/success/error/undo: $offenders", emptyList<String>(), offenders)
    }

    @Test fun helperStillHoldsTheToastFallback() {
        val helper = File(mainJava(), "com/eddyizm/tempus/util/PiterfyFeedback.kt").readText(Charsets.UTF_8)
        assertTrue("zapas Toast dla kontekstu bez aktywności zniknął", helper.contains("Toast.makeText"))
    }

    @Test fun errorsLastLongerThanPlainInfo() {
        val info = PiterfyFeedback.durationMs(PiterfyFeedback.Kind.INFO, lengthy = false, hasAction = false)
        val success = PiterfyFeedback.durationMs(PiterfyFeedback.Kind.SUCCESS, lengthy = false, hasAction = false)
        val error = PiterfyFeedback.durationMs(PiterfyFeedback.Kind.ERROR, lengthy = false, hasAction = false)
        assertEquals(PiterfyFeedback.SHORT_MS, info)
        assertEquals(PiterfyFeedback.SHORT_MS, success)
        assertEquals(PiterfyFeedback.LONG_MS, error)
    }

    @Test fun longTextAndActionsStayLonger() {
        assertEquals(PiterfyFeedback.LONG_MS, PiterfyFeedback.durationMs(PiterfyFeedback.Kind.INFO, lengthy = true, hasAction = false))
        assertEquals(PiterfyFeedback.LONG_MS, PiterfyFeedback.durationMs(PiterfyFeedback.Kind.INFO, lengthy = false, hasAction = true))
    }
}
