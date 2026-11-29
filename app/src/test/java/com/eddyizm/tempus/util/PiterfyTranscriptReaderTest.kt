package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyTranscriptModel.Outcome
import com.eddyizm.tempus.util.PiterfyTranscriptModel.Segment
import com.eddyizm.tempus.util.PiterfyTranscriptModel.Transcript
import com.eddyizm.tempus.util.PiterfyTranscriptReader.Paragraph
import com.eddyizm.tempus.util.PiterfyTranscriptTranslate.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyTranscriptReaderTest {
    private fun seg(startS: Double, endS: Double?, text: String, who: String? = null, src: Int = -1) =
        Segment((startS * 1000).toLong(), endS?.let { (it * 1000).toLong() }, text, who, src)

    private fun timed(vararg s: Segment) = Transcript("es", true, s.toList())
    private fun plain(vararg s: Segment) = Transcript("es", false, s.toList())

    // ── akapity ──

    @Test fun emptyTranscriptHasNoParagraphs() {
        assertTrue(PiterfyTranscriptReader.paragraphs(timed()).isEmpty())
    }

    @Test fun everySegmentLandsInExactlyOneParagraph() {
        val t = timed(
            seg(0.0, 2.0, "a", "Ana"), seg(2.0, 4.0, "b", "Ana"), seg(4.0, 6.0, "c", "Luis"),
            seg(20.0, 22.0, "d", "Luis"), seg(22.0, 24.0, "e", "Luis"))
        val ps = PiterfyTranscriptReader.paragraphs(t)
        assertEquals((0 until t.size).toList(), ps.flatMap { (it.first..it.last).toList() })
        for (i in 1 until ps.size) assertEquals(ps[i - 1].last + 1, ps[i].first)
    }

    @Test fun speakerChangeStartsNewParagraph() {
        val ps = PiterfyTranscriptReader.paragraphs(timed(
            seg(0.0, 2.0, "a", "Ana"), seg(2.0, 4.0, "b", "Ana"), seg(4.0, 6.0, "c", "Luis")))
        assertEquals(listOf(Paragraph(0, 1, "Ana", 0L), Paragraph(2, 2, "Luis", 4000L)), ps)
    }

    @Test fun missingSpeakerDoesNotBreakParagraph() {
        val ps = PiterfyTranscriptReader.paragraphs(timed(seg(0.0, 2.0, "a", "Ana"), seg(2.0, 4.0, "b", null)))
        assertEquals(1, ps.size)
    }

    @Test fun longPauseStartsNewParagraph() {
        val ps = PiterfyTranscriptReader.paragraphs(timed(seg(0.0, 2.0, "a"), seg(2.5, 4.0, "b"), seg(9.0, 10.0, "c")))
        assertEquals(listOf(0 to 1, 2 to 2), ps.map { it.first to it.last })
    }

    @Test fun pauseUsesEstimatedEndWhenSegmentHasNoEnd() {
        // 30 znaków ≈ 2 s mowy: kolejny segment 1 s po jego początku to nie jest pauza
        val text = "x".repeat(30)
        assertEquals(1, PiterfyTranscriptReader.paragraphs(timed(seg(0.0, null, text), seg(3.0, null, "b"))).size)
        assertEquals(2, PiterfyTranscriptReader.paragraphs(timed(seg(0.0, null, "ab"), seg(20.0, null, "b"))).size)
    }

    @Test fun capsParagraphLength() {
        val many = (0 until 20).map { seg(it.toDouble(), it + 1.0, "zdanie") }
        val ps = PiterfyTranscriptReader.paragraphs(timed(*many.toTypedArray()))
        assertTrue(ps.all { it.count <= PiterfyTranscriptReader.MAX_PARAGRAPH_SEGMENTS })
        val wide = (0 until 4).map { seg(it.toDouble(), it + 1.0, "y".repeat(400)) }
        assertTrue(PiterfyTranscriptReader.paragraphs(timed(*wide.toTypedArray())).size >= 2)
    }

    @Test fun untimedTextBreaksOnSentenceEndAfterSoftLimit() {
        val sentence = "Słowo ".repeat(30).trim() + "."     // ok. 180 znaków
        val t = plain(*(0 until 6).map { seg(0.0, null, sentence) }.toTypedArray())
        val ps = PiterfyTranscriptReader.paragraphs(t)
        assertTrue(ps.size > 1)
        assertTrue(ps.all { it.startMs == null })              // bez czasów brak znacznika czasu nad akapitem
    }

    @Test fun untimedShortTextIsOneParagraph() {
        assertEquals(1, PiterfyTranscriptReader.paragraphs(plain(seg(0.0, null, "a."), seg(0.0, null, "b."))).size)
    }

    @Test fun paragraphOfFindsContainingParagraph() {
        val ps = listOf(Paragraph(0, 2, null, 0), Paragraph(3, 3, null, 0), Paragraph(4, 9, null, 0))
        assertEquals(0, PiterfyTranscriptReader.paragraphOf(ps, 0))
        assertEquals(0, PiterfyTranscriptReader.paragraphOf(ps, 2))
        assertEquals(1, PiterfyTranscriptReader.paragraphOf(ps, 3))
        assertEquals(2, PiterfyTranscriptReader.paragraphOf(ps, 9))
        assertEquals(-1, PiterfyTranscriptReader.paragraphOf(ps, 10))
        assertEquals(-1, PiterfyTranscriptReader.paragraphOf(ps, -1))
        assertEquals(-1, PiterfyTranscriptReader.paragraphOf(emptyList(), 0))
    }

    // ── otwarcie w zadanym momencie ──

    @Test fun findsSegmentContainingTime() {
        val t = timed(seg(5.0, 9.0, "a"), seg(9.0, 15.0, "b"), seg(30.0, 40.0, "c"))
        assertEquals(0, PiterfyTranscriptReader.segmentForTime(t, 5_000))
        assertEquals(0, PiterfyTranscriptReader.segmentForTime(t, 8_999))
        assertEquals(1, PiterfyTranscriptReader.segmentForTime(t, 9_000))
        assertEquals(1, PiterfyTranscriptReader.segmentForTime(t, 20_000))     // luka między segmentami: ostatni, który się zaczął
        assertEquals(2, PiterfyTranscriptReader.segmentForTime(t, 3_600_000))  // za końcem: ostatni
    }

    @Test fun timeBeforeFirstSegmentOpensTheFirstOne() {
        val t = timed(seg(5.0, 9.0, "a"), seg(9.0, 15.0, "b"))
        assertEquals(0, PiterfyTranscriptReader.segmentForTime(t, 0))
        assertEquals(0, PiterfyTranscriptReader.segmentForTime(t, 4_999))
    }

    @Test fun noSegmentForUntimedEmptyOrMissingRequest() {
        assertEquals(-1, PiterfyTranscriptReader.segmentForTime(plain(seg(0.0, null, "a")), 10_000))
        assertEquals(-1, PiterfyTranscriptReader.segmentForTime(timed(), 10_000))
        assertEquals(-1, PiterfyTranscriptReader.segmentForTime(timed(seg(0.0, 1.0, "a")), -1))
        assertEquals("pf_open_at_ms", PiterfyTranscriptReader.ARG_OPEN_AT_MS)
    }

    // ── tekst akapitu ──

    @Test fun blockJoinsSegmentsAndKeepsRanges() {
        val b = PiterfyTranscriptReader.block(Paragraph(5, 7, null, null)) { listOf("Hola", "a todos", "amigos")[it - 5] }
        assertEquals("Hola a todos amigos", b.text)
        assertEquals(listOf(0, 5, 13), b.starts.toList())
        assertEquals(listOf(4, 12, 19), b.ends.toList())
    }

    @Test fun blockSkipsSegmentsWithoutText() {
        val b = PiterfyTranscriptReader.block(Paragraph(0, 2, null, null)) { if (it == 1) null else "tekst$it" }
        assertEquals("tekst0 tekst2", b.text)
        assertEquals(b.starts[1], b.ends[1])                   // pusty zakres dla segmentu bez tłumaczenia
        assertEquals("tekst2", b.text.substring(b.starts[2], b.ends[2]))
    }

    @Test fun segmentAtPicksSegmentUnderOffset() {
        val b = PiterfyTranscriptReader.block(Paragraph(0, 2, null, null)) { listOf("Hola", "a todos", "amigos")[it] }
        assertEquals(0, PiterfyTranscriptReader.segmentAt(b, 0))
        assertEquals(0, PiterfyTranscriptReader.segmentAt(b, 3))
        assertEquals(0, PiterfyTranscriptReader.segmentAt(b, 4))   // spacja między segmentami: poprzedni
        assertEquals(1, PiterfyTranscriptReader.segmentAt(b, 5))
        assertEquals(2, PiterfyTranscriptReader.segmentAt(b, 100)) // za końcem: ostatni
        assertEquals(0, PiterfyTranscriptReader.segmentAt(b, -3))
    }

    @Test fun segmentAtSkipsEmptyRanges() {
        val b = PiterfyTranscriptReader.block(Paragraph(0, 2, null, null)) { if (it == 0) null else "x$it" }
        assertEquals(1, PiterfyTranscriptReader.segmentAt(b, 0))
        assertEquals(-1, PiterfyTranscriptReader.segmentAt(PiterfyTranscriptReader.block(Paragraph(0, 0, null, null)) { null }, 0))
    }

    // ── tłumaczenie ──

    @Test fun parseKeepsServerSegmentIndex() {
        // pusty segment (indeks 1) znika, a segmenty z czasami są sortowane: tłumaczenie nadal trafia do właściwych
        val body = """{"v":1,"language":"es","timed":true,"segments":[
            {"s":10.0,"t":"drugi","who":null},{"s":5.0,"t":"   "},{"s":0.0,"t":"pierwszy"}]}"""
        val t = (PiterfyTranscriptModel.parse(200, body) as Outcome.Ready).transcript
        assertEquals(listOf("pierwszy", "drugi"), t.segments.map { it.text })
        assertEquals(listOf(2, 0), t.segments.map { it.src })
        val aligned = PiterfyTranscriptReader.alignTranslation(t, listOf(0 to "second", 2 to "first"))
        assertEquals(listOf("first", "second"), aligned)
    }

    @Test fun alignIgnoresUnknownIndicesAndBlankText() {
        val t = timed(seg(0.0, 1.0, "a", src = 0), seg(1.0, 2.0, "b", src = 1))
        val aligned = PiterfyTranscriptReader.alignTranslation(t, listOf(1 to "B", 7 to "?", 0 to "  "))
        assertEquals(listOf<String?>(null, "B"), aligned)
    }

    @Test fun alignFallsBackToPositionWhenSegmentsHaveNoSourceIndex() {
        val t = timed(seg(0.0, 1.0, "a"), seg(1.0, 2.0, "b"))
        assertEquals(listOf<String?>("A", "B"), PiterfyTranscriptReader.alignTranslation(t, listOf(0 to "A", 1 to "B", 5 to "x")))
    }

    @Test fun skipsTranslationForPolishEpisodes() {
        assertFalse(PiterfyTranscriptReader.needsTranslation("pl"))
        assertFalse(PiterfyTranscriptReader.needsTranslation("pl-PL"))
        assertFalse(PiterfyTranscriptReader.needsTranslation(" PL_pl "))
        assertTrue(PiterfyTranscriptReader.needsTranslation("es"))
        assertTrue(PiterfyTranscriptReader.needsTranslation("en-US"))
        assertTrue(PiterfyTranscriptReader.needsTranslation(null))
        assertTrue(PiterfyTranscriptReader.needsTranslation(""))
    }

    @Test fun pollDelaysGrowAndEventuallyStop() {
        val delays = (1..20).map { PiterfyTranscriptReader.pollDelayMs(it) }
        val finite = delays.filterNotNull()
        assertTrue(finite.isNotEmpty())
        assertEquals(finite.sorted(), finite)                  // nie maleją
        assertEquals(3_000L, PiterfyTranscriptReader.pollDelayMs(1))
        assertNull(delays.last())                              // po ok. 3 minutach użytkownik odświeża sam
        assertTrue(finite.sum() in 120_000L..240_000L)
        assertEquals(3_000L, PiterfyTranscriptReader.pollDelayMs(0))   // zły numer nie wyrzuca wyjątku
    }

    // ── odpowiedź tłumaczenia ──

    @Test fun parsesReadyTranslation() {
        val r = PiterfyTranscriptTranslate.parse(200, """{"lang":"pl","status":"ready","lines":[{"i":0,"text":" Cześć "},{"i":3,"text":"Dzięki"}]}""")
        assertTrue(r is Result.Ready)
        r as Result.Ready
        assertEquals("pl", r.lang)
        assertEquals(listOf(0 to "Cześć", 3 to "Dzięki"), r.lines)
    }

    @Test fun parsesPendingAndUnavailable() {
        assertTrue(PiterfyTranscriptTranslate.parse(200, """{"lang":"pl","status":"pending","lines":[]}""") is Result.Pending)
        assertTrue(PiterfyTranscriptTranslate.parse(202, "") is Result.Pending)
        assertTrue(PiterfyTranscriptTranslate.parse(200, """{"lang":"pl","status":"unavailable","lines":[]}""") is Result.Unavailable)
        assertTrue(PiterfyTranscriptTranslate.parse(404, "") is Result.Unavailable)
        assertTrue(PiterfyTranscriptTranslate.parse(501, "") is Result.Unavailable)
        assertTrue(PiterfyTranscriptTranslate.parse(503, "") is Result.Unavailable)
    }

    @Test fun readyWithoutLinesIsUnavailable() {
        assertTrue(PiterfyTranscriptTranslate.parse(200, """{"lang":"pl","status":"ready","lines":[]}""") is Result.Unavailable)
        assertTrue(PiterfyTranscriptTranslate.parse(200, """{"status":"ready","lines":[{"i":-1,"text":"x"},{"i":"a","text":"y"},{"i":2}]}""") is Result.Unavailable)
    }

    @Test fun brokenResponsesFailWithoutThrowing() {
        for (body in listOf("", "nie json", "[]", "{}", "{\"lines\":5}")) {
            val r = PiterfyTranscriptTranslate.parse(200, body)
            assertTrue("dla '$body' jest $r", r is Result.Failed)
        }
        val server = PiterfyTranscriptTranslate.parse(500, "")
        assertTrue(server is Result.Failed)
        assertEquals(500, (server as Result.Failed).httpStatus)
        assertTrue(PiterfyTranscriptTranslate.parse(401, null) is Result.Failed)
    }

    @Test fun missingStatusWithLinesIsReady() {
        val r = PiterfyTranscriptTranslate.parse(200, """{"lines":[{"i":1,"text":"Hej"}]}""")
        assertTrue(r is Result.Ready)
        assertEquals("pl", (r as Result.Ready).lang)           // brak pola lang: język docelowy
    }

    // ── ustawienia czytania ──

    @Test fun textSizeFollowsLyricSizeSteps() {
        val normal = PiterfyTranscriptReader.textSizeSp(PiterfyLyricsSync.DEFAULT_STEP, false)
        assertEquals(PiterfyTranscriptReader.BASE_SP, normal, 0.001f)
        assertTrue(PiterfyTranscriptReader.textSizeSp(PiterfyLyricsSync.maxStep(), false) > normal)
        assertTrue(PiterfyTranscriptReader.textSizeSp(0, false) < normal)
        assertTrue(PiterfyTranscriptReader.textSizeSp(2, true) > normal)               // telewizor czyta się z daleka
        assertTrue(PiterfyTranscriptReader.translationSizeSp(2, false) < normal)       // tłumaczenie mniejsze niż oryginał
    }

    @Test fun resumesFollowingLikeLyricsButNotWhileSearching() {
        val last = 1_000L
        assertFalse(PiterfyTranscriptReader.shouldResume(false, false, false, last, last + 3_999, false))
        assertTrue(PiterfyTranscriptReader.shouldResume(false, false, false, last, last + 4_000, false))
        assertFalse(PiterfyTranscriptReader.shouldResume(false, false, false, last, last + 8_999, true))   // TV: 9 s
        assertTrue(PiterfyTranscriptReader.shouldResume(false, false, false, last, last + 9_000, true))
        assertFalse(PiterfyTranscriptReader.shouldResume(false, true, false, last, last + 60_000, false))  // palec na liście
        assertFalse(PiterfyTranscriptReader.shouldResume(true, false, false, last, last + 60_000, false))  // już śledzi
        assertFalse(PiterfyTranscriptReader.shouldResume(false, false, true, last, last + 60_000, false))  // trwa szukanie
        assertFalse(PiterfyTranscriptReader.shouldResume(false, false, false, 0, 60_000, false))           // brak ruchu
    }

    @Test fun captionShowsSpeakerAndTime() {
        assertEquals("Ana · 1:05", PiterfyTranscriptReader.caption(Paragraph(0, 1, "Ana", 65_000), true))
        assertEquals("1:05", PiterfyTranscriptReader.caption(Paragraph(0, 1, "Ana", 65_000), false))
        assertEquals("Ana", PiterfyTranscriptReader.caption(Paragraph(0, 1, "Ana", null), true))
        assertNull(PiterfyTranscriptReader.caption(Paragraph(0, 1, null, null), true))
    }

    @Test fun speakerIsShownOnlyWhenItChanges() {
        val ps = listOf(Paragraph(0, 1, "Ana", 0), Paragraph(2, 2, "Ana", 9), Paragraph(3, 3, "Luis", 20), Paragraph(4, 4, null, 30))
        assertTrue(PiterfyTranscriptReader.showWho(ps, 0))
        assertFalse(PiterfyTranscriptReader.showWho(ps, 1))
        assertTrue(PiterfyTranscriptReader.showWho(ps, 2))
        assertFalse(PiterfyTranscriptReader.showWho(ps, 3))
    }
}
