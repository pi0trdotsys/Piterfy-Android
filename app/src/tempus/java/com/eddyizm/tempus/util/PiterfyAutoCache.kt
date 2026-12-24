package com.eddyizm.tempus.util

/**
 * Piterfy: pamięć list Android Auto. Świeża lista otwiera się od razu, a starsza ratuje ekran, gdy w trasie zniknie zasięg.
 * Czysta logika bez Androida (testy jednostkowe).
 */
class PiterfyAutoCache<V>(private val max: Int = 40, private val now: () -> Long) {
    private class Entry<V>(val value: V, val at: Long)

    private val entries = object : LinkedHashMap<String, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry<V>>?) = size > max
    }

    /** Wartość nie starsza niż [maxAgeMs]; null, gdy jej nie ma albo zegar się cofnął. */
    @Synchronized
    fun get(key: String, maxAgeMs: Long): V? {
        val entry = entries[key] ?: return null
        val age = now() - entry.at
        return if (age in 0..maxAgeMs) entry.value else null
    }

    @Synchronized
    fun put(key: String, value: V) {
        entries[key] = Entry(value, now())
    }

    @Synchronized
    fun remove(key: String) {
        entries.remove(key)
    }

    @Synchronized
    fun clear() = entries.clear()
}
