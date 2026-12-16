package com.eddyizm.tempus.util

import androidx.recyclerview.widget.ListUpdateCallback
import java.util.function.Function
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyDiffTest {
    private data class Row(val id: String, val title: String)

    private val id = Function<Row, Any?> { it.id }
    private val content = Function<Row, Any?> { PiterfyDiff.key(it.title) }

    /**
     * Odtwarza zdarzenia różnicy na liście znaczników, jak robi to adapter: stare wiersze zachowują tożsamość, wstawione są
     * znacznikiem NEW (pozycje zdarzeń dotyczą listy pośredniej, więc nie wolno po nich sięgać do listy docelowej).
     */
    private class Replay(start: List<Row>) : ListUpdateCallback {
        val shown = start.map<Row, Row?> { it }.toMutableList()      // null = wiersz wstawiony przez różnicę
        var changedEvents = 0
        var inserted = 0
        var removed = 0
        override fun onInserted(position: Int, count: Int) { inserted += count; repeat(count) { shown.add(position, null) } }
        override fun onRemoved(position: Int, count: Int) { removed += count; repeat(count) { shown.removeAt(position) } }
        override fun onMoved(fromPosition: Int, toPosition: Int) { shown.add(toPosition, shown.removeAt(fromPosition)) }
        override fun onChanged(position: Int, count: Int, payload: Any?) { changedEvents += count }
    }

    private fun run(old: List<Row>, new: List<Row>): Replay {
        val replay = Replay(old)
        assertTrue(PiterfyDiff.dispatch(old, new, id, content, replay))
        assertEquals("rozmiar po odtworzeniu", new.size, replay.shown.size)
        var retainedChanged = 0
        new.forEachIndexed { i, row ->
            val shown = replay.shown[i]
            // null = wiersz wstawiony przez różnicę (przy zmianie kolejności bez wykrywania przesunięć także ponownie wstawiony)
            if (shown != null) {
                assertEquals("pozycja $i", row.id, shown.id)
                if (shown.title != row.title) retainedChanged++
            }
        }
        assertEquals("zmiany zawartości zachowanych wierszy", retainedChanged, replay.changedEvents)
        return replay
    }

    private fun rows(vararg ids: String) = ids.map { Row(it, "tytuł $it") }

    @Test fun identicalListsProduceNoEvents() {
        val r = run(rows("a", "b", "c"), rows("a", "b", "c"))
        assertEquals(0, r.changedEvents)
        assertEquals(0, r.inserted + r.removed)
    }

    @Test fun insertionIsReportedAsOneInsert() {
        val r = run(rows("a", "c"), rows("a", "b", "c"))
        assertEquals(1, r.inserted)
        assertEquals(0, r.removed)
    }

    @Test fun removalIsReportedAsOneRemove() {
        val r = run(rows("a", "b", "c"), rows("a", "c"))
        assertEquals(1, r.removed)
        assertEquals(0, r.inserted)
    }

    @Test fun filteringDownKeepsTheSurvivors() {
        val r = run(rows("a", "b", "c", "d", "e"), rows("b", "d"))
        assertEquals(3, r.removed)
        assertEquals(0, r.inserted)
    }

    @Test fun contentChangeOfOneRowChangesOnlyThatRow() {
        val old = rows("a", "b", "c")
        val new = listOf(old[0], Row("b", "inny tytuł"), old[2])
        val r = run(old, new)
        assertEquals(1, r.changedEvents)
        assertEquals(0, r.inserted + r.removed)
    }

    @Test fun reorderingRebuildsTheTargetList() {
        run(rows("a", "b", "c", "d"), rows("d", "c", "b", "a"))
    }

    @Test fun mixedInsertRemoveAndChangeReplaysToTheTarget() {
        val old = rows("a", "b", "c", "d", "e")
        val new = listOf(Row("x", "nowy"), old[0], Row("c", "zmieniony"), old[4], Row("y", "też nowy"))
        run(old, new)
    }

    @Test fun emptyToFullAndBack() {
        run(emptyList(), rows("a", "b"))
        run(rows("a", "b"), emptyList())
    }

    @Test fun identityIsTheIdNotThePosition() {
        // te same tytuły, inne identyfikatory: to inne wiersze (usuń + wstaw), nie „zmiana zawartości”
        val r = run(listOf(Row("a", "t"), Row("b", "u")), listOf(Row("x", "t"), Row("y", "u")))
        assertEquals(2, r.removed)
        assertEquals(2, r.inserted)
        assertEquals(0, r.changedEvents)
    }

    @Test fun keyComparesAllPartsByEquals() {
        assertEquals(PiterfyDiff.key("a", 1, null), PiterfyDiff.key("a", 1, null))
        assertFalse(PiterfyDiff.key("a", 1) == PiterfyDiff.key("a", 2))
        assertFalse(PiterfyDiff.key("a") == PiterfyDiff.key("a", null))
    }

    @Test fun oversizedListsSkipTheDiffAndLetTheCallerRefresh() {
        val big = (0 until PiterfyDiff.MAX_DIFF_SIZE).map { Row("r$it", "t") }
        assertFalse(PiterfyDiff.shouldDiff(big.size, 1))
        val replay = Replay(big)
        assertFalse(PiterfyDiff.dispatch(big, listOf(big[0]), id, content, replay))
        assertEquals(0, replay.inserted + replay.removed)
        assertTrue(PiterfyDiff.shouldDiff(PiterfyDiff.MAX_DIFF_SIZE / 2, PiterfyDiff.MAX_DIFF_SIZE / 2))
    }

    @Test fun largeButAllowedListFilterReplaysToTheTarget() {
        val old = (0 until 2500).map { Row("r$it", "t$it") }
        val new = old.filter { it.id.removePrefix("r").toInt() % 3 != 0 }
        val r = run(old, new)
        assertEquals(old.size - new.size, r.removed)
    }
}
