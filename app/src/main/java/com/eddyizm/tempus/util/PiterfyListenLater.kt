package com.eddyizm.tempus.util

/**
 * Piterfy: kolejka „Do posłuchania” — jedna lista odcinków przez wszystkie audycje. Czysty model bez Androida (testy jednostkowe);
 * wpisy są niemutowalne, a każda operacja zwraca nową listę. Zapis i odtwarzanie robią [PiterfyPodcastStore] i usługa mediów.
 */
object PiterfyListenLater {
    const val CAP = 100

    /** [payload] to nieprzezroczysty opis odcinka (JSON obiektu Child), z którego aplikacja buduje element kolejki odtwarzacza. */
    data class Entry(
        val id: String,
        val title: String,
        val show: String,
        val durationSec: Int,
        val addedAt: Long,
        val payload: String,
    )

    enum class Status { ADDED, MOVED, EXISTS, FULL }

    data class Result(val list: List<Entry>, val status: Status)

    /** Dopisuje na koniec. Odcinek, który już jest na liście, zostaje na swoim miejscu (EXISTS); pełna lista nie przyjmuje nowych (FULL). */
    @JvmStatic
    fun add(list: List<Entry>, entry: Entry): Result {
        if (entry.id.isEmpty()) return Result(list, Status.EXISTS)
        if (list.any { it.id == entry.id }) return Result(list, Status.EXISTS)
        if (list.size >= CAP) return Result(list, Status.FULL)
        return Result(list + entry, Status.ADDED)
    }

    /** Wstawia jako następny (na początek). Odcinek z listy jest przesuwany na początek (MOVED); pełna lista nie przyjmuje nowych. */
    @JvmStatic
    fun addNext(list: List<Entry>, entry: Entry): Result {
        if (entry.id.isEmpty()) return Result(list, Status.EXISTS)
        val at = list.indexOfFirst { it.id == entry.id }
        if (at == 0) return Result(list, Status.EXISTS)
        if (at > 0) return Result(listOf(list[at]) + list.filterIndexed { i, _ -> i != at }, Status.MOVED)
        if (list.size >= CAP) return Result(list, Status.FULL)
        return Result(listOf(entry) + list, Status.ADDED)
    }

    /** Przesuwa wpis z pozycji [from] na pozycję [to] (poza zakresem: bez zmian). */
    @JvmStatic
    fun move(list: List<Entry>, from: Int, to: Int): List<Entry> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val mutable = list.toMutableList()
        mutable.add(to, mutable.removeAt(from))
        return mutable
    }

    @JvmStatic fun remove(list: List<Entry>, id: String): List<Entry> = list.filter { it.id != id }

    /** Odsłuchany odcinek znika z listy. */
    @JvmStatic fun markPlayed(list: List<Entry>, id: String): List<Entry> = remove(list, id)

    @JvmStatic fun contains(list: List<Entry>, id: String?): Boolean = id != null && list.any { it.id == id }

    @JvmStatic fun indexOf(list: List<Entry>, id: String?): Int = if (id == null) -1 else list.indexOfFirst { it.id == id }

    /** Wpis po odcinku [afterId]; gdy go nie ma na liście, pierwszy wpis. Null, gdy lista jest pusta albo [afterId] jest ostatni. */
    @JvmStatic
    fun nextAfter(list: List<Entry>, afterId: String?): Entry? {
        val at = indexOf(list, afterId)
        return if (at < 0) list.firstOrNull() else list.getOrNull(at + 1)
    }

    /** Co zrobić po skończeniu odcinka: nowa lista i czy zagrać następny z listy. */
    data class Finish(val list: List<Entry>, val advance: Boolean)

    /**
     * Odcinek [id] się skończył. Odsłuchany znika z listy. Następny z listy gra dopiero wtedy, gdy kolejka odtwarzacza się skończyła
     * ([queueEnded]), odcinek pochodził z listy (był na niej albo zaczął grać jako jej wpis, [startedFromList]) i coś na liście zostało.
     */
    @JvmStatic
    fun finish(list: List<Entry>, id: String, queueEnded: Boolean, startedFromList: Boolean): Finish {
        val was = contains(list, id)
        val next = if (was) remove(list, id) else list
        return Finish(next, queueEnded && (was || startedFromList) && next.isNotEmpty())
    }

    /** Wpisy od pozycji [index] do końca (do odtwarzania „od tego odcinka”). */
    @JvmStatic fun from(list: List<Entry>, index: Int): List<Entry> =
        if (index in list.indices) list.subList(index, list.size) else emptyList()

    /** Łączny czas listy w sekundach (odcinki bez znanej długości liczą się jako 0). */
    @JvmStatic fun totalSeconds(list: List<Entry>): Long = list.sumOf { it.durationSec.coerceAtLeast(0).toLong() }

    // ── zapis: jedna linia na wpis, pola rozdzielone tabulatorem, znaki specjalne z odwrotnym ukośnikiem ──

    private fun escape(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                out.append(when (text[i + 1]) { 't' -> '\t'; 'n' -> '\n'; 'r' -> '\r'; else -> text[i + 1] })
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    @JvmStatic
    fun encode(list: List<Entry>): String =
        list.joinToString("\n") { e ->
            listOf(escape(e.id), escape(e.title), escape(e.show), e.durationSec.toString(), e.addedAt.toString(), escape(e.payload))
                .joinToString("\t")
        }

    /** Odczyt odporny na uszkodzone linie (są pomijane), duplikaty id i nadmiar ponad [CAP]. */
    @JvmStatic
    fun decode(text: String?): List<Entry> {
        if (text.isNullOrEmpty()) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<Entry>()
        for (line in text.split('\n')) {
            val p = line.split('\t')
            if (p.size < 6) continue
            val id = unescape(p[0])
            if (id.isEmpty() || !seen.add(id)) continue
            out.add(Entry(id, unescape(p[1]), unescape(p[2]), p[3].toIntOrNull() ?: 0, p[4].toLongOrNull() ?: 0L, unescape(p[5])))
            if (out.size >= CAP) break
        }
        return out
    }
}
