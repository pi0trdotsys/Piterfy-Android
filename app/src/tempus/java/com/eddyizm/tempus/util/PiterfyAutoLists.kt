package com.eddyizm.tempus.util

/**
 * Piterfy: ostatnio pokazane w samochodzie listy utworów. Auto wczytuje kilka zakładek naraz, więc „ostatnio wczytana lista” nie musi być tą,
 * w którą ktoś stuknął: szukamy listy, w której ten utwór naprawdę jest, od najświeższej. Czysta logika bez Androida (testy jednostkowe).
 */
class PiterfyAutoLists<T>(private val max: Int = 12, private val idOf: (T) -> String) {
    data class Found<T>(val parentId: String, val items: List<T>, val index: Int)

    private val lists = LinkedHashMap<String, List<T>>()

    @Synchronized
    fun put(parentId: String, items: List<T>) {
        lists.remove(parentId)
        if (items.isEmpty()) return
        lists[parentId] = items
        while (lists.size > max) lists.remove(lists.keys.first())
    }

    @Synchronized
    fun find(id: String): Found<T>? {
        for ((parent, items) in lists.entries.reversed()) {
            val at = items.indexOfFirst { idOf(it) == id }
            if (at >= 0) return Found(parent, items, at)
        }
        return null
    }

    @Synchronized
    fun clear() = lists.clear()
}

/**
 * Kolejka z listy stukniętej w samochodzie: tylko elementy tego samego rodzaju co [index] (muzyka albo podcasty, jak w telefonie),
 * razem z nowym miejscem stukniętego. Kolejność i powtórzenia zostają, a lista źródłowa się nie zmienia.
 */
fun <T> sameKindQueue(items: List<T>, index: Int, isEpisode: (T) -> Boolean): Pair<List<T>, Int> {
    val selected = items.getOrNull(index) ?: return items to index
    val kind = isEpisode(selected)
    return items.filter { isEpisode(it) == kind } to items.subList(0, index).count { isEpisode(it) == kind }
}
