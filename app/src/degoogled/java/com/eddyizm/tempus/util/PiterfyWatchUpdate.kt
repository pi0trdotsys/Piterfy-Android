package com.eddyizm.tempus.util

import android.content.Context

/** Piterfy: wariant bez usług Google nie ma Data Layer, więc nie aktualizuje zegarka z telefonu (zostaje instrukcja przez adb). */
object PiterfyWatchUpdate {
    @JvmStatic fun isAvailable(): Boolean = false

    val state = PiterfyWatchUpdateState()

    @Suppress("UNUSED_PARAMETER")
    fun addListener(l: (PiterfyWatchUpdateState) -> Unit) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun removeListener(l: (PiterfyWatchUpdateState) -> Unit) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun start(context: Context) = Unit
}
