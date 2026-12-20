package com.eddyizm.tempus.util

import android.content.Context
import com.eddyizm.tempus.util.PiterfyWatchContract.Outcome

/** Piterfy: wariant bez usług Google nie ma Data Layer, więc nie przekazuje konta na zegarek (opcja w Ustawieniach jest ukryta). */
object PiterfyWatchSetup {
    @JvmStatic fun isAvailable(): Boolean = false

    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun send(context: Context, onResult: (Outcome) -> Unit) = onResult(Outcome.UNAVAILABLE)
}
