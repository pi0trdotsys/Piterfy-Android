package com.eddyizm.tempus.util

import java.util.Locale

/**
 * Piterfy: tryb nauki języków, czysta logika słów w transkrypcji (bez Androida, testy: PiterfyLearnWordsTest).
 *
 * [wordAt] wyznacza słowo pod palcem z pozycji znaku (`TextView.getOffsetForPosition`): litery wszystkich alfabetów (polskie i hiszpańskie
 * znaki diakrytyczne, ñ, ü, ß, cyrylica…) i cyfry, a w środku słowa także apostrof (l'amour, don't, d’accord) i łącznik (check-in,
 * porte-monnaie), o ile po obu stronach jest litera albo cyfra. Samotna interpunkcja, spacje i liczby bez liter nie są słowem.
 * [sentenceAround] zwraca zdanie z tego słowa jako kontekst do fiszki.
 */
object PiterfyLearnWords {
    /** Zakres słowa w tekście: [start] włącznie, [end] wyłącznie. */
    data class Span(val start: Int, val end: Int) {
        val length: Int get() = end - start
    }

    const val MAX_WORD_CHARS = 40
    const val MAX_SENTENCE_CHARS = 300

    private fun isWordChar(c: Char) = Character.isLetterOrDigit(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt()
    private fun isJoiner(c: Char) = c == '\'' || c == '’' || c == 'ʼ' || c == '`' || c == '-' || c == '‑'

    /** Znak [i] jest częścią słowa: litera/cyfra albo apostrof/łącznik między dwiema literami/cyframi. */
    private fun inWord(text: CharSequence, i: Int): Boolean {
        if (i !in text.indices) return false
        val c = text[i]
        if (isWordChar(c)) return true
        return isJoiner(c) && i > 0 && i + 1 < text.length && isWordChar(text[i - 1]) && isWordChar(text[i + 1])
    }

    /**
     * Słowo, na które wskazuje [offset] (pozycja kursora z `getOffsetForPosition`, czyli granica między znakami). Dotknięcie tuż za
     * ostatnią literą też trafia w to słowo. null: spacja, interpunkcja, poza tekstem albo „słowo” bez żadnej litery (sama liczba).
     */
    @JvmStatic
    fun wordAt(text: CharSequence, offset: Int): Span? {
        if (text.isEmpty()) return null
        val at = when {
            inWord(text, offset) -> offset
            inWord(text, offset - 1) -> offset - 1
            else -> return null
        }
        var start = at
        while (start > 0 && inWord(text, start - 1)) start--
        var end = at + 1
        while (end < text.length && inWord(text, end)) end++
        if (end - start > MAX_WORD_CHARS) return null
        return if (isLearnable(text.subSequence(start, end))) Span(start, end) else null
    }

    /** Czy to coś do nauczenia: ma co najmniej jedną literę (same cyfry nie). */
    @JvmStatic
    fun isLearnable(word: CharSequence): Boolean = word.any { Character.isLetter(it) }

    /** Klucz do porównywania słów (bez wielkości liter): „Hola”, „hola” i „HOLA” to to samo słowo. */
    @JvmStatic
    fun key(word: String): String = word.trim().lowercase(Locale.ROOT)

    private fun isSentenceEnd(c: Char) = c == '.' || c == '!' || c == '?' || c == '…' || c == '\n'

    /**
     * Zdanie, w którym leży słowo [start]..[end] (wyłącznie): od poprzedniego końca zdania (. ! ? …) do następnego, z przyciętymi
     * białymi znakami. Zdanie dłuższe niż [MAX_SENTENCE_CHARS] jest przycięte do okolicy słowa. Pusty tekst daje pusty wynik.
     */
    @JvmStatic
    fun sentenceAround(text: String, start: Int, end: Int): String {
        if (text.isBlank()) return ""
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        var from = s
        while (from > 0 && !isSentenceEnd(text[from - 1])) from--
        var to = e
        while (to < text.length) {
            val last = isSentenceEnd(text[to])
            to++
            if (last) break
        }
        var sentence = text.substring(from, to).trim()
        if (sentence.length > MAX_SENTENCE_CHARS) {
            val relative = (s - from).coerceIn(0, sentence.length)
            val half = MAX_SENTENCE_CHARS / 2
            val a = (relative - half).coerceAtLeast(0)
            val b = (a + MAX_SENTENCE_CHARS).coerceAtMost(sentence.length)
            sentence = (if (a > 0) "…" else "") + sentence.substring(a, b).trim() + (if (b < sentence.length) "…" else "")
        }
        return sentence
    }

    /** Słowo oczyszczone z obramowania apostrofem albo łącznikiem na brzegach. */
    @JvmStatic
    fun clean(word: String): String = word.trim().trim { isJoiner(it) || it.isWhitespace() }
}
