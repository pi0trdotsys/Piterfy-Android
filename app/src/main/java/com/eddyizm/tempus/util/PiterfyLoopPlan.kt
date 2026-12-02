package com.eddyizm.tempus.util

import kotlin.math.max
import kotlin.math.min

/**
 * Piterfy: pętla A–B w odtwarzaczu podcastów (tryb nauki) — czysta logika bez Androida (testy: PiterfyLoopPlanTest).
 *
 * Pętla powtarza fragment odcinka: jedno zdanie transkrypcji ([sentenceRange]) albo cały rozdział ([chapterRange]). Wykonawca w usłudze
 * mediów ([com.eddyizm.tempus.service.PiterfyLoopRunner]) pyta [decide], kiedy wrócić na początek; ręczne przewinięcie poza pętlę
 * kończy ją ([afterUserSeek]). Opóźnienie następnego sprawdzenia uwzględnia prędkość odtwarzania, więc przy 1,5× powrót też jest na czas.
 */
object PiterfyLoopPlan {
    enum class Kind { SENTENCE, CHAPTER, ONCE }

    /**
     * [number]: numer zdania albo rozdziału (od 1) do podpisu „Pętla: zdanie 3 ×2”; [count]: ile razy fragment zagrał od początku pętli
     * (zaczynamy od 1); [maxRepeats] > 0: po tylu powtórzeniach pętla sama się kończy (0 = bez końca).
     */
    data class Loop(
        val episodeId: String,
        val kind: Kind,
        val startMs: Long,
        val endMs: Long,
        val number: Int = 0,
        val count: Int = 1,
        val maxRepeats: Int = 0,
    )

    const val MIN_LENGTH_MS = 600L
    /** Zdanie dłuższe niż to jest przycinane (zlepek bez kropek w transkrypcji bez interpunkcji). */
    const val MAX_SENTENCE_MS = 30_000L
    const val MAX_SENTENCE_SEGMENTS = 6
    /** Wracamy odrobinę przed końcem, żeby nie złapać początku następnego zdania. */
    const val EARLY_MS = 60L
    /** Ręczne przewinięcie nie dalej niż tyle poza pętlę nie kończy jej (dokładność przewijania). */
    const val SEEK_TOLERANCE_MS = 500L
    const val MIN_DELAY_MS = 15L
    const val MAX_DELAY_MS = 400L
    /** Szacowana prędkość mowy, gdy segment nie ma końca: ok. 15 znaków na sekundę. */
    private const val MS_PER_CHAR = 65L

    private val SENTENCE_END = Regex("[.!?…][\"”’)»]*\\s*$")

    private fun endsSentence(text: String) = SENTENCE_END.containsMatchIn(text.trim())

    private fun estimatedEnd(segment: PiterfyTranscriptModel.Segment): Long =
        segment.endMs ?: (segment.startMs + segment.text.length * MS_PER_CHAR)

    /**
     * Zdanie zawierające segment [index]: rozszerzone wstecz do segmentu po końcu poprzedniego zdania, a w przód do końca zdania
     * (maksymalnie [MAX_SENTENCE_SEGMENTS] segmentów i [MAX_SENTENCE_MS]). null dla transkrypcji bez czasów albo indeksu spoza listy.
     */
    @JvmStatic
    @JvmOverloads
    fun sentenceRange(transcript: PiterfyTranscriptModel.Transcript, index: Int, episodeId: String, maxRepeats: Int = 0, kind: Kind = Kind.SENTENCE): Loop? {
        val segments = transcript.segments
        if (!transcript.timed || index !in segments.indices) return null
        var first = index
        while (first > 0 && index - first < MAX_SENTENCE_SEGMENTS - 1 && !endsSentence(segments[first - 1].text) &&
            segments[index].startMs - segments[first - 1].startMs < MAX_SENTENCE_MS) first--
        var last = index
        while (last + 1 < segments.size && last - first < MAX_SENTENCE_SEGMENTS - 1 && !endsSentence(segments[last].text) &&
            estimatedEnd(segments[last + 1]) - segments[first].startMs < MAX_SENTENCE_MS) last++
        val start = segments[first].startMs
        val end = max(start + MIN_LENGTH_MS, min(estimatedEnd(segments[last]), start + MAX_SENTENCE_MS))
        return Loop(episodeId, kind, start, end, sentenceNumber(segments, first), 1, maxRepeats)
    }

    /** Numer zdania (od 1) zaczynającego się w segmencie [first]: 1 + liczba wcześniejszych segmentów kończących zdanie. */
    @JvmStatic
    fun sentenceNumber(segments: List<PiterfyTranscriptModel.Segment>, first: Int): Int {
        var n = 1
        for (i in 0 until first.coerceAtMost(segments.size)) if (endsSentence(segments[i].text)) n++
        return n
    }

    /** Rozdział, w którym jest [positionMs] (jego początek i koniec). null, gdy odcinek nie ma rozdziałów. */
    @JvmStatic
    fun chapterRange(chapters: List<PiterfyChapters.Chapter>, positionMs: Long, episodeId: String): Loop? {
        if (chapters.isEmpty()) return null
        val index = PiterfyChapters.indexAt(chapters, positionMs).coerceIn(0, chapters.size - 1)
        val chapter = chapters[index]
        if (chapter.endMs - chapter.startMs < MIN_LENGTH_MS) return null
        return Loop(episodeId, Kind.CHAPTER, chapter.startMs, chapter.endMs, index + 1)
    }

    /** Jednorazowe odtworzenie fragmentu („Odtwórz zdanie” z podpowiedzi słowa i z fiszki): gra raz i się zatrzymuje. */
    @JvmStatic
    fun once(episodeId: String, startMs: Long, endMs: Long): Loop =
        Loop(episodeId, Kind.ONCE, startMs.coerceAtLeast(0L), max(startMs + MIN_LENGTH_MS, endMs), 0, 1, 1)

    /** Koniec zdania szacowany z długości tekstu, gdy znamy tylko jego początek (fiszka z zapisanym początkiem zdania). */
    @JvmStatic
    fun estimatedEndMs(startMs: Long, sentence: String): Long =
        startMs + (sentence.length * MS_PER_CHAR).coerceIn(2_000L, 12_000L)

    sealed class Decision {
        /** Wróć na początek pętli (albo zakończ ją, gdy [Loop.maxRepeats] już zagrane). */
        object Restart : Decision()
        /** Sprawdź ponownie za [delayMs] (czas zegarowy, już po przeliczeniu prędkości). */
        class Wait(val delayMs: Long) : Decision()
    }

    /** Czy pętla ma już dość powtórzeń. */
    @JvmStatic
    fun finished(loop: Loop): Boolean = loop.maxRepeats > 0 && loop.count >= loop.maxRepeats

    /** Pętla po kolejnym powrocie na początek (licznik rośnie). */
    @JvmStatic
    fun restarted(loop: Loop): Loop = loop.copy(count = loop.count + 1)

    /**
     * Co zrobić, gdy odtwarzanie jest w [positionMs] przy prędkości [speed]: wrócić (pozycja dotarła do końca) albo poczekać.
     * Pozycja daleko za końcem też wymusza powrót, a o wyjściu z pętli decyduje [afterUserSeek].
     */
    @JvmStatic
    fun decide(loop: Loop, positionMs: Long, speed: Float): Decision {
        val remaining = loop.endMs - EARLY_MS - positionMs
        if (remaining <= 0L) return Decision.Restart
        val s = if (speed.isFinite() && speed > 0f) speed else 1f
        val wait = (remaining / s).toLong()
        return Decision.Wait(wait.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS))
    }

    /** Pętla po ręcznym przewinięciu do [toMs]: ta sama, gdy cel leży w pętli (z tolerancją), albo null (pętla się kończy). */
    @JvmStatic
    fun afterUserSeek(loop: Loop, toMs: Long): Loop? =
        if (toMs >= loop.startMs - SEEK_TOLERANCE_MS && toMs <= loop.endMs + SEEK_TOLERANCE_MS) loop else null
}
