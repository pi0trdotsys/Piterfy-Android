package eu.prosinski.piterfy.wear.guard

import org.junit.Assert.assertTrue
import org.junit.Test

/** Reguły z AGENTS.md przeniesione na zegarek: komunikaty przez PiterfyFeedback, brak Toast, brak jawnych haseł w logach. */
class WearSourceGuardTest {
    private val sources = Project.kotlinSources().filter { !it.name.endsWith("Test.kt") }

    @Test fun `nie uzywamy Toast, tylko PiterfyFeedback`() {
        sources.forEach { assertTrue("${it.name} używa Toast", !Regex("""\bToast\b""").containsMatchIn(it.readText())) }
    }

    @Test fun `hasla i tokeny nie trafiaja do logow`() {
        sources.forEach { f ->
            f.readLines().filter { it.contains("Log.") }.forEach { line ->
                assertTrue("${f.name}: $line", !Regex("""password|token|salt""", RegexOption.IGNORE_CASE).containsMatchIn(line))
            }
        }
    }

    @Test fun `ruch sieciowy tylko przez OkHttp, bez HttpURLConnection`() {
        sources.forEach { assertTrue("${it.name} używa HttpURLConnection", !it.readText().contains("HttpURLConnection")) }
    }

    @Test fun `ekrany nie czytaja hasla z konta`() {
        // hasło jest potrzebne wyłącznie warstwie danych (token Subsonic, logowanie Navidrome)
        sources.filter { it.path.contains("/ui/") }.forEach {
            assertTrue("${it.name} dotyka hasła", !Regex("""\.password\b""").containsMatchIn(it.readText()))
        }
    }

    @Test fun `kazda aktywnosc, usluga i receiver z manifestu istnieje w kodzie`() {
        val manifest = Project.wearFile("src/main/AndroidManifest.xml").readText()
        Regex("""android:name="\.([A-Za-z0-9_.]+)"""").findAll(manifest).map { it.groupValues[1] }.forEach { cls ->
            val file = cls.substringAfterLast('.') + ".kt"
            assertTrue("Brak klasy $cls ($file)", Project.kotlinSources().any { it.name == file })
        }
    }
}
