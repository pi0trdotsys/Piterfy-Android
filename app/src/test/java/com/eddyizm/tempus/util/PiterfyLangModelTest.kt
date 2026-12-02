package com.eddyizm.tempus.util

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

class PiterfyLangModelTest {
    private fun utc(y: Int, month: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0): Long =
        GregorianCalendar(TimeZone.getTimeZone("UTC")).apply { clear(); set(y, month, d, h, mi, s) }.timeInMillis

    // ── tłumaczenie słowa ──

    @Test fun lookupReadyWithAlternatives() {
        val body = """{"word":"hola","from":"es","to":"pl","translation":"cześć","alternatives":["witaj","cześć","hej"],"status":"ready"}"""
        val r = PiterfyLangModel.parseLookup(200, body, "hola") as PiterfyLangModel.LookupResult.Ready
        assertEquals("cześć", r.lookup.translation)
        assertEquals(listOf("witaj", "hej"), r.lookup.alternatives)      // bez powtórzenia głównego znaczenia
        assertEquals("es", r.lookup.from)
        assertEquals("pl", r.lookup.to)
    }

    @Test fun lookupWithoutTranslationUsesTheFirstAlternative() {
        val r = PiterfyLangModel.parseLookup(200, """{"alternatives":["dom","chata"]}""", "casa") as PiterfyLangModel.LookupResult.Ready
        assertEquals("dom", r.lookup.translation)
        assertEquals(listOf("chata"), r.lookup.alternatives)
        assertEquals("casa", r.lookup.word)                                // brak pola „word”: zostaje to, o co pytaliśmy
    }

    @Test fun lookupUnavailableCases() {
        assertTrue(PiterfyLangModel.parseLookup(404, "", "x") is PiterfyLangModel.LookupResult.Unavailable)
        assertTrue(PiterfyLangModel.parseLookup(501, null, "x") is PiterfyLangModel.LookupResult.Unavailable)
        assertTrue(PiterfyLangModel.parseLookup(200, """{"status":"unavailable"}""", "x") is PiterfyLangModel.LookupResult.Unavailable)
        assertTrue(PiterfyLangModel.parseLookup(200, """{"status":"ready","translation":""}""", "x") is PiterfyLangModel.LookupResult.Unavailable)
    }

    @Test fun lookupFailures() {
        assertEquals(500, (PiterfyLangModel.parseLookup(500, "", "x") as PiterfyLangModel.LookupResult.Failed).httpStatus)
        assertTrue(PiterfyLangModel.parseLookup(200, "nie json", "x") is PiterfyLangModel.LookupResult.Failed)
        assertTrue(PiterfyLangModel.parseLookup(200, "[1,2]", "x") is PiterfyLangModel.LookupResult.Failed)
    }

    // ── lista słówek ──

    private val vocabBody = """
        {"items":[
          {"id":"a1","word":"hola","translation":"cześć","sentence":"Hola, ¿qué tal?","lang":"es","episode":"ep1","startMs":12500,
           "added":1790000000,"due":1795000000,"interval":3,"ease":2.5,"reps":2},
          {"id":"b2","word":"casa","translation":"dom","sentence":"","lang":"es","episode":"ep1","startMs":0,"due":"2026-12-01"},
          {"word":"bez-id"},
          "śmieć"
        ],"due":2}
    """.trimIndent()

    @Test fun vocabParsesItemsAndSkipsBrokenOnes() {
        val ready = PiterfyLangModel.parseVocab(200, vocabBody) as PiterfyLangModel.VocabResult.Ready
        assertEquals(2, ready.vocab.items.size)
        assertEquals(2, ready.vocab.due)
        val hola = ready.vocab.items[0]
        assertEquals("a1", hola.id)
        assertEquals("Hola, ¿qué tal?", hola.sentence)
        assertEquals(12_500L, hola.startMs)
        assertEquals(1_795_000_000_000L, hola.dueMs)                       // sekundy → ms
        assertEquals(1_790_000_000_000L, hola.addedMs)
        assertEquals(2, hola.reps)
        assertEquals(2.5, hola.ease, 0.0)
    }

    @Test fun vocabDueAsIsoDateAndMissingFieldsGetDefaults() {
        val casa = (PiterfyLangModel.parseVocab(200, vocabBody) as PiterfyLangModel.VocabResult.Ready).vocab.items[1]
        assertEquals(utc(2026, Calendar.DECEMBER, 1), casa.dueMs)
        assertNull(casa.addedMs)
        assertEquals(2.5, casa.ease, 0.0)
        assertEquals(0, casa.reps)
    }

    @Test fun vocabStatusCodes() {
        assertTrue(PiterfyLangModel.parseVocab(404, "") is PiterfyLangModel.VocabResult.Unavailable)
        assertTrue(PiterfyLangModel.parseVocab(503, "") is PiterfyLangModel.VocabResult.Unavailable)
        assertTrue(PiterfyLangModel.parseVocab(401, "") is PiterfyLangModel.VocabResult.Failed)
        assertTrue(PiterfyLangModel.parseVocab(200, """{"nope":1}""") is PiterfyLangModel.VocabResult.Failed)
        val empty = PiterfyLangModel.parseVocab(200, """{"items":[],"due":0}""") as PiterfyLangModel.VocabResult.Ready
        assertTrue(empty.vocab.items.isEmpty())
    }

    @Test fun epochMsUnderstandsSecondsMillisAndIso() {
        fun ms(json: String) = PiterfyLangModel.epochMs(JsonParser.parseString(json))
        assertEquals(1_795_000_000_000L, ms("1795000000"))
        assertEquals(1_795_000_000_123L, ms("1795000000123"))
        assertEquals(utc(2026, Calendar.DECEMBER, 3), ms("\"2026-12-03\""))
        assertEquals(utc(2026, Calendar.DECEMBER, 3, 10, 30, 15), ms("\"2026-12-03T10:30:15Z\""))
        assertEquals(utc(2026, Calendar.DECEMBER, 3, 9, 30, 15), ms("\"2026-12-03 10:30:15+01:00\""))
        assertEquals(utc(2026, Calendar.DECEMBER, 3, 10, 30, 0), ms("\"2026-12-03T10:30:00.250Z\""))
        assertEquals(1_795_000_000_000L, ms("\"1795000000\""))
        assertNull(ms("\"jutro\""))
        assertNull(ms("null"))
        assertNull(ms("-5"))
        assertNull(PiterfyLangModel.epochMs(null))
    }

    @Test fun isoMsRejectsImpossibleValues() {
        assertNull(PiterfyLangModel.isoMs("2026-13-01"))
        assertNull(PiterfyLangModel.isoMs("2026-12-32"))
        assertNull(PiterfyLangModel.isoMs("2026-12-01T25:00:00Z"))
        assertEquals(0L, PiterfyLangModel.isoMs("1970-01-01"))
    }

    // ── zmiany ──

    @Test fun actionResults() {
        assertTrue(PiterfyLangModel.parseAction(200, "") is PiterfyLangModel.ActionResult.Ok)
        assertNull((PiterfyLangModel.parseAction(200, """{"ok":true}""") as PiterfyLangModel.ActionResult.Ok).item)
        val withItem = PiterfyLangModel.parseAction(200, """{"ok":true,"item":{"id":"z9","word":"adiós"}}""") as PiterfyLangModel.ActionResult.Ok
        assertEquals("z9", withItem.item?.id)
        val flat = PiterfyLangModel.parseAction(201, """{"id":"q1","word":"hasta"}""") as PiterfyLangModel.ActionResult.Ok
        assertEquals("q1", flat.item?.id)
        assertTrue(PiterfyLangModel.parseAction(404, "") is PiterfyLangModel.ActionResult.Unavailable)
        assertEquals(400, (PiterfyLangModel.parseAction(400, "") as PiterfyLangModel.ActionResult.Failed).httpStatus)
    }

    @Test fun requestBodiesFollowTheContract() {
        val add = JsonParser.parseString(PiterfyLangModel.addBody("hola", "cześć", "Hola, ¿qué tal?", "es", "ep1", 12_500)).asJsonObject
        assertEquals("add", add["action"].asString)
        assertEquals("hola", add["word"].asString)
        assertEquals("cześć", add["translation"].asString)
        assertEquals("Hola, ¿qué tal?", add["sentence"].asString)
        assertEquals("es", add["lang"].asString)
        assertEquals("ep1", add["episode"].asString)
        assertEquals(12_500L, add["startMs"].asLong)

        val remove = JsonParser.parseString(PiterfyLangModel.removeBody("a1")).asJsonObject
        assertEquals("remove", remove["action"].asString)
        assertEquals("a1", remove["id"].asString)

        val review = JsonParser.parseString(PiterfyLangModel.reviewBody("a1", 4)).asJsonObject
        assertEquals("review", review["action"].asString)
        assertEquals(4, review["grade"].asInt)
        assertEquals(5, JsonParser.parseString(PiterfyLangModel.reviewBody("a1", 99)).asJsonObject["grade"].asInt)   // ocena zawsze w 0–5
    }

    // ── pomocnicze ──

    private fun item(id: String, word: String, lang: String = "es", due: Long? = null) =
        PiterfyLangModel.Item(id, word, "t", "", lang, "ep", 0, null, due, 0.0, 2.5, 0)

    @Test fun findMatchesWordIgnoringCaseAndRegionInLanguage() {
        val items = listOf(item("1", "Hola", "es-ES"), item("2", "hola", "fr"))
        assertEquals("1", PiterfyLangModel.find(items, "HOLA", "es")?.id)
        assertEquals("2", PiterfyLangModel.find(items, "hola", "fr-CA")?.id)
        assertNull(PiterfyLangModel.find(items, "adiós", "es"))
        assertNull(PiterfyLangModel.find(items, "hola", "de"))
    }

    @Test fun dueCountPrefersTheServerCounterAndFallsBackToDates() {
        val now = 1_000_000L
        val items = listOf(item("1", "a", due = 500), item("2", "b", due = 5_000_000), item("3", "c"))
        assertEquals(7, PiterfyLangModel.dueCount(PiterfyLangModel.Vocab(items, 7), now))
        assertEquals(2, PiterfyLangModel.dueCount(PiterfyLangModel.Vocab(items, 0), now))      // przeterminowana + nowa (bez terminu)
    }
}
