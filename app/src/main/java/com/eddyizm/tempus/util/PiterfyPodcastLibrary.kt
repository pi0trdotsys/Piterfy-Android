package com.eddyizm.tempus.util

import com.google.gson.Gson

/**
 * Piterfy: czysta logika biblioteki podcastów (bez Androida): postęp odcinka, „nowe” i „nieodsłuchane”, filtry chipami, sortowanie
 * oraz indeks odcinków audycji do znaczków na siatce. Stan odsłuchania pochodzi z biblioteki synchronizowanej z serwerem
 * (`episodes[id] = {position, duration, completed}`, wspólnej z aplikacją i stroną), więc nie ma tu własnego zapisu „ukończone”.
 */
object PiterfyPodcastLibrary {
    /** Odcinek jest „nowy”, gdy powstał w ciągu tylu ms i nie był jeszcze zaczęty. */
    const val NEW_WINDOW_MS = 7L * 24L * 3600L * 1000L

    /** Wskaźnik postępu pokazujemy od tylu odsłuchanych sekund (poniżej to przypadkowe dotknięcie). */
    const val MIN_SHOWN_MS = PiterfyContinue.MIN_RESUME_MS   // jedna zasada „zaczęte” dla listy odcinków i „Kontynuuj”

    enum class Filter(val key: String) {
        ALL("all"), UNPLAYED("unplayed"), DOWNLOADED("downloaded"), CHAPTERS("chapters"), TRANSCRIPT("transcript");

        companion object {
            @JvmStatic fun of(key: String?): Filter = values().firstOrNull { it.key == key } ?: ALL
        }
    }

    enum class Order(val key: String) {
        NEWEST("newest"), OLDEST("oldest");

        companion object {
            @JvmStatic fun of(key: String?): Order = values().firstOrNull { it.key == key } ?: NEWEST
        }
    }

    /** Postęp odcinka z biblioteki: pozycja i długość w ms oraz znacznik ukończenia (serwer: reszta ≤ min(15 s, 5%)). */
    data class Progress(val positionMs: Long, val durationMs: Long, val completed: Boolean) {
        companion object { val NONE = Progress(0L, 0L, false) }
    }

    /**
     * Wiersz listy odcinków. [chapters] i [transcript] to wiedza z wcześniejszych sprawdzeń (null = jeszcze nie sprawdzano), bo
     * serwer nie podaje listy odcinków z rozdziałami ani transkrypcją.
     */
    data class Row(
        val id: String,
        val title: String,
        val createdMs: Long,
        val durationSec: Int,
        val downloaded: Boolean,
        val progress: Progress,
        val chapters: Boolean? = null,
        val transcript: Boolean? = null,
    )

    /** Ułamek odsłuchania 0..1 (ukończony = 1); 0, gdy nie znamy długości. */
    @JvmStatic
    fun fraction(progress: Progress, fallbackDurationSec: Int = 0): Float {
        if (progress.completed) return 1f
        val duration = if (progress.durationMs > 0L) progress.durationMs else fallbackDurationSec * 1000L
        if (duration <= 0L || progress.positionMs <= 0L) return 0f
        return (progress.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    }

    /** Czy pokazać pasek postępu: zaczęty (co najmniej [MIN_SHOWN_MS]) i jeszcze nie ukończony. */
    @JvmStatic
    fun inProgress(progress: Progress): Boolean = !progress.completed && progress.positionMs >= MIN_SHOWN_MS

    @JvmStatic
    fun isUnplayed(row: Row): Boolean = !row.progress.completed

    @JvmStatic
    fun isNew(row: Row, nowMs: Long): Boolean {
        if (row.progress.completed || row.progress.positionMs > 0L || row.createdMs <= 0L) return false
        val age = nowMs - row.createdMs
        return age in 0..NEW_WINDOW_MS
    }

    @JvmStatic
    fun unplayedCount(rows: List<Row>): Int = rows.count { isUnplayed(it) }

    @JvmStatic
    fun newCount(rows: List<Row>, nowMs: Long): Int = rows.count { isNew(it, nowMs) }

    @JvmStatic
    fun matches(row: Row, filter: Filter): Boolean = when (filter) {
        Filter.ALL -> true
        Filter.UNPLAYED -> isUnplayed(row)
        Filter.DOWNLOADED -> row.downloaded
        Filter.CHAPTERS -> row.chapters == true
        Filter.TRANSCRIPT -> row.transcript == true
    }

    /** Sortowanie stabilne: po dacie (najnowsze albo najstarsze), przy remisie po tytule. Odcinki bez daty lądują na końcu. */
    @JvmStatic
    fun sort(rows: List<Row>, order: Order): List<Row> {
        val dated = rows.filter { it.createdMs > 0L }
        val undated = rows.filter { it.createdMs <= 0L }.sortedBy { it.title.lowercase() }
        val byDate = when (order) {
            Order.NEWEST -> dated.sortedWith(compareByDescending<Row> { it.createdMs }.thenBy { it.title.lowercase() })
            Order.OLDEST -> dated.sortedWith(compareBy<Row> { it.createdMs }.thenBy { it.title.lowercase() })
        }
        return byDate + undated
    }

    @JvmStatic
    fun apply(rows: List<Row>, filter: Filter, order: Order): List<Row> = sort(rows.filter { matches(it, filter) }, order)

    /** Pierwszy odcinek, który warto zagrać po „Odtwórz”: najstarszy nieodsłuchany (serie), a gdy wszystko słuchane, najnowszy. */
    @JvmStatic
    fun playNext(rows: List<Row>): Row? {
        val sorted = sort(rows, Order.OLDEST)
        val inProgress = sorted.filter { inProgress(it.progress) }.maxByOrNull { it.progress.positionMs }
        return inProgress ?: sorted.firstOrNull { isUnplayed(it) } ?: sorted.lastOrNull()
    }

    /** Ile minut zostało do końca (zaokrąglone w górę); null, gdy odcinek ukończony, niezaczęty albo bez długości. */
    @JvmStatic
    fun remainingMinutes(progress: Progress, fallbackDurationSec: Int = 0): Int? {
        if (!inProgress(progress)) return null
        val duration = if (progress.durationMs > 0L) progress.durationMs else fallbackDurationSec * 1000L
        if (duration <= 0L) return null
        val left = (duration - progress.positionMs).coerceAtLeast(0L)
        return ((left + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    }

    // ── indeks odcinków audycji (znaczki „nieodsłuchane” na siatce) ──

    /** Odcinek w indeksie audycji: tylko to, co trzeba do liczenia (id, data utworzenia, długość). */
    data class Stub(val id: String, val createdMs: Long, val durationSec: Int)

    /** Indeks jednej audycji; [fetchedAt] to czas pobrania z serwera (ms). */
    data class ShowIndex(val fetchedAt: Long, val stubs: List<Stub>)

    /** Indeks wygasa po tylu ms; stary pokazujemy od razu, a odświeżamy w tle. */
    const val INDEX_TTL_MS = 6L * 3600L * 1000L

    @JvmStatic
    fun indexStale(index: ShowIndex?, nowMs: Long): Boolean = index == null || nowMs - index.fetchedAt > INDEX_TTL_MS || index.fetchedAt > nowMs

    /** Znaczek audycji: ile odcinków nieodsłuchanych i ile z nich jest nowych. */
    data class Badge(val unplayed: Int, val fresh: Int)

    @JvmStatic
    fun badge(stubs: List<Stub>, progressOf: (String) -> Progress, nowMs: Long): Badge {
        var unplayed = 0
        var fresh = 0
        for (stub in stubs) {
            val progress = progressOf(stub.id)
            val row = Row(stub.id, "", stub.createdMs, stub.durationSec, false, progress)
            if (isUnplayed(row)) unplayed++
            if (isNew(row, nowMs)) fresh++
        }
        return Badge(unplayed, fresh)
    }

    /** Tekst znaczka: liczba, a od 100 „99+”; pusty tekst, gdy nie ma nieodsłuchanych. */
    @JvmStatic
    fun badgeText(count: Int): String = when {
        count <= 0 -> ""
        count > 99 -> "99+"
        else -> count.toString()
    }

    private val gson = Gson()

    /** Zapis indeksu jako obiekt `{ "entries": {...} }` (z polem o znanym typie Gson czyta mapę bez TypeToken). */
    @JvmStatic
    fun encodeIndex(map: Map<String, ShowIndex>): String = gson.toJson(RawIndex(map))

    @JvmStatic
    fun decodeIndex(json: String?): Map<String, ShowIndex> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val raw = gson.fromJson(json, RawIndex::class.java) ?: return emptyMap()
            // R8 bez sygnatur generycznych potrafi oddać wartości jako LinkedTreeMap;
            // odrzucamy takie wpisy zamiast wywalać się ClassCastException przy użyciu.
            raw.entries.orEmpty().filterValues { it is ShowIndex }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private class RawIndex(val entries: Map<String, ShowIndex>? = null)

    // ── wiedza o rozdziałach i transkrypcji (wyniki sprawdzeń, trwałe) ──

    const val FLAG_CHAPTERS = 1
    const val FLAG_TRANSCRIPT = 2
    const val FLAG_CHECKED_CHAPTERS = 4
    const val FLAG_CHECKED_TRANSCRIPT = 8

    @JvmStatic
    fun withChapters(flags: Int, has: Boolean): Int = (flags or FLAG_CHECKED_CHAPTERS).let { if (has) it or FLAG_CHAPTERS else it and FLAG_CHAPTERS.inv() }

    @JvmStatic
    fun withTranscript(flags: Int, has: Boolean): Int = (flags or FLAG_CHECKED_TRANSCRIPT).let { if (has) it or FLAG_TRANSCRIPT else it and FLAG_TRANSCRIPT.inv() }

    /** true / false, gdy już sprawdzano, null, gdy nie. */
    @JvmStatic
    fun chaptersKnown(flags: Int): Boolean? = if (flags and FLAG_CHECKED_CHAPTERS == 0) null else flags and FLAG_CHAPTERS != 0

    @JvmStatic
    fun transcriptKnown(flags: Int): Boolean? = if (flags and FLAG_CHECKED_TRANSCRIPT == 0) null else flags and FLAG_TRANSCRIPT != 0

    /** Które odcinki trzeba jeszcze sprawdzić dla danego filtra (tylko niesprawdzone; najnowsze pierwsze, najwyżej [limit]). */
    @JvmStatic
    fun toProbe(rows: List<Row>, filter: Filter, limit: Int): List<Row> {
        val candidates = when (filter) {
            Filter.CHAPTERS -> rows.filter { it.chapters == null }
            Filter.TRANSCRIPT -> rows.filter { it.transcript == null }
            else -> emptyList()
        }
        return sort(candidates, Order.NEWEST).take(limit)
    }

    // ── opis odcinka (tekst z tagu „comment”; w opisach z RSS bywa HTML) ──

    private val tag = Regex("<[^>]+>")
    private val lineBreaks = Regex("(?i)<\\s*br\\s*/?\\s*>|</\\s*(p|div|li|h[1-6]|ul|ol)\\s*>")
    private val spaces = Regex("[ \\t\\u00A0]+")
    private val manyBlankLines = Regex("\\n{3,}")

    /**
     * Zamienia opis na bezpieczny zwykły tekst: bez znaczników (skrypty i style znikają razem z treścią), z zachowanymi akapitami
     * i z odkodowanymi podstawowymi encjami. Linki zostają jako adresy tekstem (aktywuje je widok). Null, gdy nic nie zostaje.
     */
    @JvmStatic
    fun plainDescription(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var text = raw.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\s*\\1\\s*>"), " ")
        text = text.replace(lineBreaks, "\n").replace(tag, " ")
        text = text.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")
        text = text.replace("\r", "")
            .lines().joinToString("\n") { spaces.replace(it, " ").trim() }
        text = manyBlankLines.replace(text, "\n\n").trim()
        return text.ifEmpty { null }
    }

    /** Skrót opisu do podglądu: do [max] znaków, cięty na granicy słowa, z „…” gdy skrócono. */
    @JvmStatic
    fun shorten(text: String, max: Int): String {
        if (text.length <= max || max <= 1) return text
        val cut = text.substring(0, max)
        val space = cut.lastIndexOf(' ')
        val base = if (space > max / 2) cut.substring(0, space) else cut
        return base.trimEnd(',', ';', ':', '-', ' ') + "…"
    }

    /** Odstęp w dniach do podpisu daty: dziś / wczoraj / dd.MM (formatowanie tekstu robi widok; tu tylko klasyfikacja). */
    enum class Age { TODAY, YESTERDAY, THIS_WEEK, OLDER, UNKNOWN }

    @JvmStatic
    fun ageOf(createdMs: Long, nowMs: Long, dayStartMs: Long): Age {
        if (createdMs <= 0L) return Age.UNKNOWN
        return when {
            createdMs >= dayStartMs -> Age.TODAY
            createdMs >= dayStartMs - 24L * 3600L * 1000L -> Age.YESTERDAY
            nowMs - createdMs <= 7L * 24L * 3600L * 1000L -> Age.THIS_WEEK
            else -> Age.OLDER
        }
    }
}
