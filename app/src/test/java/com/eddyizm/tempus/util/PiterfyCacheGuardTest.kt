package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik sprzątania pamięci podręcznej. Czyta źródła, bo reguły dotyczą kodu Androida, którego tu nie uruchamiamy:
 * 1) sprzątanie nie sięga do pobrań ani do plików aplikacji (zob. AGENTS.md: `isDownloaded()` ma zostać autorytatywne, a pobrania
 *    usuwa wyłącznie `DownloaderManager.remove(...)`),
 * 2) katalogi, które sprzątamy, są tymi, do których aplikacja naprawdę pisze,
 * 3) zadanie ma własny, niepowtarzalny identyfikator i wpis w manifeście.
 */
class PiterfyCacheGuardTest {
    private fun text(path: String): String {
        val file = listOf("src/$path", "app/src/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")
        return file.readText(Charsets.UTF_8)
    }

    private fun code(path: String): String =
        text(path).lines().filterNot { it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.trimStart().startsWith("/*") }
            .joinToString("\n")

    private val cleaners = listOf(
        "main/java/com/eddyizm/tempus/util/PiterfyCacheModel.kt",
        "main/java/com/eddyizm/tempus/util/PiterfyCacheTargets.kt",
        "main/java/com/eddyizm/tempus/service/PiterfyCacheJob.kt",
        "main/java/com/eddyizm/tempus/ui/dialog/PiterfyCacheUsageDialog.kt",
    )

    @Test fun cleanersNeverTouchDownloadsOrAppFiles() {
        val forbidden = listOf("eraseDownloadFolder", "DownloaderManager", "removeAll", "filesDir", "getFilesDir", "externalFilesDir",
            "getExternalFilesDir", "DownloadRepository", "RadioCoverArtDownloader")
        for (path in cleaners) {
            val source = code(path)
            for (word in forbidden) assertFalse("$path nie może używać $word", source.contains(word))
        }
    }

    @Test fun dialogOnlyReadsDownloadSizes() {
        val source = code("main/java/com/eddyizm/tempus/ui/dialog/PiterfyCacheUsageDialog.kt")
        val calls = Regex("""DownloadUtil\.(\w+)""").findAll(source).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("getOfflineBytes", "getStreamingCacheSize"), calls)
    }

    @Test fun glideDirectoryMatchesTheGlideModule() {
        val module = text("main/java/com/eddyizm/tempus/glide/CustomGlideModule.java")
        assertTrue(module.contains("""new InternalCacheDiskCacheFactory(context, "${PiterfyCacheTargets.GLIDE_DIR}", """))
    }

    @Test fun cleanedDirectoriesAreTheOnesTheAppWritesTo() {
        assertTrue(text("main/java/com/eddyizm/tempus/service/PiterfyDJPreload.kt").contains("PiterfyCacheTargets.VOICE_DIR"))
        assertTrue(text("main/java/com/eddyizm/tempus/util/PiterfyTranscriptClient.kt").contains("""const val DIR = "piterfy-transcripts""""))
        assertTrue(text("main/java/com/eddyizm/tempus/util/PiterfyMarkersClient.kt").contains("""const val DIR = "piterfy-podcast-markers""""))
        assertTrue(text("main/java/com/eddyizm/tempus/github/utils/PiterfyUpdateManager.kt").contains("""File(c.cacheDir, "updates")"""))
        for (path in listOf("main/java/com/eddyizm/tempus/ui/dialog/PiterfyWrappedDialog.kt", "main/java/com/eddyizm/tempus/ui/dialog/PiterfyStoryDialog.kt")) {
            assertTrue(path, text(path).contains("""File(ctx.cacheDir, "wrapped")"""))
        }
        assertTrue(text("main/java/com/eddyizm/tempus/service/PiterfyDJSession.kt").contains("""File.createTempFile("dj-", ".wav""""))
    }

    @Test fun jobIdIsUniqueAndRegistered() {
        val jobs = File("src/main/java/com/eddyizm/tempus/service").takeIf { it.isDirectory }
            ?: File("app/src/main/java/com/eddyizm/tempus/service")
        val ids = HashMap<String, String>()
        for (f in jobs.listFiles().orEmpty().filter { it.extension == "kt" || it.extension == "java" }) {
            if (f.name == "PiterfyCacheJob.kt") continue
            Regex("""\b(?:JOB\w*|JOB_ID)\s*=\s*(\d{5})""").findAll(f.readText()).forEach { ids[it.groupValues[1]] = f.name }
        }
        val mine = Regex("""private const val JOB = (\d+)""").find(text("main/java/com/eddyizm/tempus/service/PiterfyCacheJob.kt"))!!.groupValues[1]
        assertFalse("identyfikator $mine zajmuje ${ids[mine]}", ids.containsKey(mine))
        assertTrue(text("main/AndroidManifest.xml").contains("""android:name=".service.PiterfyCacheJob""""))
    }

    @Test fun jobRunsOnlyWhileChargingAndIsNotScheduledAtStartBeyondOneCall() {
        val job = code("main/java/com/eddyizm/tempus/service/PiterfyCacheJob.kt")
        assertTrue(job.contains("setRequiresCharging(true)"))
        assertTrue(job.contains("scheduler.getPendingJob(JOB) != null"))
    }

    @Test fun preferenceIsInTheDownloadsGroup() {
        assertEquals(PiterfySettingsGroups.Group.DOWNLOADS, PiterfySettingsGroups.groupOfKey("piterfy_cache_usage"))
    }
}
