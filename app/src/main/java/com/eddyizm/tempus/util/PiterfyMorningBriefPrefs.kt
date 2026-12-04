package com.eddyizm.tempus.util

import com.eddyizm.tempus.App

/**
 * Piterfy: ustawienia „Porannego przeglądu podcastów” (Ustawienia → Podcasty). Klucze z prefiksem `piterfy_podcast_`, więc ekran
 * ustawień sam wpisuje je do grupy „Podcasty”. Błąd odczytu daje ustawienia domyślne, więc przycisk zawsze się zachowa przewidywalnie.
 */
object PiterfyMorningBriefPrefs {
    /** Limit łącznego czasu w minutach (lista tekstowa; „0” = bez limitu). */
    const val LIMIT = "piterfy_podcast_brief_limit"

    /** Tylko jeden, najnowszy odcinek z każdej audycji. Domyślnie włączone. */
    const val ONE_PER_SHOW = "piterfy_podcast_brief_one_per_show"

    /** Tylko ulubione audycje (z historii odsłuchu); wyłączone = wszystkie audycje. Domyślnie włączone. */
    const val FAVORITES_ONLY = "piterfy_podcast_brief_favorites_only"

    @JvmStatic
    fun settings(): PiterfyMorningBriefPlan.Settings = try {
        val prefs = App.getInstance().preferences
        PiterfyMorningBriefPlan.Settings(
            days = PiterfyMorningBriefPlan.DEFAULT_DAYS,
            limitMin = PiterfyMorningBriefPlan.normalizeLimit(
                prefs.getString(LIMIT, PiterfyMorningBriefPlan.DEFAULT_LIMIT_MIN.toString())?.trim()?.toIntOrNull()
                    ?: PiterfyMorningBriefPlan.DEFAULT_LIMIT_MIN
            ),
            onePerShow = prefs.getBoolean(ONE_PER_SHOW, true),
            favoritesOnly = prefs.getBoolean(FAVORITES_ONLY, true),
        )
    } catch (_: Exception) {
        PiterfyMorningBriefPlan.Settings()
    }
}
