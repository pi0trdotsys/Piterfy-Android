package com.eddyizm.tempus.util

/**
 * Piterfy: czysta (bez Androida, testowana na JVM) logika strony głównej zależnej od kontekstu: pora dnia, powitanie,
 * kolejność miksów i sekcji oraz postęp wznowienia. Zegar jest wstrzykiwany (godzina), więc testy nie zależą od czasu.
 *
 * Zasada wobec ręcznego układu: kolejność sekcji z okna „Zmień układ” jest święta. Pora dnia przesuwa sekcje tylko wtedy,
 * gdy użytkownik nigdy nie zmieniał układu (lista sekcji jest dokładnie domyślna).
 */
object PiterfyHomePlan {
    enum class Part(val key: String) { MORNING("morning"), DAY("day"), EVENING("evening"), NIGHT("night") }

    /** 5–10 rano, 11–17 dzień, 18–22 wieczór, 23–4 noc. */
    @JvmStatic
    fun part(hour: Int): Part = when (((hour % 24) + 24) % 24) {
        in 5..10 -> Part.MORNING
        in 11..17 -> Part.DAY
        in 18..22 -> Part.EVENING
        else -> Part.NIGHT
    }

    /** Domyślna kolejność sekcji (HomeRearrangementViewModel); układ użytkownika różny od niej uznajemy za jego własny. */
    val DEFAULT_SECTORS = listOf(
        Constants.HOME_SECTOR_DISCOVERY, Constants.HOME_SECTOR_CONTINUE_LISTENING, Constants.HOME_SECTOR_MADE_FOR_YOU,
        Constants.HOME_SECTOR_BEST_OF, Constants.HOME_SECTOR_RADIO_STATION, Constants.HOME_SECTOR_TOP_SONGS,
        Constants.HOME_SECTOR_STARRED_TRACKS, Constants.HOME_SECTOR_STARRED_ALBUMS, Constants.HOME_SECTOR_STARRED_ARTISTS,
        Constants.HOME_SECTOR_NEW_RELEASES, Constants.HOME_SECTOR_FLASHBACK, Constants.HOME_SECTOR_MOST_PLAYED,
        Constants.HOME_SECTOR_LAST_PLAYED, Constants.HOME_SECTOR_RECENTLY_ADDED, Constants.HOME_SECTOR_PINNED_PLAYLISTS,
        Constants.HOME_SECTOR_SHARED,
    )

    private val PROMOTED = mapOf(
        Part.MORNING to listOf(Constants.HOME_SECTOR_CONTINUE_LISTENING, Constants.HOME_SECTOR_NEW_RELEASES),
        Part.DAY to listOf(Constants.HOME_SECTOR_DISCOVERY, Constants.HOME_SECTOR_MADE_FOR_YOU),
        Part.EVENING to listOf(Constants.HOME_SECTOR_CONTINUE_LISTENING, Constants.HOME_SECTOR_RADIO_STATION, Constants.HOME_SECTOR_MADE_FOR_YOU),
        Part.NIGHT to listOf(Constants.HOME_SECTOR_RADIO_STATION, Constants.HOME_SECTOR_CONTINUE_LISTENING),
    )

    /**
     * Kolejność sekcji [ids] (tak, jak zapisał ją użytkownik) po uwzględnieniu pory dnia. Układ użytkownika zostaje nietknięty;
     * tylko niezmieniony układ domyślny dostaje na początek sekcje pasujące do pory dnia, reszta zachowuje kolejność.
     * Sekcje ukryte przez użytkownika nie są tu przekazywane, więc nigdy się nie pojawią.
     */
    @JvmStatic
    fun orderSectors(ids: List<String>, part: Part, enabled: Boolean, savedLayout: List<String>): List<String> {
        if (!enabled || !isUntouched(savedLayout)) return ids
        val promoted = PROMOTED.getValue(part).filter { it in ids }
        return promoted + ids.filter { it !in promoted }
    }

    /** Czy zapisany układ to dokładnie układ domyślny (z dowolną liczbą sekcji doklejonych na końcu przez migracje: nie). */
    @JvmStatic
    fun isUntouched(savedLayout: List<String>): Boolean = savedLayout == DEFAULT_SECTORS

    // słowa kluczowe w nazwach miksów (mixes.py) i ich waga o danej porze: wyżej = wcześniej
    private val MIX_WEIGHTS = mapOf(
        Part.MORNING to listOf("chill" to 3, "happy" to 2, "lata 80" to 1, "lata 90" to 1, "dark" to -2, "phonk" to -2, "bass" to -1),
        Part.DAY to listOf("workout" to 3, "happy" to 2, "rock" to 1, "polsk" to 1, "dark" to -1),
        Part.EVENING to listOf("electronic" to 3, "hip-hop" to 2, "bass" to 2, "rock" to 1, "dark" to 1, "chill" to -1),
        Part.NIGHT to listOf("dark" to 3, "phonk" to 3, "electronic" to 2, "chill" to 2, "workout" to -2, "happy" to -1),
    )

    private fun weight(name: String, part: Part): Int {
        val lower = name.lowercase()
        return MIX_WEIGHTS.getValue(part).firstOrNull { lower.contains(it.first) }?.second ?: 0
    }

    /** Indeksy [names] w nowej kolejności: miksy pasujące do pory dnia na początku; remisy zachowują dotychczasową kolejność. */
    @JvmStatic
    fun orderMixes(names: List<String>, part: Part, enabled: Boolean): List<Int> {
        val indices = names.indices.toList()
        if (!enabled) return indices
        return indices.sortedByDescending { weight(names[it], part) }   // sortedBy jest stabilne
    }

    /** Postęp wznowienia 0–1 (pozycja / długość); 0, gdy długość nieznana. */
    @JvmStatic
    fun progress(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L || positionMs <= 0L) return 0f
        return (positionMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
    }
    // ── „Teraz dla Ciebie”: stała kolejność sekcji na górze strony głównej ──────────────────────────────────────────────

    /** Sekcje centrum „Teraz dla Ciebie” w kolejności domyślnej; MORE to wszystko, co jest niżej (listy przebojów, radar, półki biblioteki). */
    enum class Hub(val key: String) {
        CONTINUE("continue"), NEW_EPISODES("episodes"), MIX_OF_DAY("mix"), DISCOVERIES("discover"), MORE("more");

        companion object {
            @JvmStatic fun of(key: String?): Hub? = entries.firstOrNull { it.key == key }
        }
    }

    /** Układ centrum: kolejność (zawsze wszystkie sekcje) i ukryte przez użytkownika. */
    data class HubLayout(val order: List<Hub>, val hidden: Set<Hub>)

    @JvmStatic fun defaultHub(): HubLayout = HubLayout(Hub.entries.toList(), emptySet())

    /** Zapis: "continue,episodes,!mix,discover,more" (wykrzyknik = ukryta). Nieznane klucze są pomijane, brakujące dopisywane na końcu. */
    @JvmStatic fun encodeHub(layout: HubLayout): String =
        layout.order.joinToString(",") { (if (it in layout.hidden) "!" else "") + it.key }

    @JvmStatic fun decodeHub(text: String?): HubLayout {
        if (text.isNullOrBlank()) return defaultHub()
        val order = ArrayList<Hub>()
        val hidden = LinkedHashSet<Hub>()
        for (part in text.split(',')) {
            val trimmed = part.trim()
            val off = trimmed.startsWith("!")
            val hub = Hub.of(trimmed.removePrefix("!")) ?: continue
            if (hub in order) continue
            order.add(hub)
            if (off) hidden.add(hub)
        }
        for (hub in Hub.entries) if (hub !in order) order.add(hub)
        return HubLayout(order, hidden)
    }

    /** Przesuwa sekcję o [delta] miejsc (−1 w górę, +1 w dół); poza zakresem układ zostaje bez zmian. */
    @JvmStatic fun move(layout: HubLayout, hub: Hub, delta: Int): HubLayout {
        val from = layout.order.indexOf(hub)
        val to = from + delta
        if (from < 0 || to < 0 || to >= layout.order.size) return layout
        val next = layout.order.toMutableList()
        next.removeAt(from)
        next.add(to, hub)
        return layout.copy(order = next)
    }

    @JvmStatic fun toggle(layout: HubLayout, hub: Hub): HubLayout =
        layout.copy(hidden = if (hub in layout.hidden) layout.hidden - hub else layout.hidden + hub)

    /**
     * Sekcje do pokazania, w kolejności układu: bez ukrytych przez użytkownika i bez pustych ([hasContent] false). MORE pokazujemy
     * zawsze, gdy nie jest ukryte (zawiera wiele własnych półek, a puste chowają się same).
     */
    @JvmStatic fun visibleHub(layout: HubLayout, hasContent: (Hub) -> Boolean): List<Hub> =
        layout.order.filter { it !in layout.hidden && (it == Hub.MORE || hasContent(it)) }

    /** Punkt wznowienia (podcast albo muzyka) w postaci niezależnej od Androida. */
    data class Resume(val id: String, val positionMs: Long, val durationMs: Long, val podcast: Boolean, val atMs: Long)

    /** Wybrane wznowienia: [primary] to wyróżniona karta, [secondary] mniejsza karta drugiego rodzaju (podcast vs muzyka). */
    data class ResumePick(val primary: Resume?, val secondary: Resume?)

    /** Odsłuch krótszy niż to nie jest wznowieniem, a ukończony w tym ułamku uznajemy za skończony. */
    const val RESUME_MIN_MS = 5_000L
    const val RESUME_DONE_FRACTION = 0.97f

    /**
     * Z listy punktów wznowienia wybiera najświeższy jako wyróżniony oraz najświeższy punkt PRZECIWNEGO rodzaju jako mniejszy
     * (zwykle ostatni odcinek i ostatni album). Pomija skrócone (poniżej 5 s) i prawie skończone (≥ 97% długości, gdy znana).
     */
    @JvmStatic fun pickResume(points: List<Resume>): ResumePick {
        val usable = points.filter { it.positionMs >= RESUME_MIN_MS && !(it.durationMs > 0 && progress(it.positionMs, it.durationMs) >= RESUME_DONE_FRACTION) }
            .sortedByDescending { it.atMs }
        val primary = usable.firstOrNull() ?: return ResumePick(null, null)
        val secondary = usable.firstOrNull { it.podcast != primary.podcast }
        return ResumePick(primary, secondary)
    }

    /**
     * Miks dnia: indeks wyróżnionego miksu na liście [names] już ułożonej według pory dnia i kontekstu (pierwszy) oraz indeksy
     * pozostałych jako chipy (w tej samej kolejności). Pusta lista → brak wyróżnionego.
     */
    @JvmStatic fun featuredMix(names: List<String>): Pair<Int?, List<Int>> =
        if (names.isEmpty()) Pair(null, emptyList()) else Pair(0, names.indices.drop(1))

    /** Liczba kolumn dla kart na stronie głównej: 1 na telefonie, 2 od 600 dp, 3 od 840 dp; w poziomie telefon dostaje 2. */
    @JvmStatic fun columns(widthDp: Int, landscape: Boolean): Int = when {
        widthDp >= 840 -> 3
        widthDp >= 600 -> 2
        landscape && widthDp >= 480 -> 2
        else -> 1
    }

    /** Ile odcinków pokazać w „Nowe odcinki” przy danej liczbie kolumn (pełne wiersze). */
    @JvmStatic fun episodeLimit(columns: Int): Int = (if (columns <= 1) 8 else columns * 3)

    /**
     * Nowe odcinki: tylko gotowe do odtworzenia ([ready]), z audycji ulubionych ([favoriteShows], klucze audycji z historii
     * odsłuchu) najpierw, potem pozostałe, w obrębie grupy od najnowszych. Odcinki już zaczęte i skończone odpadają ([done]).
     */
    data class Episode(val id: String, val show: String?, val publishedMs: Long, val ready: Boolean, val done: Boolean)

    @JvmStatic fun pickEpisodes(all: List<Episode>, favoriteShows: Set<String>, limit: Int): List<Episode> {
        val usable = all.filter { it.ready && !it.done }
        val byDate = usable.sortedByDescending { it.publishedMs }
        val (fav, rest) = byDate.partition { it.show != null && it.show in favoriteShows }
        return (fav + rest).take(limit)
    }

}
