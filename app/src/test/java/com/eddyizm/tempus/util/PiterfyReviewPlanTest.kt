package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyReviewPlan.Rating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyReviewPlanTest {
    private fun item(id: String, due: Long? = null) =
        PiterfyLangModel.Item(id, "słowo $id", "t", "zdanie", "es", "ep", 0, null, due, 0.0, 2.5, 0)

    @Test fun ratingsMapToTheServerGrades() {
        assertEquals(0, PiterfyReviewPlan.gradeFor(Rating.AGAIN))
        assertEquals(3, PiterfyReviewPlan.gradeFor(Rating.HARD))
        assertEquals(4, PiterfyReviewPlan.gradeFor(Rating.GOOD))
        assertEquals(5, PiterfyReviewPlan.gradeFor(Rating.EASY))
    }

    @Test fun dueKeepsExpiredAndNewCardsOldestFirst() {
        val now = 1_000L
        val items = listOf(item("late", 900), item("future", 5_000), item("new", null), item("older", 100), item("exact", 1_000))
        assertEquals(listOf("new", "older", "late", "exact"), PiterfyReviewPlan.due(items, now).map { it.id })
    }

    @Test fun nothingDueGivesAnEmptyList() {
        assertTrue(PiterfyReviewPlan.due(listOf(item("a", 9_999)), 10).isEmpty())
        assertTrue(PiterfyReviewPlan.due(emptyList(), 10).isEmpty())
    }

    @Test fun sessionWalksThroughTheQueueAndCounts() {
        val s = PiterfyReviewPlan.Session(listOf(item("1"), item("2"), item("3")))
        assertEquals("1", s.current?.id)
        assertEquals(3, s.remaining)
        assertEquals("1", s.answer(Rating.GOOD)?.id)
        assertEquals("2", s.current?.id)
        s.answer(Rating.EASY)
        s.answer(Rating.HARD)
        assertTrue(s.finished)
        assertEquals(3, s.answered)
        assertNull(s.current)
        assertNull(s.answer(Rating.GOOD))                              // pusta kolejka: nic się nie dzieje
        assertEquals(3, s.answered)
    }

    @Test fun againComesBackAfterAFewCards() {
        val s = PiterfyReviewPlan.Session((1..6).map { item("$it") })
        s.answer(Rating.AGAIN)                                         // „1” wraca po trzech kartkach
        val order = ArrayList<String>()
        while (!s.finished) { order.add(s.current!!.id); s.answer(Rating.GOOD) }
        assertEquals(listOf("2", "3", "4", "1", "5", "6"), order)
    }

    @Test fun againOnAShortQueueComesBackAtTheEnd() {
        val s = PiterfyReviewPlan.Session(listOf(item("1"), item("2")))
        s.answer(Rating.AGAIN)
        assertEquals("2", s.current?.id)
        s.answer(Rating.GOOD)
        assertEquals("1", s.current?.id)
        s.answer(Rating.GOOD)
        assertTrue(s.finished)
    }

    @Test fun againIsLimitedPerCard() {
        val s = PiterfyReviewPlan.Session(listOf(item("1")))
        var rounds = 0
        while (!s.finished) { s.answer(Rating.AGAIN); rounds++ }
        assertEquals(PiterfyReviewPlan.MAX_AGAIN + 1, rounds)          // pierwsza ocena + dwa powroty, potem kartka znika
        assertEquals(rounds, s.answered)
    }

    @Test fun droppingTheCurrentCardDoesNotCountAsAnAnswer() {
        val s = PiterfyReviewPlan.Session(listOf(item("1"), item("2")))
        assertEquals("1", s.dropCurrent()?.id)
        assertEquals(0, s.answered)
        assertEquals("2", s.current?.id)
        s.dropCurrent()
        assertTrue(s.finished)
        assertNull(s.dropCurrent())
        assertFalse(s.remaining > 0)
    }
}
