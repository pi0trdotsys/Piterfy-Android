package com.eddyizm.tempus.util

import android.content.Context
import android.content.SharedPreferences

/**
 * Piterfy: pamięć kolorów odtwarzacza per identyfikator okładki. Okładka jest analizowana raz; potem kolor wraca
 * natychmiast z pamięci (LRU) albo z małego pliku preferencji, bez ponownego pobierania obrazka, więc przy powrocie do
 * znanego utworu tło odtwarzacza zmienia się od razu, bez „mrugnięcia” z koloru domyślnego.
 */
object PiterfyAmbientCache {
    private const val FILE = "piterfy_ambient_cache"
    private const val MAX_DISK = 1000

    /** Czysta część: pamięć LRU o ograniczonej wielkości (testowana na JVM). */
    class Lru(private val capacity: Int) {
        private val map = object : LinkedHashMap<String, Int>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > capacity
        }
        @Synchronized fun get(key: String): Int? = map[key]
        @Synchronized fun put(key: String, value: Int) { map[key] = value }
        @Synchronized fun size(): Int = map.size
    }

    private val memory = Lru(400)
    @Volatile private var prefs: SharedPreferences? = null
    private var stored = -1

    private fun prefs(context: Context): SharedPreferences =
        prefs ?: context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).also {
            prefs = it
            stored = it.all.size
        }

    /** Zapamiętany kolor okładki [coverId] albo null, jeśli jeszcze go nie znamy. */
    @JvmStatic
    fun get(context: Context, coverId: String): Int? {
        memory.get(coverId)?.let { return it }
        val p = prefs(context)
        if (!p.contains(coverId)) return null
        val value = p.getInt(coverId, 0)
        memory.put(coverId, value)
        return value
    }

    @JvmStatic
    fun put(context: Context, coverId: String, color: Int) {
        memory.put(coverId, color)
        val p = prefs(context)
        val edit = p.edit()
        if (stored >= MAX_DISK) { edit.clear(); stored = 0 }
        if (!p.contains(coverId)) stored++
        edit.putInt(coverId, color).apply()
    }
}
