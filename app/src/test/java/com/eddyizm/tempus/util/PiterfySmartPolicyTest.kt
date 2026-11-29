package com.eddyizm.tempus.util

import com.eddyizm.tempus.subsonic.models.Child
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import kotlin.random.Random

class PiterfySmartPolicyTest {
    private fun song(id: String, artist: String, genre: String = "Rock", title: String = "t$id", plays: Long = 0): Child =
        Child(id).also { it.artist = artist; it.genre = genre; it.title = title; it.playCount = plays }

    private fun pick(
        lists: List<List<Child>>, history: List<Child> = emptyList(), queue: List<String> = emptyList(),
        recent: Set<String> = emptySet(), count: Int = 5, exploration: Int = 50, perArtist: Int = 1, seed: Int = 1,
    ) = PiterfySmartPolicy.pick(PiterfySmartPolicy.merge(lists), history, queue, recent, count, exploration, perArtist, Random(seed))

    @Test fun seedsAreDistinctArtistsNewestFirst() {
        val history = listOf(song("1", "Daft Punk"), song("2", "Daft Punk feat. Pharrell"), song("3", "Justice"),
            song("4", "Air"), song("5", "Moby"), song("6", "Röyksopp"))
        assertEquals(listOf("1", "3", "4", "5"), PiterfySmartPolicy.seeds(history, 4).map { it.id })
        assertTrue(PiterfySmartPolicy.seeds(emptyList()).isEmpty())
    }

    @Test fun mergeAddsUpHitsAcrossSeeds() {
        val a = song("a", "A"); val b = song("b", "B"); val c = song("c", "C")
        val rows = PiterfySmartPolicy.merge(listOf(listOf(a, b), listOf(b, c), listOf(b))).associateBy { it.song.id }
        assertEquals(3.0, rows.getValue("b").hits, 0.0)
        assertEquals(1.0, rows.getValue("a").hits, 0.0)
        assertEquals(0, rows.getValue("b").best)
    }

    @Test fun neverProposesQueuedPlayedRememberedOrDuplicateSongs() {
        val out = pick(
            listOf(listOf(song("q", "A"), song("p", "B"), song("m", "C"), song("d1", "D", title = "Same Song"),
                song("d2", "D", title = "Same Song (Live)"), song("ok", "E"))),
            history = listOf(song("p", "B")), queue = listOf("q"), recent = setOf("m"), count = 10,
        )
        assertEquals(setOf("d1", "ok"), out.map { it.id }.toSet())
    }

    @Test fun podcastsAreNeverRecommended() {
        val out = pick(listOf(listOf(song("x", "Show", genre = "Podcast"), song("y", "Band"))))
        assertEquals(listOf("y"), out.map { it.id })
    }

    @Test fun oneSongPerArtistInABatch() {
        val many = (0 until 30).flatMap { listOf(song("s$it", "Same"), song("o$it", "Other$it")) }
        val out = pick(listOf(many), count = 6)
        assertEquals(1, out.count { it.artist == "Same" })
    }

    @Test fun recentArtistsAreStronglyAvoided() {
        val history = listOf(song("h1", "Recent"), song("h2", "Other"))
        val pool = (0 until 20).flatMap { listOf(song("r$it", "Recent"), song("n$it", "Fresh$it")) }
        var recent = 0; var total = 0
        for (seed in 1..40) for (s in pick(listOf(pool), history, count = 3, perArtist = 3, seed = seed)) {
            total++; if (s.artist == "Recent") recent++
        }
        assertTrue("recent share ${recent.toDouble() / total}", recent.toDouble() / total < 0.15)
    }

    @Test fun resultsVaryAndFollowTheWeights() {
        val pool = (0 until 60).map { song("s$it", "A$it") }
        val hot = song("hot", "Hot")
        val rows = PiterfySmartPolicy.merge(listOf(pool, listOf(hot), listOf(hot), listOf(hot)))
        val counts = HashMap<String, Int>()
        for (seed in 1..200) PiterfySmartPolicy.pick(rows, count = 5, random = Random(seed)).forEach { counts.merge(it.id, 1, Int::plus) }
        val others = counts.filterKeys { it != "hot" }.values.sum() / 60.0
        assertTrue("variety ${counts.size}", counts.size > 50)
        assertTrue("hot ${counts["hot"]} vs $others", counts.getValue("hot") > others * 1.6)
    }

    @Test fun explorationSliderShiftsBetweenHeardAndUnheard() {
        val heard = (0 until 40).map { song("h$it", "H$it", plays = 20) }
        val fresh = (0 until 40).map { song("f$it", "F$it") }
        fun share(exploration: Int): Double {
            var f = 0; var n = 0
            for (seed in 1..40) for (s in pick(listOf(heard + fresh), exploration = exploration, seed = seed)) { n++; if (s.id.startsWith("f")) f++ }
            return f.toDouble() / n
        }
        assertTrue(share(100) > share(0) + 0.15)
    }

    @Test fun genreDoesNotLockInAfterARun() {
        val history = (1..4).map { song("g$it", "G$it", genre = "Metal") }
        val pool = (0 until 30).flatMap { listOf(song("m$it", "M$it", genre = "Metal"), song("p$it", "P$it", genre = "Pop")) }
        var pop = 0; var n = 0
        for (seed in 1..40) for (s in pick(listOf(pool), history, count = 4, seed = seed)) { n++; if (s.genre == "Pop") pop++ }
        assertTrue("pop share ${pop.toDouble() / n}", pop.toDouble() / n > 0.55)
    }

    @Test fun starredSongsGetABonus() {
        val starred = song("star", "S").also { it.starred = Date() }
        val rows = PiterfySmartPolicy.merge(listOf((0 until 60).map { song("s$it", "A$it") } + starred))
        var hits = 0
        for (seed in 1..200) if (PiterfySmartPolicy.pick(rows, count = 5, random = Random(seed)).any { it.id == "star" }) hits++
        assertTrue("starred picked $hits/200", hits > 200 * 5 / 61.0 * 1.3)
    }

    @Test fun memoryKeepsRecentIdsOnlyAndIsBounded() {
        val now = 20_000L * 86_400_000L
        val memory = PiterfySmartPolicy.remember(mapOf("old" to now - 20 * 86_400_000L, "week" to now - 3 * 86_400_000L), listOf("a", "b"), now)
        assertEquals(setOf("a", "b", "week"), memory.keys)
        assertEquals(setOf("a", "b"), PiterfySmartPolicy.recentIds(memory, now, 2))
        assertEquals(600, PiterfySmartPolicy.remember(emptyMap(), (0 until 700).map { "id$it" }, now).size)
    }

    // ── pominięcia i oceny ──

    private fun rated(id: String, artist: String, rating: Int?, starred: Boolean = false): Child =
        song(id, artist).also { it.userRating = rating; if (starred) it.starred = Date() }

    private fun pickHits(extra: () -> Child, runs: Int, filler: Int = 60): Int {
        val rows = PiterfySmartPolicy.merge(listOf((0 until filler).map { song("s$it", "A$it") } + extra()))
        var n = 0
        for (seed in 1..runs) if (PiterfySmartPolicy.pick(rows, count = 5, random = Random(seed)).any { it.id == "x" }) n++
        return n
    }

    @Test fun skippedSongsAreNotSeedsButFallBackWhenNothingIsLeft() {
        val history = listOf(song("1", "Daft Punk"), song("2", "Justice"), song("3", "Air"))
        assertEquals(listOf("2", "3"), PiterfySmartPolicy.seeds(history, 4, setOf("1")).map { it.id })
        assertEquals(listOf("1", "2", "3"), PiterfySmartPolicy.seeds(history, 4, setOf("9")).map { it.id })
        assertEquals(listOf("1", "2", "3"), PiterfySmartPolicy.seeds(history, 4, setOf("1", "2", "3")).map { it.id })   // wszystkie pominięte: dawna reguła
        assertEquals(listOf("1", "2", "3"), PiterfySmartPolicy.seeds(history, 4).map { it.id })
    }

    @Test fun skippedSongsNeverComeBack() {
        val out = PiterfySmartPolicy.pick(PiterfySmartPolicy.merge(listOf(listOf(song("skip", "A"), song("ok", "B")))),
            count = 5, skipped = setOf("skip"), random = Random(1))
        assertEquals(listOf("ok"), out.map { it.id })
    }

    @Test fun oneStarRatingExcludesTheSong() {
        val out = PiterfySmartPolicy.pick(
            PiterfySmartPolicy.merge(listOf(listOf(rated("bad", "A", 1), rated("fine", "B", null), rated("three", "C", 3)))),
            count = 5, random = Random(1))
        assertEquals(setOf("fine", "three"), out.map { it.id }.toSet())
    }

    @Test fun fourAndFiveStarsGetTheSameBonusAsAStarButItDoesNotStack() {
        val plain = pickHits({ song("x", "X") }, 300)
        val star = pickHits({ rated("x", "X", null, starred = true) }, 300)
        val five = pickHits({ rated("x", "X", 5) }, 300)
        val four = pickHits({ rated("x", "X", 4) }, 300)
        val both = pickHits({ rated("x", "X", 5, starred = true) }, 300)
        assertTrue("star $star > plain $plain", star > plain * 1.3)
        assertEquals("five $five vs star $star", star, five)
        assertEquals("four $four vs star $star", star, four)
        assertEquals("both $both vs star $star (no stacking)", star, both)
    }

    private fun djFeatures(energy: Double, bpm: Double, key: String) = PiterfyDjModel.Features(bpm, 0.9, key, 0.9, energy, 0.0, 0.0)

    private fun smoothPicks(djLast: PiterfyDjModel.Features?, features: Map<String, PiterfyDjModel.Features>, seeds: Int = 500): Pair<Int, Int> {
        val rows = PiterfySmartPolicy.merge(listOf(listOf(song("near", "Near"), song("far", "Far"))))
        var near = 0; var far = 0
        for (seed in 1..seeds) {
            val out = PiterfySmartPolicy.pick(rows, count = 1, random = Random(seed), djFeatures = { features[it] }, djLast = djLast)
            if (out.single().id == "near") near++ else far++
        }
        return near to far
    }

    @Test fun djContinuityPrefersTheSmootherCandidate() {
        val last = djFeatures(0.5, 128.0, "8A")
        val features = mapOf("near" to djFeatures(0.5, 128.0, "8A"), "far" to djFeatures(0.95, 100.0, "1A"))
        val (near, far) = smoothPicks(last, features)
        assertTrue("near $near vs far $far", near > far + 40)
    }

    @Test fun djWithoutALastTrackOrFeaturesChangesNothing() {
        val features = mapOf("near" to djFeatures(0.5, 128.0, "8A"), "far" to djFeatures(0.95, 100.0, "1A"))
        val rows = PiterfySmartPolicy.merge(listOf(listOf(song("a", "A"), song("b", "B"), song("c", "C"), song("d", "D"))))
        for (seed in 1..40) {
            val plain = PiterfySmartPolicy.pick(rows, count = 3, random = Random(seed)).map { it.id }
            val noLast = PiterfySmartPolicy.pick(rows, count = 3, random = Random(seed), djFeatures = { features[it] }, djLast = null).map { it.id }
            val noFeatures = PiterfySmartPolicy.pick(rows, count = 3, random = Random(seed), djFeatures = { null },
                djLast = djFeatures(0.5, 128.0, "8A")).map { it.id }
            assertEquals(plain, noLast)
            assertEquals(plain, noFeatures)
        }
    }

    @Test fun djTargetEnergyOverridesTheLastTracksEnergy() {
        val last = djFeatures(0.5, 128.0, "8A")
        // „near”/„far” = bliskość WYSOKIEJ energii docelowej (fala w górę); bez celu oba są równie daleko od energii ostatniego utworu
        val features = mapOf("near" to djFeatures(0.1, 128.0, "8A"), "far" to djFeatures(0.9, 128.0, "8A"))
        val rows = PiterfySmartPolicy.merge(listOf(listOf(song("near", "Near"), song("far", "Far"))))
        fun picks(target: Double?): Pair<Int, Int> {
            var low = 0; var high = 0
            for (seed in 1..3000) {
                val out = PiterfySmartPolicy.pick(rows, count = 1, random = Random(seed), djFeatures = { features[it] }, djLast = last, djTarget = target)
                if (out.single().id == "near") low++ else high++
            }
            return low to high
        }
        val (lowWithTarget, highWithTarget) = picks(0.9)
        assertTrue("niska $lowWithTarget vs wysoka $highWithTarget", highWithTarget > lowWithTarget + 100)
        val (lowNoTarget, highNoTarget) = picks(null)
        assertTrue("bez celu: niska $lowNoTarget vs wysoka $highNoTarget", Math.abs(lowNoTarget - highNoTarget) < 200)
    }

    @Test fun twoStarsAreDimmed() {
        assertTrue(pickHits({ rated("x", "X", 2) }, 600) < pickHits({ song("x", "X") }, 600))
    }

    @Test fun artistFactorMultipliesTheWeight() {
        val pool = (0 until 20).flatMap { listOf(song("q$it", "Quiet"), song("n$it", "Fresh$it")) }
        fun share(factor: Double): Double {
            var quiet = 0; var total = 0
            for (seed in 1..60) {
                val out = PiterfySmartPolicy.pick(PiterfySmartPolicy.merge(listOf(pool)), count = 4, maxPerArtist = 4,
                    random = Random(seed), artistFactor = { if (it == "quiet") factor else 1.0 })
                for (s in out) { total++; if (s.artist == "Quiet") quiet++ }
            }
            return quiet.toDouble() / total
        }
        assertTrue("normal ${share(1.0)} vs quiet ${share(0.15)}", share(0.15) < share(1.0) * 0.5)
    }
}
