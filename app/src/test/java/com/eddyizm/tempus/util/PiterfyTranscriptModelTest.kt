package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyTranscriptModel.Outcome
import com.eddyizm.tempus.util.PiterfyTranscriptModel.Segment
import com.eddyizm.tempus.util.PiterfyTranscriptModel.Transcript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyTranscriptModelTest {
    private fun ready(code: Int, body: String): Transcript {
        val outcome = PiterfyTranscriptModel.parse(code, body)
        assertTrue("oczekiwano Ready, jest $outcome", outcome is Outcome.Ready)
        return (outcome as Outcome.Ready).transcript
    }

    private val timedBody = """{"v":1,"id":"e1","language":"es","source":"rss","type":"text/vtt","timed":true,"segments":[
        {"s":0.0,"e":4.2,"t":"Hola a todos","who":"Pau"},
        {"s":4.2,"e":9.0,"t":"Bienvenidos  al\npodcast","who":"Pau"},
        {"s":9.5,"e":null,"t":"Gracias por invitarme","who":"Luis"}]}"""

    // ── parse ──

    @Test fun parsesTimedTranscript() {
        val t = ready(200, timedBody)
        assertTrue(t.timed)
        assertEquals("es", t.language)
        assertEquals(3, t.size)
        assertEquals(Segment(0L, 4200L, "Hola a todos", "Pau", 0), t.segments[0])   // src = numer w odpowiedzi serwera
        assertEquals("Bienvenidos al podcast", t.segments[1].text)     // białe znaki zlane w jedną spację
        assertNull(t.segments[2].endMs)
        assertEquals(9500L, t.segments[2].startMs)
    }

    @Test fun parsesUntimedTranscriptWithoutPositions() {
        val t = ready(200, """{"v":1,"timed":false,"segments":[{"t":"Pierwszy akapit."},{"t":"Drugi akapit."}]}""")
        assertFalse(t.timed)
        assertEquals(listOf(0L, 0L), t.segments.map { it.startMs })
        assertEquals(-1, PiterfyTranscriptModel.activeIndex(t, 5_000L))
        assertNull(PiterfyTranscriptModel.seekTarget(t, 0))
    }

    @Test fun timedFlagIsInferredFromTimestampsWhenMissing() {
        assertTrue(ready(200, """{"v":1,"segments":[{"s":1,"t":"a"},{"s":2,"t":"b"}]}""").timed)
        assertFalse(ready(200, """{"v":1,"segments":[{"s":1,"t":"a"},{"t":"b"}]}""").timed)
    }

    @Test fun timedSegmentsAreSortedAndFilled() {
        val t = ready(200, """{"v":1,"timed":true,"segments":[{"s":10,"t":"c"},{"s":2,"t":"a"},{"t":"a2"},{"s":5,"t":"b"}]}""")
        // „a2” bez znacznika dziedziczy początek poprzedniego (2 s → w odpowiedzi poprzednie to 2); porządek stabilny
        assertEquals(listOf("a", "a2", "b", "c"), t.segments.map { it.text })
        assertEquals(listOf(2000L, 2000L, 5000L, 10000L), t.segments.map { it.startMs })
    }

    @Test fun endBeforeStartIsDropped() {
        val t = ready(200, """{"v":1,"timed":true,"segments":[{"s":10,"e":5,"t":"x"}]}""")
        assertNull(t.segments[0].endMs)
    }

    @Test fun emptyOrGarbageSegmentsAreSkipped() {
        val t = ready(200, """{"v":1,"timed":true,"segments":[{"s":1,"t":"   "},{"s":2},"x",null,{"s":3,"t":"ok","who":"  "}]}""")
        assertEquals(1, t.size)
        assertNull(t.segments[0].who)
    }

    @Test fun badResponsesNeverThrow() {
        assertTrue(PiterfyTranscriptModel.parse(404, "") is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(500, timedBody) is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(202, """{"pending":true}""") is Outcome.Pending)
        assertTrue(PiterfyTranscriptModel.parse(200, "nie json") is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(200, null) is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(200, "[]") is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(200, """{"v":2,"segments":[{"s":1,"t":"a"}]}""") is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(200, """{"v":1,"segments":[]}""") is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(200, """{"v":1}""") is Outcome.Missing)
        assertTrue(PiterfyTranscriptModel.parse(200, """{"v":1,"segments":"zle"}""") is Outcome.Missing)
    }

    @Test fun longTextAndSegmentCountAreCapped() {
        val long = "a".repeat(PiterfyTranscriptModel.MAX_SEGMENT_CHARS + 500)
        assertEquals(PiterfyTranscriptModel.MAX_SEGMENT_CHARS, ready(200, """{"v":1,"timed":false,"segments":[{"t":"$long"}]}""").segments[0].text.length)
        val many = (0 until PiterfyTranscriptModel.MAX_SEGMENTS + 10).joinToString(",") { """{"s":$it,"t":"x"}""" }
        assertEquals(PiterfyTranscriptModel.MAX_SEGMENTS, ready(200, """{"v":1,"timed":true,"segments":[$many]}""").size)
    }

    // ── aktywny segment ──

    @Test fun activeIndexFindsTheLastStartedSegment() {
        val t = ready(200, timedBody)
        assertEquals(-1, PiterfyTranscriptModel.activeIndex(t, -1L))                         // przed początkiem
        assertEquals(0, PiterfyTranscriptModel.activeIndex(t, 0L))
        assertEquals(0, PiterfyTranscriptModel.activeIndex(t, 4_199L))
        assertEquals(1, PiterfyTranscriptModel.activeIndex(t, 4_200L))
        assertEquals(1, PiterfyTranscriptModel.activeIndex(t, 9_499L))
        assertEquals(2, PiterfyTranscriptModel.activeIndex(t, 9_500L))
        assertEquals(2, PiterfyTranscriptModel.activeIndex(t, 3_600_000L))                 // po ostatnim zostaje ostatni
    }

    @Test fun activeIndexBeforeFirstSegmentIsMinusOne() {
        val t = ready(200, """{"v":1,"timed":true,"segments":[{"s":5,"t":"a"},{"s":9,"t":"b"}]}""")
        assertEquals(-1, PiterfyTranscriptModel.activeIndex(t, 1_000L))
        assertEquals(0, PiterfyTranscriptModel.activeIndex(t, 1_000L, offsetMs = 4_000L))   // podświetl chwilę wcześniej
    }

    @Test fun activeIndexIsFastOnLongTranscripts() {
        val segments = (0 until 15_000).map { Segment(it * 1000L, null, "t$it", null) }
        val t = Transcript("en", true, segments)
        assertEquals(7_321, PiterfyTranscriptModel.activeIndex(t, 7_321_400L))
        assertEquals(14_999, PiterfyTranscriptModel.activeIndex(t, 99_999_999L))
    }

    @Test fun seekTargetIsTheSegmentStart() {
        val t = ready(200, timedBody)
        assertEquals(4200L, PiterfyTranscriptModel.seekTarget(t, 1))
        assertNull(PiterfyTranscriptModel.seekTarget(t, 9))
    }

    @Test fun speakerIsShownOnlyWhenItChanges() {
        val t = ready(200, timedBody)
        assertTrue(PiterfyTranscriptModel.showSpeaker(t.segments, 0))
        assertFalse(PiterfyTranscriptModel.showSpeaker(t.segments, 1))
        assertTrue(PiterfyTranscriptModel.showSpeaker(t.segments, 2))
        assertFalse(PiterfyTranscriptModel.showSpeaker(listOf(Segment(0, null, "x", null)), 0))
    }

    // ── szukanie ──

    @Test fun foldIgnoresCaseDiacriticsAndPunctuation() {
        assertEquals("lodz zolc", PiterfyTranscriptModel.fold("Łódź, żółć!").text)
        assertEquals("cafe nino", PiterfyTranscriptModel.fold("Café — Niño").text)
        assertEquals("strasse", PiterfyTranscriptModel.fold("Straße").text)
        assertEquals("a b", PiterfyTranscriptModel.fold("a ,  b").text)
    }

    @Test fun foldKeepsNonLatinLetters() {
        assertEquals("你好 世界", PiterfyTranscriptModel.fold("你好，世界").text)
        assertEquals("αλφα", PiterfyTranscriptModel.fold("Άλφα").text)
    }

    @Test fun matchRangesPointIntoTheOriginalText() {
        val text = "Wczoraj byłem w Łodzi, a potem w łodzi motorowej."
        val ranges = PiterfyTranscriptModel.matchRanges(text, "lodzi")
        assertEquals(2, ranges.size)
        assertEquals("Łodzi", text.substring(ranges[0].first, ranges[0].last + 1))
        assertEquals("łodzi", text.substring(ranges[1].first, ranges[1].last + 1))
    }

    @Test fun matchRangesHandlePhrasesAcrossPunctuation() {
        val text = "Hola, a todos; hola a todos."
        val ranges = PiterfyTranscriptModel.matchRanges(text, "HOLA A todos")
        assertEquals(2, ranges.size)
        assertEquals("Hola, a todos", text.substring(ranges[0].first, ranges[0].last + 1))
    }

    @Test fun matchRangesSurviveExpandingLetters() {
        val text = "Die Straße ist lang"
        val range = PiterfyTranscriptModel.matchRanges(text, "strasse").single()
        assertEquals("Straße", text.substring(range.first, range.last + 1))
    }

    @Test fun tooShortOrEmptyQueriesMatchNothing() {
        assertTrue(PiterfyTranscriptModel.matchRanges("abc", "").isEmpty())
        assertTrue(PiterfyTranscriptModel.matchRanges("abc", "a").isEmpty())
        assertTrue(PiterfyTranscriptModel.matchRanges("abc", "  ,, ").isEmpty())
        assertEquals("", PiterfyTranscriptModel.foldQuery(" x "))
    }

    @Test fun matchRangesAreCapped() {
        assertEquals(5, PiterfyTranscriptModel.matchRanges("ab ".repeat(50), "ab", max = 5).size)
    }

    @Test fun matchingSegmentsListsSegmentNumbers() {
        val t = ready(200, timedBody)
        assertEquals(listOf(1), PiterfyTranscriptModel.matchingSegments(t, "POD"))
        assertEquals(listOf(1), PiterfyTranscriptModel.matchingSegments(t, "bienvenidos"))
        assertEquals(listOf(2), PiterfyTranscriptModel.matchingSegments(t, "invitárme"))     // z akcentem w zapytaniu
        assertTrue(PiterfyTranscriptModel.matchingSegments(t, "x").isEmpty())
    }

    @Test fun firstMatchFromStartsAtTheActiveSegment() {
        assertEquals(1, PiterfyTranscriptModel.firstMatchFrom(listOf(2, 5, 9), 3))
        assertEquals(0, PiterfyTranscriptModel.firstMatchFrom(listOf(2, 5, 9), 2))
        assertEquals(0, PiterfyTranscriptModel.firstMatchFrom(listOf(2, 5, 9), 20))       // za ostatnim: od początku
        assertEquals(0, PiterfyTranscriptModel.firstMatchFrom(listOf(2, 5, 9), -1))
        assertEquals(-1, PiterfyTranscriptModel.firstMatchFrom(emptyList(), 3))
    }

    @Test fun stepMatchWrapsAround() {
        assertEquals(1, PiterfyTranscriptModel.stepMatch(3, 0, true))
        assertEquals(0, PiterfyTranscriptModel.stepMatch(3, 2, true))
        assertEquals(2, PiterfyTranscriptModel.stepMatch(3, 0, false))
        assertEquals(0, PiterfyTranscriptModel.stepMatch(3, -1, true))
        assertEquals(2, PiterfyTranscriptModel.stepMatch(3, -1, false))
        assertEquals(-1, PiterfyTranscriptModel.stepMatch(0, 0, true))
    }

    // ── wyniki szukania globalnego ──

    @Test fun parsesSearchResults() {
        val hits = PiterfyTranscriptModel.parseSearch(200, """{"v":1,"results":[
            {"id":"a1","title":"Odcinek 12","show":"Easy Spanish","s":125.4,"snippet":"…el   perfeccionismo…"},
            {"id":"a2","title":"Bez czasu","show":"Futura","s":null,"snippet":"tekst"},
            {"title":"bez id"},
            {"id":"  ","title":"puste id"}]}""")
        assertEquals(2, hits.size)
        assertEquals(PiterfyTranscriptModel.Hit("a1", "Odcinek 12", "Easy Spanish", 125400L, "…el perfeccionismo…"), hits[0])
        assertNull(hits[1].startMs)
    }

    @Test fun searchGarbageGivesNoHits() {
        assertTrue(PiterfyTranscriptModel.parseSearch(500, "{}").isEmpty())
        assertTrue(PiterfyTranscriptModel.parseSearch(200, "xx").isEmpty())
        assertTrue(PiterfyTranscriptModel.parseSearch(200, """{"v":3,"results":[{"id":"a"}]}""").isEmpty())
        assertTrue(PiterfyTranscriptModel.parseSearch(200, """{"v":1}""").isEmpty())
        val many = (0 until 80).joinToString(",") { """{"id":"i$it"}""" }
        assertEquals(PiterfyTranscriptModel.MAX_HITS, PiterfyTranscriptModel.parseSearch(200, """{"v":1,"results":[$many]}""").size)
    }

    // ── drobiazgi ──

    @Test fun formatsTimes() {
        assertEquals("0:00", PiterfyTranscriptModel.formatTime(0))
        assertEquals("3:07", PiterfyTranscriptModel.formatTime(187_900))
        assertEquals("1:02:03", PiterfyTranscriptModel.formatTime(3_723_000))
        assertEquals("0:00", PiterfyTranscriptModel.formatTime(-50))
    }

    @Test fun cacheNamesAreStableAndHideTheIds() {
        val a = PiterfyTranscriptModel.cacheName("srv|piotr", "song/1")
        assertEquals(a, PiterfyTranscriptModel.cacheName("srv|piotr", "song/1"))
        assertTrue(a.endsWith(".json"))
        assertFalse(a.contains("piotr"))
        assertFalse(a.contains("song"))
        assertTrue(a != PiterfyTranscriptModel.cacheName("srv|ktos", "song/1"))
        assertTrue(a != PiterfyTranscriptModel.cacheName("srv|piotr", "song/2"))
    }

    @Test fun evictsTheOldestFiles() {
        val files = mapOf("a" to 5L, "b" to 1L, "c" to 9L, "d" to 3L)
        assertEquals(listOf("b", "d"), PiterfyTranscriptModel.evict(files, 2))
        assertTrue(PiterfyTranscriptModel.evict(files, 4).isEmpty())
        assertTrue(PiterfyTranscriptModel.evict(emptyMap(), 3).isEmpty())
        assertNotNull(PiterfyTranscriptModel.evict(files, 0))
    }
}
