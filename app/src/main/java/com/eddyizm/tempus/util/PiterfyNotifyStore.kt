package com.eddyizm.tempus.util

import android.content.Context
import com.eddyizm.tempus.util.PiterfyNotifyModel.Group

/**
 * Piterfy: ustawienia i stan powiadomień o nowościach. Ustawienia (włącznik, częstotliwość, cisza nocna, tylko sieć bez limitu) są
 * globalne i lokalne. Przełączniki grup i listy wyciszonych audycji/wykonawców mieszkają na serwerze (to on filtruje zdarzenia), a tu
 * zostaje ich ostatnia znana kopia, żeby okno ustawień nie czekało na sieć. Stan odpytywania ([PiterfyNotifyPlan.State], ostatni zegar
 * serwera, ostatni przebieg) jest osobny dla każdego konta serwera.
 */
object PiterfyNotifyStore {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("piterfy_notify", 0)
    private fun account() = PiterfyLibrary.account()

    /** Domyślnie wyłączone do czasu świadomej zgody (a na Androidzie 13+ także zgody systemu na powiadomienia). */
    @JvmStatic fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    @JvmStatic fun setEnabled(context: Context, on: Boolean) { prefs(context).edit().putBoolean("enabled", on).apply() }

    @JvmStatic fun intervalMin(context: Context) =
        PiterfyNotifyPlan.normalizeInterval(prefs(context).getInt("interval", PiterfyNotifyPlan.DEFAULT_INTERVAL_MIN))
    @JvmStatic fun setIntervalMin(context: Context, minutes: Int) {
        prefs(context).edit().putInt("interval", PiterfyNotifyPlan.normalizeInterval(minutes)).apply()
    }

    /** Sprawdzanie tylko przez Wi-Fi albo inną sieć bez limitu transferu (domyślnie dowolna sieć: zapytanie jest bardzo małe). */
    @JvmStatic fun unmeteredOnly(context: Context) = prefs(context).getBoolean("unmetered_only", false)
    @JvmStatic fun setUnmeteredOnly(context: Context, on: Boolean) { prefs(context).edit().putBoolean("unmetered_only", on).apply() }

    @JvmStatic fun quietEnabled(context: Context) = prefs(context).getBoolean("quiet_enabled", true)
    @JvmStatic fun setQuietEnabled(context: Context, on: Boolean) { prefs(context).edit().putBoolean("quiet_enabled", on).apply() }

    @JvmStatic fun quietFrom(context: Context) = prefs(context).getInt("quiet_from", PiterfyNotifyPlan.DEFAULT_QUIET_FROM)
    @JvmStatic fun quietTo(context: Context) = prefs(context).getInt("quiet_to", PiterfyNotifyPlan.DEFAULT_QUIET_TO)
    @JvmStatic fun setQuiet(context: Context, fromMin: Int, toMin: Int) {
        prefs(context).edit().putInt("quiet_from", fromMin.coerceIn(0, 1439)).putInt("quiet_to", toMin.coerceIn(0, 1439)).apply()
    }

    @JvmStatic fun config(context: Context) = PiterfyNotifyPlan.Config(quietEnabled(context), quietFrom(context), quietTo(context))

    // ── kopia ustawień z serwera ──

    @JvmStatic fun groupOn(context: Context, group: Group) = prefs(context).getBoolean("group:" + group.key, true)

    @JvmStatic fun mutedShows(context: Context): List<String> = list(context, "muted_shows")
    @JvmStatic fun mutedArtists(context: Context): List<String> = list(context, "muted_artists")

    private fun list(context: Context, key: String): List<String> =
        prefs(context).getString(key + ":" + account(), null)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    /** Zapamiętuje ustawienia odczytane z serwera (nadpisuje kopię). */
    @JvmStatic fun remember(context: Context, settings: PiterfyNotifyModel.Settings) {
        prefs(context).edit()
            .putBoolean("group:" + Group.EPISODE.key, settings.episode)
            .putBoolean("group:" + Group.ALBUM.key, settings.album)
            .putBoolean("group:" + Group.DISCOVERY.key, settings.discovery)
            .putString("muted_shows:" + account(), settings.mutedShows.joinToString("\n") { it.replace('\n', ' ') })
            .putString("muted_artists:" + account(), settings.mutedArtists.joinToString("\n") { it.replace('\n', ' ') })
            .apply()
    }

    @JvmStatic fun rememberGroup(context: Context, group: Group, on: Boolean) {
        prefs(context).edit().putBoolean("group:" + group.key, on).apply()
    }

    @JvmStatic fun rememberMute(context: Context, type: String, name: String, on: Boolean) {
        val key = if (type == "show") "muted_shows" else "muted_artists"
        val current = list(context, key).filter { !it.equals(name, ignoreCase = true) }
        val next = if (on) current + name else current
        prefs(context).edit().putString(key + ":" + account(), next.joinToString("\n") { it.replace('\n', ' ') }).apply()
    }

    // ── stan odpytywania (osobno dla konta) ──

    /** Ostatni zegar serwera z udanej odpowiedzi (s) albo null, gdy jeszcze nie pytaliśmy. */
    @JvmStatic fun lastNowSec(context: Context): Long? = prefs(context).getLong("last_now:" + account(), 0L).takeIf { it > 0 }
    @JvmStatic fun setLastNowSec(context: Context, sec: Long) { prefs(context).edit().putLong("last_now:" + account(), sec).apply() }

    @Synchronized @JvmStatic
    fun state(context: Context): PiterfyNotifyPlan.State = PiterfyNotifyPlan.decode(prefs(context).getString("state:" + account(), null))

    @Synchronized @JvmStatic
    fun saveState(context: Context, state: PiterfyNotifyPlan.State) {
        prefs(context).edit().putString("state:" + account(), PiterfyNotifyPlan.encode(state)).apply()
    }

    data class LastRun(val at: Long, val shown: Int, val note: String)

    /** Notatki: "" (w porządku), "none" (brak nowości), "unavailable" (serwer nie zna funkcji), "server" (błąd), "blocked" (system blokuje powiadomienia). */
    @JvmStatic fun setLastRun(context: Context, at: Long, shown: Int, note: String = "") {
        prefs(context).edit().putString("last:" + account(), "$at\t$shown\t${note.replace('\t', ' ').replace('\n', ' ')}").apply()
    }

    @JvmStatic fun lastRun(context: Context): LastRun? {
        val parts = prefs(context).getString("last:" + account(), null)?.split('\t') ?: return null
        if (parts.size < 2) return null
        return LastRun(parts[0].toLongOrNull() ?: return null, parts[1].toIntOrNull() ?: 0, parts.getOrNull(2).orEmpty())
    }
}
