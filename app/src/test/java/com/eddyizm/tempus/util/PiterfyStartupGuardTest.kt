package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik zimnego startu. Nie mierzy czasu (do tego trzeba urządzenia, zob. docs/performance.md), tylko pilnuje dwóch
 * umów, które łatwo zepsuć przy kolejnej zmianie: zadania w tle i kanały powiadomień nie wracają do wątku głównego
 * w `App.onCreate`, a ręczny baseline profile zostaje poprawnie zapisany.
 */
class PiterfyStartupGuardTest {
    private fun file(path: String): File =
        listOf("src/$path", "app/src/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")

    private fun appSource() = file("main/java/com/eddyizm/tempus/App.java").readText(Charsets.UTF_8)

    @Test fun backgroundJobsAreScheduledOffTheMainThread() {
        val text = appSource()
        val onCreate = text.substringAfter("public void onCreate()").substringBefore("private static void scheduleBackgroundWork")
        assertTrue("onCreate ma oddawać planowanie wątkowi tła", onCreate.contains("scheduleBackgroundWork(context)"))
        val direct = Regex("""\.(schedule|ensureChannels)\(""").findAll(onCreate).count()
        assertEquals("onCreate nie może sam wołać schedule()/ensureChannels() (IPC w wątku głównym)", 0, direct)
    }

    @Test fun everyBackgroundStepStillRuns() {
        val worker = appSource().substringAfter("private static void scheduleBackgroundWork")
        for (step in listOf(
            "PiterfyPodcastDownloads.schedule", "PiterfyUpdateJob.schedule", "PiterfyAppearanceJob.schedule",
            "PiterfyFavoriteDownloads.schedule", "PiterfyOfflinePrep.schedule", "PiterfyNotifier.ensureChannels",
            "PiterfyNotifyJob.schedule",
        )) assertTrue("brakuje kroku startowego: $step", worker.contains(step))
    }

    @Test fun periodicJobsKeepTheirPeriodAcrossLaunches() {
        for (name in listOf("PiterfyFavoriteDownloads.java", "PiterfyPodcastDownloads.java")) {
            val text = file("main/java/com/eddyizm/tempus/service/$name").readText(Charsets.UTF_8)
            assertTrue("$name: schedule() ma najpierw sprawdzić, czy zadanie już czeka", text.contains("PiterfyJobPlan.alreadyScheduled"))
        }
    }

    @Test fun baselineProfileRulesAreWellFormed() {
        val rules = file("main/baseline-prof.txt").readLines(Charsets.UTF_8).filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue("profil nie może być pusty", rules.size > 20)
        val method = Regex("""^[HSP]{1,3}L[\w/$*]+;->\*\*\(\*\*\)\*\*$""")
        val cls = Regex("""^L[\w/$*]+;$""")
        for (rule in rules) assertTrue("zła reguła: $rule", method.matches(rule) || cls.matches(rule))
        assertTrue("profil ma obejmować Application", rules.any { it.contains("Lcom/eddyizm/tempus/App;") })
        assertTrue("profil ma obejmować MainActivity", rules.any { it.contains("ui/activity/MainActivity;") })
    }
}
