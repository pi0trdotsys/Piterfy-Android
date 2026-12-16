package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyDownloadReconcile.Fix
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.IndexEntry
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.Input
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.MediaState.ACTIVE
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.MediaState.COMPLETED
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.MediaState.FAILED
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.MediaState.REMOVING
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.NoteKind
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.RoomRow
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyDownloadReconcileTest {
    private val now = 10_000_000_000L
    private val old = now - 3 * 3_600_000L

    private fun row(id: String, done: Boolean = true) = RoomRow(id, done)
    private fun entry(id: String, state: PiterfyDownloadReconcile.MediaState = COMPLETED, bytes: Long = 1_000, at: Long = old) =
        IndexEntry(id, state, bytes, at)

    private fun run(
        rows: List<RoomRow> = emptyList(), index: List<IndexEntry> = emptyList(), cached: Map<String, Long> = emptyMap(),
        inFlight: Set<String> = emptySet(), readable: Boolean = true,
    ) = PiterfyDownloadReconcile.reconcile(Input(rows, index, cached, inFlight, now, readable))

    @Test fun emptySetsNeedNothing() {
        val report = run()
        assertTrue(report.fixes.isEmpty() && report.notes.isEmpty())
        assertTrue(report.consistent)
    }

    @Test fun fullAgreementYieldsNoFixesAndNoNotes() {
        val ids = (1..50).map { "s$it" }
        val report = run(ids.map { row(it) }, ids.map { entry(it) }, ids.associateWith { 1_000L })
        assertTrue(report.fixes.isEmpty())
        assertTrue(report.notes.isEmpty())
        assertEquals(100, report.checked)
    }

    @Test fun rowDoneWithoutIndexEntryDeletesOnlyTheRow() {
        val report = run(listOf(row("a"), row("b")), listOf(entry("b")))
        assertEquals(listOf<Fix>(Fix.DeleteRow("a", Why.ROW_WITHOUT_INDEX)), report.fixes)
        assertEquals(listOf("a"), report.rowIdsToDelete)
        assertTrue(report.indexIdsToRemove.isEmpty())
    }

    @Test fun indexEntryWithoutRowIsOnlyReportedNeverRemoved() {
        // To dobry plik; wiersz odtwarza DownloadRepair. Kasowanie byłoby utratą muzyki użytkownika.
        val report = run(listOf(row("b")), listOf(entry("a"), entry("b")))
        assertTrue(report.fixes.isEmpty())
        assertEquals(listOf(PiterfyDownloadReconcile.Note(NoteKind.INDEX_WITHOUT_ROW, "a")), report.notes)
    }

    @Test fun unfinishedIndexEntryWithoutRowIsNotEvenReported() {
        val report = run(emptyList(), listOf(entry("a", ACTIVE), entry("b", FAILED), entry("c", REMOVING)))
        assertTrue(report.fixes.isEmpty() && report.notes.isEmpty())
    }

    @Test fun completedEntryWithZeroBytesIsRemovedWithItsRow() {
        val report = run(listOf(row("a")), listOf(entry("a", bytes = 0)))
        assertEquals(listOf<Fix>(Fix.RemoveIndexEntry("a", Why.EMPTY_COMPLETED)), report.fixes)
        assertEquals(listOf("a"), report.indexIdsToRemove)
    }

    @Test fun zeroByteEntryIsLeftAloneWhenTheCacheDisagrees() {
        val report = run(listOf(row("a")), listOf(entry("a", bytes = 0)), cached = mapOf("a" to 5_000L))
        assertTrue(report.fixes.isEmpty())
        assertEquals(1, report.count(NoteKind.DISK_BYTES_MISSING))
    }

    @Test fun freshZeroByteEntryIsLeftAlone() {
        val report = run(listOf(row("a")), listOf(entry("a", bytes = 0, at = now - 60_000)))
        assertTrue(report.fixes.isEmpty())
        assertEquals(1, report.count(NoteKind.SKIPPED_RECENT))
    }

    @Test fun missingCacheBytesAreOnlyReported() {
        val report = run(listOf(row("a")), listOf(entry("a")), cached = mapOf("a" to 0L))
        assertTrue(report.fixes.isEmpty())
        assertEquals(1, report.count(NoteKind.DISK_BYTES_MISSING))
    }

    @Test fun unknownCacheBytesAreNotTreatedAsZero() {
        val report = run(listOf(row("a")), listOf(entry("a")), cached = emptyMap())
        assertTrue(report.consistent)
    }

    @Test fun rowDoneButIndexFailedOrActiveIsOnlyReported() {
        // Skasowanie wiersza przy nieudanym wpisie zgubiłoby metadane przed ponowieniem pobrania.
        val report = run(listOf(row("f"), row("x"), row("r")), listOf(entry("f", FAILED), entry("x", ACTIVE), entry("r", REMOVING)))
        assertTrue(report.fixes.isEmpty())
        assertEquals(1, report.count(NoteKind.ROW_DONE_INDEX_FAILED))
        assertEquals(2, report.count(NoteKind.ROW_DONE_INDEX_ACTIVE))
    }

    @Test fun pendingRowWithoutIndexEntryIsOnlyReported() {
        val report = run(listOf(row("p", done = false)))
        assertTrue(report.fixes.isEmpty())
        assertEquals(1, report.count(NoteKind.PENDING_ROW_WITHOUT_INDEX))
    }

    @Test fun pendingRowWithEntryIsFine() {
        assertTrue(run(listOf(row("p", done = false)), listOf(entry("p", ACTIVE))).consistent)
    }

    @Test fun inFlightIdsAreNeverTouched() {
        val report = run(listOf(row("a"), row("b")), listOf(entry("c")), inFlight = setOf("a", "c"))
        assertEquals(listOf("b"), report.rowIdsToDelete)
        assertEquals(1, report.count(NoteKind.SKIPPED_IN_FLIGHT))
        assertEquals(0, report.count(NoteKind.INDEX_WITHOUT_ROW))
    }

    @Test fun unreadableIndexChangesNothing() {
        val report = run(listOf(row("a"), row("b")), emptyList(), readable = false)
        assertTrue(report.fixes.isEmpty())
        assertEquals(listOf(PiterfyDownloadReconcile.Note(NoteKind.INDEX_UNREADABLE)), report.notes)
    }

    @Test fun massMismatchSkipsEveryFix() {
        // Pusty indeks przy 20 wierszach wygląda na zły odczyt, nie na 20 jednoczesnych usunięć plików.
        val rows = (1..20).map { row("s$it") }
        val report = run(rows, emptyList())
        assertTrue(report.fixes.isEmpty())
        assertEquals(1, report.count(NoteKind.MASS_MISMATCH_SKIPPED))
    }

    @Test fun smallLibrariesAreRepairedEvenIfEverythingIsMissing() {
        val report = run(listOf(row("a"), row("b"), row("c")), emptyList())
        assertEquals(3, report.rowIdsToDelete.size)
    }

    @Test fun mismatchAtOrBelowTheThresholdIsStillRepaired() {
        val rows = (1..20).map { row("s$it") }
        val index = (1..10).map { entry("s$it") }          // 10 z 20 = dokładnie połowa: nie przekracza progu
        val report = run(rows, index)
        assertEquals(10, report.rowIdsToDelete.size)
    }

    @Test fun duplicateIndexIdsDoNotBreakAnything() {
        val report = run(listOf(row("a")), listOf(entry("a", bytes = 0), entry("a", bytes = 500)))
        assertTrue(report.fixes.isEmpty())                  // wygrywa ostatni wpis
    }

    @Test fun largeSetsStayLinear() {
        val n = 200_000
        val rows = (0 until n).map { row("s$it") }
        val index = (0 until n).map { entry("s$it") }
        val started = System.nanoTime()
        val report = run(rows, index)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue(report.consistent)
        assertTrue("uzgodnienie $n pozycji trwało $ms ms", ms < 5_000)
    }

    @Test fun largeMismatchedSetsStayLinearToo() {
        val n = 100_000
        val rows = (0 until n).map { row("r$it") }
        val index = (0 until n).map { entry("i$it") }       // żadne id się nie zgadza
        val started = System.nanoTime()
        val report = run(rows, index)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals(1, report.count(NoteKind.MASS_MISMATCH_SKIPPED))
        assertEquals(n, report.count(NoteKind.INDEX_WITHOUT_ROW))
        assertTrue("uzgodnienie niezgodnych $n pozycji trwało $ms ms", ms < 5_000)
    }
}
