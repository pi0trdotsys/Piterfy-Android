package com.eddyizm.tempus.util

import androidx.media3.common.Player

/**
 * Piterfy: sygnały z odsłuchów dla inteligentnego odtwarzania. Czysta logika bez Androida, bez zegara i bez org.json
 * (testy jednostkowe); wszystkie czasy podaje wywołujący. Te same liczby ma `smartCore` w connect/web/library.js.
 *
 * - Odsłuch kończy się ręcznie ([End.MANUAL]: następny, poprzedni, wybór z kolejki) albo naturalnie ([End.AUTO]).
 * - POMINIĘCIE: koniec ręczny przed min(30 s, 20% długości). UKOŃCZENIE: koniec naturalny albo ≥ 80% długości.
 * - Pominięty utwór nie wraca przez 30 dni i nie jest wzorem. Wykonawca: 1 pominięcie bez późniejszego ukończenia = ×0,6 przez
 *   3 dni, 2 z rzędu = ×0,15 przez 14 dni, ukończony utwór wykonawcy zdejmuje wyciszenie.
 * - Z wyników ostatnich 6 poleconych utworów wynika, co który utwór wstawiamy polecony ([nextEvery]).
 */
object PiterfyListenPolicy {
    private const val DAY_MS = 86_400_000L
    const val SKIP_MAX_MS = 30_000L
    const val SKIP_FRACTION = 0.2
    const val COMPLETE_FRACTION = 0.8
    const val SKIPPED_MEMORY_MS = 30 * DAY_MS
    const val LIGHT_FACTOR = 0.6
    const val LIGHT_MS = 3 * DAY_MS
    const val HEAVY_FACTOR = 0.15
    const val HEAVY_MS = 14 * DAY_MS
    const val OUTCOMES_KEPT = 6
    const val MAX_SKIPPED = 300
    const val MAX_ARTISTS = 200
    const val MAX_RECOMMENDED = 60

    enum class End { AUTO, MANUAL }
    enum class Outcome(val code: Char) { SKIP('S'), COMPLETED('C'), NEITHER('N') }

    /** [durationMs] ≤ 0 oznacza „nieznana”: wtedy pominięcie to samo 30 s, a ukończenie tylko naturalny koniec. */
    data class Listen(val id: String, val artistKey: String, val playedMs: Long, val durationMs: Long, val end: End)

    /** Stan wykonawcy: [streak] pominięć od ostatniego ukończonego utworu, [lastSkipAt] czas ostatniego pominięcia. */
    data class ArtistState(val streak: Int, val lastSkipAt: Long)

    data class State(
        val skipped: Map<String, Long> = emptyMap(),          // id utworu → kiedy pominięty
        val artists: Map<String, ArtistState> = emptyMap(),
        val recommended: Map<String, Long> = emptyMap(),      // polecone przez inteligentne odtwarzanie, jeszcze nie odsłuchane
        val outcomes: List<Outcome> = emptyList(),            // wyniki ostatnich poleconych (najstarszy pierwszy)
    )

    fun classify(listen: Listen): Outcome {
        val skipLimit = if (listen.durationMs > 0) minOf(SKIP_MAX_MS.toDouble(), SKIP_FRACTION * listen.durationMs) else SKIP_MAX_MS.toDouble()
        if (listen.end == End.MANUAL && listen.playedMs < skipLimit) return Outcome.SKIP
        if (listen.end == End.AUTO || (listen.durationMs > 0 && listen.playedMs >= COMPLETE_FRACTION * listen.durationMs)) return Outcome.COMPLETED
        return Outcome.NEITHER
    }

    /**
     * Jak zakończył się odsłuch na podstawie skoku pozycji odtwarzacza: null, gdy to nie koniec odsłuchu (przewinięcie w obrębie
     * utworu, powtórzenie tego samego utworu, usunięcie z kolejki, wymiana kolejki).
     */
    fun endFromDiscontinuity(oldId: String?, newId: String?, reason: Int): End? {
        if (oldId.isNullOrEmpty() || newId.isNullOrEmpty() || oldId == newId) return null   // także powtórzenie (REPEAT_MODE_ONE)
        return when (reason) {
            Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> End.AUTO
            Player.DISCONTINUITY_REASON_SEEK -> End.MANUAL
            else -> null
        }
    }

    /** Nowy stan po odsłuchu; [now] to czas zakończenia. Wyniki poleconych dopisują się tylko dla utworów z [State.recommended]. */
    fun record(state: State, listen: Listen, now: Long): State {
        if (listen.id.isEmpty()) return state
        val outcome = classify(listen)
        var skipped = state.skipped
        var artists = state.artists
        val key = listen.artistKey
        when (outcome) {
            Outcome.SKIP -> {
                skipped = skipped + (listen.id to now)
                if (key.isNotEmpty()) artists = artists + (key to ArtistState((artists[key]?.streak ?: 0) + 1, now))
            }
            Outcome.COMPLETED -> if (key.isNotEmpty()) artists = artists - key
            Outcome.NEITHER -> {}
        }
        var outcomes = state.outcomes
        var recommended = state.recommended
        if (listen.id in recommended) {
            outcomes = (outcomes + outcome).takeLast(OUTCOMES_KEPT)
            recommended = recommended - listen.id
        }
        return prune(State(skipped, artists, recommended, outcomes), now)
    }

    /**
     * Ręczne „Mniej takich” z odtwarzacza: silniejszy sygnał niż zwykłe pominięcie. Utwór nie wraca przez 30 dni, a jego wykonawca
     * dostaje wyciszenie jak po dwóch pominięciach z rzędu (×0,15 przez 14 dni, do pierwszego ukończonego utworu). Utworu NIE oceniamy
     * na 1★: to polecenie z biblioteki, które mogło się podobać. Jeśli był poleconym, jego wynik to pominięcie.
     */
    fun recordDislike(state: State, id: String, artistKey: String, now: Long): State {
        if (id.isEmpty()) return state
        val skipped = state.skipped + (id to now)
        val artists = if (artistKey.isEmpty()) state.artists
        else state.artists + (artistKey to ArtistState(maxOf(2, (state.artists[artistKey]?.streak ?: 0) + 1), now))
        var outcomes = state.outcomes
        var recommended = state.recommended
        if (id in recommended) {
            outcomes = (outcomes + Outcome.SKIP).takeLast(OUTCOMES_KEPT)
            recommended = recommended - id
        }
        return prune(State(skipped, artists, recommended, outcomes), now)
    }

    /** Zapamiętuje polecone utwory, żeby ich wynik trafił do [State.outcomes], gdy zostaną odsłuchane. */
    fun markRecommended(state: State, ids: Collection<String>, now: Long): State {
        val next = state.recommended.toMutableMap()
        ids.forEach { if (it.isNotEmpty()) next[it] = now }
        return prune(state.copy(recommended = next), now)
    }

    /** Utwory pominięte w ostatnich 30 dniach. */
    fun skippedIds(state: State, now: Long): Set<String> =
        state.skipped.filterValues { now - it < SKIPPED_MEMORY_MS }.keys

    /** Mnożnik wagi wykonawcy: ×0,15 przez 14 dni po 2 pominięciach z rzędu, ×0,6 przez 3 dni po jednym, inaczej 1. */
    fun artistFactor(state: State, artistKey: String, now: Long): Double {
        val artist = state.artists[artistKey] ?: return 1.0
        val age = now - artist.lastSkipAt
        return when {
            artist.streak >= 2 && age < HEAVY_MS -> HEAVY_FACTOR
            artist.streak >= 1 && age < LIGHT_MS -> LIGHT_FACTOR
            else -> 1.0
        }
    }

    /** Co ile utworów wstawiamy polecony: ≥ 50% pominięć → 5, ≤ 15% przy ≥ 4 próbkach → 2, inaczej 3 (bez próbek: 3). */
    fun nextEvery(outcomes: List<Outcome>): Int {
        val last = outcomes.takeLast(OUTCOMES_KEPT)
        if (last.isEmpty()) return 3
        val rate = last.count { it == Outcome.SKIP }.toDouble() / last.size
        return when {
            rate >= 0.5 -> 5
            last.size >= 4 && rate <= 0.15 -> 2
            else -> 3
        }
    }

    /** Usuwa to, co się przedawniło, i ogranicza rozmiar zapisu (najstarsze wpisy odpadają pierwsze). */
    fun prune(state: State, now: Long): State {
        val skipped = state.skipped.filterValues { now - it < SKIPPED_MEMORY_MS }
            .entries.sortedByDescending { it.value }.take(MAX_SKIPPED).associate { it.key to it.value }
        val artists = state.artists.filterValues { now - it.lastSkipAt < HEAVY_MS }
            .entries.sortedByDescending { it.value.lastSkipAt }.take(MAX_ARTISTS).associate { it.key to it.value }
        val recommended = state.recommended.entries.sortedByDescending { it.value }.take(MAX_RECOMMENDED).associate { it.key to it.value }
        return State(skipped, artists, recommended, state.outcomes.takeLast(OUTCOMES_KEPT))
    }

    // ── zapis w SharedPreferences jako zwykły tekst (bez org.json: da się testować na JVM) ──

    private fun clean(text: String) = text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    fun encode(state: State): String {
        val out = StringBuilder()
        state.skipped.forEach { (id, at) -> out.append("S\t").append(clean(id)).append('\t').append(at).append('\n') }
        state.artists.forEach { (key, a) -> out.append("A\t").append(clean(key)).append('\t').append(a.streak).append('\t').append(a.lastSkipAt).append('\n') }
        state.recommended.forEach { (id, at) -> out.append("R\t").append(clean(id)).append('\t').append(at).append('\n') }
        if (state.outcomes.isNotEmpty()) out.append("O\t").append(state.outcomes.joinToString("") { it.code.toString() }).append('\n')
        return out.toString()
    }

    /** Odporny na śmieci: nierozpoznane lub uszkodzone linie są pomijane. */
    fun decode(text: String?): State {
        if (text.isNullOrEmpty()) return State()
        val skipped = LinkedHashMap<String, Long>()
        val artists = LinkedHashMap<String, ArtistState>()
        val recommended = LinkedHashMap<String, Long>()
        var outcomes = emptyList<Outcome>()
        for (line in text.split('\n')) {
            val p = line.split('\t')
            try {
                when (p.firstOrNull()) {
                    "S" -> if (p.size >= 3 && p[1].isNotEmpty()) skipped[p[1]] = p[2].toLong()
                    "A" -> if (p.size >= 4 && p[1].isNotEmpty()) artists[p[1]] = ArtistState(p[2].toInt(), p[3].toLong())
                    "R" -> if (p.size >= 3 && p[1].isNotEmpty()) recommended[p[1]] = p[2].toLong()
                    "O" -> if (p.size >= 2) outcomes = p[1].mapNotNull { c -> Outcome.values().firstOrNull { it.code == c } }.takeLast(OUTCOMES_KEPT)
                }
            } catch (e: NumberFormatException) {
                // uszkodzona linia: pomijamy
            }
        }
        return State(skipped, artists, recommended, outcomes)
    }
}
