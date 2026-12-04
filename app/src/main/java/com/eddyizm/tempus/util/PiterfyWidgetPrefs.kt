package com.eddyizm.tempus.util

import com.eddyizm.tempus.App

/** Piterfy: ustawienia widżetu „Teraz gra” i kafelków szybkich ustawień (Ustawienia → Widżet i kafelki). */
object PiterfyWidgetPrefs {
    const val SHOW_CHAPTER = "piterfy_widget_chapter"
    const val SLEEP_STEP = "piterfy_tile_sleep_step"

    /** Pokazuj bieżący rozdział podcastu w dużych układach widżetu. Domyślnie włączone. */
    @JvmStatic
    fun showChapter(): Boolean = runCatching { App.getInstance().preferences.getBoolean(SHOW_CHAPTER, true) }.getOrDefault(true)

    /** Ostatni krok kafelka sleep timera (do wyznaczenia następnego stuknięcia). */
    @JvmStatic
    fun sleepStep(): PiterfyWidgetPlan.SleepStep? = runCatching {
        PiterfyWidgetPlan.sleepStepOf(App.getInstance().preferences.getInt(SLEEP_STEP, -1))
    }.getOrNull()

    @JvmStatic
    fun setSleepStep(step: PiterfyWidgetPlan.SleepStep) {
        runCatching { App.getInstance().preferences.edit().putInt(SLEEP_STEP, step.ordinal).apply() }
    }
}
