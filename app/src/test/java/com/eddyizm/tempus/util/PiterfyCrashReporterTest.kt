package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyCrashLog.Entry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyCrashReporterTest {
    private fun entry(at: Long) = Entry(at, "main", "java.lang.IllegalStateException", "m", "s", "4.29.0-piterfy.74")
    private fun src(path: String) = listOf("src/main/$path", "app/src/main/$path").map { File(it) }.first { it.exists() }.readText(Charsets.UTF_8)

    @Test fun onlyNewEntriesAreSentNewestFirstAndNeverMoreThanTheServerTakes() {
        assertEquals(listOf(30L, 20L), PiterfyCrashReporter.pending(listOf(entry(10), entry(30), entry(20)), 10).map { it.at })
        assertTrue(PiterfyCrashReporter.pending(listOf(entry(10)), 10).isEmpty())
        assertEquals(PiterfyCrashLog.MAX_ENTRIES, PiterfyCrashReporter.pending((1L..40L).map { entry(it) }, 0).size)
    }

    @Test fun automaticSendingIsOffUntilTheUserTurnsItOn() {
        assertTrue(src("java/com/eddyizm/tempus/util/PiterfyCrashReporter.kt").contains("getBoolean(KEY_AUTO, false)"))
        val switch = src("res/xml/global_preferences.xml").substringBefore("android:key=\"piterfy_crash_reports_auto\"").substringAfterLast("<SwitchPreference")
        assertTrue(switch.contains("android:defaultValue=\"false\""))
        val startup = src("java/com/eddyizm/tempus/util/PiterfyCrashReporter.kt").substringAfter("fun sendPending(").substringBefore("\n    }")
        assertTrue("start aplikacji wysyła tylko za zgodą", startup.contains("if (autoEnabled(context))"))
        assertEquals(PiterfySettingsGroups.Group.ADVANCED, PiterfySettingsGroups.groupOfKey(PiterfyCrashReporter.KEY_AUTO))
    }

    @Test fun reportsGoOnlyToTheSignedInServerOverHttps() {
        val reporter = src("java/com/eddyizm/tempus/util/PiterfyCrashReporter.kt")
        assertTrue(reporter.contains("PiterfyLibrary.crash("))
        assertFalse("żadnego innego adresu", reporter.contains("http"))
        assertTrue(src("java/com/eddyizm/tempus/util/PiterfyLibrary.kt").contains("""!origin.startsWith("https://")"""))
        for (id in listOf("ANDROID_ID", "device_name", "Build.SERIAL", "getUser")) assertFalse("raport bez identyfikatorów: $id", reporter.contains(id))
    }

    @Test fun crashScreenOffersSendingInBothOrientations() {
        for (layout in listOf("layout", "layout-land")) {
            val xml = src("res/$layout/fragment_crash_info.xml")
            assertTrue(layout, xml.contains("crashInfoButtonSend") && xml.contains("crashInfoAutoSend"))
        }
    }

    @Test fun restartOnTheCrashScreenNamesARealActivityBecauseTheLauncherIconIsAnAlias() {
        val app = listOf(java.io.File("src/main/java/com/eddyizm/tempus/App.java"), java.io.File("app/src/main/java/com/eddyizm/tempus/App.java")).first { it.exists() }.readText()
        org.junit.Assert.assertTrue(app.contains(".restartActivity(com.eddyizm.tempus.ui.activity.MainActivity.class)"))
    }
}
