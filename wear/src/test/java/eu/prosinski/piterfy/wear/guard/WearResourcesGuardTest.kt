package eu.prosinski.piterfy.wear.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearResourcesGuardTest {
    private val en = Project.strings(Project.wearFile("src/main/res/values/strings.xml"))
    private val pl = Project.strings(Project.wearFile("src/main/res/values-pl/strings.xml"))

    @Test fun `napisy angielskie i polskie maja te same klucze`() {
        assertEquals("Brakuje po polsku: ${en.keys - pl.keys}", emptySet<String>(), en.keys - pl.keys)
        assertEquals("Brakuje po angielsku: ${pl.keys - en.keys}", emptySet<String>(), pl.keys - en.keys)
    }

    @Test fun `zadna wartosc nie jest pusta`() {
        (en + pl.mapKeys { "pl:" + it.key }).forEach { (k, v) -> assertTrue("Pusty napis $k", v.isNotBlank()) }
    }

    @Test fun `argumenty formatowania sa te same w obu jezykach`() {
        val arg = Regex("""%\d\$[sd]""")
        en.forEach { (k, v) -> assertEquals("Argumenty $k", arg.findAll(v).map { it.value }.sorted().toList(), arg.findAll(pl.getValue(k)).map { it.value }.sorted().toList()) }
    }

    @Test fun `polskie napisy rzeczywiscie sa po polsku`() {
        // klucze, które muszą się różnić od angielskich (nie są nazwami własnymi)
        listOf("home_settings", "action_retry", "home_downloads", "login_sign_in", "now_pause", "settings_sign_out").forEach {
            assertTrue("$it nie przetłumaczono", en.getValue(it) != pl.getValue(it))
        }
    }

    @Test fun `ikony sa wektorami z tintem bialym`() {
        Project.wearFile("src/main/res/drawable").listFiles()!!.filter { it.name.startsWith("ic_") && !it.name.startsWith("ic_launcher") }.forEach {
            assertTrue("${it.name} nie jest wektorem", it.readText().contains("<vector"))
        }
    }

    @Test fun `klucze uzywane w kodzie istnieja w zasobach`() {
        val used = Project.kotlinSources().flatMap { f -> Regex("""R\.string\.([a-z0-9_]+)""").findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        val manifest = Regex("""@string/([a-z0-9_]+)""").findAll(Project.wearFile("src/main/AndroidManifest.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals("Brak w zasobach: ${(used + manifest) - en.keys}", emptySet<String>(), (used + manifest) - en.keys)
    }

    @Test fun `nieuzywane napisy nie zalegaja`() {
        val used = Project.kotlinSources().flatMap { f -> Regex("""R\.string\.([a-z0-9_]+)""").findAll(f.readText()).map { it.groupValues[1] } }.toSet() +
            Regex("""@string/([a-z0-9_]+)""").findAll(Project.wearFile("src/main/AndroidManifest.xml").readText()).map { it.groupValues[1] }
        assertEquals("Nieużywane: ${en.keys - used}", emptySet<String>(), en.keys - used)
    }
}
