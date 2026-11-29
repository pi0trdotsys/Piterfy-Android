package com.eddyizm.tempus.util

/**
 * Piterfy: czysta logika czytania transkrypcji (bez Androida, testy: PiterfyTranscriptReaderTest): grupowanie krótkich segmentów
 * w akapity (po mówcy, pauzach i długości), składanie tekstu akapitu wraz z zakresami segmentów (do podświetlania bieżącej
 * wypowiedzi i do ustalenia, w którą wypowiedź stuknięto), dopasowanie tłumaczenia po numerze segmentu serwera oraz
 * ustawienia czytania (rozmiar jak w tekstach piosenek, zapamiętane „Tłumaczenie”, powrót do śledzenia po ręcznym przewijaniu).
 */
object PiterfyTranscriptReader {
    /** Pauza między segmentami, po której zaczynamy nowy akapit (tylko gdy transkrypcja ma czasy). */
    const val PAUSE_MS = 2_500L
    /** Twarde limity akapitu: dłuższy tekst trudno czytać i przewijać. */
    const val MAX_PARAGRAPH_SEGMENTS = 8
    const val MAX_PARAGRAPH_CHARS = 700
    /** Powyżej tej długości akapit kończymy przy najbliższym końcu zdania (to jedyna reguła dla tekstu bez mówców i czasów). */
    const val SOFT_PARAGRAPH_CHARS = 360
    /** Szacowana prędkość mowy, gdy segment nie ma końca: ok. 15 znaków na sekundę. */
    private const val MS_PER_CHAR = 65L

    private val SENTENCE_END = Regex("[.!?…][\"”’)»]*$")

    /** Akapit: segmenty [first]..[last] (włącznie, numery z [PiterfyTranscriptModel.Transcript.segments]). */
    data class Paragraph(val first: Int, val last: Int, val who: String?, val startMs: Long?) {
        val count: Int get() = last - first + 1
    }

    /** Tekst akapitu (segmenty rozdzielone spacją) i zakres każdego segmentu w nim: `starts[k]` do `ends[k]` (koniec wyłączny) dla segmentu `first + k`. */
    class Block(val text: String, val starts: IntArray, val ends: IntArray) {
        val size: Int get() = starts.size
    }

    // ── akapity ──────────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun estimatedEnd(segment: PiterfyTranscriptModel.Segment): Long =
        segment.endMs ?: (segment.startMs + segment.text.length * MS_PER_CHAR)

    /** Dzieli transkrypcję na akapity; każdy segment trafia do dokładnie jednego (kolejność zachowana). */
    @JvmStatic
    fun paragraphs(transcript: PiterfyTranscriptModel.Transcript): List<Paragraph> {
        val segments = transcript.segments
        if (segments.isEmpty()) return emptyList()
        val out = ArrayList<Paragraph>()
        var first = 0
        var chars = segments[0].text.length
        for (i in 1 until segments.size) {
            val prev = segments[i - 1]
            val cur = segments[i]
            val speakerChanged = cur.who != null && cur.who != prev.who
            val pause = transcript.timed && cur.startMs - estimatedEnd(prev) > PAUSE_MS
            val full = i - first >= MAX_PARAGRAPH_SEGMENTS || chars >= MAX_PARAGRAPH_CHARS
            val sentenceBreak = chars >= SOFT_PARAGRAPH_CHARS && SENTENCE_END.containsMatchIn(prev.text)
            if (speakerChanged || pause || full || sentenceBreak) {
                out.add(make(transcript, first, i - 1))
                first = i
                chars = 0
            }
            chars += cur.text.length + 1
        }
        out.add(make(transcript, first, segments.size - 1))
        return out
    }

    private fun make(transcript: PiterfyTranscriptModel.Transcript, first: Int, last: Int) =
        Paragraph(first, last, transcript.segments[first].who, if (transcript.timed) transcript.segments[first].startMs else null)

    /** Numer akapitu zawierającego segment [segment] (wyszukiwanie binarne); -1 dla numeru spoza listy. */
    @JvmStatic
    fun paragraphOf(paragraphs: List<Paragraph>, segment: Int): Int {
        if (segment < 0 || paragraphs.isEmpty() || segment > paragraphs.last().last) return -1
        var low = 0
        var high = paragraphs.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val p = paragraphs[mid]
            when {
                segment < p.first -> high = mid - 1
                segment > p.last -> low = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    // ── otwarcie w zadanym momencie (np. z rozdziału) ───────────────────────────────────────────────────────────────────────

    /** Nazwa argumentu ekranu transkrypcji: moment odcinka w ms, do którego ma przewinąć się widok (bez ruszania odtwarzania). */
    const val ARG_OPEN_AT_MS = "pf_open_at_ms"

    /**
     * Segment, który obejmuje moment [ms] od początku odcinka: ostatni, którego początek już minął; przed pierwszym segmentem
     * (rozdział zaczyna się, zanim ktokolwiek się odezwie) pierwszy segment. -1 dla tekstu bez znaczników czasu, pustej
     * transkrypcji i ujemnego [ms] (czyli „brak prośby”).
     */
    @JvmStatic
    fun segmentForTime(transcript: PiterfyTranscriptModel.Transcript, ms: Long): Int {
        if (ms < 0 || !transcript.timed || transcript.segments.isEmpty()) return -1
        return PiterfyTranscriptModel.activeIndex(transcript, ms).coerceAtLeast(0)
    }

    // ── tekst akapitu ────────────────────────────────────────────────────────────────────────────────────────────────────

    /** Składa tekst akapitu z segmentów; [textOf] zwraca tekst segmentu albo null (np. brak tłumaczenia tego segmentu: wtedy zakres jest pusty). */
    @JvmStatic
    fun block(paragraph: Paragraph, textOf: (Int) -> String?): Block {
        val builder = StringBuilder()
        val starts = IntArray(paragraph.count)
        val ends = IntArray(paragraph.count)
        for (k in 0 until paragraph.count) {
            val piece = textOf(paragraph.first + k)?.trim().orEmpty()
            if (piece.isEmpty()) { starts[k] = builder.length; ends[k] = builder.length; continue }
            if (builder.isNotEmpty()) builder.append(' ')
            starts[k] = builder.length
            builder.append(piece)
            ends[k] = builder.length
        }
        return Block(builder.toString(), starts, ends)
    }

    /**
     * Numer segmentu (względny, 0-based w akapicie), w którym leży znak [offset]; pomiędzy segmentami (spacja) i za końcem
     * najbliższy poprzedni. -1 dla pustego bloku. Służy do przewijania po stuknięciu w konkretną wypowiedź.
     */
    @JvmStatic
    fun segmentAt(block: Block, offset: Int): Int {
        var found = -1
        for (k in 0 until block.size) {
            if (block.ends[k] == block.starts[k]) continue
            if (block.starts[k] <= offset) found = k else break
        }
        return if (found >= 0) found else (0 until block.size).firstOrNull { block.ends[it] > block.starts[it] } ?: -1
    }

    // ── tłumaczenie ──────────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Wyrównuje tłumaczenie z serwera (pary „numer segmentu serwera → tekst”) do segmentów transkrypcji. Numery odnoszą się do
     * odpowiedzi serwera ([PiterfyTranscriptModel.Segment.src]); gdy segmenty nie znają swojego numeru (-1), obowiązuje kolejność.
     * Wynik ma tyle elementów co segmenty; null = brak tłumaczenia tego segmentu.
     */
    @JvmStatic
    fun alignTranslation(transcript: PiterfyTranscriptModel.Transcript, lines: List<Pair<Int, String>>): List<String?> {
        val out = arrayOfNulls<String>(transcript.size)
        val bySrc = HashMap<Int, Int>()
        for ((index, segment) in transcript.segments.withIndex()) if (segment.src >= 0) bySrc[segment.src] = index
        val positional = bySrc.isEmpty()
        for ((i, text) in lines) {
            val index = if (positional) i.takeIf { it in out.indices } else bySrc[i]
            if (index != null && text.isNotBlank()) out[index] = text.trim()
        }
        return out.asList()
    }

    /** Czy w ogóle prosić o tłumaczenie: nie, gdy odcinek jest już w języku docelowym („pl”, „pl-PL”, „PL”). Nieznany język: tak. */
    @JvmStatic
    fun needsTranslation(episodeLanguage: String?, target: String = PiterfyTranscriptTranslate.TARGET): Boolean {
        val lang = episodeLanguage?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return true
        val base = lang.substringBefore('-').substringBefore('_')
        return base != target.lowercase()
    }

    /** Opóźnienie przed następnym zapytaniem, gdy tłumaczenie wciąż się robi ([attempt] = ile razy już usłyszeliśmy „pending”, od 1); null = dość czekania. */
    @JvmStatic
    fun pollDelayMs(attempt: Int): Long? = POLL_DELAYS_MS.getOrNull((attempt - 1).coerceAtLeast(0))

    /** 3, 6, 12, 20, 30, 30, 45, 45 s (razem ok. 3 min), potem użytkownik odświeża sam. */
    private val POLL_DELAYS_MS = longArrayOf(3_000, 6_000, 12_000, 20_000, 30_000, 30_000, 45_000, 45_000)

    // ── ustawienia czytania ──────────────────────────────────────────────────────────────────────────────────────────────

    /** Bazowy rozmiar tekstu oryginału (sp) przy skali 1; tłumaczenie pod nim jest mniejsze. */
    const val BASE_SP = 19f
    const val TRANSLATION_RATIO = 0.82f

    /** Rozmiar (sp) tekstu akapitu dla poziomu rozmiaru [step] (te same poziomy co teksty piosenek, TV dodatkowo większy). */
    @JvmStatic
    fun textSizeSp(step: Int, tv: Boolean): Float = BASE_SP * PiterfyLyricsSync.scale(step, tv)

    @JvmStatic
    fun translationSizeSp(step: Int, tv: Boolean): Float = textSizeSp(step, tv) * TRANSLATION_RATIO

    /**
     * Czy po ręcznym przewijaniu wrócić do śledzenia: jak w tekstach piosenek (4 s, na TV 9 s), ale nigdy w trakcie szukania w tekście
     * (wtedy czytelnik świadomie jest gdzie indziej).
     */
    @JvmStatic
    fun shouldResume(following: Boolean, touching: Boolean, searching: Boolean, lastActivityAt: Long, now: Long, tv: Boolean): Boolean =
        !searching && PiterfyLyricsSync.shouldResume(following, touching, lastActivityAt, now, PiterfyLyricsSync.resumeDelayMs(tv))

    /** Podpis nad akapitem: „MÓWCA · 3:07”, samo „3:07” albo sam mówca; null, gdy nie ma nic do pokazania. */
    @JvmStatic
    fun caption(paragraph: Paragraph, showWho: Boolean): String? {
        val who = paragraph.who?.takeIf { showWho }
        val time = paragraph.startMs?.let { PiterfyTranscriptModel.formatTime(it) }
        return when {
            who != null && time != null -> "$who · $time"
            who != null -> who
            else -> time
        }
    }

    /** Czy mówcę trzeba podpisać nad akapitem: tylko gdy zmienił się względem poprzedniego akapitu. */
    @JvmStatic
    fun showWho(paragraphs: List<Paragraph>, index: Int): Boolean {
        val who = paragraphs.getOrNull(index)?.who ?: return false
        return index == 0 || paragraphs[index - 1].who != who
    }
}
