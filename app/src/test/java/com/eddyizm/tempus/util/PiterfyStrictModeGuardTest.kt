package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik StrictMode: to narzędzie diagnostyczne tylko dla buildów debug i tylko do logowania. Nie może trafić do wydania ani
 * zabijać aplikacji (penaltyDeath) czy zasłaniać ekranu oknami (penaltyDialog). Dodatkowo pilnuje, że pamięć „ostatnio znane”
 * nie wraca na główny wątek: pliki czyta i zapisuje wątek tła.
 */
class PiterfyStrictModeGuardTest {
    private fun file(path: String): File =
        listOf("src/$path", "app/src/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")

    private fun text(path: String) = file(path).readText(Charsets.UTF_8)
    private val base = "main/java/com/eddyizm/tempus"

    /** Kod bez komentarzy, żeby opis „nigdy penaltyDeath” w KDoc nie wywoływał fałszywego alarmu. */
    private fun code(path: String) = text(path).replace(Regex("/\\*[\\s\\S]*?\\*/"), "").replace(Regex("//.*"), "")

    /** App.getInstance() to goły `new App()` bez kontekstu bazowego: filesDir rzucało NPE, więc „ostatnio znane” nigdy nie zapisywało pliku. */
    @Test fun lastKnownUsesTheRealApplicationContext() {
        val source = code("$base/util/PiterfyLastKnown.kt")
        assertFalse("PiterfyLastKnown ma brać filesDir z App.getContext()", source.contains("App.getInstance().filesDir"))
        assertTrue(source.contains("App.getContext().filesDir"))
    }

    @Test fun strictModeIsDebugOnly() {
        val source = code("$base/util/PiterfyStrictMode.kt")
        val guard = source.indexOf("if (!BuildConfig.DEBUG) return")
        assertTrue("install() ma kończyć się od razu poza debugiem", guard >= 0)
        assertTrue("żadna polityka nie może być ustawiona przed sprawdzeniem BuildConfig.DEBUG",
            source.indexOf("StrictMode.setThreadPolicy") > guard && source.indexOf("StrictMode.setVmPolicy") > guard)
    }

    @Test fun strictModeOnlyLogs() {
        val source = code("$base/util/PiterfyStrictMode.kt")
        assertTrue(source.contains("penaltyLog()"))
        for (forbidden in listOf("penaltyDeath", "penaltyDialog", "penaltyDeathOnNetwork", "penaltyFlashScreen")) {
            assertFalse("StrictMode nie może używać $forbidden", source.contains(forbidden))
        }
    }

    @Test fun strictModeIsInstalledOnlyThroughTheGuardedEntryPoint() {
        val app = code("$base/App.java")
        assertTrue("App.onCreate ma wołać PiterfyStrictMode.install()", app.contains("PiterfyStrictMode.install()"))
        val sources = File(file("main/java").path).walkTopDown().filter { it.extension in setOf("java", "kt") }
        val others = sources.filter { it.name != "PiterfyStrictMode.kt" && it.readText().contains("StrictMode.set") }.map { it.name }.toList()
        assertTrue("StrictMode ustawia się tylko w PiterfyStrictMode: $others", others.isEmpty())
    }

    @Test fun lastKnownListsNeverTouchTheDiskOnTheCallingThread() {
        val source = code("$base/util/PiterfyLastKnown.kt")
        val save = source.substringAfter("fun saveAlbums").substringBefore("private fun write")
        assertFalse("saveAlbums nie zapisuje pliku sam, tylko przez write() w tle", save.contains("writeText"))
        assertTrue("write() ma iść przez PiterfyBackground", source.substringAfter("private fun write").contains("PiterfyBackground.run"))
        assertTrue(source.contains("PiterfyBackground.load"))
        assertTrue(source.contains("PiterfyBackground.run"))
        for (viewModel in listOf("HomeViewModel", "LibraryViewModel")) {
            val vm = code("$base/viewmodel/$viewModel.java")
            assertFalse("$viewModel nie czyta już pliku synchronicznie", Regex("PiterfyLastKnown\\.(albums|genres)\\(").containsMatchIn(vm))
        }
    }
}
