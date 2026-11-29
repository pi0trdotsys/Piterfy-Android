package com.eddyizm.tempus.util

import android.content.Context
import com.eddyizm.tempus.App
import com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences

/**
 * Piterfy: przełączniki pomijania reklam w podcastach (Ustawienia → Piterfy · odtwarzanie i odkrywanie), w tym samym pliku co
 * pozostałe ustawienia odtwarzania Piterfy.
 */
object PiterfyAdSkipPrefs {
    const val ENABLED = "podcast_skip_ads"
    const val INTRO_OUTRO = "podcast_skip_intro_outro"
    private const val TOTAL = "podcast_skipped_total_ms"

    private fun prefs(context: Context? = null) =
        (context ?: App.getContext()).getSharedPreferences(PiterfyPlaybackPreferences.FILE, 0)

    /** Pomijanie reklam i zapowiedzianych sponsorów. Domyślnie włączone. */
    @JvmStatic @JvmOverloads fun enabled(context: Context? = null): Boolean = prefs(context).getBoolean(ENABLED, true)

    /** Pomijanie także intro i outro. Domyślnie wyłączone (to część audycji, nie reklama). */
    @JvmStatic @JvmOverloads fun introOutro(context: Context? = null): Boolean = prefs(context).getBoolean(INTRO_OUTRO, false)

    /**
     * Ustawienia pomijania dla audycji [showKey]: przełącznik globalny razem z wyjątkiem „Nie pomijaj reklam w tym podcaście”
     * ([PiterfyPodcastStore.adSkipEnabled]); bez klucza (np. nieznana audycja) działa tylko przełącznik globalny.
     */
    @JvmStatic @JvmOverloads
    fun settings(showKey: String? = null): PiterfyAdSkipPlan.Settings = runCatching {
        PiterfyAdSkipPlan.Settings(
            enabled = enabled() && PiterfyPodcastStore.adSkipEnabled(showKey),
            includeIntroOutro = introOutro(),
        )
    }.getOrDefault(PiterfyAdSkipPlan.Settings())

    /** Ile czasu łącznie pominięto (reklamy, intro, outro), w ms; „Cofnij” odejmuje. */
    @JvmStatic fun totalSkippedMs(context: Context? = null): Long = runCatching { prefs(context).getLong(TOTAL, 0L) }.getOrDefault(0L)

    @JvmStatic @Synchronized
    fun addSkippedMs(deltaMs: Long) {
        runCatching {
            val p = prefs()
            p.edit().putLong(TOTAL, (p.getLong(TOTAL, 0L) + deltaMs).coerceAtLeast(0L)).apply()
        }
    }
}
