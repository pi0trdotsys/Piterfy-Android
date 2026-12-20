package eu.prosinski.piterfy.wear.guard

import eu.prosinski.piterfy.wear.data.PhoneSetup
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
