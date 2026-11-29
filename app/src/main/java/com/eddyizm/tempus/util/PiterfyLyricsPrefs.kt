package com.eddyizm.tempus.util

import com.eddyizm.tempus.App

/** Piterfy: ustawienia trybu karaoke (te same klucze, co w Ustawieniach → Interfejs; przyciski A−/A+ na ekranie tekstu też je zapisują). */
object PiterfyLyricsPrefs {
    const val KARAOKE = "piterfy_lyrics_karaoke"
    const val SIZE = "piterfy_lyrics_size"

    /** Tryb zsynchronizowany (podświetlanie linii, śledzenie). Wyłączony: tekst z czasami wygląda jak zwykły. Domyślnie włączony. */
    @JvmStatic
    fun karaokeEnabled(): Boolean = runCatching { App.getInstance().preferences.getBoolean(KARAOKE, true) }.getOrDefault(true)

    @JvmStatic
    fun sizeStep(): Int = runCatching { PiterfyLyricsSync.stepFrom(App.getInstance().preferences.getString(SIZE, null)) }
        .getOrDefault(PiterfyLyricsSync.DEFAULT_STEP)

    @JvmStatic
    fun setSizeStep(step: Int) {
        runCatching { App.getInstance().preferences.edit().putString(SIZE, PiterfyLyricsSync.stepBy(step, 0).toString()).apply() }
    }

    /** Mnożnik rozmiaru tekstu uwzględniający poziom z ustawień i telewizor. */
    @JvmStatic
    fun fontScale(): Float = PiterfyLyricsSync.scale(sizeStep(), PiterfyTv.isTelevision())
}
