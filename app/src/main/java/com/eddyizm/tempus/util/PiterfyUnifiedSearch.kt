package com.eddyizm.tempus.util

import com.eddyizm.tempus.subsonic.models.AlbumID3
import com.eddyizm.tempus.subsonic.models.ArtistID3
import com.eddyizm.tempus.subsonic.models.Child

/**
 * Piterfy: wyszukiwanie zunifikowane: jedno pole szuka w bibliotece (wykonawcy, albumy, utwory), podcastach (audycje i odcinki),
 * transkrypcjach odcinków i słowniczku trybu nauki. Czysta logika (testy JVM: PiterfyUnifiedSearchTest), bez Androida i sieci.
 *
 * Skąd co się bierze (żadnego nowego endpointu): `search3` Navidrome zwraca też odcinki podcastów (to utwory z gatunkiem „Podcast” albo
 * z katalogu Podcasty), więc tu dzielimy je na muzykę i odcinki, a ich audycje (albumy) wydzielamy z albumów muzycznych; transkrypcje to
 * `GET /piterfy-api/transcript/search`, słówka to lista z `GET /piterfy-api/vocab` filtrowana lokalnie.
 */
object PiterfyUnifiedSearch {
    const val MAX_EPISODES = 10
    const val MAX_TRANSCRIPT_ROWS = 8
    const val PER_EPISODE_HITS = 2
    const val MAX_WORD_ROWS = 6
    const val MAX_LOCAL_SONGS = 50

    // ── biblioteka kontra podcasty ───────────────────────────────────────────────────────────────────────────────────────────

    class MediaSplit(val music: List<Child>, val episodes: List<Child>)

    /** Dzieli utwory z `search3` na muzykę i odcinki podcastów (rozpoznanie jak w całej aplikacji: [PiterfyMedia.isPodcast]). */
    @JvmStatic
    fun splitSongs(songs: List<Child>?): MediaSplit {
        val music = ArrayList<Child>()
        val episodes = ArrayList<Child>()
        for (song in songs.orEmpty()) if (PiterfyMedia.isPodcast(song)) episodes.add(song) else music.add(song)
        return MediaSplit(music, episodes)
    }

    class AlbumSplit(val music: List<AlbumID3>, val shows: List<AlbumID3>)

    /**
     * Albumy z `search3` dzielimy na muzyczne i audycje. Audycja to album odcinka z wyników albo album z gatunkiem Podcast. Gdy trafił
     * się tylko odcinek, a jego audycji nie ma wśród albumów, dokładamy ją z danych odcinka (nazwa, wykonawca, okładka), żeby można
     * było otworzyć stronę audycji.
     */
    @JvmStatic
    fun splitAlbums(albums: List<AlbumID3>?, episodes: List<Child>): AlbumSplit {
        val showIds = episodes.mapNotNull { it.albumId?.takeIf { id -> id.isNotEmpty() } }.toSet()
        val music = ArrayList<AlbumID3>()
        val shows = ArrayList<AlbumID3>()
        for (album in albums.orEmpty()) {
            if (album.id in showIds || PiterfyMedia.isPodcast(album.genre)) shows.add(album) else music.add(album)
        }
        val known = shows.mapNotNull { it.id }.toMutableSet()
        for (episode in episodes) {
            val id = episode.albumId?.takeIf { it.isNotEmpty() } ?: continue
            if (!known.add(id)) continue
            shows.add(AlbumID3(id = id, name = episode.album, artist = episode.artist, coverArtId = episode.coverArtId, genre = episode.genre))
        }
        return AlbumSplit(music, shows)
    }

    /** Wykonawcy bez tych, którzy są tylko nazwą audycji (podcast zapisuje audycję także jako wykonawcę). */
    @JvmStatic
    fun withoutShowArtists(artists: List<ArtistID3>?, shows: List<AlbumID3>): List<ArtistID3> {
        val list = artists.orEmpty()
        if (shows.isEmpty()) return list
        val names = shows.flatMap { listOf(it.name, it.artist) }.mapNotNull { it?.let { n -> PiterfyTranscriptModel.fold(n).text } }
            .filter { it.isNotEmpty() }.toSet()
        return list.filter { PiterfyTranscriptModel.fold(it.name.orEmpty()).text !in names }
    }

    // ── pobrane (źródło lokalne, działa bez sieci) ───────────────────────────────────────────────────────────────────────────

    /**
     * Pobrane utwory pasujące do [query] (wszystkie słowa zapytania muszą wystąpić w tytule, wykonawcy albo albumie; bez względu na
     * wielkość liter i znaki diakrytyczne). Trafienie w tytule wyprzedza trafienie tylko w wykonawcy lub albumie; reszta zachowuje kolejność.
     */
    @JvmStatic @JvmOverloads
    fun matchLocal(songs: List<Child>?, query: String, limit: Int = MAX_LOCAL_SONGS): List<Child> {
        val tokens = tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Int, Child>>()
        for (song in songs.orEmpty()) {
            val title = PiterfyTranscriptModel.fold(song.title.orEmpty()).text
            val rest = PiterfyTranscriptModel.fold(song.artist.orEmpty() + " " + song.album.orEmpty()).text
            val all = "$title $rest"
            if (!tokens.all { it in all }) continue
            scored.add((if (tokens.all { it in title }) 0 else 1) to song)
        }
        return scored.sortedBy { it.first }.map { it.second }.take(limit)
    }

    // ── słówka ───────────────────────────────────────────────────────────────────────────────────────────────────────────────

    enum class WordField { WORD, TRANSLATION, SENTENCE }

    data class WordHit(val item: PiterfyLangModel.Item, val field: WordField, val score: Int)

    /**
     * Słówka pasujące do [query] (słowo, tłumaczenie albo zdanie z kontekstu; wszystkie słowa zapytania w jednym polu). Wynik: dokładne
     * słowo, potem początek słowa, początek wyrazu, fragment; trafienie w słowie wyprzedza tłumaczenie, a to zdanie. Przy remisie
     * pierwsze są kartki czekające na powtórkę, potem nowsze.
     */
    @JvmStatic @JvmOverloads
    fun matchWords(items: List<PiterfyLangModel.Item>?, query: String, limit: Int = MAX_WORD_ROWS): List<WordHit> {
        val tokens = tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val joined = tokens.joinToString(" ")
        val hits = ArrayList<WordHit>()
        for (item in items.orEmpty()) {
            var best: WordHit? = null
            for ((field, text, bias) in listOf(
                Triple(WordField.WORD, item.word, 0), Triple(WordField.TRANSLATION, item.translation, -25), Triple(WordField.SENTENCE, item.sentence, -45),
            )) {
                val folded = PiterfyTranscriptModel.fold(text).text
                if (folded.isEmpty() || !tokens.all { it in folded }) continue
                val score = when {
                    folded == joined -> 100
                    folded.startsWith(joined) -> 80
                    tokens.all { " $folded".contains(" $it") } -> 65
                    else -> 50
                } + bias
                if (best == null || score > best.score) best = WordHit(item, field, score)
            }
            best?.let { hits.add(it) }
        }
        val now = System.currentTimeMillis()
        return hits.sortedWith(
            compareByDescending<WordHit> { it.score }
                .thenByDescending { (it.item.dueMs ?: 0L) <= now }
                .thenByDescending { it.item.addedMs ?: 0L },
        ).take(limit)
    }

    // ── transkrypcje ─────────────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Wiersze sekcji transkrypcji: kolejność serwera (od najlepszego trafienia), nie więcej niż [perEpisode] z jednego odcinka i [max]
     * w sumie, żeby jedna rozmowa o danym słowie nie zajęła całej sekcji.
     */
    @JvmStatic @JvmOverloads
    fun transcriptRows(hits: List<PiterfyTranscriptModel.Hit>?, perEpisode: Int = PER_EPISODE_HITS, max: Int = MAX_TRANSCRIPT_ROWS): List<PiterfyTranscriptModel.Hit> {
        val taken = HashMap<String, Int>()
        val rows = ArrayList<PiterfyTranscriptModel.Hit>()
        for (hit in hits.orEmpty()) {
            if (rows.size >= max) break
            val used = taken[hit.id] ?: 0
            if (used >= perEpisode) continue
            taken[hit.id] = used + 1
            rows.add(hit)
        }
        return rows
    }

    // ── stan całości ─────────────────────────────────────────────────────────────────────────────────────────────────────────

    /** Co dzieje się ze źródłem: trwa, jest wynik (także pusty), nie udało się albo go pominięto (offline, tryb nauki wyłączony). */
    enum class Source { LOADING, READY, FAILED, SKIPPED }

    /**
     * Stan ekranu: [kind] (treść, ładowanie, pusto, błąd, offline; te same rodzaje co [PiterfyStatePlan.Kind]); [partial]: jest treść,
     * ale któreś ze źródeł zawiodło (ekran pokazuje to cichą uwagą, nie błędem); [localOnly]: szukamy tylko w źródłach lokalnych.
     *
     * Zasady: treść z któregokolwiek źródła nigdy nie jest zasłaniana; „ładowanie” tylko bez treści i dopóki coś jeszcze odpowiada;
     * bez treści offline to stan offline (nie „nic nie ma”), a przy sprawnej sieci błąd biblioteki to błąd, bo bez niej nie wiemy,
     * czy coś pasuje; w pozostałych przypadkach pusto.
     */
    class Overall(val kind: PiterfyStatePlan.Kind, val partial: Boolean, val localOnly: Boolean)

    @JvmStatic
    fun overall(library: Source, transcripts: Source, words: Source, hasContent: Boolean, offline: Boolean): Overall {
        val sources = listOf(library, transcripts, words)
        val partial = hasContent && sources.any { it == Source.FAILED }
        val kind = when {
            hasContent -> PiterfyStatePlan.Kind.CONTENT
            sources.any { it == Source.LOADING } -> PiterfyStatePlan.Kind.LOADING
            offline -> PiterfyStatePlan.Kind.OFFLINE
            library == Source.FAILED -> PiterfyStatePlan.Kind.ERROR
            else -> PiterfyStatePlan.Kind.EMPTY
        }
        return Overall(kind, partial, offline)
    }

    /**
     * Zakresy do podświetlenia w [text]: cała fraza, a gdy jej słowa nie stoją obok siebie (np. „raport stan” w „stan świata: raport”),
     * każde słowo osobno (słowa krótsze niż dwa znaki pomijamy, jak w szukaniu na serwerze). Zakresy są posortowane i nie nakładają się.
     */
    @JvmStatic
    fun highlightRanges(text: String, query: String): List<IntRange> {
        val phrase = PiterfyTranscriptModel.matchRanges(text, query)
        if (phrase.isNotEmpty()) return phrase
        val all = tokens(query).filter { it.length >= PiterfyTranscriptModel.MIN_QUERY_CHARS }
            .flatMap { PiterfyTranscriptModel.matchRanges(text, it) }.sortedBy { it.first }
        val merged = ArrayList<IntRange>()
        for (range in all) {
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) {
                if (range.last > last.last) merged[merged.size - 1] = last.first..range.last
            } else merged.add(range)
        }
        return merged
    }

    // ── zapytanie ────────────────────────────────────────────────────────────────────────────────────────────────────────────

    /** Słowa zapytania złożone do porównań ([PiterfyTranscriptModel.fold]); pusta lista, gdy zapytanie za krótkie. */
    @JvmStatic
    fun tokens(query: String): List<String> {
        val folded = PiterfyTranscriptModel.foldQuery(query)
        return if (folded.isEmpty()) emptyList() else folded.split(' ').filter { it.isNotEmpty() }
    }

    /** Czy to samo zapytanie (po złożeniu): zmiana wielkości liter albo spacji nie wymaga nowego szukania. */
    @JvmStatic
    fun sameQuery(a: String, b: String): Boolean = PiterfyTranscriptModel.fold(a).text == PiterfyTranscriptModel.fold(b).text
}
