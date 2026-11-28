package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyPodcastPlanTest {
    @Test fun clampKeepsTheRangeAndSnapsToFiveHundredths() {
        assertEquals(0.8f, PiterfyPodcastPlan.clamp(0.1f), 0.0001f)
        assertEquals(3.0f, PiterfyPodcastPlan.clamp(9f), 0.0001f)
        assertEquals(1.25f, PiterfyPodcastPlan.clamp(1.26f), 0.0001f)
        assertEquals(1.3f, PiterfyPodcastPlan.clamp(1.28f), 0.0001f)
        assertEquals(1.0f, PiterfyPodcastPlan.clamp(Float.NaN), 0.0001f)
    }

    @Test fun stepMovesByATenthToTheNearestTenth() {
        assertEquals(1.1f, PiterfyPodcastPlan.step(1.0f, +1), 0.0001f)
        assertEquals(1.3f, PiterfyPodcastPlan.step(1.25f, +1), 0.0001f)
        assertEquals(1.2f, PiterfyPodcastPlan.step(1.25f, -1), 0.0001f)
        assertEquals(1.7f, PiterfyPodcastPlan.step(1.8f, -1), 0.0001f)
        assertEquals(0.8f, PiterfyPodcastPlan.step(0.8f, -1), 0.0001f)     // nie schodzi poniżej minimum
        assertEquals(3.0f, PiterfyPodcastPlan.step(3.0f, +1), 0.0001f)     // ani powyżej maksimum
        assertEquals(1.5f, PiterfyPodcastPlan.step(1.5f, 0), 0.0001f)
    }

    @Test fun presetsCycleAndWrap() {
        assertEquals(1.25f, PiterfyPodcastPlan.nextPreset(1.0f), 0.0001f)
        assertEquals(1.5f, PiterfyPodcastPlan.nextPreset(1.25f), 0.0001f)
        assertEquals(2.0f, PiterfyPodcastPlan.nextPreset(1.75f), 0.0001f)
        assertEquals(1.0f, PiterfyPodcastPlan.nextPreset(2.0f), 0.0001f)   // po ostatnim wraca do pierwszego
        assertEquals(1.25f, PiterfyPodcastPlan.nextPreset(1.1f), 0.0001f)  // z wartości spoza listy: najbliższy większy
        assertEquals(1.0f, PiterfyPodcastPlan.nextPreset(0.8f), 0.0001f)
    }

    @Test fun labelsAreCompact() {
        assertEquals("1×", PiterfyPodcastPlan.label(1.0f))
        assertEquals("1.5×", PiterfyPodcastPlan.label(1.5f))
        assertEquals("1.25×", PiterfyPodcastPlan.label(1.25f))
        assertEquals("3×", PiterfyPodcastPlan.label(3.0f))
        assertEquals("0.8×", PiterfyPodcastPlan.label(0.8f))
    }

    @Test fun showKeyPrefersTheAlbumIdAndFallsBackToNames() {
        assertEquals("a:42", PiterfyPodcastPlan.showKey(" 42 ", "Radio Naukowe", "X"))
        assertEquals("n:radio naukowe|zrodlo", PiterfyPodcastPlan.showKey("", "Źródło", "Radio Naukowe"))
        assertEquals("n:artysta|zolc", PiterfyPodcastPlan.showKey(null, "Żółć", "Artysta"))
        assertEquals("n:|zolc", PiterfyPodcastPlan.showKey(null, "Żółć", null))
        assertNull(PiterfyPodcastPlan.showKey(null, "  ", "Artysta"))
        assertNull(PiterfyPodcastPlan.showKey("", null, null))
    }

    @Test fun storeRoundTripsIncludingSpecialCharacters() {
        var map = LinkedHashMap<String, PiterfyPodcastPlan.Settings>()
        map = PiterfyPodcastPlan.put(map, "a:1", PiterfyPodcastPlan.Settings(1.5f, true))
        map = PiterfyPodcastPlan.put(map, "n:ala\tma\nkota\\|x", PiterfyPodcastPlan.Settings(null, true))
        map = PiterfyPodcastPlan.put(map, "a:2", PiterfyPodcastPlan.Settings(2.0f, false))
        val back = PiterfyPodcastPlan.decode(PiterfyPodcastPlan.encode(map))
        assertEquals(map, back)
        assertEquals(listOf("a:1", "n:ala\tma\nkota\\|x", "a:2"), back.keys.toList())
    }

    @Test fun putMovesToTheEndTrimsTheOldestAndDropsDefaults() {
        var map = LinkedHashMap<String, PiterfyPodcastPlan.Settings>()
        for (i in 1..5) map = PiterfyPodcastPlan.put(map, "a:$i", PiterfyPodcastPlan.Settings(1.5f), cap = 3)
        assertEquals(listOf("a:3", "a:4", "a:5"), map.keys.toList())
        map = PiterfyPodcastPlan.put(map, "a:3", PiterfyPodcastPlan.Settings(1.75f), cap = 3)
        assertEquals(listOf("a:4", "a:5", "a:3"), map.keys.toList())
        map = PiterfyPodcastPlan.put(map, "a:4", PiterfyPodcastPlan.Settings(null, false), cap = 3)   // domyślne usuwa wpis
        assertEquals(listOf("a:5", "a:3"), map.keys.toList())
    }

    @Test fun decodeSurvivesGarbage() {
        assertTrue(PiterfyPodcastPlan.decode(null).isEmpty())
        assertTrue(PiterfyPodcastPlan.decode("").isEmpty())
        val back = PiterfyPodcastPlan.decode("śmieć\n\t1.5\t1\na:1\tnie-liczba\t1\na:2\t9.9\t0")
        assertEquals(setOf("a:1", "a:2"), back.keys)
        assertNull(back["a:1"]!!.speed)
        assertTrue(back["a:1"]!!.skipSilence)
        assertEquals(3.0f, back["a:2"]!!.speed!!, 0.0001f)                  // poza zakresem: obcięte
    }

    @Test fun speedForUsesTheShowOrTheFallback() {
        val map = PiterfyPodcastPlan.put(LinkedHashMap(), "a:1", PiterfyPodcastPlan.Settings(1.75f))
        assertEquals(1.75f, PiterfyPodcastPlan.speedFor(map, "a:1", 1.0f), 0.0001f)
        assertEquals(1.3f, PiterfyPodcastPlan.speedFor(map, "a:2", 1.3f), 0.0001f)
        assertEquals(1.3f, PiterfyPodcastPlan.speedFor(map, null, 1.3f), 0.0001f)
        val silenceOnly = PiterfyPodcastPlan.put(LinkedHashMap(), "a:1", PiterfyPodcastPlan.Settings(null, true))
        assertEquals(1.2f, PiterfyPodcastPlan.speedFor(silenceOnly, "a:1", 1.2f), 0.0001f)   // ciszę ma, prędkości nie
    }
}
