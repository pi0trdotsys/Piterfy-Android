package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyPlayHistory.AgeUnit
import com.eddyizm.tempus.util.PiterfyPlayHistory.Bucket
import com.eddyizm.tempus.util.PiterfyPlayHistory.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyPlayHistoryTest {
    private fun entry(id: String, at: Long = 1_000L, skipped: Boolean = false, position: Long = 0L) =
        Entry(id, "Tytuł $id", "Artysta", 200, at, position, skipped, "{\"id\":\"$id\"}")

    @Test fun shortSamplesAreNotRecorded() {
        assertFalse(PiterfyPlayHistory.shouldRecord(1_500, 200_000))
        assertTrue(PiterfyPlayHistory.shouldRecord(3_000, 200_000))
        assertTrue(PiterfyPlayHistory.shouldRecord(45_000, 200_000))
        assertTrue(PiterfyPlayHistory.shouldRecord(3_000, 0))          // nieznana długość: liczy się czas
        assertTrue(PiterfyPlayHistory.shouldRecord(2_500, 5_000))      // bardzo krótki utwór, przesłuchany w połowie
        assertFalse(PiterfyPlayHistory.shouldRecord(1_000, 5_000))
    }

    @Test fun onlyAManualJumpFarFromTheEndIsASkip() {
        assertTrue(PiterfyPlayHistory.isSkip(true, 60_000, 200_000))
        assertFalse(PiterfyPlayHistory.isSkip(true, 195_000, 200_000))   // przy samym końcu: zwykłe skończenie
        assertFalse(PiterfyPlayHistory.isSkip(false, 60_000, 200_000))   // naturalne przejście
        assertTrue(PiterfyPlayHistory.isSkip(true, 60_000, 0))           // długość nieznana
    }

    @Test fun undoBarOnlyAppearsForRealListeningAndNotTooOften() {
        assertFalse(PiterfyPlayHistory.offerUndo(20_000, 200_000, 0, 1_000_000))                 // próbka
        assertTrue(PiterfyPlayHistory.offerUndo(60_000, 200_000, 0, 1_000_000))
        assertFalse(PiterfyPlayHistory.offerUndo(150_000, 200_000, 0, 1_000_000))                // zostało mniej niż minuta
        assertFalse(PiterfyPlayHistory.offerUndo(60_000, 200_000, 950_000, 1_000_000))           // pasek był przed chwilą
        assertTrue(PiterfyPlayHistory.offerUndo(60_000, 200_000, 800_000, 1_000_000))            // minęły ponad 2 minuty
    }

    @Test fun newestFirstWithoutDuplicates() {
        var list = emptyList<Entry>()
        list = PiterfyPlayHistory.record(list, entry("a", 1))
        list = PiterfyPlayHistory.record(list, entry("b", 2))
        list = PiterfyPlayHistory.record(list, entry("c", 3))
        assertEquals(listOf("c", "b", "a"), list.map { it.id })
        list = PiterfyPlayHistory.record(list, entry("a", 4))   // ponowne zagranie przesuwa na początek
        assertEquals(listOf("a", "c", "b"), list.map { it.id })
        assertEquals(4L, list.first().playedAt)
    }

    @Test fun historyIsCappedAndIgnoresEntriesWithoutId() {
        var list = emptyList<Entry>()
        for (i in 1..80) list = PiterfyPlayHistory.record(list, entry("s$i", i.toLong()))
        assertEquals(PiterfyPlayHistory.CAP, list.size)
        assertEquals("s80", list.first().id)
        assertEquals("s31", list.last().id)                      // najstarsze odpadły
        assertEquals(list, PiterfyPlayHistory.record(list, entry("")))
    }

    @Test fun replayingASkippedTrackReplacesItsSkippedEntry() {
        var list = PiterfyPlayHistory.record(emptyList(), entry("a", 1, skipped = true, position = 70_000))
        assertEquals("a", PiterfyPlayHistory.latestSkip(list, 2_000)?.id)
        list = PiterfyPlayHistory.record(list, entry("a", 500_000, skipped = false))   // dosłuchany do końca
        assertNull(PiterfyPlayHistory.latestSkip(list, 501_000))
        assertEquals(1, list.size)
    }

    @Test fun latestSkipIsOnlyTheNewestEntryAndOnlyForAWhile() {
        val skipped = entry("a", 100_000, skipped = true, position = 70_000)
        val list = listOf(skipped, entry("b", 50_000))
        assertEquals("a", PiterfyPlayHistory.latestSkip(list, 160_000)?.id)
        assertNull(PiterfyPlayHistory.latestSkip(list, 100_000 + PiterfyPlayHistory.SKIP_WINDOW_MS + 1))   // za późno
        assertNull(PiterfyPlayHistory.latestSkip(listOf(entry("b", 200_000), skipped), 210_000))           // potem coś dograło do końca
        assertNull(PiterfyPlayHistory.latestSkip(emptyList(), 1_000))
        assertNull(PiterfyPlayHistory.latestSkip(list, 50_000))                                            // zegar cofnięty: nie pokazujemy
    }

    @Test fun removeAndRestoreKeepTheSpot() {
        val list = listOf(entry("a"), entry("b"), entry("c"))
        val without = PiterfyPlayHistory.remove(list, "b")
        assertEquals(listOf("a", "c"), without.map { it.id })
        assertEquals(list.map { it.id }, PiterfyPlayHistory.restore(without, list[1], 1).map { it.id })
        assertEquals(without, PiterfyPlayHistory.restore(without, list[0], 0))   // już jest: bez zmian
        assertEquals(listOf("a", "c", "b"), PiterfyPlayHistory.restore(without, list[1], 99).map { it.id })
    }

    @Test fun groupsByDayInTheLocalZone() {
        val hour = 3_600_000L
        val now = 10 * 24 * 24 * hour / 24 + 13 * hour          // dzień 10, godz. 13:00 UTC
        assertEquals(Bucket.TODAY, PiterfyPlayHistory.bucket(now - 2 * hour, now))
        assertEquals(Bucket.YESTERDAY, PiterfyPlayHistory.bucket(now - 15 * hour, now))   // wczoraj 22:00
        assertEquals(Bucket.EARLIER, PiterfyPlayHistory.bucket(now - 60 * hour, now))
        // 23:30 wczoraj w UTC to już dziś w strefie +2
        val lateYesterdayUtc = now - 13 * hour - 30 * 60_000L
        assertEquals(Bucket.YESTERDAY, PiterfyPlayHistory.bucket(lateYesterdayUtc, now))
        assertEquals(Bucket.TODAY, PiterfyPlayHistory.bucket(lateYesterdayUtc, now, 2 * hour))
    }

    @Test fun ageIsHumanSized() {
        val min = 60_000L
        assertEquals(PiterfyPlayHistory.Age(AgeUnit.NOW, 0), PiterfyPlayHistory.age(1_000_000, 1_030_000))
        assertEquals(PiterfyPlayHistory.Age(AgeUnit.MINUTES, 5), PiterfyPlayHistory.age(0, 5 * min + 10))
        assertEquals(PiterfyPlayHistory.Age(AgeUnit.HOURS, 3), PiterfyPlayHistory.age(0, 190 * min))
        assertEquals(PiterfyPlayHistory.Age(AgeUnit.DAYS, 2), PiterfyPlayHistory.age(0, 49 * 60 * min))
        assertEquals(PiterfyPlayHistory.Age(AgeUnit.NOW, 0), PiterfyPlayHistory.age(5_000, 1_000))   // zegar cofnięty
    }

    @Test fun codecSurvivesAwkwardTextAndBrokenLines() {
        val tricky = Entry("id\t1", "Tytuł z\ttabem\ni \\ ukośnikiem", "Zażółć gęślą", 187, 123456789L, 42_000L, true, "{\"a\":\"b\\n\"}")
        val plain = entry("z", 9)
        val text = PiterfyPlayHistory.encode(listOf(tricky, plain))
        assertEquals(listOf(tricky, plain), PiterfyPlayHistory.decode(text))
        assertEquals(listOf(plain), PiterfyPlayHistory.decode("śmieci\n" + PiterfyPlayHistory.encode(listOf(plain)) + "\n\t\t"))
        assertEquals(emptyList<Entry>(), PiterfyPlayHistory.decode(null))
        assertEquals(emptyList<Entry>(), PiterfyPlayHistory.decode(""))
    }

    @Test fun decodeDropsDuplicatesAndClampsNegativePosition() {
        val a = entry("a")
        val text = PiterfyPlayHistory.encode(listOf(a, a.copy(title = "inny")))
        assertEquals(1, PiterfyPlayHistory.decode(text).size)
        val negative = PiterfyPlayHistory.decode(PiterfyPlayHistory.encode(listOf(a.copy(positionMs = -5))))
        assertEquals(0L, negative.first().positionMs)
    }
}
