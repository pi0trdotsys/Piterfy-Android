package com.eddyizm.tempus.util

/**
 * Piterfy: rozdziały odcinka podcastu. Czysty model bez Androida (testy jednostkowe): z surowych ramek (ID3 CHAP) buduje uporządkowaną
 * listę rozdziałów i wskazuje bieżący rozdział dla pozycji odtwarzania.
 */
object PiterfyChapters {
    /** [auto]: rozdział wyznaczony automatycznie (znaczniki czasu z opisu odcinka albo segmentacja transkrypcji), nie przez autora audycji. */
    data class Chapter(val startMs: Long, val endMs: Long, val title: String, val auto: Boolean = false)

    /**
     * Rozdział tak, jak przychodzi z pliku albo serwera: tytuł może być pusty, koniec może być nieznany (-1) albo niespójny.
     * [source] (tylko serwer): `id3`, `rss`, `notes` (znaczniki czasu z opisu) albo `transcript` (segmentacja transkrypcji).
     */
    data class Raw(val startMs: Long, val endMs: Long, val title: String?, val source: String? = null) {
        val auto: Boolean get() = source == "notes" || source == "transcript"
    }

    /** „Spis treści” pokazujemy już od jednego rozdziału; odcinek bez rozdziałów go nie ma (bez pustych ekranów). */
    const val MIN_CHAPTERS = 1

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
            Chapter(r.startMs, end, r.title?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle(i + 1), r.auto)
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

    /** Poprzedni rozdział w ciągu pierwszych tylu ms bieżącego; później „poprzedni” wraca na początek bieżącego (jak w odtwarzaczach audio). */
    const val RESTART_THRESHOLD_MS = 3_000L

    /** Dokąd przewinąć po „poprzedni rozdział”: początek bieżącego (gdy trwa dłużej niż próg) albo poprzedniego; null, gdy nie ma rozdziałów. */
    @JvmStatic
    fun previousStartMs(chapters: List<Chapter>, positionMs: Long): Long? {
        if (chapters.isEmpty()) return null
        val i = indexAt(chapters, positionMs)
        if (i < 0) return chapters[0].startMs
        val current = chapters[i]
        return if (i == 0 || positionMs - current.startMs > RESTART_THRESHOLD_MS) current.startMs else chapters[i - 1].startMs
    }

    /** Dokąd przewinąć po „następny rozdział”: początek następnego; null, gdy bieżący jest ostatnim. */
    @JvmStatic
    fun nextStartMs(chapters: List<Chapter>, positionMs: Long): Long? =
        chapters.firstOrNull { it.startMs > positionMs + 500L }?.startMs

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
