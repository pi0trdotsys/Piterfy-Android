package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyDjModel.Features
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Piterfy: kolejka „po energii” (czysta logika, testy: PiterfyEnergyQueueTest). Układa nadchodzące utwory tak, żeby energia,
 * tempo i tonacja zmieniały się płynnie od bieżącego utworu, bez nagłych skoków. Utwory bez cech i przypięte przez użytkownika
 * („Zagraj następny”) zostają na swoich miejscach, a pozostałe wypełniają wolne miejsca zachłannie, najbliższy sąsiad
 * (przy remisie decyduje dawna kolejność, więc wynik jest stabilny).
 */
object PiterfyEnergyQueue {
    private const val W_ENERGY = 1.0
    private const val W_BPM = 0.5
    private const val W_KEY = 0.3
    private const val NEUTRAL = 0.3          // brak jednej z cech: umiarkowanie
    private const val WAVE_STEP = 0.10
    private const val WAVE_TOP = 0.85
    private const val WAVE_BOTTOM = 0.20
    private val MAX_COST = W_ENERGY + W_BPM + W_KEY

    data class Item(val id: String, val features: Features?, val pinned: Boolean = false)

    // ── ręcznie przypięte utwory („Zagraj następny”): w pamięci, wystarczy do końca sesji ──
    private val pinnedIds = LinkedHashSet<String>()

    @JvmStatic fun pin(id: String?) {
        if (id.isNullOrEmpty()) return
        synchronized(pinnedIds) {
            pinnedIds.remove(id); pinnedIds.add(id)
            while (pinnedIds.size > 100) pinnedIds.remove(pinnedIds.first())
        }
    }
    @JvmStatic fun isPinned(id: String?): Boolean = id != null && synchronized(pinnedIds) { id in pinnedIds }
    @JvmStatic fun unpin(id: String?) { if (id != null) synchronized(pinnedIds) { pinnedIds.remove(id) } }

    /** Koszt przejścia 0–1,8 (im mniej, tym płynniej) z [from] do [to] przy docelowej energii [targetEnergy] (domyślnie energia [from]). */
    @JvmStatic
    @JvmOverloads
    fun cost(from: Features?, to: Features?, targetEnergy: Double? = null): Double {
        if (from == null || to == null) return NEUTRAL * (W_ENERGY + W_BPM + W_KEY)
        val reference = targetEnergy ?: from.energy
        val energy = if (reference != null && to.energy != null) abs(reference - to.energy) else NEUTRAL
        val bpm = if (from.bpmKnown() && to.bpmKnown()) PiterfyDjModel.bpmDistance(from.bpm!!, to.bpm!!) else NEUTRAL
        val key = if (from.keyKnown() && to.keyKnown()) {
            when (PiterfyDjModel.keyDistance(from.key, to.key) ?: 3) { in 0..1 -> 0.0; in 2..3 -> 0.4; else -> 1.0 }
        } else NEUTRAL
        return W_ENERGY * energy + W_BPM * bpm + W_KEY * key
    }

    /** Mnożnik wagi kandydata w rekomendacjach: 0,75 (nie pasuje) … 1,5 (płynne przejście z poprzedniego utworu). */
    @JvmStatic
    @JvmOverloads
    fun continuity(last: Features?, candidate: Features?, targetEnergy: Double? = null): Double {
        if (last == null || candidate == null) return 1.0
        val smooth = 1.0 - min(1.0, cost(last, candidate, targetEnergy) / MAX_COST)
        return 0.75 + 0.75 * smooth
    }

    /** Docelowa energia następnego utworu w trybie fali i nowy kierunek (+1 w górę, −1 w dół); zmienia kierunek przy krańcach. */
    @JvmStatic
    fun waveTarget(energy: Double, direction: Int): Pair<Double, Int> {
        var dir = if (direction >= 0) 1 else -1
        var target = energy + dir * WAVE_STEP
        if (target >= WAVE_TOP) { dir = -1; target = min(target, WAVE_TOP) }
        if (target <= WAVE_BOTTOM) { dir = 1; target = max(target, WAVE_BOTTOM) }
        return target.coerceIn(0.0, 1.0) to dir
    }

    /**
     * Nowa kolejność nadchodzących utworów (id). Utwory bez cech i przypięte zostają na swoich indeksach, a mające cechy układają się
     * wokół nich. Gdy do ułożenia jest mniej niż [MIN_MOVABLE] utworów, kolejność się nie zmienia.
     *
     * @param current cechy bieżącego utworu (punkt wyjścia ścieżki); null = pierwszy utwór z cechami
     */
    @JvmStatic
    @JvmOverloads
    fun order(current: Features?, upcoming: List<Item>, wave: Boolean = false): List<String> {
        val original = upcoming.map { it.id }
        val movableIdx = upcoming.indices.filter { !upcoming[it].pinned && upcoming[it].features != null }
        if (movableIdx.size < MIN_MOVABLE) return original
        val remaining = movableIdx.toMutableList()
        val result = arrayOfNulls<String>(upcoming.size)
        val movable = movableIdx.toHashSet()
        for (i in upcoming.indices) if (i !in movable) result[i] = upcoming[i].id

        var previous: Features? = current ?: upcoming[movableIdx.first()].features
        var direction = 1
        for (slot in upcoming.indices) {
            if (slot !in movable) {
                upcoming[slot].features?.let { previous = it }     // utwór na miejscu też jest punktem odniesienia
                continue
            }
            var target: Double? = null
            if (wave && previous?.energy != null) {
                val (t, d) = waveTarget(previous!!.energy!!, direction); target = t; direction = d
            }
            var best = -1
            var bestCost = Double.MAX_VALUE
            for (candidate in remaining) {          // rosnące indeksy: remis wygrywa wcześniejszy utwór
                val c = cost(previous, upcoming[candidate].features, target)
                if (c < bestCost - 1e-12) { bestCost = c; best = candidate }
            }
            remaining.remove(best)
            result[slot] = upcoming[best].id
            previous = upcoming[best].features
        }
        return result.map { it!! }
    }

    const val MIN_MOVABLE = 3

    /** Średnia różnica energii między sąsiednimi utworami (do porównania „przed i po”); utwory bez energii pomijane. */
    @JvmStatic
    fun averageJump(current: Features?, ids: List<String>, features: (String) -> Features?): Double {
        var last = current?.energy
        var sum = 0.0
        var n = 0
        for (id in ids) {
            val e = features(id)?.energy ?: continue
            if (last != null) { sum += abs(e - last); n++ }
            last = e
        }
        return if (n == 0) 0.0 else sum / n
    }
}
