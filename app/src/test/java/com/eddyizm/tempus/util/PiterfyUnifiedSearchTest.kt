package com.eddyizm.tempus.util

import com.eddyizm.tempus.subsonic.models.AlbumID3
import com.eddyizm.tempus.subsonic.models.ArtistID3
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.PiterfyUnifiedSearch.Source
import com.eddyizm.tempus.util.PiterfyUnifiedSearch.WordField
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyUnifiedSearchTest {
    private fun song(id: String, title: String, artist: String = "", album: String = "", albumId: String? = null, genre: String? = null, path: String? = null) =
        Child(id = id, title = title, artist = artist, album = album, albumId = albumId, genre = genre, path = path)

    private fun episode(id: String, title: String, show: String, showId: String?) =
        song(id, title, artist = show, album = show, albumId = showId, genre = "Podcast", path = "Podcasty/$show/$title.mp3")

    private fun word(id: String, word: String, translation: String = "", sentence: String = "", dueMs: Long? = null, addedMs: Long? = null) =
        PiterfyLangModel.Item(id, word, translation, sentence, "es", "Odcinek $id", 0L, addedMs, dueMs, 0.0, 2.5, 0)

    private fun hit(id: String, snippet: String = "tekst") = PiterfyTranscriptModel.Hit(id, "Tytuł $id", "Audycja", 1000L, snippet)

    // ── podział biblioteki i podcastów ─────────────────────────────────────────────────────────────────────────────────────

    @Test fun songsSplitIntoMusicAndEpisodesByGenreOrFolder() {
        val split = PiterfyUnifiedSearch.splitSongs(listOf(
            song("m1", "Piosenka", genre = "Rock"),
            episode("e1", "Odcinek 1", "Raport", "a1"),
            song("e2", "Bez gatunku", path = "Podcasty/Raport/x.mp3"),
            song("m2", "Podcast Rock", genre = "Rock", path = "Artist/Podcast Rock.mp3"),
        ))
        assertEquals(listOf("m1", "m2"), split.music.map { it.id })
        assertEquals(listOf("e1", "e2"), split.episodes.map { it.id })
    }

    @Test fun nullSongsGiveEmptySplit() {
        val split = PiterfyUnifiedSearch.splitSongs(null)
        assertTrue(split.music.isEmpty() && split.episodes.isEmpty())
    }

    @Test fun showsAreSeparatedFromMusicAlbums() {
        val episodes = listOf(episode("e1", "Odcinek", "Raport o stanie świata", "show1"))
        val split = PiterfyUnifiedSearch.splitAlbums(listOf(
            AlbumID3(id = "al1", name = "Album muzyczny"),
            AlbumID3(id = "show1", name = "Raport o stanie świata"),
            AlbumID3(id = "show2", name = "Inna audycja", genre = "Podcast"),
        ), episodes)
        assertEquals(listOf("al1"), split.music.map { it.id })
        assertEquals(listOf("show1", "show2"), split.shows.map { it.id })
    }

    @Test fun showMissingFromAlbumsIsAddedFromItsEpisode() {
        val episodes = listOf(episode("e1", "Odcinek", "Raport", "show1"), episode("e2", "Drugi", "Raport", "show1"))
        val split = PiterfyUnifiedSearch.splitAlbums(emptyList(), episodes)
        assertEquals(1, split.shows.size)
        assertEquals("show1", split.shows[0].id)
        assertEquals("Raport", split.shows[0].name)
    }

    @Test fun episodeWithoutAlbumIdAddsNoShow() {
        val split = PiterfyUnifiedSearch.splitAlbums(null, listOf(episode("e1", "Odcinek", "Raport", null)))
        assertTrue(split.shows.isEmpty())
    }

    @Test fun artistsNamedLikeShowsAreDropped() {
        val shows = listOf(AlbumID3(id = "s", name = "Raport o stanie świata", artist = "Raport o stanie świata"))
        val artists = listOf(ArtistID3(id = "1", name = "RAPORT o stanie swiata"), ArtistID3(id = "2", name = "Kasia Kowalska"))
        assertEquals(listOf("2"), PiterfyUnifiedSearch.withoutShowArtists(artists, shows).map { it.id })
        assertEquals(2, PiterfyUnifiedSearch.withoutShowArtists(artists, emptyList()).size)
    }

    // ── pobrane (offline) ────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun localMatchNeedsEveryWordAndIgnoresCaseAndDiacritics() {
        val songs = listOf(
            song("1", "Łódź kaliska", artist = "Zespół"),
            song("2", "Inny", artist = "Łódź", album = "Kaliska"),
            song("3", "Nic wspólnego"),
        )
        assertEquals(listOf("1", "2"), PiterfyUnifiedSearch.matchLocal(songs, "LODZ kalis").map { it.id })
    }

    @Test fun localTitleMatchComesBeforeArtistOrAlbumMatch() {
        val songs = listOf(song("a", "Coś", artist = "Dżem"), song("b", "Dżem w tytule"))
        assertEquals(listOf("b", "a"), PiterfyUnifiedSearch.matchLocal(songs, "dzem").map { it.id })
    }

    @Test fun localMatchRespectsLimitAndShortQuery() {
        val songs = (1..10).map { song("$it", "Utwór $it") }
        assertEquals(3, PiterfyUnifiedSearch.matchLocal(songs, "utwor", 3).size)
        assertTrue(PiterfyUnifiedSearch.matchLocal(songs, "u").isEmpty())
        assertTrue(PiterfyUnifiedSearch.matchLocal(null, "utwor").isEmpty())
    }

    // ── słówka ───────────────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun wordRanksExactThenPrefixThenWordStartThenContains() {
        val items = listOf(
            word("contains", "descasar"), word("start", "la casa grande"), word("prefix", "casaca"), word("exact", "casa"),
        )
        assertEquals(listOf("exact", "prefix", "start", "contains"), PiterfyUnifiedSearch.matchWords(items, "casa").map { it.item.id })
    }

    @Test fun wordFieldOrderIsWordThenTranslationThenSentence() {
        val items = listOf(
            word("s", "perro", "pies", "Mi casa es tu casa"),
            word("t", "hogar", "casa", ""),
            word("w", "casa", "dom", ""),
        )
        val hits = PiterfyUnifiedSearch.matchWords(items, "casa")
        assertEquals(listOf("w", "t", "s"), hits.map { it.item.id })
        assertEquals(listOf(WordField.WORD, WordField.TRANSLATION, WordField.SENTENCE), hits.map { it.field })
    }

    @Test fun wordMatchIgnoresDiacriticsAndCase() {
        val items = listOf(word("1", "señor", "Pan"), word("2", "mañana", "Rano"))
        assertEquals(listOf("1"), PiterfyUnifiedSearch.matchWords(items, "SENOR").map { it.item.id })
        assertEquals(listOf("1"), PiterfyUnifiedSearch.matchWords(items, "pan").map { it.item.id })
    }

    @Test fun wordTieGoesToDueThenNewer() {
        val now = System.currentTimeMillis()
        val items = listOf(
            word("later", "casa", dueMs = now + 86_400_000L, addedMs = 3L),
            word("old", "casa", dueMs = now - 1_000L, addedMs = 1L),
            word("new", "casa", dueMs = now - 1_000L, addedMs = 2L),
        )
        assertEquals(listOf("new", "old", "later"), PiterfyUnifiedSearch.matchWords(items, "casa").map { it.item.id })
    }

    @Test fun wordLimitAndEmptyQuery() {
        val items = (1..20).map { word("$it", "casa$it") }
        assertEquals(6, PiterfyUnifiedSearch.matchWords(items, "casa").size)
        assertEquals(2, PiterfyUnifiedSearch.matchWords(items, "casa", 2).size)
        assertTrue(PiterfyUnifiedSearch.matchWords(items, " ").isEmpty())
        assertTrue(PiterfyUnifiedSearch.matchWords(null, "casa").isEmpty())
    }

    // ── transkrypcje ─────────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun transcriptRowsCapPerEpisodeAndTotalKeepingServerOrder() {
        val hits = listOf(hit("a"), hit("a"), hit("a"), hit("b"), hit("c"))
        assertEquals(listOf("a", "a", "b", "c"), PiterfyUnifiedSearch.transcriptRows(hits).map { it.id })
        assertEquals(listOf("a", "a", "b"), PiterfyUnifiedSearch.transcriptRows(hits, 2, 3).map { it.id })
        assertTrue(PiterfyUnifiedSearch.transcriptRows(null).isEmpty())
    }

    // ── stan całości ─────────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun kind(library: Source, transcripts: Source, words: Source, content: Boolean, offline: Boolean = false) =
        PiterfyUnifiedSearch.overall(library, transcripts, words, content, offline).kind

    @Test fun contentIsNeverCoveredEvenWhenASourceFailedOrStillLoads() {
        assertEquals(PiterfyStatePlan.Kind.CONTENT, kind(Source.FAILED, Source.READY, Source.READY, true))
        assertEquals(PiterfyStatePlan.Kind.CONTENT, kind(Source.READY, Source.LOADING, Source.LOADING, true))
    }

    @Test fun partialFailureWithContentIsFlaggedNotAnError() {
        val failed = PiterfyUnifiedSearch.overall(Source.READY, Source.FAILED, Source.READY, true, false)
        assertTrue(failed.partial)
        assertFalse(PiterfyUnifiedSearch.overall(Source.READY, Source.READY, Source.SKIPPED, true, false).partial)
        assertFalse(PiterfyUnifiedSearch.overall(Source.FAILED, Source.FAILED, Source.FAILED, false, false).partial)
    }

    @Test fun loadingWhileAnySourceStillRespondsAndThereIsNothingYet() {
        assertEquals(PiterfyStatePlan.Kind.LOADING, kind(Source.READY, Source.LOADING, Source.SKIPPED, false))
        assertEquals(PiterfyStatePlan.Kind.LOADING, kind(Source.FAILED, Source.LOADING, Source.READY, false))
        assertEquals(PiterfyStatePlan.Kind.LOADING, kind(Source.LOADING, Source.SKIPPED, Source.SKIPPED, false, offline = true))
    }

    @Test fun offlineWithoutLocalResultsIsOfflineNotEmpty() {
        assertEquals(PiterfyStatePlan.Kind.OFFLINE, kind(Source.READY, Source.SKIPPED, Source.READY, false, offline = true))
        assertTrue(PiterfyUnifiedSearch.overall(Source.READY, Source.SKIPPED, Source.READY, true, true).localOnly)
    }

    @Test fun libraryFailureWithoutAnyResultIsAnErrorOtherwiseEmpty() {
        assertEquals(PiterfyStatePlan.Kind.ERROR, kind(Source.FAILED, Source.READY, Source.READY, false))
        assertEquals(PiterfyStatePlan.Kind.ERROR, kind(Source.FAILED, Source.FAILED, Source.SKIPPED, false))
        assertEquals(PiterfyStatePlan.Kind.EMPTY, kind(Source.READY, Source.READY, Source.READY, false))
        assertEquals(PiterfyStatePlan.Kind.EMPTY, kind(Source.READY, Source.FAILED, Source.SKIPPED, false))
    }

    // ── podświetlenie i zapytanie ────────────────────────────────────────────────────────────────────────────────────────────

    @Test fun highlightUsesTheWholePhraseWhenItIsThere() {
        assertEquals(listOf(4..14), PiterfyUnifiedSearch.highlightRanges("Ala stan świata ma kota", "stan swiata"))
    }

    @Test fun highlightFallsBackToEachWordWhenTheyAreNotAdjacent() {
        val text = "stan świata: raport"
        assertEquals(listOf(0..3, 13..18), PiterfyUnifiedSearch.highlightRanges(text, "raport stan"))
    }

    @Test fun highlightMergesTouchingRangesAndSkipsOneLetterWords() {
        assertEquals(listOf(0..4), PiterfyUnifiedSearch.highlightRanges("abcdef", "abc cde"))
        assertTrue(PiterfyUnifiedSearch.highlightRanges("a b c", "a").isEmpty())
        assertTrue(PiterfyUnifiedSearch.highlightRanges("nic", "xyz").isEmpty())
    }

    @Test fun tokensAndSameQueryAreFolded() {
        assertEquals(listOf("lodz", "kaliska"), PiterfyUnifiedSearch.tokens("  Łódź  Kaliska "))
        assertTrue(PiterfyUnifiedSearch.tokens("a").isEmpty())
        assertTrue(PiterfyUnifiedSearch.sameQuery("Łódź kaliska", "lodz  KALISKA"))
        assertFalse(PiterfyUnifiedSearch.sameQuery("lodz", "lodz kaliska"))
    }

    // ── zasoby (strażnik) ────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun res(path: String): String {
        val file = listOf("src/main/res/$path", "app/src/main/res/$path").map { File(it) }.firstOrNull { it.exists() } ?: error("brak pliku: $path")
        return file.readText(Charsets.UTF_8)
    }

    @Test fun everySearchStringExistsInEnglishAndPolish() {
        val key = Regex("""<string name="(piterfy_search_[a-z_]+)"""")
        val en = key.findAll(res("values/piterfy_search_unified.xml")).map { it.groupValues[1] }.toSet()
        val pl = key.findAll(res("values-pl/piterfy_search_unified.xml")).map { it.groupValues[1] }.toSet()
        assertEquals(en, pl)
        assertTrue(en.containsAll(listOf("piterfy_search_podcasts", "piterfy_search_transcripts", "piterfy_search_words", "piterfy_search_note_offline", "piterfy_search_note_partial")))
    }

    @Test fun searchLayoutHasTheViewsTheFragmentBinds() {
        val xml = res("layout/fragment_search.xml")
        for (id in listOf("search_unified_note", "search_podcast_sector", "search_result_show_recycler_view", "search_result_episode_recycler_view",
            "search_transcript_sector", "search_transcript_container", "search_words_sector", "search_words_container")) {
            assertTrue("fragment_search.xml bez @+id/$id", xml.contains("@+id/$id"))
        }
        val row = res("layout/item_search_hit.xml")
        for (id in listOf("search_hit_title", "search_hit_meta", "search_hit_snippet")) assertTrue("item_search_hit.xml bez @+id/$id", row.contains("@+id/$id"))
    }
}
