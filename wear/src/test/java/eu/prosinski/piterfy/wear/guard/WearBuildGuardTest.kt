package eu.prosinski.piterfy.wear.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearBuildGuardTest {
    private val wear = Project.wearFile("build.gradle").readText()
    private val app = Project.rootFile("app/build.gradle").readText()

    private fun value(source: String, key: String) = Regex("""$key\s*=?\s*'?([^'\s]+)'?""").find(source)!!.groupValues[1]

    @Test fun `wersja zegarka jest rowna wersji telefonu`() {
        assertEquals(value(app, "versionCode"), value(wear, "versionCode"))
        assertEquals(value(app, "versionName"), value(wear, "versionName"))
    }

    @Test fun `minSdk 30 i targetSdk zgodne z Wear OS`() {
        assertEquals("30", value(wear, "minSdk"))
        assertTrue("targetSdk Wear OS 6 (API 36) lub nowszy", value(wear, "targetSdk").toInt() >= 36)
        assertEquals(value(app, "compileSdk"), value(wear, "compileSdk"))
    }

    @Test fun `flavory i identyfikatory jak w aplikacji telefonu`() {
        fun appId(source: String, flavor: String) = Regex("""$flavor \{[^}]*applicationId\s*=\s*['"]([^'"]+)['"]""", RegexOption.DOT_MATCHES_ALL).find(source)!!.groupValues[1]
        assertEquals("eu.prosinski.piterfy", appId(wear, "tempus"))
        assertEquals("eu.prosinski.piterfy.degoogled", appId(wear, "degoogled"))
        assertEquals(appId(app, "tempus"), appId(wear, "tempus"))
        assertEquals(appId(app, "degoogled"), appId(wear, "degoogled"))
        assertTrue(wear.contains("""applicationIdSuffix = ".debug""""))
    }

    @Test fun `wydanie jest minimalizowane i podpisywane tym samym plikiem co telefon`() {
        assertTrue(wear.contains("minifyEnabled = true")); assertTrue(wear.contains("shrinkResources = true"))
        assertTrue(wear.contains(".signing/keystore.properties"))
        assertTrue(wear.contains("signingConfigs.piterfyRelease"))
    }

    @Test fun `modul jest dolaczony w settings gradle`() = assertTrue(Project.rootFile("settings.gradle").readText().contains("include ':wear'"))

    @Test fun `katalog build modulu jest ignorowany przez git`() = assertTrue(Project.rootFile(".gitignore").readLines().any { it.trim() == "/wear/build" })

    @Test fun `zaleznosci z katalogu wersji, bez wersji w build gradle`() {
        val deps = Regex("""implementation\s+['"]([^'"]+)['"]""").findAll(wear).map { it.groupValues[1] }.toList()
        assertTrue("Zależności tylko przez libs.versions.toml: $deps", deps.isEmpty())
    }

    @Test fun `ci uruchamia testy gdy zmieni sie modul wear`() {
        val ci = Project.rootFile(".github/workflows/ci.yml").readText()
        assertTrue(ci.contains("wear/"))
    }

    @Test fun `wydanie dolacza pliki APK zegarka`() {
        val release = Project.rootFile(".github/workflows/github_release.yml").readText()
        assertTrue(release.contains("wear/build/outputs/apk/tempus/release"))
        assertTrue(release.contains("wear/build/outputs/apk/degoogled/release"))
    }
}
