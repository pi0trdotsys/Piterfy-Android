package com.eddyizm.tempus.util

import android.content.Context
import androidx.media3.common.util.UnstableApi

/**
 * Piterfy: ustawienia i indeks „Przygotuj offline”. Indeks zawiera tylko pliki, które sama funkcja zamówiła, więc usuwa wyłącznie je
 * (przez DownloaderManager, czyli indeks Media3 i Room zostają spójne); ręcznych pobrań ani ulubionych offline nie dotyka.
 * Ustawienia są globalne, indeks i ostatni przebieg osobne dla każdego konta serwera.
 */
@UnstableApi
object PiterfyOfflinePrepStore {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("piterfy_offline_prep", 0)
    private fun account() = PiterfyLibrary.account()

    @JvmStatic fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    @JvmStatic fun setEnabled(context: Context, on: Boolean) { prefs(context).edit().putBoolean("enabled", on).apply() }

    /** Domyślnie tylko podczas ładowania: samo Wi-Fi (bez ładowarki) trzeba włączyć świadomie. */
    @JvmStatic fun chargingOnly(context: Context) = prefs(context).getBoolean("charging_only", true)
    @JvmStatic fun setChargingOnly(context: Context, on: Boolean) { prefs(context).edit().putBoolean("charging_only", on).apply() }

    @JvmStatic fun budgetMb(context: Context): Int =
        PiterfyOfflinePrepPlan.normalizeBudgetMb(prefs(context).getInt("budget_mb", PiterfyOfflinePrepPlan.DEFAULT_BUDGET_MB))
    @JvmStatic fun setBudgetMb(context: Context, megabytes: Int) {
        prefs(context).edit().putInt("budget_mb", PiterfyOfflinePrepPlan.normalizeBudgetMb(megabytes)).apply()
    }

    /** Pliki w zewnętrznym folderze są pod kontrolą użytkownika, więc przy wybranym folderze funkcja nie działa. */
    @JvmStatic fun externalFolder(): Boolean = Preferences.getDownloadDirectoryUri() != null

    @Synchronized @JvmStatic
    fun index(context: Context): List<PiterfyOfflinePrepPlan.Prepared> =
        PiterfyOfflinePrepPlan.decode(prefs(context).getString("index:" + account(), null))

    @Synchronized @JvmStatic
    fun saveIndex(context: Context, items: List<PiterfyOfflinePrepPlan.Prepared>) {
        prefs(context).edit().putString("index:" + account(), PiterfyOfflinePrepPlan.encode(items)).apply()
    }

    data class LastRun(val at: Long, val count: Int, val bytes: Long, val note: String)

    @JvmStatic fun setLastRun(context: Context, at: Long, count: Int, bytes: Long, note: String = "") {
        prefs(context).edit().putString("last:" + account(), "$at\t$count\t$bytes\t${note.replace('\t', ' ').replace('\n', ' ')}").apply()
    }

    @JvmStatic fun lastRun(context: Context): LastRun? {
        val parts = prefs(context).getString("last:" + account(), null)?.split('\t') ?: return null
        if (parts.size < 3) return null
        return LastRun(parts[0].toLongOrNull() ?: return null, parts[1].toIntOrNull() ?: 0, parts[2].toLongOrNull() ?: 0L, parts.getOrNull(3).orEmpty())
    }

    /** Ile miejsca zajmują przygotowane pliki (szacunek z indeksu) i ile ich jest. */
    @JvmStatic fun usage(context: Context): Pair<Int, Long> {
        val items = index(context)
        return items.size to items.sumOf { it.bytes }
    }

    /** „Wyczyść przygotowane”: usuwa tylko wpisy z indeksu (przez DownloaderManager) i zeruje indeks. Wołać na głównym wątku. */
    @JvmStatic fun clear(context: Context): Int {
        val items = index(context)
        if (items.isEmpty()) return 0
        val tracker = DownloadUtil.getDownloadTracker(context)
        items.forEach { tracker.removeById(it.id) }
        saveIndex(context, emptyList())
        setLastRun(context, System.currentTimeMillis(), 0, 0, "cleared")
        return items.size
    }
}
