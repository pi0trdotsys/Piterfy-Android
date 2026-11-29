package com.eddyizm.tempus.util

import android.content.Context
import com.eddyizm.tempus.App
import com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences

/**
 * Piterfy: przełączniki startu i pracy bez serwera (Ustawienia → Piterfy · odtwarzanie i odkrywanie). Wszystkie domyślnie
 * włączone; żyją w tym samym pliku co pozostałe ustawienia odtwarzania Piterfy.
 */
object PiterfyConnectionPrefs {
    const val BANNER = "conn_banner_enabled"
    const val AUTO_OFFLINE = "auto_offline_enabled"
    const val PREFETCH = "prefetch_next_enabled"
    const val SKELETONS = "skeletons_enabled"

    private fun prefs(context: Context? = null) =
        (context ?: App.getContext()).getSharedPreferences(PiterfyPlaybackPreferences.FILE, 0)

    /** Belka „offline / serwer nie odpowiada” z przyciskiem „Spróbuj ponownie”. */
    @JvmStatic @JvmOverloads fun bannerEnabled(context: Context? = null): Boolean = prefs(context).getBoolean(BANNER, true)

    /** Gdy nie ma serwera, odtwarzacz przeskakuje do najbliższego pobranego utworu zamiast milczeć. */
    @JvmStatic @JvmOverloads fun autoOffline(context: Context? = null): Boolean = prefs(context).getBoolean(AUTO_OFFLINE, true)

    /** Przygotowywanie kolejnych utworów kolejki z wyprzedzeniem (domyślnie trzy). */
    @JvmStatic @JvmOverloads fun prefetchEnabled(context: Context? = null): Boolean = prefs(context).getBoolean(PREFETCH, true)

    /** Szkielety zamiast pustych miejsc podczas ładowania. */
    @JvmStatic @JvmOverloads fun skeletonsEnabled(context: Context? = null): Boolean = prefs(context).getBoolean(SKELETONS, true)
}
