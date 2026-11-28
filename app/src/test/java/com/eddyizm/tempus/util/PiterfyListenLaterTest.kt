package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyListenLater.Entry
import com.eddyizm.tempus.util.PiterfyListenLater.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyListenLaterTest {
    private fun e(id: String, title: String = "Odcinek $id", show: String = "Audycja", dur: Int = 1800) =
        Entry(id, title, show, dur, 1000L, "{\"id\":\"$id\"}")

    private fun ids(list: List<Entry>) = list.map { it.id }

    @Test fun addAppendsAndIgnoresDuplicates() {
        var r = PiterfyListenLater.add(emptyList(), e("a"))
        assertEquals(Status.ADDED, r.status)
        r = PiterfyListenLater.add(r.list, e("b"))
        r = PiterfyListenLater.add(r.list, e("a"))
        assertEquals(Status.EXISTS, r.status)
        assertEquals(listOf("a", "b"), ids(r.list))
    }

    @Test fun addNextPutsAtTheFrontAndMovesExistingOnes() {
        val base = listOf(e("a"), e("b"), e("c"))
        var r = PiterfyListenLater.addNext(base, e("d"))
        assertEquals(Status.ADDED, r.status)
        assertEquals(listOf("d", "a", "b", "c"), ids(r.list))
        r = PiterfyListenLater.addNext(base, e("c"))
        assertEquals(Status.MOVED, r.status)
        assertEquals(listOf("c", "a", "b"), ids(r.list))
        r = PiterfyListenLater.addNext(base, e("a"))
        assertEquals(Status.EXISTS, r.status)                       // już pierwszy
        assertSame(base, r.list)
    }

    @Test fun listIsCappedAtOneHundred() {
        var list = emptyList<Entry>()
        for (i in 1..PiterfyListenLater.CAP) list = PiterfyListenLater.add(list, e("e$i")).list
        assertEquals(PiterfyListenLater.CAP, list.size)
        val full = PiterfyListenLater.add(list, e("extra"))
        assertEquals(Status.FULL, full.status)
        assertEquals(PiterfyListenLater.CAP, full.list.size)
        assertEquals(Status.FULL, PiterfyListenLater.addNext(list, e("extra")).status)
        assertEquals(Status.MOVED, PiterfyListenLater.addNext(list, e("e50")).status)   // przesunięcie nie zwiększa listy
    }

    @Test fun emptyIdIsRejected() {
        val r = PiterfyListenLater.add(listOf(e("a")), e(""))
        assertEquals(listOf("a"), ids(r.list))
    }

    @Test fun moveReordersAndIgnoresBadIndexes() {
        val base = listOf(e("a"), e("b"), e("c"), e("d"))
        assertEquals(listOf("b", "c", "a", "d"), ids(PiterfyListenLater.move(base, 0, 2)))
        assertEquals(listOf("a", "d", "b", "c"), ids(PiterfyListenLater.move(base, 3, 1)))
        assertSame(base, PiterfyListenLater.move(base, 1, 1))
        assertSame(base, PiterfyListenLater.move(base, -1, 2))
        assertSame(base, PiterfyListenLater.move(base, 1, 9))
    }

    @Test fun removeAndMarkPlayed() {
        val base = listOf(e("a"), e("b"), e("c"))
        assertEquals(listOf("a", "c"), ids(PiterfyListenLater.remove(base, "b")))
        assertEquals(listOf("b", "c"), ids(PiterfyListenLater.markPlayed(base, "a")))
        assertEquals(ids(base), ids(PiterfyListenLater.remove(base, "zzz")))
    }

    @Test fun nextAfterFollowsTheListOrStartsFromTheTop() {
        val base = listOf(e("a"), e("b"), e("c"))
        assertEquals("b", PiterfyListenLater.nextAfter(base, "a")!!.id)
        assertNull(PiterfyListenLater.nextAfter(base, "c"))
        assertEquals("a", PiterfyListenLater.nextAfter(base, "spoza listy")!!.id)
        assertEquals("a", PiterfyListenLater.nextAfter(base, null)!!.id)
        assertNull(PiterfyListenLater.nextAfter(emptyList(), "a"))
    }

    @Test fun finishRemovesThePlayedEpisodeAndAdvancesOnlyAtTheEndOfTheQueue() {
        val base = listOf(e("a"), e("b"), e("c"))
        val middle = PiterfyListenLater.finish(base, "a", queueEnded = false, startedFromList = true)
        assertEquals(listOf("b", "c"), ids(middle.list))
        assertFalse(middle.advance)                                           // kolejka odtwarzacza ma jeszcze elementy
        val end = PiterfyListenLater.finish(base, "a", queueEnded = true, startedFromList = true)
        assertTrue(end.advance)
        assertEquals(listOf("b", "c"), ids(end.list))
    }

    @Test fun finishDoesNotAdvanceWhenNothingIsLeftOrTheEpisodeWasNotFromTheList() {
        val single = PiterfyListenLater.finish(listOf(e("a")), "a", queueEnded = true, startedFromList = true)
        assertTrue(single.list.isEmpty())
        assertFalse(single.advance)
        val outside = PiterfyListenLater.finish(listOf(e("a"), e("b")), "x", queueEnded = true, startedFromList = false)
        assertEquals(listOf("a", "b"), ids(outside.list))                     // odcinek spoza listy nic nie zmienia i nie uruchamia listy
        assertFalse(outside.advance)
    }

    @Test fun finishUsesTheStartedFromListFlagWhenTheEpisodeWasAlreadyRemoved() {
        val rest = listOf(e("b"), e("c"))
        val result = PiterfyListenLater.finish(rest, "a", queueEnded = true, startedFromList = true)
        assertTrue(result.advance)                                            // „a” zniknęło wcześniej (przejście AUTO), ale zaczęło jako wpis listy
        assertEquals(listOf("b", "c"), ids(result.list))
    }

    @Test fun fromReturnsTheTail() {
        val base = listOf(e("a"), e("b"), e("c"))
        assertEquals(listOf("b", "c"), ids(PiterfyListenLater.from(base, 1)))
        assertTrue(PiterfyListenLater.from(base, 5).isEmpty())
        assertTrue(PiterfyListenLater.from(base, -1).isEmpty())
    }

    @Test fun containsIndexOfAndTotal() {
        val base = listOf(e("a", dur = 60), e("b", dur = 120), e("c", dur = -5))
        assertTrue(PiterfyListenLater.contains(base, "b"))
        assertFalse(PiterfyListenLater.contains(base, null))
        assertEquals(2, PiterfyListenLater.indexOf(base, "c"))
        assertEquals(-1, PiterfyListenLater.indexOf(base, null))
        assertEquals(180L, PiterfyListenLater.totalSeconds(base))
    }

    @Test fun encodeDecodeRoundTripWithSpecialCharacters() {
        val base = listOf(
            Entry("1", "Tytuł\tz tabulatorem", "Audycja\nz nową linią", 95, 123456789L, "{\"a\":\"b\\\\c\"}"),
            Entry("2", "Zwykły", "Inna", 0, 0L, "{}"),
        )
        assertEquals(base, PiterfyListenLater.decode(PiterfyListenLater.encode(base)))
    }

    @Test fun decodeSkipsBrokenLinesDuplicatesAndExcess() {
        assertTrue(PiterfyListenLater.decode(null).isEmpty())
        assertTrue(PiterfyListenLater.decode("").isEmpty())
        val text = "za\tkrótko\n" + "a\tT\tS\t10\t1\t{}\n" + "a\tDruga\tS\t10\t1\t{}\n" + "\tT\tS\t1\t1\t{}\n" + "b\tT\tS\tx\ty\t{}"
        val back = PiterfyListenLater.decode(text)
        assertEquals(listOf("a", "b"), ids(back))
        assertEquals("T", back[0].title)
        assertEquals(0, back[1].durationSec)
        val many = (1..150).joinToString("\n") { "e$it\tT\tS\t1\t1\t{}" }
        assertEquals(PiterfyListenLater.CAP, PiterfyListenLater.decode(many).size)
    }
}
