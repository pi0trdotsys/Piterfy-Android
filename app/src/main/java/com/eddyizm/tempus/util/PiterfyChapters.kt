package com.eddyizm.tempus.util

/**
 * Piterfy: rozdziały odcinka podcastu. Czysty model bez Androida (testy jednostkowe): z surowych ramek (ID3 CHAP) buduje uporządkowaną
 * listę rozdziałów i wskazuje bieżący rozdział dla pozycji odtwarzania.
 */
object PiterfyChapters {
    data class Chapter(val startMs: Long, val endMs: Long, val title: String)

    /** Rozdział tak, jak przychodzi z pliku: tytuł może być pusty, koniec może być nieznany (-1) albo niespójny. */
    data class Raw(val startMs: Long, val endMs: Long, val title: String?)

    /** Odcinek ma sens dzielić na rozdziały dopiero od dwóch. */
    const val MIN_CHAPTERS = 2

    /**
     * @param durationMs długość odcinka (0 = nieznana), potrzebna do końca ostatniego rozdziału
     * @param fallbackTitle nazwa dla rozdziału bez tytułu, z numerem od 1
     */
    @JvmStatic
    fun build(raw: List<Raw>, durationMs: Long, fallbackTitle: (Int) -> String): List<Chapter> {
        val sorted = raw.filter { it.startMs >= 0 && (durationMs <= 0 || it.startMs < durationMs) }
            .sortedBy { it.startMs }
        val unique = ArrayList<Raw>()
        for (r in sorted) {
            val last = unique.lastOrNull()
            if (last != null && last.startMs == r.startMs) {
                if (last.title.isNullOrBlank() && !r.title.isNullOrBlank()) unique[unique.size - 1] = r   // ten sam początek: zostaje ten z tytułem
                continue
            }
            unique.add(r)
        }
        if (unique.size < MIN_CHAPTERS) return emptyList()
        return unique.mapIndexed { i, r ->
            val next = unique.getOrNull(i + 1)?.startMs
            val end = when {
                next != null -> next
                durationMs > r.startMs -> durationMs
                r.endMs > r.startMs -> r.endMs
                else -> r.startMs
            }
            Chapter(r.startMs, end, r.title?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle(i + 1))
        }
    }

    /** Numer (od 0) bieżącego rozdziału dla pozycji; -1, gdy nie ma rozdziałów albo pozycja jest przed pierwszym. */
    @JvmStatic
    fun indexAt(chapters: List<Chapter>, positionMs: Long): Int {
        var found = -1
        for (i in chapters.indices) {
            if (chapters[i].startMs <= positionMs) found = i else break
        }
        return found
    }

    /** Czas rozdziału: m:ss albo h:mm:ss. */
    @JvmStatic
    fun formatTime(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        fun two(n: Long) = n.toString().padStart(2, '0')
        return if (h > 0) "$h:${two(m)}:${two(s)}" else "$m:${two(s)}"
    }

    /** Początki rozdziałów (oprócz pierwszego od 0) do znaczników na pasku postępu, w milisekundach. */
    @JvmStatic
    fun tickTimesMs(chapters: List<Chapter>): LongArray =
        chapters.map { it.startMs }.filter { it > 0 }.toLongArray()
}
