package com.eddyizm.tempus.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyQueuePlanTest {
    private val ids = listOf("a", "b", "c", "d", "e")

    @Test fun clearsEverythingAfterTheCurrentTrack() {
        assertArrayEquals(intArrayOf(3, 5), PiterfyQueuePlan.clearRange(2, 5))
        assertArrayEquals(intArrayOf(0, 5), PiterfyQueuePlan.clearRange(-1, 5))   // nic nie gra: cała kolejka
        assertNull(PiterfyQueuePlan.clearRange(4, 5))                              // bieżący jest ostatni
        assertNull(PiterfyQueuePlan.clearRange(0, 0))
    }

    @Test fun idsAfterRemovingCutsTheRange() {
        assertEquals(listOf("a", "b", "c"), PiterfyQueuePlan.idsAfterRemoving(ids, 3, 5))
        assertEquals(listOf("a", "e"), PiterfyQueuePlan.idsAfterRemoving(ids, 1, 4))
        assertEquals(ids, PiterfyQueuePlan.idsAfterRemoving(ids, 3, 9))            // zakres poza kolejką: bez zmian
        assertEquals(ids, PiterfyQueuePlan.idsAfterRemoving(ids, 2, 2))
    }

    @Test fun restoreOnlyWhenTheQueueIsExactlyAsExpected() {
        val after = listOf("a", "b", "c")
        assertTrue(PiterfyQueuePlan.canRestore(after, after, 3))
        assertFalse(PiterfyQueuePlan.canRestore(after + "x", after, 3))            // coś dodano w międzyczasie
        assertFalse(PiterfyQueuePlan.canRestore(after.reversed(), after, 3))       // zmieniono kolejność
        assertFalse(PiterfyQueuePlan.canRestore(after, after, 4))                  // miejsce poza kolejką
        assertFalse(PiterfyQueuePlan.canRestore(after, after, -1))
    }

    @Test fun enqueuedItemLandsNextOrLast() {
        assertEquals(3, PiterfyQueuePlan.enqueuedIndex(true, 2, 9))
        assertEquals(8, PiterfyQueuePlan.enqueuedIndex(false, 2, 9))
    }

    @Test fun undoEnqueueRemovesOnlyTheItemWeAdded() {
        assertEquals(3, PiterfyQueuePlan.undoEnqueueIndex(listOf("a", "b", "c", "x", "d"), "x", true, 2))
        assertEquals(4, PiterfyQueuePlan.undoEnqueueIndex(listOf("a", "b", "c", "d", "x"), "x", false, 0))
        assertEquals(-1, PiterfyQueuePlan.undoEnqueueIndex(listOf("a", "b", "c", "d", "e"), "x", true, 2))   // przesunięte albo już usunięte
        assertEquals(-1, PiterfyQueuePlan.undoEnqueueIndex(listOf("a", "x"), "x", false, 1))                // to teraz gra: nie ruszamy
        assertEquals(-1, PiterfyQueuePlan.undoEnqueueIndex(emptyList(), "x", false, -1))
    }

    @Test fun playNextTargetsTheSlotRightAfterTheCurrentTrack() {
        assertEquals(3, PiterfyQueuePlan.playNextTarget(4, 2, 5))    // z końca: zaraz po bieżącym
        assertEquals(3, PiterfyQueuePlan.playNextTarget(3, 2, 5))    // już następny: bez zmiany miejsca
        assertEquals(2, PiterfyQueuePlan.playNextTarget(0, 2, 5))    // sprzed bieżącego: po wyjęciu bieżący się cofa, więc ląduje na jego miejscu
        assertEquals(-1, PiterfyQueuePlan.playNextTarget(2, 2, 5))   // bieżącego nie ruszamy
        assertEquals(-1, PiterfyQueuePlan.playNextTarget(7, 2, 5))   // poza kolejką
        assertEquals(-1, PiterfyQueuePlan.playNextTarget(-1, 2, 5))
        assertEquals(4, PiterfyQueuePlan.playNextTarget(1, 4, 5))    // bieżący jest ostatni: ląduje na jego miejscu, czyli na końcu
    }

    @Test fun moveShiftsTheRowsInBetween() {
        assertEquals(listOf("a", "c", "d", "b", "e"), PiterfyQueuePlan.move(ids, 1, 3))
        assertEquals(listOf("c", "a", "b", "d", "e"), PiterfyQueuePlan.move(ids, 2, 0))
        assertEquals(ids, PiterfyQueuePlan.move(ids, 2, 2))
        assertEquals(ids, PiterfyQueuePlan.move(ids, -1, 2))
        assertEquals(ids, PiterfyQueuePlan.move(ids, 1, 9))
        assertEquals(listOf("a", "b", "c", "d", "e"), ids)           // oryginał nietknięty
    }

    @Test fun swipeRightPlaysNextAndLeftAppends() {
        assertEquals(PiterfyQueuePlan.Swipe.PLAY_NEXT, PiterfyQueuePlan.swipeFor(true))
        assertEquals(PiterfyQueuePlan.Swipe.ADD_TO_END, PiterfyQueuePlan.swipeFor(false))
    }

    @Test fun defaultPlaylistNameCarriesTheDate() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val warsaw = java.util.TimeZone.getTimeZone("Europe/Warsaw")
        val at = 1_795_973_400_000L   // 2026-11-29 17:30 UTC
        assertEquals("Kolejka 2026-11-29 17:30", PiterfyQueuePlan.defaultPlaylistName("Kolejka", at, utc))
        assertEquals("Kolejka 2026-11-29 18:30", PiterfyQueuePlan.defaultPlaylistName("  Kolejka ", at, warsaw))
        assertEquals("2026-11-29 17:30", PiterfyQueuePlan.defaultPlaylistName("", at, utc))
    }

    @Test fun replayJumpsToTheTrackWeJustSkippedInsteadOfDuplicatingIt() {
        // a b [c] d: gra c, pominięty był b → wracamy do b
        assertEquals(PiterfyQueuePlan.Replay(1, -1), PiterfyQueuePlan.replayPlan(listOf("a", "b", "c", "d"), "b", 2))
        // to samo, gdy utwór jest dwa razy: bierzemy najbliższe wystąpienie przed bieżącym
        assertEquals(PiterfyQueuePlan.Replay(3, -1), PiterfyQueuePlan.replayPlan(listOf("b", "x", "y", "b", "c", "d"), "b", 4))
        // bieżący: gramy od początku, bez wstawiania
        assertEquals(PiterfyQueuePlan.Replay(2, -1), PiterfyQueuePlan.replayPlan(listOf("a", "b", "c"), "c", 2))
        // dalej w kolejce: skaczemy tam
        assertEquals(PiterfyQueuePlan.Replay(3, -1), PiterfyQueuePlan.replayPlan(listOf("a", "b", "c", "d"), "d", 1))
    }

    @Test fun replayInsertsRightAfterTheCurrentTrackWhenTheQueueLostIt() {
        assertEquals(PiterfyQueuePlan.Replay(3, 3), PiterfyQueuePlan.replayPlan(listOf("a", "b", "c", "d"), "z", 2))
        assertEquals(PiterfyQueuePlan.Replay(0, 0), PiterfyQueuePlan.replayPlan(emptyList(), "z", -1))
        assertEquals(PiterfyQueuePlan.Replay(0, 0), PiterfyQueuePlan.replayPlan(listOf("a", "b"), "z", -1))   // nic nie gra: na początek
        assertEquals(PiterfyQueuePlan.Replay(2, 2), PiterfyQueuePlan.replayPlan(listOf("a", "b"), "z", 9))    // zepsuty indeks: na koniec
    }
}
