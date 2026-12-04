package com.eddyizm.tempus.util

import java.text.Normalizer
import java.util.Random

/**
 * Piterfy: czysta logika list w Bibliotece (albumy, wykonawcy, playlisty): filtry łączone (AND), sortowanie, litery do paska
 * szybkiego przewijania i liczba kolumn. Bez Androida, żeby dało się ją sprawdzić testem jednostkowym i policzyć poza głównym
 * wątkiem na kilku tysiącach pozycji.
 *
 * Wejściem jest lekki [Entry] (kopia potrzebnych pól z AlbumID3/ArtistID3 z numerem `ref` pozycji w liście źródłowej), więc
 * wynik to lista numerów `ref`, a ekran sam odwzorowuje je z powrotem na obiekty.
 */
object PiterfyLibraryPlan {
    enum class Layout {
        GRID, LIST;

        fun toggled() = if (this == GRID) LIST else GRID
    }

    /** `alphabetic`: tylko takie sortowanie ma sens dla paska liter (po nazwie albo po wykonawcy). */
    enum class Sort(val alphabetic: Boolean) {
        NAME(true), ARTIST(true), YEAR(false), RECENTLY_ADDED(false), RECENTLY_PLAYED(false), MOST_PLAYED(false),
        ALBUM_COUNT(false), RANDOM(false)
    }

    data class Entry @JvmOverloads constructor(
        val ref: Int,
        val name: String?,
        val artist: String? = null,
        val year: Int = 0,
        val genre: String? = null,
        val createdMs: Long = 0L,
        val playedMs: Long = 0L,
        val playCount: Long = 0L,
        val starred: Boolean = false,
        val downloaded: Boolean = false,
        val albumCount: Int = 0,
    )

    data class Filters(
        val downloaded: Boolean = false,
        val starred: Boolean = false,
        val genre: String? = null,
        val recentlyAdded: Boolean = false,
    ) {
        val count get() = listOf(downloaded, starred, genre != null, recentlyAdded).count { it }
        val active get() = count > 0
    }

    data class Stop(val letter: Char, val position: Int)
    data class Genre(val name: String, val count: Int)

    /** „Ostatnio dodane”: albumy z ostatnich tylu dni. */
    const val RECENT_DAYS = 30
    private const val DAY_MS = 24L * 60 * 60 * 1000

    // ── klucze i litery ──

    /** Mała litera bez znaków diakrytycznych (Ą→a, Ł→l, Ö→o, ß→ss); NFD nie rozkłada „ł”, „ø” itp., więc mają własną tabelę. */
    @JvmStatic
    fun fold(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase()) {
            when (ch) {
                'ł' -> sb.append('l')
                'ø' -> sb.append('o')
                'đ' -> sb.append('d')
                'ı' -> sb.append('i')
                'ß' -> sb.append("ss")
                'æ' -> sb.append("ae")
                'œ' -> sb.append("oe")
                else -> sb.append(ch)
            }
        }
        val decomposed = Normalizer.normalize(sb, Normalizer.Form.NFD)
        return decomposed.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    }

    /**
     * Klucz porządkowania: zwinięty, bez początkowej interpunkcji i cudzysłowów, opcjonalnie bez angielskiego „The ”. Pusty tekst daje
     * pusty klucz.
     */
    @JvmStatic
    @JvmOverloads
    fun sortKey(text: String?, ignoreThe: Boolean = true): String {
        var key = fold(text).trim()
        val trimmed = key.trimStart { !it.isLetterOrDigit() }
        if (trimmed.isNotEmpty()) key = trimmed
        if (ignoreThe && key.startsWith("the ") && key.length > 4) key = key.substring(4).trimStart()
        return key
    }

    /** Litera dla paska: A–Z albo '#' (cyfry, symbole i pismo nie-łacińskie). */
    @JvmStatic
    @JvmOverloads
    fun letterOf(text: String?, ignoreThe: Boolean = true): Char {
        val key = sortKey(text, ignoreThe)
        val first = key.firstOrNull() ?: return '#'
        return if (first in 'a'..'z') first.uppercaseChar() else '#'
    }

    private fun bucket(key: String) = if (key.firstOrNull() in 'a'..'z') 1 else 0     // „#” (cyfry, inne) przed literami

    private fun compareKeys(a: String?, b: String?, ignoreThe: Boolean): Int {
        val ka = sortKey(a, ignoreThe)
        val kb = sortKey(b, ignoreThe)
        val byBucket = bucket(ka).compareTo(bucket(kb))
        return if (byBucket != 0) byBucket else ka.compareTo(kb)
    }

    // ── filtry ──

    @JvmStatic
    fun matches(entry: Entry, filters: Filters, nowMs: Long): Boolean {
        if (filters.downloaded && !entry.downloaded) return false
        if (filters.starred && !entry.starred) return false
        val genre = filters.genre
        if (genre != null && fold(entry.genre).trim() != fold(genre).trim()) return false
        if (filters.recentlyAdded && !(entry.createdMs > 0 && nowMs - entry.createdMs <= RECENT_DAYS * DAY_MS)) return false
        return true
    }

    @JvmStatic
    fun filter(entries: List<Entry>, filters: Filters, nowMs: Long): List<Entry> =
        if (!filters.active) entries else entries.filter { matches(it, filters, nowMs) }

    /** Gatunki do wyboru: według liczby pozycji malejąco, potem nazwy (wielkość liter bez znaczenia; „Rock” i „rock” to jeden). */
    @JvmStatic
    fun genres(entries: List<Entry>): List<Genre> {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        for (e in entries) {
            val name = e.genre?.trim().orEmpty()
            if (name.isEmpty()) continue
            val key = fold(name).trim()
            val previous = counts[key]
            counts[key] = if (previous == null) name to 1 else previous.first to previous.second + 1
        }
        return counts.values.map { Genre(it.first, it.second) }
            .sortedWith(compareByDescending<Genre> { it.count }.thenBy { fold(it.name) })
    }

    // ── sortowanie ──

    /**
     * Posortowana kopia. Remisy rozstrzyga kolejność źródłowa (stabilne), a „losowo” zależy od `seed`, więc ta sama wartość daje ten
     * sam porządek (lista nie tasuje się przy każdym odświeżeniu filtra).
     */
    @JvmStatic
    @JvmOverloads
    fun sort(entries: List<Entry>, sort: Sort, seed: Long = 0L, ignoreThe: Boolean = true): List<Entry> {
        val comparator: Comparator<Entry> = when (sort) {
            Sort.NAME -> Comparator { a, b -> compareKeys(a.name, b.name, ignoreThe).takeIf { it != 0 } ?: compareKeys(a.artist, b.artist, ignoreThe) }
            Sort.ARTIST -> Comparator { a, b ->
                compareKeys(a.artist, b.artist, ignoreThe).takeIf { it != 0 }
                    ?: a.year.compareTo(b.year).takeIf { it != 0 } ?: compareKeys(a.name, b.name, ignoreThe)
            }
            // rok 0 = nieznany: na koniec
            Sort.YEAR -> Comparator { a, b ->
                val ya = if (a.year <= 0) Int.MAX_VALUE else a.year
                val yb = if (b.year <= 0) Int.MAX_VALUE else b.year
                ya.compareTo(yb).takeIf { it != 0 } ?: compareKeys(a.name, b.name, ignoreThe)
            }
            Sort.RECENTLY_ADDED -> Comparator { a, b -> b.createdMs.compareTo(a.createdMs).takeIf { it != 0 } ?: compareKeys(a.name, b.name, ignoreThe) }
            Sort.RECENTLY_PLAYED -> Comparator { a, b -> b.playedMs.compareTo(a.playedMs).takeIf { it != 0 } ?: compareKeys(a.name, b.name, ignoreThe) }
            Sort.MOST_PLAYED -> Comparator { a, b -> b.playCount.compareTo(a.playCount).takeIf { it != 0 } ?: compareKeys(a.name, b.name, ignoreThe) }
            Sort.ALBUM_COUNT -> Comparator { a, b -> b.albumCount.compareTo(a.albumCount).takeIf { it != 0 } ?: compareKeys(a.name, b.name, ignoreThe) }
            Sort.RANDOM -> return entries.toMutableList().also { java.util.Collections.shuffle(it, Random(seed)) }
        }
        return entries.sortedWith(comparator)
    }

    // ── pasek liter ──

    /**
     * Przystanki paska: pierwsza pozycja każdej litery w liście ustawionej alfabetycznie (kolejność pojawiania się, więc „#” jest
     * pierwszy). `labels` to teksty, po których lista jest posortowana (nazwy albo wykonawcy). Dla innego sortowania pusta lista,
     * czyli pasek zostaje ukryty.
     */
    @JvmStatic
    @JvmOverloads
    fun stops(labels: List<String?>, sort: Sort, ignoreThe: Boolean = true): List<Stop> {
        if (!sort.alphabetic) return emptyList()
        val out = ArrayList<Stop>()
        var last: Char? = null
        for ((i, label) in labels.withIndex()) {
            val letter = letterOf(label, ignoreThe)
            if (letter != last) {
                out.add(Stop(letter, i))
                last = letter
            }
        }
        // jedna litera na całej liście nie daje paska, który coś ułatwia
        return if (out.size < 2) emptyList() else out
    }

    /** Przystanek dla dotknięcia na wysokości `fraction` paska (0 = góra, 1 = dół); null, gdy nie ma przystanków. */
    @JvmStatic
    fun stopAt(stops: List<Stop>, fraction: Float): Stop? {
        if (stops.isEmpty()) return null
        val index = (fraction.coerceIn(0f, 1f) * stops.size).toInt().coerceAtMost(stops.size - 1)
        return stops[index]
    }

    /** Którą literę podświetlić, gdy pierwsza widoczna pozycja listy to `firstVisible` (ostatni przystanek nieprzekraczający pozycji). */
    @JvmStatic
    fun currentStop(stops: List<Stop>, firstVisible: Int): Int {
        var found = 0
        for ((i, s) in stops.withIndex()) if (s.position <= firstVisible) found = i else break
        return found
    }

    // ── kolumny ──

    /** Kolumny w trybie listy: 1 na telefonie, 2 od 600 dp, 3 od 960 dp (tablet, składany, poziom). */
    @JvmStatic
    fun listColumns(widthDp: Int): Int = when {
        widthDp >= 960 -> 3
        widthDp >= 600 -> 2
        else -> 1
    }

    /** Kolumny siatki z szerokości: kafel co najmniej `minTileDp`, od 2 do 8 kolumn. */
    @JvmStatic
    @JvmOverloads
    fun gridColumns(widthDp: Int, minTileDp: Int = 150): Int = ((widthDp - 32) / minTileDp).coerceIn(2, 8)

    @JvmStatic
    fun columns(layout: Layout, widthDp: Int): Int = if (layout == Layout.LIST) listColumns(widthDp) else gridColumns(widthDp)
}
