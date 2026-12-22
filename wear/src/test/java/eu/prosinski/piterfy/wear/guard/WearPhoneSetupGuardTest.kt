package eu.prosinski.piterfy.wear.guard

import eu.prosinski.piterfy.wear.data.PhoneSetup
import eu.prosinski.piterfy.wear.update.PhoneUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Telefon i zegarek muszą mówić tym samym językiem, a Data Layer ma zostać tylko w wariancie tempus. */
class WearPhoneSetupGuardTest {
    private val contract = Project.rootFile("app/src/main/java/com/eddyizm/tempus/util/PiterfyWatchContract.kt").readText()

    private fun const(name: String) = Regex("""const val $name\s*=\s*"([^"]+)"""").find(contract)!!.groupValues[1]

    @Test fun `sciezka i mozliwosc zgadzaja sie z aplikacja telefonu`() {
        assertEquals(const("PATH"), PhoneSetup.PATH)
        assertEquals(const("CAPABILITY"), PhoneSetup.CAPABILITY)
        assertEquals(Regex("""const val VERSION = (\d+)""").find(contract)!!.groupValues[1].toInt(), PhoneSetup.VERSION)
    }

    @Test fun `sciezki aktualizacji zgadzaja sie z telefonem`() {
        assertEquals(const("PATH_STATUS"), PhoneUpdate.PATH_STATUS)
        assertEquals(const("PATH_APK"), PhoneUpdate.PATH_APK)
        val manifest = Project.wearFile("src/tempus/AndroidManifest.xml").readText()
        listOf("REQUEST_RECEIVED", "CHANNEL_EVENT").forEach { assertTrue(it, manifest.contains("com.google.android.gms.wearable.$it")) }
        val prefixes = Regex("""android:pathPrefix="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toList()
        listOf(PhoneUpdate.PATH_STATUS, PhoneUpdate.PATH_APK).forEach { path -> assertTrue(path, prefixes.any { path.startsWith(it) }) }
    }

    @Test fun `instalacja wymaga uprawnienia tylko w tempus i dotkniecia na ekranie`() {
        val tempus = Project.wearFile("src/tempus/AndroidManifest.xml").readText()
        assertTrue(tempus.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
        assertFalse(Project.wearFile("src/main/AndroidManifest.xml").readText().contains("REQUEST_INSTALL_PACKAGES"))
        assertTrue(Regex("""UpdateInstallReceiver"\s+android:exported="false"""").containsMatchIn(tempus))
        val callers = Project.kotlinSources().filter { it.readText().contains("updater.install()") }.map { it.name }
        assertEquals(listOf("UpdateRows.kt"), callers)
        assertFalse(Project.wearFile("src/tempus/java/eu/prosinski/piterfy/wear/phone/PhoneSetupService.kt").readText().contains("install()"))
    }

    @Test fun `przesylany plik przechodzi kontrole przed propozycja`() {
        val updater = Project.wearFile("src/main/java/eu/prosinski/piterfy/wear/update/WatchUpdater.kt").readText()
        val accept = updater.substringAfter("fun accept(").substringBefore("\n    }")
        assertTrue(accept.indexOf("UpdateCheck.problem") in 0 until accept.indexOf("notifyReady"))
        assertTrue(updater.substringAfter("fun refresh()").substringBefore("\n    }").contains("UpdateCheck.problem"))
    }

    @Test fun `zmniejszanie zasobow nie moze usunac mozliwosci`() {
        // bez tej reguly APK wydaniowe nie ma tablicy i telefon nie widzi zegarka (tak bylo w .68-.71)
        val keep = Project.wearFile("src/tempus/res/raw/keep.xml").readText()
        assertTrue(Regex("""tools:keep="[^"]*@array/android_wear_capabilities""").containsMatchIn(keep))
    }

    @Test fun `mozliwosc jest zadeklarowana w tempus i filtr wiadomosci obejmuje sciezke`() {
        val capabilities = Project.wearFile("src/tempus/res/values/wear.xml").readText()
        assertTrue(capabilities.contains("<item>${PhoneSetup.CAPABILITY}</item>"))
        val manifest = Project.wearFile("src/tempus/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("PhoneSetupService"))
        assertTrue(manifest.contains("com.google.android.gms.wearable.MESSAGE_RECEIVED"))
        assertTrue(PhoneSetup.PATH.startsWith(Regex("""android:pathPrefix="([^"]+)"""").find(manifest)!!.groupValues[1]))
    }

    @Test fun `data layer tylko w tempus`() {
        val gradle = Project.wearFile("build.gradle").readText()
        assertTrue(gradle.contains("tempusImplementation libs.play.services.wearable"))
        assertFalse(Regex("""(?<![A-Za-z])(implementation|degoogledImplementation)\s+libs\.play\.services\.wearable""").containsMatchIn(gradle))
        File(Project.wear, "src/main").walkTopDown().filter { it.isFile && it.extension in setOf("kt", "xml") }.forEach {
            assertFalse("${it.name} dotyka Data Layer poza tempus", it.readText().contains("gms.wearable"))
        }
        assertFalse(File(Project.wear, "src/degoogled").exists() && File(Project.wear, "src/degoogled").walkTopDown().any { it.isFile && it.readText().contains("gms.wearable") })
    }

    @Test fun `usluga tylko zapisuje propozycje i nie loguje sama`() {
        val service = Project.wearFile("src/tempus/java/eu/prosinski/piterfy/wear/phone/PhoneSetupService.kt").readText()
        assertTrue(service.contains("receiveOffer(event.data)"))
        assertFalse(service.contains("signIn") || service.contains("acceptOffer"))
        assertTrue(service.contains("event.path != PhoneSetup.PATH"))
    }

    @Test fun `logowanie z propozycji wymaga dotkniecia na ekranie`() {
        val login = Project.wearFile("src/main/java/eu/prosinski/piterfy/wear/ui/LoginScreen.kt").readText()
        assertTrue(login.indexOf("listRow(spec, offerTitle") in 1 until login.indexOf("acceptOffer"))
        val others = Project.kotlinSources().filter { it.name != "LoginScreen.kt" && it.name != "MoreScreens.kt" && it.name != "WearApp.kt" }
        others.forEach { assertFalse("${it.name} loguje z propozycji", it.readText().contains("acceptOffer")) }
    }
}
