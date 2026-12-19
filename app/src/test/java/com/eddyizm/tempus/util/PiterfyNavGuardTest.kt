package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ekrany nie wołają `NavController.navigate(R.id…)` wprost: robią to przez [com.eddyizm.tempus.navigation.PiterfyNav] (ochrona przed podwójnym stuknięciem). */
class PiterfyNavGuardTest {
    private fun root(): File = listOf(File("src/main/java"), File("app/src/main/java")).first { it.exists() }

    private fun sources(): List<File> = root().walkTopDown().filter { it.isFile && (it.extension == "java" || it.extension == "kt") }.toList()

    @Test fun noScreenCallsNavigateWithAResourceIdDirectly() {
        val offenders = sources()
            .filterNot { it.name == "PiterfyNav.kt" }
            .flatMap { file -> file.readLines().mapIndexedNotNull { i, line -> if (Regex("""\.navigate\(\s*R\.id\.""").containsMatchIn(line)) "${file.name}:${i + 1}" else null } }
        assertEquals("surowe navigate(R.id…) (użyj PiterfyNav.go): $offenders", emptyList<String>(), offenders)
    }

    @Test fun sharedElementNavigationAsksTheGuardBeforeTouchingTheMorphStack() {
        val source = File(root(), "com/eddyizm/tempus/ui/components/PiterfyTransitions.kt").readText(Charsets.UTF_8)
        val body = source.substringAfter("@JvmStatic fun navigate(from: View, destinationId: Int, args: Bundle?)").substringBefore("// ── ekran docelowy")
        val guard = body.indexOf("PiterfyNav.allow(nav, destinationId)")
        assertTrue("PiterfyTransitions.navigate pyta PiterfyNav.allow", guard >= 0)
        assertTrue("pytanie poprzedza zapis w stosie morfu", guard < body.indexOf("stack.addLast"))
        assertTrue("pytanie poprzedza zwykłą nawigację", guard < body.indexOf("nav.navigate(destinationId, args)"))
    }

    @Test fun everyFileUsingTheGuardImportsIt() {
        for (file in sources().filterNot { it.name == "PiterfyNav.kt" || it.name == "PiterfyTransitions.kt" }) {
            val text = file.readText(Charsets.UTF_8)
            if (!Regex("""\bPiterfyNav\.go\(""").containsMatchIn(text)) continue
            val pkg = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE).find(text)!!.groupValues[1]
            assertTrue("${file.name}: brak importu PiterfyNav", pkg == "com.eddyizm.tempus.navigation" || text.contains("import com.eddyizm.tempus.navigation.PiterfyNav"))
        }
    }
}
