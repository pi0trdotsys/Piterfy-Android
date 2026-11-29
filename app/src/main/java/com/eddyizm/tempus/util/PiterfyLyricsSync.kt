package com.eddyizm.tempus.util

/**
 * Piterfy: czysta logika trybu karaoke (bez Androida, testy: PiterfyLyricsSyncTest): parser LRC (także osadzonego w zwykłym
 * tekście z serwera i z rozszerzeniem „enhanced” <mm:ss.xx>), szybkie wyznaczanie bieżącej linii (wyszukiwanie binarne),
 * wznawianie śledzenia po ręcznym przewijaniu oraz skala czcionki (z osobnym mnożnikiem dla telewizora).
 * Wypełnienie linii i styl sąsiednich linii: PiterfyLyricsKaraoke.
 */
object PiterfyLyricsSync {
    data class Entry(val start: Int, val text: String)
    data class Parsed(val offset: Int, val lines: List<Entry>)

    private val TIME = Regex("\\[(\\d{1,4}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val WORD_TIME = Regex("<\\d{1,4}:\\d{2}(?:[.:]\\d{1,3})?>")
    private val OFFSET = Regex("\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val META = Regex("^\\s*\\[[A-Za-z]{1,12}:[^\\]]*]\\s*$")

    /** Tekst z minimum tylu ostemplowanych linii uznajemy za LRC (pojedyncza linia ze znacznikiem to zwykle przypadek). */
    const val MIN_LRC_LINES = 2

    /** Po ilu ms od ostatniego ruchu (ręczne przewijanie) wracamy do śledzenia; na TV dłużej, bo pilot jest wolniejszy. */
    const val RESUME_MS = 4_000L
    const val RESUME_TV_MS = 9_000L

    /** Poziomy rozmiaru czcionki (ustawienie `piterfy_lyrics_size` to indeks 0–4, domyślnie 2 = normalny). */
    val SCALES = floatArrayOf(0.8f, 0.9f, 1f, 1.25f, 1.55f)
    const val DEFAULT_STEP = 2
    /** Na telewizorze oglądamy z kilku metrów, więc cały tekst jest większy. */
    const val TV_BOOST = 1.4f

    /** Parsuje LRC; linie bez znacznika czasu są pomijane, a wiele znaczników w jednej linii daje wiele wpisów. Wynik posortowany. */
    @JvmStatic
    fun parseLrc(text: String?): Parsed {
        if (text.isNullOrBlank()) return Parsed(0, emptyList())
        var offset = 0
        val out = ArrayList<Entry>()
        for (raw in text.split("\n")) {
            val line = raw.trimEnd('\r')
            OFFSET.find(line)?.let { offset = it.groupValues[1].toIntOrNull() ?: offset }
            val times = TIME.findAll(line).toList()
            if (times.isEmpty()) continue
            val value = WORD_TIME.replace(line.substring(times.last().range.last + 1), "").trim()
            for (t in times) out.add(Entry(startMs(t), value))
        }
        out.sortBy { it.start }   // sortBy jest stabilne: równe czasy zachowują kolejność z pliku
        return Parsed(offset, out)
    }

    private fun startMs(match: MatchResult): Int {
        val fraction = match.groupValues[3]
        val ms = if (fraction.isEmpty()) 0 else (fraction + "00").substring(0, 3).toInt()
        return match.groupValues[1].toInt() * 60_000 + match.groupValues[2].toInt() * 1000 + ms
    }

    /** Czy zwykły tekst (np. odpowiedź starszego serwera) tak naprawdę zawiera LRC. */
    @JvmStatic
    fun looksLikeLrc(text: String?): Boolean = parseLrc(text).lines.size >= MIN_LRC_LINES

    /** LRC bez znaczników czasu i metadanych ([ar:], [offset:]…) do pokazania bez synchronizacji (puste linie zostają); tekst bez znaczników czasu wraca bez zmian. */
    @JvmStatic
    fun stripTags(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        if (!TIME.containsMatchIn(text)) return text   // zwykły tekst (np. „[Chorus: x2]”) zostaje nietknięty
        return text.split("\n").map { it.trimEnd('\r') }
            .filterNot { META.matches(it) }
            .joinToString("\n") { WORD_TIME.replace(TIME.replace(it, ""), "").trim() }
    }

    /**
     * Indeks bieżącej linii: ostatniej, której start <= pozycja + offset (-1 przed pierwszą). `starts` musi być posortowane
     * rosnąco; wyszukiwanie binarne zamiast przeglądania całej listy co 200 ms. Dodatni `offset` pokazuje linię wcześniej.
     */
    @JvmStatic
    fun activeIndex(starts: IntArray, position: Long, offset: Int): Int {
        val at = position + offset
        var low = 0
        var high = starts.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (starts[mid] <= at) { found = mid; low = mid + 1 } else high = mid - 1
        }
        return found
    }

    /** Czas (ms utworu), do którego przewija dotknięcie linii; zawsze >= 0. */
    @JvmStatic
    fun seekTarget(start: Int, offset: Int): Long = maxOf(0L, start.toLong() - offset)

    /**
     * Czy po ręcznym przewijaniu wrócić do śledzenia: tylko gdy palec nie dotyka listy i od ostatniego ruchu minął
     * `resumeMs`. `lastActivityAt` to zegar monotoniczny (elapsedRealtime), 0 = brak ruchu.
     */
    @JvmStatic
    fun shouldResume(following: Boolean, touching: Boolean, lastActivityAt: Long, now: Long, resumeMs: Long): Boolean =
        !following && !touching && lastActivityAt > 0 && now - lastActivityAt >= resumeMs

    @JvmStatic
    fun resumeDelayMs(tv: Boolean): Long = if (tv) RESUME_TV_MS else RESUME_MS

    /** Zawsze poprawny indeks poziomu rozmiaru (z ustawień przychodzi tekst, więc śmieci → domyślny). */
    @JvmStatic
    fun stepFrom(raw: String?): Int = raw?.trim()?.toIntOrNull()?.takeIf { it in SCALES.indices } ?: DEFAULT_STEP

    /** Największy poziom rozmiaru (dla wyłączania przycisku A+). */
    @JvmStatic
    fun maxStep(): Int = SCALES.size - 1

    @JvmStatic
    fun stepBy(step: Int, delta: Int): Int = (step + delta).coerceIn(0, SCALES.size - 1)

    /** Mnożnik rozmiaru czcionki tekstu dla poziomu `step` (na telewizorze dodatkowo TV_BOOST). */
    @JvmStatic
    fun scale(step: Int, tv: Boolean): Float = SCALES[step.coerceIn(0, SCALES.size - 1)] * if (tv) TV_BOOST else 1f
}
