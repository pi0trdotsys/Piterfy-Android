package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyAdSkipPlan.Kind
import com.eddyizm.tempus.util.PiterfyChapters.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyMarkersModelTest {
    // ── rozdziały ──

    @Test fun parsesServerChapters() {
        val body = """{"chapters":[{"start":0,"title":"Wstęp","end":60.5},{"start":60.5,"title":"Temat","end":null},{"start":120,"title":""}]}"""
        val outcome = PiterfyMarkersModel.parseChapters(200, body) as PiterfyMarkersModel.ChaptersOutcome.Ready
        assertEquals(3, outcome.chapters.size)
        assertEquals(PiterfyChapters.Raw(0, 60_500, "Wstęp"), outcome.chapters[0])
        assertEquals(PiterfyChapters.Raw(60_500, -1, "Temat"), outcome.chapters[1])
        assertEquals(120_000L, outcome.chapters[2].startMs)
    }

    @Test fun parsesTheOptionalSourceField() {
        val body = """{"chapters":[{"start":0,"title":"A","source":"ID3"},{"start":60,"title":"B","source":"transcript"},{"start":120,"title":"C"}]}"""
        val outcome = PiterfyMarkersModel.parseChapters(200, body) as PiterfyMarkersModel.ChaptersOutcome.Ready
        assertEquals(listOf("id3", "transcript", null), outcome.chapters.map { it.source })
        assertEquals(listOf(false, true, false), outcome.chapters.map { it.auto })
    }

    @Test fun oneChapterIsEnoughAndNoneOrBadResponsesAreMissing() {
        assertTrue(PiterfyMarkersModel.parseChapters(200, """{"chapters":[{"start":0,"title":"Jedyny"}]}""") is PiterfyMarkersModel.ChaptersOutcome.Ready)
        assertTrue(PiterfyMarkersModel.parseChapters(200, """{"chapters":[]}""") is PiterfyMarkersModel.ChaptersOutcome.Missing)
        assertTrue(PiterfyMarkersModel.parseChapters(404, "{}") is PiterfyMarkersModel.ChaptersOutcome.Missing)
        assertTrue(PiterfyMarkersModel.parseChapters(200, "to nie json") is PiterfyMarkersModel.ChaptersOutcome.Missing)
        assertTrue(PiterfyMarkersModel.parseChapters(200, """{"chapters":"nie lista"}""") is PiterfyMarkersModel.ChaptersOutcome.Missing)
        assertTrue(PiterfyMarkersModel.parseChapters(200, null) is PiterfyMarkersModel.ChaptersOutcome.Missing)
    }

    @Test fun badChapterEntriesAreSkippedNotFatal() {
        val body = """{"chapters":[{"start":-5,"title":"ujemny"},{"title":"bez startu"},"tekst",{"start":0,"title":"A"},{"start":30,"title":"B"}]}"""
        val outcome = PiterfyMarkersModel.parseChapters(200, body) as PiterfyMarkersModel.ChaptersOutcome.Ready
        assertEquals(listOf("A", "B"), outcome.chapters.map { it.title })
    }

    @Test fun serverChaptersWinOverFileChaptersOnlyWhenUsable() {
        val server = listOf(Chapter(0, 10, "S1"), Chapter(10, 20, "S2"))
        val file = listOf(Chapter(0, 5, "F1"), Chapter(5, 20, "F2"))
        assertEquals(server, PiterfyMarkersModel.preferred(server, file))
        val one = listOf(Chapter(0, 10, "tylko jeden"))
        assertEquals(one, PiterfyMarkersModel.preferred(one, file))
        assertEquals(file, PiterfyMarkersModel.preferred(emptyList(), file))
        assertTrue(PiterfyMarkersModel.preferred(emptyList(), emptyList()).isEmpty())
    }

    // ── przedziały do pominięcia ──

    @Test fun parsesReadySkips() {
        val body = """{"status":"ready","segments":[
            {"start":600,"end":645.5,"kind":"sponsor","confidence":0.93,"source":"transcript"},
            {"start":0,"end":20,"kind":"INTRO","confidence":0.99,"source":"chapter"}]}"""
        val outcome = PiterfyMarkersModel.parseSkips(200, body) as PiterfyMarkersModel.SkipsOutcome.Ready
        assertEquals(2, outcome.segments.size)
        assertEquals(0L, outcome.segments[0].startMs)           // posortowane po początku
        assertEquals(Kind.INTRO, outcome.segments[0].kind)
        assertTrue(outcome.segments[0].fromChapter)
        assertEquals(645_500L, outcome.segments[1].endMs)
        assertFalse(outcome.segments[1].fromChapter)
        assertEquals(0.93, outcome.segments[1].confidence, 1e-9)
    }

    @Test fun readyWithoutSegmentsIsStillReady() {
        val outcome = PiterfyMarkersModel.parseSkips(200, """{"status":"ready","segments":[]}""")
        assertTrue(outcome is PiterfyMarkersModel.SkipsOutcome.Ready)
        assertTrue((outcome as PiterfyMarkersModel.SkipsOutcome.Ready).segments.isEmpty())
    }

    @Test fun pendingNoneAndErrors() {
        assertTrue(PiterfyMarkersModel.parseSkips(200, """{"status":"pending","segments":[]}""") is PiterfyMarkersModel.SkipsOutcome.Pending)
        assertTrue(PiterfyMarkersModel.parseSkips(202, "") is PiterfyMarkersModel.SkipsOutcome.Pending)
        assertTrue(PiterfyMarkersModel.parseSkips(200, """{"status":"none"}""") is PiterfyMarkersModel.SkipsOutcome.None)
        assertTrue(PiterfyMarkersModel.parseSkips(404, "{}") is PiterfyMarkersModel.SkipsOutcome.None)
        assertTrue(PiterfyMarkersModel.parseSkips(500, "{}") is PiterfyMarkersModel.SkipsOutcome.None)
        assertTrue(PiterfyMarkersModel.parseSkips(200, "{{{") is PiterfyMarkersModel.SkipsOutcome.None)
        assertTrue(PiterfyMarkersModel.parseSkips(200, """{"status":"coś innego"}""") is PiterfyMarkersModel.SkipsOutcome.None)
    }

    @Test fun invalidSegmentsAreDropped() {
        val body = """{"status":"ready","segments":[
            {"start":10,"end":5,"kind":"sponsor","confidence":0.9},
            {"start":10,"end":50,"kind":"reklama","confidence":0.9},
            {"start":10,"end":50,"kind":"sponsor","confidence":1.5},
            {"start":10,"end":50,"kind":"sponsor"},
            {"start":"x","end":50,"kind":"sponsor","confidence":0.9},
            {"start":100,"end":160,"kind":"promo","confidence":0.8}]}"""
        val outcome = PiterfyMarkersModel.parseSkips(200, body) as PiterfyMarkersModel.SkipsOutcome.Ready
        assertEquals(1, outcome.segments.size)
        assertEquals(Kind.PROMO, outcome.segments[0].kind)
    }

    @Test fun cacheNamesAreStablePerAccountEpisodeAndKind() {
        val a = PiterfyMarkersModel.cacheName("konto|serwer", "ep1", "c")
        assertEquals(a, PiterfyMarkersModel.cacheName("konto|serwer", "ep1", "c"))
        assertTrue(a.endsWith("-c.json"))
        assertFalse(a == PiterfyMarkersModel.cacheName("konto|serwer", "ep1", "s"))
        assertFalse(a == PiterfyMarkersModel.cacheName("konto|serwer", "ep2", "c"))
        assertFalse(a == PiterfyMarkersModel.cacheName("inne|serwer", "ep1", "c"))
    }
}
