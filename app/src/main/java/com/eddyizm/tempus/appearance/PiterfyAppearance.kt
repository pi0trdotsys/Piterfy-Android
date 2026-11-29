package com.eddyizm.tempus.appearance

import android.content.Context
import com.eddyizm.tempus.App
import com.eddyizm.tempus.util.PiterfyDisplayPlan
import com.eddyizm.tempus.util.PiterfyGlassPlan
import com.eddyizm.tempus.util.PiterfyMotionPlan
import java.util.Calendar

/**
 * Piterfy: wybrany wygląd (motyw kolorystyczny i ikona aplikacji) oraz automatyczne zmiany w dni okolicznościowe.
 * Gdy automat jest włączony, okazja (od 2 dni przed do 2 dni po święcie) ma pierwszeństwo przed własnym wyborem.
 */
object PiterfyAppearance {
    const val CLASSIC = "classic"
    const val KEY_AUTO = "piterfy_appearance_auto"
    const val KEY_THEME = "piterfy_theme_preset"
    const val KEY_ICON = "piterfy_icon"
    const val KEY_GLASS = "piterfy_glass"
    const val KEY_GLASS_INTENSITY = "piterfy_glass_intensity"

    private fun prefs() = App.getInstance().preferences

    @JvmStatic fun autoEnabled(): Boolean = prefs().getBoolean(KEY_AUTO, true)
    @JvmStatic fun setAutoEnabled(on: Boolean) = prefs().edit().putBoolean(KEY_AUTO, on).apply()
    @JvmStatic fun chosenTheme(): String = prefs().getString(KEY_THEME, CLASSIC) ?: CLASSIC
    @JvmStatic fun setChosenTheme(id: String) = prefs().edit().putString(KEY_THEME, id).apply()
    @JvmStatic fun chosenIcon(): String = prefs().getString(KEY_ICON, CLASSIC) ?: CLASSIC
    @JvmStatic fun setChosenIcon(id: String) = prefs().edit().putString(KEY_ICON, id).apply()

    /** „Liquid Glass”: niezależny od motywu i okazji — półprzezroczyste powierzchnie z rozmyciem, odblaskami i sprężystym ruchem. */
    @JvmStatic fun glassEnabled(): Boolean = prefs().getBoolean(KEY_GLASS, false)
    @JvmStatic fun setGlassEnabled(on: Boolean) = prefs().edit().putBoolean(KEY_GLASS, on).apply()
    @JvmStatic fun glassIntensity(): Int = PiterfyGlassPlan.clampIntensity(prefs().getInt(KEY_GLASS_INTENSITY, PiterfyGlassPlan.DEFAULT_INTENSITY))
    @JvmStatic fun setGlassIntensity(value: Int) = prefs().edit().putInt(KEY_GLASS_INTENSITY, PiterfyGlassPlan.clampIntensity(value)).apply()

    // ── „Wygląd” (strona z podglądem na żywo) ──
    const val KEY_MOTION = "piterfy_motion"            // "system" | "full" | "reduced"
    const val KEY_HAPTICS = "piterfy_haptics"          // wibracje przy akcjach (silnik haptyki w odtwarzaczu czyta ten klucz)
    const val KEY_SWIPE_QUEUE = "piterfy_swipe_queue"  // przeciągnięcie wiersza utworu: w prawo „następny”, w lewo „na koniec”
    const val KEY_TEXT_SCALE = "piterfy_text_scale"    // 85–130 (% systemowej skali czcionki)
    const val KEY_DENSITY = "piterfy_density"          // "comfortable" | "compact"
    const val KEY_COVER_COLORS = "piterfy_cover_colors" // kolory z okładek w nagłówkach stron
    const val KEY_HOME_SMART = "piterfy_home_smart"    // strona główna zależna od pory dnia
    // „Prawdziwa czerń OLED” to istniejące ustawienie Preferences.isDarkThemeBlack (klucz dark_theme_black), więc nie dublujemy go.

    @JvmStatic fun motionMode(): String = PiterfyMotionPlan.normalize(prefs().getString(KEY_MOTION, PiterfyMotionPlan.SYSTEM))
    @JvmStatic fun setMotionMode(mode: String) = prefs().edit().putString(KEY_MOTION, PiterfyMotionPlan.normalize(mode)).apply()
    @JvmStatic fun hapticsEnabled(): Boolean = prefs().getBoolean(KEY_HAPTICS, true)
    @JvmStatic fun setHapticsEnabled(on: Boolean) = prefs().edit().putBoolean(KEY_HAPTICS, on).apply()
    @JvmStatic fun swipeQueueEnabled(): Boolean = prefs().getBoolean(KEY_SWIPE_QUEUE, true)
    @JvmStatic fun setSwipeQueueEnabled(on: Boolean) = prefs().edit().putBoolean(KEY_SWIPE_QUEUE, on).apply()
    @JvmStatic fun textScalePercent(): Int = PiterfyDisplayPlan.clampTextScale(prefs().getInt(KEY_TEXT_SCALE, PiterfyDisplayPlan.TEXT_SCALE_DEFAULT))
    @JvmStatic fun setTextScalePercent(value: Int) = prefs().edit().putInt(KEY_TEXT_SCALE, PiterfyDisplayPlan.clampTextScale(value)).apply()
    @JvmStatic fun density(): String = PiterfyDisplayPlan.normalizeDensity(prefs().getString(KEY_DENSITY, PiterfyDisplayPlan.COMFORTABLE))
    @JvmStatic fun setDensity(value: String) = prefs().edit().putString(KEY_DENSITY, PiterfyDisplayPlan.normalizeDensity(value)).apply()
    @JvmStatic fun coverColorsEnabled(): Boolean = prefs().getBoolean(KEY_COVER_COLORS, true)
    @JvmStatic fun setCoverColorsEnabled(on: Boolean) = prefs().edit().putBoolean(KEY_COVER_COLORS, on).apply()
    @JvmStatic fun homeSmartEnabled(): Boolean = prefs().getBoolean(KEY_HOME_SMART, true)
    @JvmStatic fun setHomeSmartEnabled(on: Boolean) = prefs().edit().putBoolean(KEY_HOME_SMART, on).apply()

    /** Dzisiejsza data jako (rok, miesiąc, dzień); `Calendar` działa od API 1 (minSdk 24 nie ma java.time bez desugaringu). */
    private fun today(): Triple<Int, Int, Int> {
        val c = Calendar.getInstance()
        return Triple(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    @JvmStatic
    fun activeOccasion(): PiterfyOccasions.Match? {
        if (!autoEnabled()) return null
        val (y, m, d) = today()
        return PiterfyOccasions.active(y, m, d)
    }

    @JvmStatic fun effectiveThemeId(): String = activeOccasion()?.occasion?.themeId ?: knownTheme(chosenTheme())
    @JvmStatic fun effectiveIconId(): String = activeOccasion()?.occasion?.iconId ?: knownIcon(chosenIcon())

    private fun knownTheme(id: String) = if (PiterfyCatalog.themes.any { it.id == id }) id else CLASSIC
    private fun knownIcon(id: String) = if (PiterfyCatalog.icons.any { it.id == id }) id else CLASSIC

    /** Motyw do nałożenia na aplikację albo null, gdy działają zwykłe ustawienia koloru. */
    @JvmStatic fun effectiveTheme(): PiterfyCatalog.Theme? = PiterfyCatalog.themes.firstOrNull { it.id == effectiveThemeId() }

    /** Nazwa okazji do podpisu w ustawieniach: „Dziś: …” albo informacja o następnej. */
    fun summary(context: Context): String {
        val res = context.resources
        fun name(id: String) = res.getIdentifier("appearance_occasion_$id", "string", context.packageName).let { if (it != 0) res.getString(it) else id }
        activeOccasion()?.let { return res.getString(com.eddyizm.tempus.R.string.appearance_today, name(it.occasion.id)) }
        val (y, m, d) = today()
        val next = PiterfyOccasions.next(y, m, d) ?: return ""
        val start = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, next.second) }
        val date = "%d.%02d".format(start.get(Calendar.DAY_OF_MONTH), start.get(Calendar.MONTH) + 1)
        return res.getString(com.eddyizm.tempus.R.string.appearance_none_today, name(next.first.id), date)
    }
}
