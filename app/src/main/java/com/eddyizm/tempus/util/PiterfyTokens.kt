package com.eddyizm.tempus.util

import android.content.Context
import android.view.View
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.DimenRes
import androidx.core.graphics.ColorUtils
import com.eddyizm.tempus.R
import com.eddyizm.tempus.appearance.PiterfyAppearance
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: tokeny wyglądu dla kodu (dla układów XML służą `R.dimen.piterfy_*` i style `Widget.Piterfy.*`). Wszystko czyta z motywu
 * i zasobów, więc zachowuje się tak samo w trybie jasnym, ciemnym, OLED i w nakładkach z Wyglądu. Skalę opisuje [PiterfyTokenScale].
 */
object PiterfyTokens {
    enum class Space(@DimenRes val res: Int) {
        XS(R.dimen.piterfy_space_xs), S(R.dimen.piterfy_space_s), M(R.dimen.piterfy_space_m),
        L(R.dimen.piterfy_space_l), XL(R.dimen.piterfy_space_xl), XXL(R.dimen.piterfy_space_xxl),
    }

    enum class Radius(@DimenRes val res: Int) {
        S(R.dimen.piterfy_radius_s), M(R.dimen.piterfy_radius_m), L(R.dimen.piterfy_radius_l),
        XL(R.dimen.piterfy_radius_xl), FULL(R.dimen.piterfy_radius_full),
    }

    /** Odstęp w pikselach. */
    @JvmStatic fun space(context: Context, step: Space): Int = context.resources.getDimensionPixelSize(step.res)

    /** Promień w pikselach. */
    @JvmStatic fun radius(context: Context, step: Radius): Int = context.resources.getDimensionPixelSize(step.res)

    @JvmStatic fun dimen(context: Context, @DimenRes res: Int): Int = context.resources.getDimensionPixelSize(res)

    // ── kolory semantyczne (z motywu) ──

    @JvmStatic @ColorInt fun color(context: Context, @AttrRes attr: Int, @ColorInt fallback: Int): Int =
        MaterialColors.getColor(context, attr, fallback)

    @JvmStatic @ColorInt fun surface(context: Context): Int = color(context, com.google.android.material.R.attr.colorSurface, FALLBACK_SURFACE)
    @JvmStatic @ColorInt fun onSurface(context: Context): Int = color(context, com.google.android.material.R.attr.colorOnSurface, FALLBACK_ON)
    @JvmStatic @ColorInt fun accent(context: Context): Int = color(context, androidx.appcompat.R.attr.colorPrimary, FALLBACK_ACCENT)
    @JvmStatic @ColorInt fun error(context: Context): Int = color(context, androidx.appcompat.R.attr.colorError, FALLBACK_ERROR)
    @JvmStatic @ColorInt fun warning(context: Context): Int = color(context, R.attr.piterfyColorWarning, FALLBACK_WARNING)
    @JvmStatic @ColorInt fun muted(context: Context): Int = color(context, R.attr.piterfyColorMuted, ColorUtils.setAlphaComponent(onSurface(context), MUTED_ALPHA))

    /** Para (tło kontenera, tekst na nim) dla danego rodzaju stanu. */
    enum class Tone { NEUTRAL, ACCENT, WARNING, ERROR }

    @JvmStatic @ColorInt fun container(context: Context, tone: Tone): Int = when (tone) {
        Tone.NEUTRAL -> color(context, com.google.android.material.R.attr.colorSurfaceVariant, FALLBACK_SURFACE)
        Tone.ACCENT -> color(context, com.google.android.material.R.attr.colorPrimaryContainer, FALLBACK_SURFACE)
        Tone.WARNING -> color(context, R.attr.piterfyColorWarningContainer, FALLBACK_SURFACE)
        Tone.ERROR -> color(context, com.google.android.material.R.attr.colorErrorContainer, FALLBACK_SURFACE)
    }

    @JvmStatic @ColorInt fun onContainer(context: Context, tone: Tone): Int = when (tone) {
        Tone.NEUTRAL -> color(context, com.google.android.material.R.attr.colorOnSurfaceVariant, FALLBACK_ON)
        Tone.ACCENT -> color(context, com.google.android.material.R.attr.colorOnPrimaryContainer, FALLBACK_ON)
        Tone.WARNING -> color(context, R.attr.piterfyColorOnWarningContainer, FALLBACK_ON)
        Tone.ERROR -> color(context, com.google.android.material.R.attr.colorOnErrorContainer, FALLBACK_ON)
    }

    /** Kolor akcentu dla tonu (ikona, obrys ilustracji). */
    @JvmStatic @ColorInt fun toneAccent(context: Context, tone: Tone): Int = when (tone) {
        Tone.NEUTRAL -> muted(context)
        Tone.ACCENT -> accent(context)
        Tone.WARNING -> warning(context)
        Tone.ERROR -> error(context)
    }

    // ── tryb szklany i klasyczny ──

    /** Czy włączony jest tryb szklany odtwarzacza (Wygląd); przed inicjalizacją ustawień (testy narzędziowe) false. */
    @JvmStatic fun glass(): Boolean = try { PiterfyAppearance.glassEnabled() } catch (e: RuntimeException) { false }

    /** Wypełnienie karty: klasycznie powierzchnia, w trybie szklanym półprzezroczysty biały/ciemny nalot (jak szklane karty odtwarzacza). */
    @JvmStatic @ColorInt fun cardFill(context: Context): Int =
        if (glass()) ColorUtils.setAlphaComponent(onSurface(context), GLASS_FILL_ALPHA)
        else color(context, com.google.android.material.R.attr.colorSurfaceContainerHigh, FALLBACK_SURFACE)

    // ── ruch ──

    /** Czas animacji w ms: 0 przy ograniczonym ruchu (Wygląd → Ruch albo systemowe wyłączenie animacji), na TV skrócony. */
    @JvmStatic fun duration(ms: Long): Long = if (PiterfyMotion.enabled()) ms else 0L

    /** Wygodne: czy wolno animować. */
    @JvmStatic fun animate(): Boolean = PiterfyMotion.enabled()

    @JvmStatic fun dp(view: View, value: Int): Int = (value * view.resources.displayMetrics.density).toInt()

    private const val MUTED_ALPHA = 170
    private const val GLASS_FILL_ALPHA = 31       // ok. 12%
    private const val FALLBACK_SURFACE = 0xFF1C1B1F.toInt()
    private const val FALLBACK_ON = 0xFFE6E1E5.toInt()
    private const val FALLBACK_ACCENT = 0xFF53E076.toInt()
    private const val FALLBACK_ERROR = 0xFFFFB4AB.toInt()
    private const val FALLBACK_WARNING = 0xFFFFB95C.toInt()
}
