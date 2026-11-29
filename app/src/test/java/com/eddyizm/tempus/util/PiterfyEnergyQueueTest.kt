package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyDjModel.Features
import com.eddyizm.tempus.util.PiterfyEnergyQueue.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyEnergyQueueTest {
    private fun f(energy: Double?, bpm: Double? = null, key: String? = null) =
        Features(bpm, if (bpm != null) 0.9 else 0.0, key, if (key != null) 0.9 else 0.0, energy, 0.0, 0.0)

    private fun item(id: String, energy: Double?, pinned: Boolean = false, bpm: Double? = null, key: String? = null) =
        Item(id, if (energy == null && bpm == null && key == null) null else f(energy, bpm, key), pinned)

    private fun features(items: List<Item>): (String) -> Features? = { id -> items.firstOrNull { it.id == id }?.features }

    @Test fun smoothsAJumpyQueue() {
        val upcoming = listOf(item("a", 0.9), item("b", 0.1), item("c", 0.8), item("d", 0.2), item("e", 0.7), item("f", 0.3))
        val current = f(0.5)
        val order = PiterfyEnergyQueue.order(current, upcoming)
        assertEquals(upcoming.map { it.id }.toSet(), order.toSet())
        val before = PiterfyEnergyQueue.averageJump(current, upcoming.map { it.id }, features(upcoming))
        val after = PiterfyEnergyQueue.averageJump(current, order, features(upcoming))
        assertTrue("było $before, jest $after", after < before)
        assertTrue(after < 0.3)
    }

    @Test fun startsFromTheCurrentTrack() {
        val upcoming = listOf(item("hi", 0.9), item("lo", 0.1), item("mid", 0.5), item("mid2", 0.55))
        assertEquals("mid", PiterfyEnergyQueue.order(f(0.5), upcoming).first())
        assertEquals("hi", PiterfyEnergyQueue.order(f(0.95), upcoming).first())
    }

    @Test fun tiesKeepTheOriginalOrder() {
        val upcoming = listOf(item("a", 0.5), item("b", 0.5), item("c", 0.5), item("d", 0.5))
        assertEquals(listOf("a", "b", "c", "d"), PiterfyEnergyQueue.order(f(0.5), upcoming))
    }

    @Test fun tooFewAnalysedTracksLeaveTheQueueAlone() {
        val upcoming = listOf(item("a", 0.9), item("b", null), item("c", 0.1), item("d", null))
        assertEquals(listOf("a", "b", "c", "d"), PiterfyEnergyQueue.order(f(0.5), upcoming))
    }

    @Test fun tracksWithoutFeaturesAndPinnedOnesStayInPlace() {
        val upcoming = listOf(
            item("pinned", 0.1, pinned = true), item("a", 0.9), item("none", null), item("b", 0.2), item("c", 0.8), item("d", 0.3),
        )
        val order = PiterfyEnergyQueue.order(f(0.5), upcoming)
        assertEquals("pinned", order[0])
        assertEquals("none", order[2])
        assertEquals(upcoming.map { it.id }.toSet(), order.toSet())
        assertEquals(6, order.size)
    }

    @Test fun orderingIsAPermutationAndRepeatable() {
        val upcoming = (1..30).map { item("t$it", ((it * 37) % 100) / 100.0, bpm = 90.0 + (it * 13) % 60, key = "${(it % 12) + 1}${if (it % 2 == 0) "A" else "B"}") }
        val once = PiterfyEnergyQueue.order(f(0.4, 120.0, "5A"), upcoming)
        assertEquals(upcoming.map { it.id }.sorted(), once.sorted())
        assertEquals(once, PiterfyEnergyQueue.order(f(0.4, 120.0, "5A"), upcoming))
    }

    @Test fun keyAndTempoBreakTiesInEnergy() {
        val upcoming = listOf(
            item("farKey", 0.5, bpm = 128.0, key = "1A"), item("sameKey", 0.5, bpm = 128.0, key = "8A"),
            item("x", 0.5, bpm = 128.0, key = "8B"), item("y", 0.5, bpm = 128.0, key = "9A"),
        )
        val order = PiterfyEnergyQueue.order(f(0.5, 128.0, "8A"), upcoming)
        assertEquals("sameKey", order.first())
        assertEquals("farKey", order.last())
    }

    @Test fun waveMakesEnergyRiseAndFall() {
        val energies = listOf(0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 0.95, 0.15, 0.45)
        val upcoming = energies.mapIndexed { i, e -> item("t$i", e) }
        val wave = PiterfyEnergyQueue.order(f(0.5), upcoming, wave = true)
        val values = wave.map { id -> energies[id.removePrefix("t").toInt()] }
        var rises = 0; var falls = 0
        for (i in 1 until values.size) { if (values[i] > values[i - 1]) rises++ else if (values[i] < values[i - 1]) falls++ }
        assertTrue("wzrosty $rises", rises >= 3)
        assertTrue("spadki $falls", falls >= 2)
        assertEquals(upcoming.map { it.id }.toSet(), wave.toSet())
    }

    @Test fun waveTargetSteps() {
        assertEquals(0.6, PiterfyEnergyQueue.waveTarget(0.5, 1).first, 1e-9)
        assertEquals(1, PiterfyEnergyQueue.waveTarget(0.5, 1).second)
        assertEquals(0.4, PiterfyEnergyQueue.waveTarget(0.5, -1).first, 1e-9)
        val top = PiterfyEnergyQueue.waveTarget(0.8, 1)
        assertEquals(0.85, top.first, 1e-9)
        assertEquals(-1, top.second)                      // przy szczycie fala zawraca
        val bottom = PiterfyEnergyQueue.waveTarget(0.25, -1)
        assertEquals(0.2, bottom.first, 1e-9)
        assertEquals(1, bottom.second)
        assertEquals(1, PiterfyEnergyQueue.waveTarget(0.5, 0).second)      // 0 = w górę
    }

    @Test fun continuityRewardsSmoothness() {
        val last = f(0.5, 128.0, "8A")
        val smooth = PiterfyEnergyQueue.continuity(last, f(0.52, 128.0, "8A"))
        val rough = PiterfyEnergyQueue.continuity(last, f(0.95, 100.0, "1A"))
        assertTrue(smooth > rough)
        assertTrue(smooth in 0.75..1.5)
        assertTrue(rough in 0.75..1.5)
        assertEquals(1.0, PiterfyEnergyQueue.continuity(null, f(0.5)), 0.0)
        assertEquals(1.0, PiterfyEnergyQueue.continuity(last, null), 0.0)
    }

    @Test fun costIsSymmetricInKeyAndTempo() {
        val a = f(0.5, 120.0, "3A"); val b = f(0.5, 150.0, "9B")
        assertEquals(PiterfyEnergyQueue.cost(a, b), PiterfyEnergyQueue.cost(b, a), 1e-9)
        assertTrue(PiterfyEnergyQueue.cost(a, a) < PiterfyEnergyQueue.cost(a, b))
    }

    @Test fun averageJumpIgnoresUnknownEnergy() {
        val items = listOf(item("a", 0.2), item("b", null), item("c", 0.6))
        assertEquals(0.4, PiterfyEnergyQueue.averageJump(null, listOf("a", "b", "c"), features(items)), 1e-9)
        assertEquals(0.0, PiterfyEnergyQueue.averageJump(null, emptyList()) { null }, 0.0)
    }

    @Test fun pinRegistry() {
        PiterfyEnergyQueue.unpin("p1")
        assertFalse(PiterfyEnergyQueue.isPinned("p1"))
        PiterfyEnergyQueue.pin("p1")
        assertTrue(PiterfyEnergyQueue.isPinned("p1"))
        PiterfyEnergyQueue.unpin("p1")
        assertFalse(PiterfyEnergyQueue.isPinned("p1"))
        PiterfyEnergyQueue.pin(null)
        PiterfyEnergyQueue.pin("")
        assertFalse(PiterfyEnergyQueue.isPinned(""))
        assertFalse(PiterfyEnergyQueue.isPinned(null))
    }
}
