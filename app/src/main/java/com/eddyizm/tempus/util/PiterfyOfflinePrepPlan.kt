package com.eddyizm.tempus.util

/**
 * Piterfy: „Przygotuj offline”. Czysta logika (bez Androida, bez zegara i sieci): co dociągnąć na zapas, w jakiej kolejności,
 * ile to zajmie miejsca i co wyrzucić, gdy limit się kończy. Wszystkie dane wejściowe są jawne, więc da się to testować.
 *
 * Kolejność ważności: (1) kolejka (kolejne utwory), (2) „Kontynuuj”, (3) najnowsze nieodsłuchane odcinki ulubionych
 * audycji, (4) miks z kontekstu („W drodze”, „Poranek”…), (5) ulubione, których jeszcze nie ma — tylko gdy zostaje dużo miejsca.
 * Limit dotyczy wyłącznie „przygotowanych” plików (indeks `Prepared`): nigdy nie ruszamy tego, co użytkownik pobrał sam.
 */
object PiterfyOfflinePrepPlan {
    const val STAGE_QUEUE = 1
    const val STAGE_CONTINUE = 2
    const val STAGE_PODCAST = 3
    const val STAGE_MIX = 4
    const val STAGE_STARRED = 5

    const val MB = 1024L * 1024L
    const val DEFAULT_BUDGET_MB = 2048
    @JvmField val BUDGET_MB = intArrayOf(512, 1024, 2048, 4096, 8192)

    const val QUEUE_AHEAD = 15          // ile kolejnych utworów z kolejki muzycznej
    const val PODCAST_QUEUE_AHEAD = 3   // ile kolejnych odcinków z kolejki podcastów
    const val MAX_PER_RUN = 40          // najwyżej tyle plików na jedno uruchomienie
    const val SHOWS = 5                 // tyle najczęściej słuchanych audycji
    const val EPISODES_PER_SHOW = 2     // najnowsze nieodsłuchane odcinki każdej
    const val MIX_MAX = 20
    const val STARRED_MIN_FREE_PERCENT = 25   // ulubione tylko, gdy po reszcie zostaje przynajmniej tyle limitu
    const val TRACK_BYTES = 6 * MB
    const val EPISODE_BYTES = 30 * MB
    const val GRACE_MS = 24L * 60 * 60 * 1000   // tyle czasu wpis bez pliku czeka (pobieranie mogło się nie udać)

    /** Kandydat: id utworu lub odcinka, szacowany rozmiar, czy to odcinek podcastu i czy został już odsłuchany. */
    data class Cand(val id: String, val bytes: Long, val podcast: Boolean = false, val played: Boolean = false)

    /** Audycja: ile odcinków słuchałeś ostatnio (do rankingu) i jej odcinki, najnowszy pierwszy. */
    data class Show(val id: String, val plays: Int, val episodes: List<Cand>)

    data class Sources(
        val queue: List<Cand> = emptyList(),
        val continueItems: List<Cand> = emptyList(),
        val shows: List<Show> = emptyList(),
        val mix: List<Cand> = emptyList(),
        val starred: List<Cand> = emptyList(),
    )

    data class Config(
        val budgetBytes: Long,
        val maxItems: Int = MAX_PER_RUN,
        val queueAhead: Int = QUEUE_AHEAD,
    )

    data class Pick(val id: String, val stage: Int, val bytes: Long)

    /** Wpis indeksu przygotowanych plików: kiedy dodany i ile zajmuje (szacunek). */
    data class Prepared(val id: String, val at: Long, val bytes: Long)

    data class Plan(val picks: List<Pick>, val evict: List<String>, val skippedForBudget: Int, val usedAfter: Long)

    data class Reconciled(val kept: List<Prepared>, val dropped: List<String>)

    /** Rozmiar: z serwera, a gdy go brak z czasu i bitrate'u (kb/s), potem z samego czasu (128 kb/s), na końcu stały domyślny. */
    @JvmStatic
    fun estimateBytes(size: Long?, durationSec: Int?, bitrateKbps: Int?, podcast: Boolean): Long {
        if (size != null && size > 0) return size
        val d = durationSec ?: 0
        val b = bitrateKbps ?: 0
        if (d > 0 && b > 0) return d.toLong() * b * 125L
        if (d > 0) return d.toLong() * 16_000L
        return if (podcast) EPISODE_BYTES else TRACK_BYTES
    }

    /** Najczęściej słuchane audycje najpierw; remis rozstrzyga id, żeby wynik był stały. */
    @JvmStatic
    fun rankedShows(shows: List<Show>, limit: Int = SHOWS): List<Show> =
        shows.filter { it.episodes.isNotEmpty() }
            .sortedWith(compareByDescending<Show> { it.plays }.thenBy { it.id })
            .take(limit.coerceAtLeast(0))

    /**
     * Miksy z kontekstu, których szukamy w playlistach serwera (nazwy jak w mixes.py), od najlepiej pasującego do pory dnia.
     * Rano „Poranek”, w ciągu dnia „Skupienie”, po południu „W drodze”, wieczorem „Wieczór”; „W drodze” jest zawsze drugim wyborem.
     */
    @JvmStatic
    fun featuredMixes(hour: Int): List<String> = when (hour.coerceIn(0, 23)) {
        in 5..9 -> listOf("Poranek", "W drodze")
        in 10..14 -> listOf("Skupienie", "W drodze")
        in 15..18 -> listOf("W drodze", "Wieczór")
        else -> listOf("Wieczór", "Skupienie")
    }

    /** Wpisy bez pliku (użytkownik go usunął albo pobieranie się nie udało) odpadają po GRACE_MS; reszta zostaje. */
    @JvmStatic
    fun reconcile(prepared: List<Prepared>, downloaded: (String) -> Boolean, requested: (String) -> Boolean, now: Long): Reconciled {
        val kept = ArrayList<Prepared>()
        val dropped = ArrayList<String>()
        for (p in prepared) {
            if (downloaded(p.id) || requested(p.id) || now - p.at < GRACE_MS) kept.add(p) else dropped.add(p.id)
        }
        return Reconciled(kept, dropped)
    }

    /**
     * Plan jednego uruchomienia. `prepared` to indeks (już po `reconcile`), `have` mówi, czy plik jest pobrany albo zamówiony.
     * Gdy kandydat się nie mieści w limicie, wyrzucamy najstarsze przygotowane pliki, których nie chronimy (kolejka, „Kontynuuj”,
     * audycje i ulubione); jeśli to nie wystarcza, kandydat jest pomijany i żadne usunięcie nie następuje.
     */
    @JvmStatic
    fun plan(src: Sources, prepared: List<Prepared>, have: (String) -> Boolean, cfg: Config): Plan {
        val ranked = rankedShows(src.shows)
        val queue = src.queue.take(cfg.queueAhead.coerceAtLeast(0))
        val podcastPicks = ranked.flatMap { show -> show.episodes.filter { !it.played }.take(EPISODES_PER_SHOW) }

        // kandydaci w kolejności ważności; pierwszy etap, w którym id wystąpiło, wygrywa
        val ordered = ArrayList<Pair<Int, Cand>>()
        queue.forEach { ordered.add(STAGE_QUEUE to it) }
        src.continueItems.forEach { ordered.add(STAGE_CONTINUE to it) }
        podcastPicks.forEach { ordered.add(STAGE_PODCAST to it) }
        src.mix.take(MIX_MAX).forEach { ordered.add(STAGE_MIX to it) }
        src.starred.forEach { ordered.add(STAGE_STARRED to it) }

        // chronione przed usunięciem: wszystko z etapów 1–3 oraz ulubione (także te już pobrane)
        val protectedIds = HashSet<String>()
        queue.forEach { protectedIds.add(it.id) }
        src.continueItems.forEach { protectedIds.add(it.id) }
        podcastPicks.forEach { protectedIds.add(it.id) }
        src.starred.forEach { protectedIds.add(it.id) }

        var used = prepared.sumOf { it.bytes }
        val evictable = prepared.filter { it.id !in protectedIds }.sortedWith(compareBy<Prepared> { it.at }.thenBy { it.id }).toMutableList()
        val evict = ArrayList<String>()
        val picks = ArrayList<Pick>()
        val seen = HashSet<String>()
        var skipped = 0

        // limit obniżony po fakcie: najpierw schodzimy do niego, wyrzucając najstarsze niechronione przygotowane pliki
        while (used > cfg.budgetBytes && evictable.isNotEmpty()) {
            val oldest = evictable.removeAt(0)
            evict.add(oldest.id)
            used -= oldest.bytes
        }

        for ((stage, cand) in ordered) {
            if (picks.size >= cfg.maxItems) break
            if (!seen.add(cand.id)) continue
            if (cand.podcast && cand.played) continue
            if (have(cand.id)) continue
            val bytes = cand.bytes.coerceAtLeast(1)
            if (bytes > cfg.budgetBytes) { skipped++; continue }
            if (stage == STAGE_STARRED) {
                // ulubione tylko z „zapasu”: po wszystkim innym zostaje co najmniej STARRED_MIN_FREE_PERCENT limitu i nic nie wyrzucamy
                val freeAfter = cfg.budgetBytes - used - bytes
                if (freeAfter < cfg.budgetBytes * STARRED_MIN_FREE_PERCENT / 100) { skipped++; continue }
            }
            var free = cfg.budgetBytes - used
            if (bytes > free) {
                if (stage == STAGE_STARRED) { skipped++; continue }
                var need = bytes - free
                val take = ArrayList<Prepared>()
                for (p in evictable) {
                    if (need <= 0) break
                    take.add(p)
                    need -= p.bytes
                }
                if (need > 0) { skipped++; continue }
                for (p in take) {
                    evictable.remove(p)
                    evict.add(p.id)
                    used -= p.bytes
                }
                free = cfg.budgetBytes - used
            }
            used += bytes
            picks.add(Pick(cand.id, stage, bytes))
        }
        return Plan(picks, evict, skipped, used)
    }

    // ── indeks przygotowanych plików jako zwykły tekst (bez org.json, żeby dało się testować na JVM) ──

    @JvmStatic
    fun encode(items: List<Prepared>): String = items.joinToString("\n") { "${it.id}\t${it.at}\t${it.bytes}" }

    @JvmStatic
    fun decode(text: String?): List<Prepared> {
        if (text.isNullOrBlank()) return emptyList()
        val out = LinkedHashMap<String, Prepared>()
        for (line in text.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size < 3) continue
            val id = parts[0]
            val at = parts[1].toLongOrNull() ?: continue
            val bytes = parts[2].toLongOrNull() ?: continue
            if (id.isBlank() || at < 0 || bytes < 0) continue
            out[id] = Prepared(id, at, bytes)
        }
        return out.values.toList()
    }

    /** Dopisuje wpisy (nowszy zastępuje starszy o tym samym id) i obcina do `max` najnowszych. */
    @JvmStatic
    fun withAdded(items: List<Prepared>, added: List<Prepared>, max: Int = 2000): List<Prepared> {
        val map = LinkedHashMap<String, Prepared>()
        items.forEach { map[it.id] = it }
        added.forEach { map[it.id] = it }
        return map.values.sortedByDescending { it.at }.take(max).sortedBy { it.at }
    }

    @JvmStatic
    fun without(items: List<Prepared>, ids: Collection<String>): List<Prepared> {
        val drop = ids.toSet()
        return items.filter { it.id !in drop }
    }

    @JvmStatic
    fun budgetBytes(megabytes: Int): Long = megabytes.coerceAtLeast(1) * MB

    /** Najbliższa dozwolona wartość limitu (zapisane ustawienie mogło pochodzić z innej wersji). */
    @JvmStatic
    fun normalizeBudgetMb(value: Int): Int = BUDGET_MB.minByOrNull { kotlin.math.abs(it - value) } ?: DEFAULT_BUDGET_MB
}
