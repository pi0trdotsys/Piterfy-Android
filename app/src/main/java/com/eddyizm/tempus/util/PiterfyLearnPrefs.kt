package com.eddyizm.tempus.util

import com.eddyizm.tempus.App

/**
 * Piterfy: ustawienia trybu nauki w transkrypcji podcastów (w tym samym pliku co ustawienia tekstu piosenek i transkrypcji).
 * [enabled]: przełącznik „Tryb nauki” (domyślnie wyłączony, zapamiętany); [used]: czy użytkownik kiedykolwiek go włączył albo
 * dodał słówko, żeby aplikacja nie pytała serwera o słówka, jeśli nikt ich nie używa.
 */
object PiterfyLearnPrefs {
    private const val PREFS = "piterfy_lyrics"
    private const val KEY_ENABLED = "transcript_learn"
    private const val KEY_USED = "transcript_learn_used"

    /** Od tej szerokości (dp) tłumaczenie idzie do drugiej kolumny; na telewizorze zawsze. */
    const val WIDE_DP = 600

    private fun prefs() = App.getContext().getSharedPreferences(PREFS, 0)

    @JvmStatic
    fun enabled(): Boolean = runCatching { prefs().getBoolean(KEY_ENABLED, false) }.getOrDefault(false)

    @JvmStatic
    fun setEnabled(value: Boolean) {
        runCatching {
            val editor = prefs().edit()
            editor.putBoolean(KEY_ENABLED, value)
            if (value) editor.putBoolean(KEY_USED, true)
            editor.apply()
        }
    }

    @JvmStatic
    fun used(): Boolean = runCatching { prefs().getBoolean(KEY_USED, false) }.getOrDefault(false)

    @JvmStatic
    fun markUsed() {
        runCatching { prefs().edit().putBoolean(KEY_USED, true).apply() }
    }

    /** Dwie kolumny (oryginał | tłumaczenie) na szerokim ekranie albo telewizorze, układ pionowy na wąskim. */
    @JvmStatic
    fun wide(widthDp: Float, tv: Boolean): Boolean = tv || widthDp >= WIDE_DP
}
