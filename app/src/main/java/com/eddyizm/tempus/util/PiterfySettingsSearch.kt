package com.eddyizm.tempus.util

import java.text.Normalizer

/**
 * Piterfy: wyszukiwarka w Ustawieniach. Czysta logika (bez Androida): indeks składa się z opcji (tytuł, opis, grupa, słowa kluczowe),
 * zapytanie dzieli się na słowa, a opcja pasuje, gdy KAŻDE słowo występuje w którymś z pól (bez względu na wielkość liter i
 * znaki diakrytyczne: „plynne” znajduje „Płynne”). Dopasowanie do nazwy grupy pokazuje całą grupę, więc „wygląd” wypisuje opcje
 * wyglądu. Zakresy podświetlenia liczymy na oryginalnym tekście, dlatego składanie znaków jest 1:1 (długość się nie zmienia).
 */
object PiterfySettingsSearch {
    private val special = mapOf('ł' to 'l', 'Ł' to 'l', 'ø' to 'o', 'Ø' to 'o', 'đ' to 'd', 'Đ' to 'd', 'ß' to 's', 'æ' to 'a', 'Æ' to 'a',
        'œ' to 'o', 'Œ' to 'o', 'ı' to 'i')

    /** Składa tekst do małych liter bez znaków diakrytycznych, zachowując długość (każdy znak zamienia się na dokładnie jeden). */
    @JvmStatic
    fun fold(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val out = StringBuilder(text.length)
        for (c in text) {
            val mapped = special[c]
            if (mapped != null) {
                out.append(mapped)
                continue
            }
            val decomposed = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
            val base = decomposed.firstOrNull { Character.getType(it) != Character.NON_SPACING_MARK.toInt() } ?: c
            out.append(base.lowercaseChar())
        }
        return out.toString()
    }

    /** Słowa zapytania (złożone, bez pustych), najwyżej [MAX_TOKENS]. */
    @JvmStatic
    fun tokens(query: String?): List<String> =
        fold(query).split(' ', '\t', '\n').filter { it.isNotEmpty() }.distinct().take(MAX_TOKENS)

    const val MAX_TOKENS = 6

    /** Pozycja indeksu. [id] to klucz opcji albo inny jednoznaczny identyfikator. */
    data class Entry(val id: String, val title: String, val summary: String = "", val group: String = "", val keywords: String = "")

    /** Wynik: zakresy w ORYGINALNYM tytule do podświetlenia i informacja, czy dopasowanie jest tylko w opisie/grupie. */
    data class Match(val id: String, val titleRanges: List<IntRange>, val onlyOutsideTitle: Boolean)

    /** Dopasowanie jednej pozycji albo null. Pusty zapytanie nie pasuje do niczego. */
    @JvmStatic
    fun match(query: String?, entry: Entry): Match? {
        val words = tokens(query)
        if (words.isEmpty()) return null
        val title = fold(entry.title)
        val rest = fold(entry.summary) + " " + fold(entry.group) + " " + fold(entry.keywords)
        for (word in words) {
            if (!title.contains(word) && !rest.contains(word)) return null
        }
        val ranges = titleRanges(words, title)
        return Match(entry.id, ranges, ranges.isEmpty())
    }

    /** Zakresy wszystkich wystąpień słów zapytania w (już złożonym) tytule, scalone i posortowane. */
    private fun titleRanges(words: List<String>, foldedTitle: String): List<IntRange> {
        val found = ArrayList<IntRange>()
        for (word in words) {
            var from = 0
            while (true) {
                val at = foldedTitle.indexOf(word, from)
                if (at < 0) break
                found.add(at until at + word.length)
                from = at + word.length
            }
        }
        if (found.isEmpty()) return emptyList()
        found.sortBy { it.first }
        val merged = ArrayList<IntRange>()
        var current = found[0]
        for (range in found.drop(1)) {
            if (range.first <= current.last + 1) {
                current = current.first..maxOf(current.last, range.last)
            } else {
                merged.add(current)
                current = range
            }
        }
        merged.add(current)
        return merged
    }

    /** Zakresy podświetlenia w tytule dla zapytania (do ponownego podświetlania bez przeliczania całego indeksu). */
    @JvmStatic
    fun highlight(query: String?, title: String?): List<IntRange> {
        val words = tokens(query)
        return if (words.isEmpty() || title.isNullOrEmpty()) emptyList() else titleRanges(words, fold(title))
    }

    /** Wszystkie pasujące pozycje w kolejności indeksu. */
    @JvmStatic
    fun search(query: String?, entries: List<Entry>): List<Match> = entries.mapNotNull { match(query, it) }
}
