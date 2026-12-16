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

    @Test fun dialogPinsActionButtonsOutsideTheScrollingContent() {
        val dialog = src("java/com/eddyizm/tempus/ui/dialog/PiterfyBackgroundDialog.kt")
        val scroll = dialog.indexOf("ScrollView(context).apply { addView(body) }")
        val actions = dialog.indexOf("addView(actions")
        assertTrue("treść w ScrollView", scroll >= 0)
        assertTrue("przyciski w osobnym kontenerze pod przewijaną treścią", actions > scroll)
        assertFalse("przyciski nie mogą trafić do przewijanej treści", dialog.contains("button(body"))
    }

    @Test fun summaryIsAPluralsSentenceInBothLanguages() {
        for (dir in listOf("res/values", "res/values-pl")) {
            val xml = src("$dir/piterfy_background.xml")
            for (name in listOf("bg_summary_idle", "bg_summary_some", "bg_summary_all")) assertTrue("$dir: brak plurals $name", xml.contains("<plurals name=\"$name\">"))
            assertFalse("$dir: stary napis z liczbami wrócił", xml.contains("bg_kills_week"))
        }
        val pl = src("res/values-pl/piterfy_background.xml")
        for (q in listOf("one", "few", "many", "other")) assertTrue("PL: brak formy $q", pl.contains("quantity=\"$q\""))
    }
}
