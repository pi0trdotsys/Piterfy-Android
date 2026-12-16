package com.eddyizm.tempus.service

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JobScheduler trzyma jedno zadanie na identyfikator w całej aplikacji: drugie zadanie z tym samym id po cichu
 * zastępuje pierwsze, a wywołania `getPendingJob(JOB) != null` kończą się wcześniej i nic nie planują. Tak przez jakiś
 * czas nie działały PiterfyUpdateJob (id jak PiterfyFavoriteDownloads) i PiterfyAppearanceJob (id jak PiterfyOfflinePrep).
 * Ten strażnik czyta źródła i pilnuje, żeby każde zadanie miało własne id (razem z sąsiednimi JOB+1 / JOB_NOW).
 */
class PiterfyJobIdsGuardTest {
    private fun dir(): File =
        listOf("src/main/java/com/eddyizm/tempus/service", "app/src/main/java/com/eddyizm/tempus/service")
            .map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak katalogu service")

    // Plik -> id z `JOB = 7xxxx` i `JOB_NOW = 7xxxx`; JOB+1 w PiterfyFavoriteDownloads liczymy osobno.
    private fun ids(): Map<String, List<Int>> {
        val pattern = Regex("""\b(?:JOB|JOB_NOW)\s*=\s*(\d{5})\b""")
        val out = linkedMapOf<String, List<Int>>()
        dir().listFiles { f -> f.extension == "kt" || f.extension == "java" }!!.sortedBy { it.name }.forEach { f ->
            val found = pattern.findAll(f.readText(Charsets.UTF_8)).map { it.groupValues[1].toInt() }.toMutableList()
            if (f.readText(Charsets.UTF_8).contains("JOB+1")) found += found.first() + 1
            if (found.isNotEmpty()) out[f.name] = found
        }
        return out
    }

    @Test fun everyJobHasItsOwnId() {
        val byId = linkedMapOf<Int, MutableList<String>>()
        ids().forEach { (file, list) -> list.forEach { byId.getOrPut(it) { mutableListOf() }.add(file) } }
        val clashes = byId.filter { it.value.distinct().size > 1 }
        assertEquals("te id są użyte przez różne zadania: $clashes", emptyMap<Int, List<String>>(), clashes)
    }

    @Test fun guardActuallySeesTheJobs() {
        val files = ids().keys
        assertTrue("strażnik nie znalazł znanych zadań: $files", files.containsAll(listOf(
            "PiterfyUpdateJob.kt", "PiterfyAppearanceJob.kt", "PiterfyFavoriteDownloads.java", "PiterfyOfflinePrep.kt",
            "PiterfyCacheJob.kt", "PiterfyNotifyJob.kt", "PiterfyPodcastDownloads.java", "PiterfyDownloadReconcileJob.kt",
        )))
    }
}
