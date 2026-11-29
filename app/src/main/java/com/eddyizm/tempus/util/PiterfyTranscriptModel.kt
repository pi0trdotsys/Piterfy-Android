package com.eddyizm.tempus.util

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Piterfy: transkrypcje podcastów — czysty model (bez Androida, testy: PiterfyTranscriptModelTest).
 *
 * Serwer (podcasts.py + transcripts.py) przy odcinku z `<podcast:transcript>` zapisuje znormalizowany tekst:
 * `GET /piterfy-api/transcript/{songId}` → 200 {"v":1,"id","language","source":"rss","type","timed":true|false,
 * "segments":[{"s":sekundy,"e":sekundy|null,"t":"tekst","who":mówca|null}]}; 404 = odcinek bez transkrypcji; 202 = jeszcze liczy się
 * (spróbuj za chwilę). Szukanie we wszystkich transkrypcjach: `GET /piterfy-api/transcript/search?q=…&limit=30` →
 * {"v":1,"results":[{"id","title","show","s":sekundy|null,"snippet"}]}.
 *
 * Widok pokazuje transkrypcję jak tekst piosenki: aktywny segment podświetlony (tylko gdy `timed`), stuknięcie przewija odtwarzanie
 * do początku segmentu, a pole szukania przeskakuje między trafieniami (bez względu na wielkość liter i znaki diakrytyczne).
 */
object PiterfyTranscriptModel {
    const val VERSION = 1
    const val MAX_SEGMENTS = 20_000
    const val MAX_SEGMENT_CHARS = 2_000
    const val MAX_WHO_CHARS = 40
    const val MAX_HITS = 50
    const val MIN_QUERY_CHARS = 2

    /** [src]: numer segmentu w odpowiedzi serwera (tłumaczenie odwołuje się do niego, a puste segmenty i sortowanie przesuwają indeksy); -1 = nieznany. */
    data class Segment(val startMs: Long, val endMs: Long?, val text: String, val who: String?, val src: Int = -1)

    class Transcript(val language: String?, val timed: Boolean, val segments: List<Segment>) {
        val size: Int get() = segments.size
    }

    sealed class Outcome {
        class Ready(val transcript: Transcript) : Outcome()
        /** 202: serwer jeszcze przygotowuje transkrypcję. */
        object Pending : Outcome()
        /** 404, stary serwer, zepsuta odpowiedź: odcinek bez transkrypcji. */
        object Missing : Outcome()
    }

    data class Hit(val id: String, val title: String, val show: String, val startMs: Long?, val snippet: String)

    private val spaces = Regex("[ \\t\\u00A0\\r\\n]+")

    private fun string(o: JsonObject, name: String): String? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asString }.getOrNull()

    private fun seconds(o: JsonObject, name: String): Double? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asDouble }.getOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

    private fun ms(seconds: Double): Long = (seconds * 1000.0).roundToLong()

    // ── odpowiedź serwera ────────────────────────────────────────────────────────────────────────────────────────────────────

    /** Odpowiedź serwera → wynik. Zepsuta odpowiedź to [Outcome.Missing], nigdy wyjątek. */
    @JvmStatic
    fun parse(code: Int, body: String?): Outcome {
        if (code == 202) return Outcome.Pending
        if (code !in 200..299) return Outcome.Missing
        val root = runCatching { JsonParser.parseString(body ?: "") }.getOrNull() ?: return Outcome.Missing
        if (!root.isJsonObject) return Outcome.Missing
        val o = root.asJsonObject
        if (runCatching { o.get("v").asInt }.getOrDefault(0) != VERSION) return Outcome.Missing
        val array = runCatching { o.getAsJsonArray("segments") }.getOrNull() ?: return Outcome.Missing
        val raw = ArrayList<Triple<Segment, Boolean, Int>>()    // (segment, miał znacznik czasu, numer w odpowiedzi)
        for ((index, element) in array.withIndex()) {
            if (raw.size >= MAX_SEGMENTS) break
            if (!element.isJsonObject) continue
            val s = element.asJsonObject
            val text = (string(s, "t") ?: continue).replace(spaces, " ").trim().take(MAX_SEGMENT_CHARS)
            if (text.isEmpty()) continue
            val start = seconds(s, "s")
            val end = seconds(s, "e")?.let { ms(it) }
            val who = string(s, "who")?.replace(spaces, " ")?.trim()?.take(MAX_WHO_CHARS)?.takeIf { it.isNotEmpty() }
            val startMs = start?.let { ms(it) } ?: 0L
            raw.add(Triple(Segment(startMs, end?.takeIf { it >= startMs }, text, who, index), start != null, index))
        }
        if (raw.isEmpty()) return Outcome.Missing
        // `timed`: serwer mówi wprost; bez pola uznajemy tekst za zsynchronizowany, gdy KAŻDY segment ma znacznik czasu
        val declared = runCatching { o.get("timed").takeIf { !it.isJsonNull }?.asBoolean }.getOrNull()
        val timed = declared ?: raw.all { it.second }
        val language = string(o, "language")?.trim()?.takeIf { it.isNotEmpty() }?.take(12)
        if (!timed) {
            return Outcome.Ready(Transcript(language, false, raw.map { it.first.copy(startMs = 0L, endMs = null) }))
        }
        // zsynchronizowany: segmenty bez znacznika dziedziczą początek poprzedniego, a całość układamy rosnąco (stabilnie)
        var last = 0L
        val filled = raw.map { (segment, has, index) ->
            val start = if (has) segment.startMs else last
            last = start
            Triple(segment.copy(startMs = start, endMs = segment.endMs?.takeIf { it >= start }), start, index)
        }
        val sorted = filled.sortedWith(compareBy({ it.second }, { it.third })).map { it.first }
        return Outcome.Ready(Transcript(language, true, sorted))
    }

    /** Wyniki szukania we wszystkich transkrypcjach; zepsuta odpowiedź to pusta lista. */
    @JvmStatic
    fun parseSearch(code: Int, body: String?): List<Hit> {
        if (code !in 200..299) return emptyList()
        val root = runCatching { JsonParser.parseString(body ?: "") }.getOrNull() ?: return emptyList()
        if (!root.isJsonObject) return emptyList()
        val o = root.asJsonObject
        if (runCatching { o.get("v").asInt }.getOrDefault(0) != VERSION) return emptyList()
        val results = runCatching { o.getAsJsonArray("results") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Hit>()
        for (element in results) {
            if (out.size >= MAX_HITS) break
            if (!element.isJsonObject) continue
            val r = element.asJsonObject
            val id = string(r, "id")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val snippet = (string(r, "snippet") ?: "").replace(spaces, " ").trim().take(MAX_SEGMENT_CHARS)
            val title = (string(r, "title") ?: "").replace(spaces, " ").trim()
            val show = (string(r, "show") ?: "").replace(spaces, " ").trim()
            out.add(Hit(id, title, show, seconds(r, "s")?.let { ms(it) }, snippet))
        }
        return out
    }

    // ── położenie w tekście ──────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Numer segmentu, który teraz brzmi: ostatni, którego początek już minął ([offsetMs] przesuwa moment, np. by podświetlić chwilę
     * wcześniej). -1 przed pierwszym segmentem i zawsze dla tekstu bez znaczników czasu. Wyszukiwanie binarne: transkrypcje mają tysiące
     * segmentów, a pytamy kilka razy na sekundę.
     */
    @JvmStatic @JvmOverloads
    fun activeIndex(transcript: Transcript, positionMs: Long, offsetMs: Long = 0L): Int {
        if (!transcript.timed || transcript.segments.isEmpty()) return -1
        val at = positionMs + offsetMs
        var low = 0
        var high = transcript.segments.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (transcript.segments[mid].startMs <= at) { found = mid; low = mid + 1 } else high = mid - 1
        }
        return found
    }

    /** Dokąd przewinąć po stuknięciu w segment: jego początek; bez znaczników czasu nigdzie (null). */
    @JvmStatic
    fun seekTarget(transcript: Transcript, index: Int): Long? =
        if (!transcript.timed || index !in transcript.segments.indices) null else transcript.segments[index].startMs

    /** Czy mówcę trzeba podpisać przy tym segmencie: tylko gdy się zmienił względem poprzedniego. */
    @JvmStatic
    fun showSpeaker(segments: List<Segment>, index: Int): Boolean {
        val who = segments.getOrNull(index)?.who ?: return false
        return index == 0 || segments[index - 1].who != who
    }

    // ── szukanie w tekście ───────────────────────────────────────────────────────────────────────────────────────────────────

    /** Tekst złożony do porównań (małe litery, bez znaków diakrytycznych, znaki inne niż litery i cyfry jako spacje) wraz z mapą do oryginału. */
    class Folded(val text: String, val origin: IntArray)

    private val specials = mapOf('ł' to "l", 'đ' to "d", 'ø' to "o", 'ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ı' to "i")

    /**
     * Składa [raw] do porównań. Każdy znak wyniku pamięta numer znaku oryginału (`origin`), więc trafienie da się zaznaczyć w tekście,
     * który użytkownik widzi (np. „łódź” znaleziona po „lodz”). Ciągi spacji skracamy do jednej.
     */
    @JvmStatic
    fun fold(raw: String): Folded {
        val out = StringBuilder(raw.length)
        val map = IntArray(raw.length * 2 + 2)
        var n = 0
        fun put(c: Char, from: Int) {
            if (c == ' ' && (out.isEmpty() || out[out.length - 1] == ' ')) return
            if (n >= map.size) return
            out.append(c); map[n++] = from
        }
        for ((i, ch) in raw.withIndex()) {
            val special = specials[ch.lowercaseChar()]
            val base = special ?: Normalizer.normalize(ch.toString(), Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            for (c in base) put(if (c.isLetterOrDigit()) c.lowercaseChar() else ' ', i)
        }
        if (out.isNotEmpty() && out[out.length - 1] == ' ') { out.setLength(out.length - 1); n-- }   // bez spacji na końcu
        return Folded(out.toString(), map.copyOf(n))
    }

    /** Zapytanie złożone tak samo jak tekst, bez spacji na brzegach; puste, gdy za krótkie ([MIN_QUERY_CHARS]). */
    @JvmStatic
    fun foldQuery(query: String): String = fold(query).text.trim().let { if (it.length < MIN_QUERY_CHARS) "" else it }

    /** Zakresy trafień [query] w [text] (indeksy w oryginale, koniec wyłączny), od lewej, bez nakładania; najwyżej [max]. */
    @JvmStatic @JvmOverloads
    fun matchRanges(text: String, query: String, max: Int = 100): List<IntRange> {
        val needle = foldQuery(query)
        if (needle.isEmpty() || text.isEmpty()) return emptyList()
        val haystack = fold(text)
        val ranges = ArrayList<IntRange>()
        var from = 0
        while (ranges.size < max) {
            val at = haystack.text.indexOf(needle, from)
            if (at < 0) break
            val start = haystack.origin[at]
            val end = haystack.origin[at + needle.length - 1] + 1
            ranges.add(start until end)
            from = at + needle.length
        }
        return ranges
    }

    /** Numery segmentów zawierających [query] (rosnąco). */
    @JvmStatic
    fun matchingSegments(transcript: Transcript, query: String): List<Int> {
        val needle = foldQuery(query)
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        for ((i, segment) in transcript.segments.withIndex()) if (fold(segment.text).text.contains(needle)) out.add(i)
        return out
    }

    /** Od którego trafienia zacząć po wpisaniu zapytania: pierwsze od aktywnego segmentu wzwyż, a gdy takiego nie ma, pierwsze w ogóle. */
    @JvmStatic
    fun firstMatchFrom(matches: List<Int>, activeSegment: Int): Int {
        if (matches.isEmpty()) return -1
        val from = activeSegment.coerceAtLeast(0)
        val at = matches.indexOfFirst { it >= from }
        return if (at >= 0) at else 0
    }

    /** Następne (albo poprzednie) trafienie z zawinięciem; [current] to numer na liście trafień (-1 = jeszcze żadne). */
    @JvmStatic
    fun stepMatch(count: Int, current: Int, forward: Boolean): Int {
        if (count <= 0) return -1
        if (current < 0) return if (forward) 0 else count - 1
        return if (forward) (current + 1) % count else (current - 1 + count) % count
    }

    // ── drobiazgi do widoków ─────────────────────────────────────────────────────────────────────────────────────────────────

    /** „3:07” albo „1:02:03”. */
    @JvmStatic
    fun formatTime(ms: Long): String {
        val total = (ms.coerceAtLeast(0L) / 1000L)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    // ── pamięć podręczna na dysku ────────────────────────────────────────────────────────────────────────────────────────────

    /** Nazwa pliku w pamięci podręcznej: skrót konta i utworu, żeby nic z nich nie trafiało do nazwy. */
    @JvmStatic
    fun cacheName(account: String, songId: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest("$account|$songId".toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) } + ".json"
    }

    /** Które pliki skasować, żeby zostało najwyżej [maxFiles] najnowszych ([files]: nazwa → czas modyfikacji). */
    @JvmStatic
    fun evict(files: Map<String, Long>, maxFiles: Int): List<String> =
        if (files.size <= maxFiles) emptyList()
        else files.entries.sortedWith(compareBy({ it.value }, { it.key })).take(files.size - maxFiles).map { it.key }
}
