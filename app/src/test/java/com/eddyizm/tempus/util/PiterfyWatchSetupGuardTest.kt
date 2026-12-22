package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Przekazanie konta na zegarek jest tylko w wariancie tempus: wspólny kod i `degoogled` nie mogą dotykać usług Google, hasło nie trafia
 * do logów, a wysyłka wymaga potwierdzenia użytkownika i jest podpięta do Ustawień.
 */
class PiterfyWatchSetupGuardTest {
    private fun file(path: String): File = listOf("src/$path", "app/src/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak $path")
    private fun src(path: String) = file(path).readText(Charsets.UTF_8)
    private fun root(path: String): String = listOf("../$path", path).map { File(it) }.firstOrNull { it.exists() }?.readText(Charsets.UTF_8) ?: error("brak $path")

    @Test fun googleWearableIsOnlyInTempus() {
        val gradle = root("app/build.gradle")
        assertTrue(gradle.contains("tempusImplementation libs.play.services.wearable"))
        assertFalse("tylko tempusImplementation", Regex("""(?<!tempus)(?<!Tempus)\s(implementation|degoogledImplementation)\s+libs\.play\.services\.wearable""").containsMatchIn(gradle))
        listOf("main", "degoogled").forEach { flavor ->
            File(file(flavor).path).walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.forEach {
                assertFalse("${it.name} używa Data Layer poza tempus", it.readText(Charsets.UTF_8).contains("com.google.android.gms.wearable"))
            }
        }
    }

    @Test fun bothFlavorsExposeTheSameApi() {
        val tempus = src("tempus/java/com/eddyizm/tempus/util/PiterfyWatchSetup.kt")
        val degoogled = src("degoogled/java/com/eddyizm/tempus/util/PiterfyWatchSetup.kt")
        listOf("fun isAvailable(): Boolean", "fun send(context: Context, onResult: (Outcome) -> Unit)").forEach {
            assertTrue("tempus: $it", tempus.contains(it)); assertTrue("degoogled: $it", degoogled.contains(it))
        }
        assertTrue(tempus.contains("= true")); assertTrue(degoogled.contains("= false"))
        assertTrue(degoogled.contains("Outcome.UNAVAILABLE"))
    }

    @Test fun senderTargetsOnlyWatchesWithTheCapabilityAndNeverLogsTheAccount() {
        val tempus = src("tempus/java/com/eddyizm/tempus/util/PiterfyWatchSetup.kt")
        assertTrue(tempus.contains("FILTER_REACHABLE"))
        assertTrue(tempus.contains("PiterfyWatchContract.CAPABILITY"))
        assertTrue(tempus.contains("sendMessage(node.id, PiterfyWatchContract.PATH, payload)"))
        assertFalse("wiadomość, nie zapisywany DataItem", tempus.contains("putDataItem"))
        assertFalse(Regex("""Log\.|Timber|println""").containsMatchIn(tempus))
        assertFalse(Regex("""Log\.|Timber|println""").containsMatchIn(src("main/java/com/eddyizm/tempus/util/PiterfyWatchContract.kt")))
    }

    @Test fun dialogAsksBeforeSendingAndUsesFeedbackNotToast() {
        val dialog = src("main/java/com/eddyizm/tempus/ui/dialog/PiterfyWatchSetupDialog.kt")
        assertTrue(dialog.indexOf("setPositiveButton") in 1 until dialog.indexOf("PiterfyWatchSetup.send"))
        assertFalse(dialog.contains("Toast"))
        assertTrue(dialog.contains("PiterfyFeedback"))
        Outcome().forEach { assertTrue("brak obsługi $it", dialog.contains("Outcome.$it")) }
    }

    private fun Outcome() = PiterfyWatchContract.Outcome.values().map { it.name }

    @Test fun settingsEntryExistsIsGroupedAndProtectedFromReset() {
        val prefs = src("main/res/xml/global_preferences.xml")
        assertEquals(1, Regex("""android:key="piterfy_watch_setup"""").findAll(prefs).count())
        assertEquals(PiterfySettingsGroups.Group.ACCOUNT, PiterfySettingsGroups.groupOfKey("piterfy_watch_setup"))
        assertTrue(PiterfySettingsReset.PROTECTED_KEYS.contains("piterfy_watch_setup"))
        val fragment = src("main/java/com/eddyizm/tempus/ui/fragment/SettingsContainerFragment.java")
        assertTrue(fragment.contains("findPreference(\"piterfy_watch_setup\")"))
        assertTrue("w wariancie bez Google opcja jest ukryta", fragment.contains("watchSetup.setVisible(false)"))
    }

    @Test fun stringsExistInEnglishAndPolishWithSamePlaceholders() {
        val keys = listOf("title", "summary", "dialog_title", "dialog_message", "send", "cancel", "sent", "no_watch", "not_configured", "unavailable", "failed").map { "watch_setup_$it" }
        listOf("main/res/values/strings.xml", "main/res/values-pl/strings.xml").forEach { path ->
            val xml = src(path)
            keys.forEach { assertTrue("$path: $it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test fun watchUpdateHasTheSameApiInBothFlavorsAndItsOwnSettingsEntry() {
        val tempus = src("tempus/java/com/eddyizm/tempus/util/PiterfyWatchUpdate.kt")
        val degoogled = src("degoogled/java/com/eddyizm/tempus/util/PiterfyWatchUpdate.kt")
        listOf("fun isAvailable(): Boolean", "fun start(context: Context)", "fun addListener", "fun removeListener", "state").forEach {
            assertTrue("tempus: $it", tempus.contains(it)); assertTrue("degoogled: $it", degoogled.contains(it))
        }
        assertFalse(Regex("""Log\.|Timber|println""").containsMatchIn(tempus))
        assertEquals(PiterfySettingsGroups.Group.ACCOUNT, PiterfySettingsGroups.groupOfKey("piterfy_watch_app"))
        assertTrue(PiterfySettingsReset.PROTECTED_KEYS.contains("piterfy_watch_app"))
        assertTrue(src("main/res/xml/global_preferences.xml").contains("""android:key="piterfy_watch_app""""))
        assertTrue(src("main/java/com/eddyizm/tempus/ui/fragment/SettingsContainerFragment.java").contains("findPreference(\"piterfy_watch_app\")"))
    }

    @Test fun watchApkIsVerifiedBeforeItLeavesThePhone() {
        val tempus = src("tempus/java/com/eddyizm/tempus/util/PiterfyWatchUpdate.kt")
        assertTrue(tempus.indexOf("downloadWatchApk") in 1 until tempus.indexOf("send(app, node.id, apk)"))
        val manager = src("main/java/com/eddyizm/tempus/github/utils/PiterfyUpdateManager.kt")
        val body = manager.substringAfter("fun downloadWatchApk(").substringBefore("\n    }")
        assertTrue("SHA-256, pakiet, podpis i numer jak przy aktualizacji telefonu", body.contains("verify(c, out, update.sha256, watchCode)"))
        assertTrue(src("main/java/com/eddyizm/tempus/ui/dialog/PiterfyWatchAppDialog.kt").let { !it.contains("Toast") && it.contains("PiterfyFeedback") })
    }
}
