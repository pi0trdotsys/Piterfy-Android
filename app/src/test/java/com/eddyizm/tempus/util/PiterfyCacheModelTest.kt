package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyCacheModel.DAY
import com.eddyizm.tempus.util.PiterfyCacheModel.Entry
import com.eddyizm.tempus.util.PiterfyCacheModel.HOUR
import com.eddyizm.tempus.util.PiterfyCacheModel.MINUTE
import com.eddyizm.tempus.util.PiterfyCacheModel.Policy
import com.eddyizm.tempus.util.PiterfyCacheModel.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PiterfyCacheModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_000 * DAY

    private fun e(name: String, size: Long, ageMs: Long) = Entry(name, size, now - ageMs)

    private fun file(dir: File, name: String, bytes: Int, ageMs: Long): File =
        File(dir, name).apply { writeBytes(ByteArray(bytes)); setLastModified(now - ageMs) }

    // ── plan ──

    @Test fun nothingIsDeletedWithoutLimits() {
        assertTrue(PiterfyCacheModel.plan(listOf(e("a", 10, 400 * DAY)), Policy(), now).isEmpty())
    }

    @Test fun filesOlderThanMaxAgeGoOldestFirst() {
        val plan = PiterfyCacheModel.plan(
            listOf(e("young", 1, DAY), e("old", 1, 100 * DAY), e("older", 1, 200 * DAY)),
            Policy(maxAgeMs = 90 * DAY), now,
        )
        assertEquals(listOf("older", "old"), plan)
    }

    @Test fun fileExactlyAtMaxAgeStays() {
        assertTrue(PiterfyCacheModel.plan(listOf(e("a", 1, 7 * DAY)), Policy(maxAgeMs = 7 * DAY), now).isEmpty())
    }

    @Test fun sizeLimitDropsTheOldestUntilItFits() {
        val files = listOf(e("a", 40, 3 * DAY), e("b", 40, 2 * DAY), e("c", 40, DAY))
        assertEquals(listOf("a"), PiterfyCacheModel.plan(files, Policy(maxBytes = 80), now))
        assertEquals(listOf("a", "b"), PiterfyCacheModel.plan(files, Policy(maxBytes = 40), now))
    }

    @Test fun fileCountLimitKeepsTheNewest() {
        val files = listOf(e("a", 1, 5 * DAY), e("b", 1, 4 * DAY), e("c", 1, 3 * DAY), e("d", 1, 2 * DAY))
        assertEquals(listOf("a", "b"), PiterfyCacheModel.plan(files, Policy(maxFiles = 2), now))
    }

    @Test fun expiredFilesDoNotCountAgainstTheSizeLimit() {
        // „old” wygasa z powodu wieku, więc „a” i „b” zostają, bo razem mieszczą się w limicie
        val files = listOf(e("old", 100, 200 * DAY), e("a", 30, 2 * DAY), e("b", 30, DAY))
        assertEquals(listOf("old"), PiterfyCacheModel.plan(files, Policy(maxAgeMs = 90 * DAY, maxBytes = 60), now))
    }

    @Test fun freshFilesAreProtectedEvenOverTheLimit() {
        val files = listOf(e("fresh", 500, 30_000), e("stale", 10, 3 * HOUR))
        val plan = PiterfyCacheModel.plan(files, Policy(maxBytes = 100, keepNewerMs = MINUTE), now)
        assertEquals(listOf("stale"), plan)
        assertFalse("fresh" in plan)
    }

    @Test fun freshFileIsNotDeletedByAgeEither() {
        // maxAge 0 oznacza „wszystko”, a świeży plik (np. właśnie zapisywany) zostaje
        assertEquals(listOf("stale"), PiterfyCacheModel.plan(listOf(e("fresh", 1, 1000), e("stale", 1, 10 * MINUTE)),
            Policy(maxAgeMs = 0, keepNewerMs = MINUTE), now))
    }

    @Test fun unknownModifiedTimeCountsAsVeryOld() {
        assertEquals(listOf("x"), PiterfyCacheModel.plan(listOf(Entry("x", 1, 0), e("y", 1, DAY)), Policy(maxAgeMs = 30 * DAY), now))
    }

    @Test fun ties_areBrokenByNameSoThePlanIsDeterministic() {
        val files = listOf(Entry("b", 1, now - DAY), Entry("a", 1, now - DAY), Entry("c", 1, now - DAY))
        assertEquals(listOf("a", "b"), PiterfyCacheModel.plan(files, Policy(maxFiles = 1), now))
    }

    // ── dysk ──

    @Test fun sweepDeletesExpiredFilesAndReportsTheCount() {
        val dir = tmp.newFolder("transcripts")
        val old = file(dir, "old.json", 10, 100 * DAY)
        val young = file(dir, "young.json", 10, DAY)
        val removed = PiterfyCacheModel.sweep(listOf(Target(dir, Policy(maxAgeMs = 90 * DAY))), now)
        assertEquals(1, removed)
        assertFalse(old.exists())
        assertTrue(young.exists())
    }

    @Test fun sweepEnforcesTheSizeLimitOnDisk() {
        val dir = tmp.newFolder("voice")
        val a = file(dir, "a.wav", 600, 3 * HOUR)
        val b = file(dir, "b.wav", 600, 2 * HOUR)
        val c = file(dir, "c.wav", 600, HOUR)
        PiterfyCacheModel.sweep(listOf(Target(dir, Policy(maxBytes = 1300))), now)
        assertFalse(a.exists())
        assertTrue(b.exists() && c.exists())
    }

    @Test fun acceptFilterLimitsTheTargetToItsOwnFiles() {
        val dir = tmp.newFolder("cache")
        val ours = file(dir, "dj-123.wav", 5, 5 * HOUR)
        val theirs = file(dir, "journal", 5, 500 * DAY)
        val target = Target(dir, Policy(maxAgeMs = HOUR, keepNewerMs = HOUR)) { it.name.startsWith("dj-") && it.name.endsWith(".wav") }
        assertEquals(1, PiterfyCacheModel.sweep(listOf(target), now))
        assertFalse(ours.exists())
        assertTrue("pliki obce zostają", theirs.exists())
        assertEquals(5L, PiterfyCacheModel.size(listOf(Target(dir, Policy()) { it.name == "journal" })))
    }

    @Test fun clearRemovesEverythingExceptFreshFiles() {
        val dir = tmp.newFolder("wrapped")
        val old = file(dir, "old.png", 7, 10 * DAY)
        val fresh = file(dir, "fresh.png", 7, 10 * MINUTE)
        val removed = PiterfyCacheModel.clear(listOf(Target(dir, Policy(maxAgeMs = 7 * DAY, keepNewerMs = HOUR))), now)
        assertEquals(1, removed)
        assertFalse(old.exists())
        assertTrue("świeża karta może być właśnie udostępniana", fresh.exists())
    }

    @Test fun clearWithoutProtectionRemovesAll() {
        val dir = tmp.newFolder("transcripts2")
        file(dir, "a", 1, 1000); file(dir, "b", 1, 0)
        assertEquals(2, PiterfyCacheModel.clear(listOf(Target(dir, Policy())), now))
        assertEquals(0, PiterfyCacheModel.count(listOf(Target(dir, Policy()))))
    }

    @Test fun subdirectoriesAndMissingDirectoriesAreIgnored() {
        val dir = tmp.newFolder("mixed")
        val sub = File(dir, "nested").apply { mkdirs() }
        val inside = file(sub, "keep", 3, 900 * DAY)
        assertEquals(0, PiterfyCacheModel.sweep(listOf(Target(dir, Policy(maxAgeMs = 0))), now))
        assertTrue(inside.exists())
        assertEquals(0L, PiterfyCacheModel.size(listOf(Target(File(dir, "missing"), Policy()))))
        assertEquals(0, PiterfyCacheModel.clear(listOf(Target(File(dir, "missing"), Policy())), now))
    }

    @Test fun sizeAndCountSumAcrossTargets() {
        val a = tmp.newFolder("a"); val b = tmp.newFolder("b")
        file(a, "1", 10, 0); file(b, "2", 20, 0); file(b, "3", 30, 0)
        val targets = listOf(Target(a, Policy()), Target(b, Policy()))
        assertEquals(60L, PiterfyCacheModel.size(targets))
        assertEquals(3, PiterfyCacheModel.count(targets))
    }
}
