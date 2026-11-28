package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyListenPolicy.Outcome
import com.eddyizm.tempus.util.PiterfyListenPolicy.State
import com.eddyizm.tempus.util.PiterfyWhyModel.Less
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyWhyModelTest {
    private val day = 86_400_000L
    private val now = 20_000L * day

    private fun ready(code: Int, body: String): PiterfyWhyModel.Why? =
        (PiterfyWhyModel.parse(code, body) as? PiterfyWhyModel.Outcome.Ready)?.why

    // ── odpowiedź serwera ──

    @Test fun parsesTheServerContract() {
        val why = ready(200, """{"v":1,"id":"x","source":"discovery","reason":"Podobne do Taco Hemingway · pop rap · nowy wykonawca",
            "via":"Taco Hemingway","tags":["pop rap","trap"],"pool":"new","date":"2026-11-20","actions":{"less":"rate1","more":"star"}}""")!!
        assertEquals("Podobne do Taco Hemingway · pop rap · nowy wykonawca", why.reason)
        assertEquals("discovery", why.source)
        assertEquals(Less.RATE_ONE, why.less)
        assertEquals(listOf("pop rap", "trap"), why.tags)
    }

    @Test fun lessIsLocalWhenTheServerDoesNotAskForARating() {
        assertEquals(Less.LOCAL, ready(200, """{"v":1,"reason":"Soundtrack: Elden Ring","source":"game","actions":{"more":"star"}}""")!!.less)
        assertEquals(Less.LOCAL, ready(200, """{"v":1,"reason":"x","actions":{"less":"skip"}}""")!!.less)
        assertEquals("discovery", ready(200, """{"v":1,"reason":"x"}""")!!.source)   // brak źródła: odkrycie
    }

    @Test fun everythingElseIsMissingAndNeverThrows() {
        val bad = listOf(
            404 to "", 500 to "{}", 202 to """{"pending":true}""", 200 to "", 200 to "nie json", 200 to "[]", 200 to "null",
            200 to """{"v":2,"reason":"x"}""", 200 to """{"v":1}""", 200 to """{"v":1,"reason":"   "}""",
        )
        for ((code, body) in bad) assertNull("$code $body", ready(code, body))
        assertEquals(PiterfyWhyModel.Outcome.Missing, PiterfyWhyModel.parse(404, null))
    }

    @Test fun longReasonsAreClippedAndTagsCapped() {
        val why = ready(200, """{"v":1,"reason":"${"a".repeat(400)}","tags":["a","b","c","d","e","f"]}""")!!
        assertTrue(why.reason.length <= PiterfyWhyModel.MAX_REASON_CHARS)
        assertTrue(why.reason.endsWith("…"))
        assertEquals(4, why.tags.size)
    }

    // ── zdanie lokalne ──

    @Test fun smartReasonNamesTheSeedsAndTheGenre() {
        assertEquals("Podobne do: Taco Hemingway · pop rap",
            PiterfyWhyModel.smartReason("Podobne do: %s", listOf("Taco Hemingway"), "Pop Rap"))
        assertEquals("Podobne do: A, B", PiterfyWhyModel.smartReason("Podobne do: %s", listOf("A", "B", "C"), null))   // najwyżej dwóch
        assertEquals("Podobne do: A", PiterfyWhyModel.smartReason("Podobne do: %s", listOf("A", " a ", "", null), "  "))
    }

    @Test fun smartReasonIsNullWithoutSeeds() {
        assertNull(PiterfyWhyModel.smartReason("Podobne do: %s", emptyList(), "rap"))
        assertNull(PiterfyWhyModel.smartReason("Podobne do: %s", listOf(null, " "), "rap"))
        assertNull(PiterfyWhyModel.radioReason("Nowość · podobna do: %s", emptyList()))
        assertEquals("Nowość · podobna do: Joji", PiterfyWhyModel.radioReason("Nowość · podobna do: %s", listOf("Joji")))
    }

    @Test fun seedsAreDedupedIgnoringCaseAndDiacritics() {
        assertEquals(listOf("Édith Piaf", "B"), PiterfyWhyModel.seedArtists(listOf("Édith Piaf", "edith piaf", "B")))
    }

    @Test fun theServerReasonBeatsTheLocalOne() {
        val server = PiterfyWhyModel.Why("z serwera", "discovery", Less.RATE_ONE)
        assertEquals(server, PiterfyWhyModel.merge(server, "lokalne"))
        val local = PiterfyWhyModel.merge(null, "lokalne")!!
        assertEquals("lokalne", local.reason)
        assertEquals(Less.LOCAL, local.less)
        assertNull(PiterfyWhyModel.merge(null, null))
        assertNull(PiterfyWhyModel.merge(null, "  "))
    }

    // ── pamięć powodów ──

    @Test fun rememberKeepsTheNewestSixtyAndSkipsIdsWithoutAReason() {
        var map = emptyMap<String, String>()
        map = PiterfyWhyModel.remember(map, (1..80).map { "id$it" }) { "powód $it" }
        assertEquals(PiterfyWhyModel.MAX_REASONS, map.size)
        assertFalse("id1" in map)
        assertTrue("id80" in map)
        val again = PiterfyWhyModel.remember(map, listOf("id30", "bez", "")) { id -> if (id == "bez") null else "nowy" }
        assertEquals("nowy", again["id30"])
        assertEquals("id30", again.keys.last())          // odświeżony wpis jest najnowszy
        assertFalse("bez" in again)
        assertEquals(PiterfyWhyModel.MAX_REASONS, again.size)
    }

    @Test fun encodeDecodeRoundTripsAndSurvivesGarbage() {
        val map = linkedMapOf("a" to "Podobne do: X · rap", "b" to "ą ę\tz tabulatorem")
        val back = PiterfyWhyModel.decode(PiterfyWhyModel.encode(map))
        assertEquals("Podobne do: X · rap", back["a"])
        assertEquals("ą ę z tabulatorem", back["b"])       // tabulator zamieniony na spację
        assertEquals(emptyMap<String, String>(), PiterfyWhyModel.decode(null))
        assertEquals(emptyMap<String, String>(), PiterfyWhyModel.decode("śmieci bez tabulatora\n\t\n\tpusty id\nid\t  \n"))
        assertEquals(linkedMapOf("ok" to "tak"), PiterfyWhyModel.decode("zle\n\tx\nok\ttak\n"))
    }

    // ── „Mniej takich” jako sygnał lokalny ──

    @Test fun localDislikeSilencesTheArtistLikeTwoSkipsAndHidesTheTrack() {
        val next = PiterfyListenPolicy.recordDislike(State(), "song", "taco", now)
        assertTrue("song" in PiterfyListenPolicy.skippedIds(next, now + day))
        assertEquals(PiterfyListenPolicy.HEAVY_FACTOR, PiterfyListenPolicy.artistFactor(next, "taco", now + 13 * day), 0.0)
        assertEquals(1.0, PiterfyListenPolicy.artistFactor(next, "taco", now + 15 * day), 0.0)
        assertEquals(1.0, PiterfyListenPolicy.artistFactor(next, "inny", now + day), 0.0)
        assertFalse("song" in PiterfyListenPolicy.skippedIds(next, now + 31 * day))
    }

    @Test fun localDislikeOfARecommendedTrackCountsAsASkipOutcomeOnce() {
        val start = PiterfyListenPolicy.markRecommended(State(), listOf("song", "other"), now)
        val next = PiterfyListenPolicy.recordDislike(start, "song", "taco", now + 1000)
        assertEquals(listOf(Outcome.SKIP), next.outcomes)
        assertFalse("song" in next.recommended)
        assertTrue("other" in next.recommended)
        val twice = PiterfyListenPolicy.recordDislike(next, "song", "taco", now + 2000)
        assertEquals(listOf(Outcome.SKIP), twice.outcomes)        // drugi raz nie dopisuje wyniku
    }

    @Test fun localDislikeIgnoresEmptyIdsAndMissingArtists() {
        val s = State()
        assertEquals(s, PiterfyListenPolicy.recordDislike(s, "", "taco", now))
        val noArtist = PiterfyListenPolicy.recordDislike(s, "x", "", now)
        assertTrue(noArtist.artists.isEmpty())
        assertNotNull(noArtist.skipped["x"])
    }

    @Test fun localDislikeExtendsALongerStreak() {
        val streak = State(artists = mapOf("taco" to PiterfyListenPolicy.ArtistState(3, now - day)))
        val next = PiterfyListenPolicy.recordDislike(streak, "s", "taco", now)
        assertEquals(4, next.artists.getValue("taco").streak)
        assertEquals(now, next.artists.getValue("taco").lastSkipAt)
    }
}
