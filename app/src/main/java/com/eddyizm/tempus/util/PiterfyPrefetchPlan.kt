package com.eddyizm.tempus.util

/**
 * Piterfy: ile kolejnych utworów kolejki przygotować z wyprzedzeniem (cache strumieniowy Media3). Czysta logika (bez Androida,
 * testy jednostkowe).
 *
 * Domyślnie trzy utwory, o ile przełącznik „Przygotuj kolejne utwory” jest włączony. Starsze ustawienie „Pre-cache upcoming
 * tracks” nadal działa i wygrywa, gdy ustawiono w nim więcej. Szanujemy sieć komórkową i oszczędzanie danych:
 * - sieć z pomiarem (komórkowa, hotspot) i opcja „tylko Wi-Fi” albo włączony systemowy Oszczędzacz danych: nic,
 * - tryb oszczędzania baterii: najwyżej jeden utwór,
 * - brak sieci: nic (i tak nie ma jak pobierać).
 */
object PiterfyPrefetchPlan {
    const val DEFAULT_COUNT = 3

    @JvmStatic
    fun count(
        userCount: Int,
        enabled: Boolean,
        wifiOnly: Boolean,
        metered: Boolean,
        dataSaver: Boolean,
        powerSave: Boolean,
        offline: Boolean,
    ): Int {
        if (offline) return 0
        val wanted = when {
            userCount > 0 -> maxOf(userCount, if (enabled) DEFAULT_COUNT else 0)
            enabled -> DEFAULT_COUNT
            else -> 0
        }
        if (wanted == 0) return 0
        if (metered && (wifiOnly || dataSaver)) return 0
        return if (powerSave) minOf(wanted, 1) else wanted
    }
}
