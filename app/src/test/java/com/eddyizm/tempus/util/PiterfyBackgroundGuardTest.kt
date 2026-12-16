package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** „Praca w tle” nie dokłada uprawnień ani nie wysyła diagnostyki poza telefon. */
class PiterfyBackgroundGuardTest {
    private fun src(path: String): String =
        listOf("src/main/$path", "app/src/main/$path").map { File(it) }.firstOrNull { it.exists() }?.readText(Charsets.UTF_8) ?: error("brak $path")

    @Test fun manifestDoesNotRequestBatteryOptimizationExemption() {
        assertFalse(src("AndroidManifest.xml").contains("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    @Test fun codeUsesTheSettingsListNotTheRequestDialog() {
        val code = src("java/com/eddyizm/tempus/util/PiterfyKillLog.kt")
        assertTrue(code.contains("ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS"))
        assertFalse(code.contains("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
    }

    @Test fun killLogStaysLocal() {
        val code = src("java/com/eddyizm/tempus/util/PiterfyKillLog.kt") + src("java/com/eddyizm/tempus/util/PiterfyBackgroundHealth.kt")
        for (net in listOf("okhttp", "HttpURLConnection", "URL(", "Retrofit")) assertFalse("dziennik nie może sięgać do sieci: $net", code.contains(net))
    }

    @Test fun mainThreadNeverScansTheExitHistory() {
        // skan (IPC do systemu) idzie wyłącznie z wątku startowego PiterfyStartup w App.java
        val app = src("java/com/eddyizm/tempus/App.java")
        val start = app.indexOf("scheduleBackgroundWork")
        assertTrue(app.indexOf("PiterfyKillLog.scan", start) > app.indexOf("new Thread", start))
    }
}
