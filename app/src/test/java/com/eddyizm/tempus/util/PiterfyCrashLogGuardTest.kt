package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dziennik awarii zostaje lokalny, nie psuje obsługi awarii z CustomActivityOnCrash i jest podpięty do ustawień. */
class PiterfyCrashLogGuardTest {
    private fun src(path: String): String =
        listOf("src/main/$path", "app/src/main/$path").map { File(it) }.firstOrNull { it.exists() }?.readText(Charsets.UTF_8) ?: error("brak $path")

    private val logCode get() = src("java/com/eddyizm/tempus/util/PiterfyCrashLog.kt")
    private val dialogCode get() = src("java/com/eddyizm/tempus/ui/dialog/PiterfyCrashLogDialog.kt")

    @Test fun installHappensAfterCustomActivityOnCrashSoItWrapsItsHandler() {
        val app = src("java/com/eddyizm/tempus/App.java")
        val caoc = app.indexOf("CaocConfig.Builder.create()")
        val apply = app.indexOf(".apply();", caoc)
        val install = app.indexOf("PiterfyCrashLog.install(")
        assertTrue(caoc > 0 && apply > caoc)
        assertTrue("dziennik musi się podpiąć PO CaocConfig.apply() (zawija jego handler)", install > apply)
        assertEquals("jedna instalacja", 1, Regex("PiterfyCrashLog\\.install\\(").findAll(app).count())
    }

    @Test fun installDoesNoFileWorkOnTheMainThread() {
        // plik jest wskazywany dopiero w chwili awarii (lambda), nie przy instalacji
        val install = logCode.substringAfter("fun install(").substringBefore("\n    }")
        assertTrue(install.contains("{ file(app) }"))
        assertFalse(install.contains("filesDir"))
        assertFalse(install.contains(".readText") || install.contains(".writeText"))
    }

    @Test fun handlerAlwaysDelegatesToThePreviousHandler() {
        val handler = logCode.substringAfter("class PiterfyCrashHandler")
        assertTrue(handler.contains("next.uncaughtException(thread, throwable)"))
        assertTrue(handler.contains("threadGroup?.uncaughtException"))
        // delegowanie jest poza blokiem try, więc błąd zapisu go nie pomija
        assertTrue(handler.indexOf("val next = previous") > handler.lastIndexOf("finally"))
    }

    @Test fun crashLogStaysLocal() {
        for (net in listOf("okhttp", "HttpURLConnection", "URL(", "Retrofit", "Intent.ACTION_SEND", "ACTION_SEND")) {
            assertFalse("dziennik awarii nie może sięgać do sieci ani udostępniać: $net", (logCode + dialogCode).contains(net))
        }
    }

    @Test fun dialogUsesFeedbackNotToastAndReadsTheFileInTheBackground() {
        assertFalse(dialogCode.contains("Toast"))
        assertTrue(dialogCode.contains("PiterfyBackground.load("))
        assertTrue(dialogCode.contains("PiterfyFeedback.undo("))
    }

    @Test fun noNewPermissionsAreRequested() {
        val manifest = src("AndroidManifest.xml")
        assertFalse(manifest.contains("READ_LOGS"))
        assertFalse(manifest.contains("MANAGE_EXTERNAL_STORAGE"))
    }

    @Test fun settingsEntryIsWiredAndGrouped() {
        assertTrue(src("res/xml/global_preferences.xml").contains("android:key=\"piterfy_crash_log\""))
        assertTrue(src("java/com/eddyizm/tempus/ui/fragment/SettingsContainerFragment.java").contains("PiterfyCrashLogDialog.show("))
        assertEquals(PiterfySettingsGroups.Group.ADVANCED, PiterfySettingsGroups.groupOfKey("piterfy_crash_log"))
        assertTrue(PiterfySettingsReset.isProtected("piterfy_crash_log"))
    }
}
