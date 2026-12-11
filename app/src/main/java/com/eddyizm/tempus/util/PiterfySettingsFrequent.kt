package com.eddyizm.tempus.util

import android.content.Context

/**
 * Piterfy: sekcja „Najczęściej zmieniane” na górze Ustawień. Przy ponad stu sześćdziesięciu opcjach większość ludzi zagląda do tych
 * samych kilku (motyw, język, tylko Wi-Fi, ciągłe odtwarzanie…), więc zamiast szukać ich w dziewięciu grupach mają je pod ręką.
 *
 * Czysta logika wyboru ([pick]): lista stałych kluczy na start plus lokalny licznik zmian z tego telefonu ([PiterfySettingsUsage]),
 * bez żadnej telemetrii. Im częściej dana opcja bywała zmieniana, tym wyżej; bez historii zostaje kolejność domyślna.
 */
object PiterfySettingsFrequent {
    /** Klucz nagłówka sekcji (zgodny z konwencją grup: `piterfy_group_*`). */
    const val HEADER_KEY = "piterfy_group_frequent"

    /** Ile opcji pokazujemy w sekcji. */
    const val LIMIT = 7

    /** Domyślny wybór (kolejność ma znaczenie): opcje, które według zadań użytkowników zmienia się najczęściej. */
    val DEFAULT_KEYS: List<String> = listOf(
        "theme", "language", "continuous_play", "wifi_only", "data_saving_mode", "download_wifi_only", "piterfy_cache_usage",
    )

    /** Klucze, które nigdy nie trafią do tej sekcji (akcje i dane konta, nie preferencje do „przestawiania”). */
    private val NEVER = setOf("logout", "permissions", "scan_library", "delete_download_storage", "set_download_directory")

    /**
     * Wybiera do [limit] kluczy spośród [available] (tych, które istnieją na ekranie). Ocena: liczba zmian z [counts] razy 10 plus
     * premia za miejsce na liście domyślnej, więc często zmieniana opcja wyprzedza domyślną, a przy remisie wygrywa wcześniejsza
     * domyślna, potem kolejność alfabetyczna (wynik jest deterministyczny).
     */
    @JvmStatic
    @JvmOverloads
    fun pick(available: Set<String>, counts: Map<String, Int>, limit: Int = LIMIT): List<String> {
        val candidates = (DEFAULT_KEYS + counts.filterValues { it > 0 }.keys).distinct().filter { it in available && it !in NEVER }
        return candidates
            .sortedWith(
                compareByDescending<String> { score(it, counts) }
                    .thenBy { DEFAULT_KEYS.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }
                    .thenBy { it },
            )
            .take(limit.coerceAtLeast(0))
    }

    private fun score(key: String, counts: Map<String, Int>): Int {
        val bonus = DEFAULT_KEYS.indexOf(key).let { if (it < 0) 0 else DEFAULT_KEYS.size - it }
        return (counts[key] ?: 0).coerceAtMost(1000) * 10 + bonus
    }
}

/** Lokalny licznik zmian opcji (tylko na tym telefonie; nic nie jest wysyłane). */
object PiterfySettingsUsage {
    private const val FILE = "piterfy_settings_usage"

    @JvmStatic
    fun record(context: Context, key: String?) {
        if (key.isNullOrEmpty() || key.startsWith("piterfy_group_") || key.startsWith("piterfy_reset_")) return
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs.edit().putInt(key, (prefs.getInt(key, 0) + 1).coerceAtMost(1000)).apply()
    }

    @JvmStatic
    fun counts(context: Context): Map<String, Int> =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()
}
