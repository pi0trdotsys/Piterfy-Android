package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Filter
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Order
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Progress
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Row
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Stub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyPodcastLibraryTest {
    private val day = 24L * 3600L * 1000L
    private val now = 100 * day

    private fun row(
        id: String, ageDays: Double = 1.0, progress: Progress = Progress.NONE, downloaded: Boolean = false,
        chapters: Boolean? = null, transcript: Boolean? = null, title: String = id, durationSec: Int = 3600,
    ) = Row(id, title, now - (ageDays * day).toLong(), durationSec, downloaded, progress, chapters, transcript)

    private val half = Progress(1_800_000, 3_600_000, false)
    private val done = Progress(3_590_000, 3_600_000, true)

    // ── postęp ──

    @Test fun fractionIsPositionOverDuration() {
        assertEquals(0.5f, PiterfyPodcastLibrary.fraction(half), 0.001f)
    }

    @Test fun completedIsFullAndNoPositionIsZero() {
        assertEquals(1f, PiterfyPodcastLibrary.fraction(done), 0f)
        assertEquals(0f, PiterfyPodcastLibrary.fraction(Progress.NONE), 0f)
    }

    @Test fun unknownDurationFallsBackToTheRowLength() {
        val p = Progress(900_000, 0, false)
        assertEquals(0.25f, PiterfyPodcastLibrary.fraction(p, 3600), 0.001f)
        assertEquals(0f, PiterfyPodcastLibrary.fraction(p, 0), 0f)
    }

    @Test fun fractionNeverExceedsOne() {
        assertEquals(1f, PiterfyPodcastLibrary.fraction(Progress(5_000_000, 3_600_000, false)), 0f)
    }

    @Test fun barShowsOnlyForStartedUnfinishedEpisodes() {
        assertFalse(PiterfyPodcastLibrary.inProgress(Progress.NONE))
        assertFalse(PiterfyPodcastLibrary.inProgress(Progress(4_000, 3_600_000, false)))      // przypadkowe dotknięcie
        assertTrue(PiterfyPodcastLibrary.inProgress(half))
        assertFalse(PiterfyPodcastLibrary.inProgress(done))
    }

    @Test fun remainingMinutesRoundsUpAndIsNullWhenNotInProgress() {
        assertEquals(30, PiterfyPodcastLibrary.remainingMinutes(half))
        assertEquals(31, PiterfyPodcastLibrary.remainingMinutes(Progress(1_790_000, 3_600_000, false)))
        assertNull(PiterfyPodcastLibrary.remainingMinutes(done))
        assertNull(PiterfyPodcastLibrary.remainingMinutes(Progress.NONE))
        assertNull(PiterfyPodcastLibrary.remainingMinutes(Progress(60_000, 0, false)))
    }

    // ── nowe i nieodsłuchane ──

    @Test fun unplayedMeansNotCompleted() {
        assertTrue(PiterfyPodcastLibrary.isUnplayed(row("a")))
        assertTrue(PiterfyPodcastLibrary.isUnplayed(row("a", progress = half)))
        assertFalse(PiterfyPodcastLibrary.isUnplayed(row("a", progress = done)))
    }

    @Test fun newMeansRecentAndNeverStarted() {
        assertTrue(PiterfyPodcastLibrary.isNew(row("a", ageDays = 2.0), now))
        assertFalse(PiterfyPodcastLibrary.isNew(row("a", ageDays = 9.0), now))                 // za stary
        assertFalse(PiterfyPodcastLibrary.isNew(row("a", ageDays = 1.0, progress = half), now))   // zaczęty
        assertFalse(PiterfyPodcastLibrary.isNew(row("a", ageDays = 1.0, progress = done), now))
        assertFalse(PiterfyPodcastLibrary.isNew(Row("a", "a", 0, 60, false, Progress.NONE), now))  // bez daty
        assertFalse(PiterfyPodcastLibrary.isNew(Row("a", "a", now + day, 60, false, Progress.NONE), now))   // data z przyszłości
    }

    @Test fun countsAreConsistent() {
        val rows = listOf(row("a", 1.0), row("b", 20.0), row("c", 2.0, done), row("d", 3.0, half))
        assertEquals(3, PiterfyPodcastLibrary.unplayedCount(rows))
        assertEquals(1, PiterfyPodcastLibrary.newCount(rows, now))        // tylko „a”: „d” zaczęty, „c” ukończony, „b” stary
    }

    // ── filtry ──

    @Test fun filtersSelectTheRightRows() {
        val rows = listOf(
            row("a", progress = done, downloaded = true, chapters = true),
            row("b", downloaded = true, transcript = true),
            row("c", chapters = false, transcript = false),
        )
        fun ids(f: Filter) = PiterfyPodcastLibrary.apply(rows, f, Order.NEWEST).map { it.id }.sorted()
        assertEquals(listOf("a", "b", "c"), ids(Filter.ALL))
        assertEquals(listOf("b", "c"), ids(Filter.UNPLAYED))
        assertEquals(listOf("a", "b"), ids(Filter.DOWNLOADED))
        assertEquals(listOf("a"), ids(Filter.CHAPTERS))
        assertEquals(listOf("b"), ids(Filter.TRANSCRIPT))
    }

    @Test fun unknownChaptersAndTranscriptsNeverMatch() {
        assertFalse(PiterfyPodcastLibrary.matches(row("a"), Filter.CHAPTERS))
        assertFalse(PiterfyPodcastLibrary.matches(row("a"), Filter.TRANSCRIPT))
    }

    @Test fun filterAndOrderKeysRoundTripWithSafeDefaults() {
        for (f in Filter.values()) assertEquals(f, Filter.of(f.key))
        for (o in Order.values()) assertEquals(o, Order.of(o.key))
        assertEquals(Filter.ALL, Filter.of(null))
        assertEquals(Filter.ALL, Filter.of("zlamane"))
        assertEquals(Order.NEWEST, Order.of("???"))
    }

    // ── sortowanie ──

    @Test fun newestFirstAndOldestFirst() {
        val rows = listOf(row("stary", 30.0), row("nowy", 1.0), row("sredni", 10.0))
        assertEquals(listOf("nowy", "sredni", "stary"), PiterfyPodcastLibrary.sort(rows, Order.NEWEST).map { it.id })
        assertEquals(listOf("stary", "sredni", "nowy"), PiterfyPodcastLibrary.sort(rows, Order.OLDEST).map { it.id })
    }

    @Test fun tiesAreBrokenByTitleAndUndatedGoLast() {
        val t = now - day
        val rows = listOf(Row("b", "Beta", t, 60, false, Progress.NONE), Row("a", "alfa", t, 60, false, Progress.NONE),
            Row("x", "Bez daty", 0, 60, false, Progress.NONE))
        assertEquals(listOf("a", "b", "x"), PiterfyPodcastLibrary.sort(rows, Order.NEWEST).map { it.id })
        assertEquals(listOf("a", "b", "x"), PiterfyPodcastLibrary.sort(rows, Order.OLDEST).map { it.id })
    }

    // ── „Odtwórz” ──

    @Test fun playNextPrefersTheEpisodeInProgress() {
        val rows = listOf(row("stary", 30.0), row("zaczety", 10.0, half), row("nowy", 1.0))
        assertEquals("zaczety", PiterfyPodcastLibrary.playNext(rows)?.id)
    }

    @Test fun playNextTakesTheOldestUnplayedForSeries() {
        val rows = listOf(row("c", 1.0), row("a", 30.0), row("b", 10.0, done))
        assertEquals("a", PiterfyPodcastLibrary.playNext(rows)?.id)
    }

    @Test fun playNextFallsBackToTheNewestWhenAllPlayed() {
        val rows = listOf(row("a", 30.0, done), row("b", 1.0, done))
        assertEquals("b", PiterfyPodcastLibrary.playNext(rows)?.id)
        assertNull(PiterfyPodcastLibrary.playNext(emptyList()))
    }

    // ── indeks i znaczki ──

    @Test fun badgeCountsUnplayedAndFreshFromTheLibrary() {
        val stubs = listOf(Stub("a", now - day, 3600), Stub("b", now - 20 * day, 3600), Stub("c", now - 2 * day, 3600), Stub("d", now - day, 3600))
        val state = mapOf("c" to done, "d" to half)
        val badge = PiterfyPodcastLibrary.badge(stubs, { state[it] ?: Progress.NONE }, now)
        assertEquals(3, badge.unplayed)      // a, b, d
        assertEquals(1, badge.fresh)         // a (d zaczęty, b stary, c ukończony)
    }

    @Test fun badgeTextCapsAtNinetyNinePlus() {
        assertEquals("", PiterfyPodcastLibrary.badgeText(0))
        assertEquals("", PiterfyPodcastLibrary.badgeText(-3))
        assertEquals("7", PiterfyPodcastLibrary.badgeText(7))
        assertEquals("99", PiterfyPodcastLibrary.badgeText(99))
        assertEquals("99+", PiterfyPodcastLibrary.badgeText(100))
    }

    @Test fun indexGoesStaleAfterTheTtlOrWhenTheClockMovedBack() {
        val index = PiterfyPodcastLibrary.ShowIndex(now, emptyList())
        assertFalse(PiterfyPodcastLibrary.indexStale(index, now + 1000))
        assertTrue(PiterfyPodcastLibrary.indexStale(index, now + PiterfyPodcastLibrary.INDEX_TTL_MS + 1))
        assertTrue(PiterfyPodcastLibrary.indexStale(index, now - 1000))
        assertTrue(PiterfyPodcastLibrary.indexStale(null, now))
    }

    @Test fun indexSurvivesEncodingAndDecodingAndBadJsonIsEmpty() {
        val map = mapOf("show1" to PiterfyPodcastLibrary.ShowIndex(now, listOf(Stub("e1", now - day, 1800), Stub("e2", now - 2 * day, 2400))))
        val back = PiterfyPodcastLibrary.decodeIndex(PiterfyPodcastLibrary.encodeIndex(map))
        assertEquals(map, back)
        assertTrue(PiterfyPodcastLibrary.decodeIndex(null).isEmpty())
        assertTrue(PiterfyPodcastLibrary.decodeIndex("").isEmpty())
        assertTrue(PiterfyPodcastLibrary.decodeIndex("{zepsute").isEmpty())
    }

    // ── wiedza o rozdziałach i transkrypcji ──

    @Test fun flagsDistinguishUnknownFromNo() {
        var flags = 0
        assertNull(PiterfyPodcastLibrary.chaptersKnown(flags))
        assertNull(PiterfyPodcastLibrary.transcriptKnown(flags))
        flags = PiterfyPodcastLibrary.withChapters(flags, true)
        assertEquals(true, PiterfyPodcastLibrary.chaptersKnown(flags))
        assertNull(PiterfyPodcastLibrary.transcriptKnown(flags))
        flags = PiterfyPodcastLibrary.withTranscript(flags, false)
        assertEquals(false, PiterfyPodcastLibrary.transcriptKnown(flags))
        assertEquals(true, PiterfyPodcastLibrary.chaptersKnown(flags))
        flags = PiterfyPodcastLibrary.withChapters(flags, false)          // późniejsze sprawdzenie może zmienić odpowiedź
        assertEquals(false, PiterfyPodcastLibrary.chaptersKnown(flags))
    }

    @Test fun probeListContainsOnlyUncheckedNewestFirstWithinTheLimit() {
        val rows = listOf(row("a", 30.0, chapters = true), row("b", 10.0), row("c", 1.0), row("d", 5.0, chapters = false))
        assertEquals(listOf("c", "b"), PiterfyPodcastLibrary.toProbe(rows, Filter.CHAPTERS, 5).map { it.id })
        assertEquals(listOf("c"), PiterfyPodcastLibrary.toProbe(rows, Filter.CHAPTERS, 1).map { it.id })
        assertTrue(PiterfyPodcastLibrary.toProbe(rows, Filter.UNPLAYED, 5).isEmpty())
    }

    // ── opis odcinka ──

    @Test fun descriptionDropsTagsKeepsParagraphsAndDecodesEntities() {
        val html = "<p>Pierwszy akapit &amp; więcej.</p><p>Drugi: <a href=\"https://x.pl\">link</a><br/>nowa linia</p>"
        assertEquals("Pierwszy akapit & więcej.\nDrugi: link\nnowa linia", PiterfyPodcastLibrary.plainDescription(html))
    }

    @Test fun descriptionRemovesScriptsAndStylesWithTheirContent() {
        val html = "Tekst<script>alert('x')</script> dalej<style>p{color:red}</style> koniec"
        assertEquals("Tekst dalej koniec", PiterfyPodcastLibrary.plainDescription(html))
    }

    @Test fun plainTextPassesThroughAndEmptyBecomesNull() {
        assertEquals("Zwykły opis\n\nz akapitem", PiterfyPodcastLibrary.plainDescription("Zwykły opis\n\n\n\n\nz akapitem"))
        assertNull(PiterfyPodcastLibrary.plainDescription(null))
        assertNull(PiterfyPodcastLibrary.plainDescription("   "))
        assertNull(PiterfyPodcastLibrary.plainDescription("<p> </p>"))
    }

    @Test fun shortenCutsOnAWordBoundaryAndAddsAnEllipsis() {
        assertEquals("Ala ma kota", PiterfyPodcastLibrary.shorten("Ala ma kota", 40))
        assertEquals("Ala ma…", PiterfyPodcastLibrary.shorten("Ala ma kota i psa", 8))
        assertTrue(PiterfyPodcastLibrary.shorten("a".repeat(100), 20).length <= 21)
    }

    // ── wiek (dziś / wczoraj) ──

    @Test fun ageBucketsRelativeToTheStartOfToday() {
        val start = 100 * day
        val clock = start + 5 * 3600_000L
        assertEquals(PiterfyPodcastLibrary.Age.TODAY, PiterfyPodcastLibrary.ageOf(start + 3600_000L, clock, start))
        assertEquals(PiterfyPodcastLibrary.Age.YESTERDAY, PiterfyPodcastLibrary.ageOf(start - 3600_000L, clock, start))
        assertEquals(PiterfyPodcastLibrary.Age.THIS_WEEK, PiterfyPodcastLibrary.ageOf(start - 3 * day, clock, start))
        assertEquals(PiterfyPodcastLibrary.Age.OLDER, PiterfyPodcastLibrary.ageOf(start - 30 * day, clock, start))
        assertEquals(PiterfyPodcastLibrary.Age.UNKNOWN, PiterfyPodcastLibrary.ageOf(0, clock, start))
    }
}
