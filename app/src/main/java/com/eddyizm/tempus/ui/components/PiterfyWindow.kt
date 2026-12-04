package com.eddyizm.tempus.ui.components

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import com.eddyizm.tempus.App
import com.eddyizm.tempus.util.PiterfyTv
import com.eddyizm.tempus.util.PiterfyWindowPlan

/**
 * Piterfy: klej Androida dla układu odtwarzacza zależnego od rozmiaru okna ([PiterfyWindowPlan]). Rozmiar okna bierzemy z konfiguracji
 * zasobów, a ta zmienia się razem z obrotem ekranu, rozłożeniem składanego urządzenia i zmianą rozmiaru okna, czyli z odtworzeniem
 * aktywności (MainActivity nie deklaruje `configChanges`); układ jest więc wybierany raz, przy tworzeniu widoku odtwarzacza.
 */
object PiterfyWindow {
    /** Ukryte ustawienie (bez przełącznika w interfejsie): `false` wyłącza układ dwupanelowy. Domyślnie włączone. */
    const val KEY = "piterfy_split_player"

    @JvmStatic
    fun layout(context: Context): PiterfyWindowPlan.Layout {
        val c = context.resources.configuration
        val enabled = runCatching { App.getInstance().preferences.getBoolean(KEY, true) }.getOrDefault(true)
        return PiterfyWindowPlan.layoutFor(c.screenWidthDp, c.screenHeightDp, PiterfyTv.isTelevision(), enabled)
    }

    /** Szerokość lewego panelu w dp dla okna o szerokości [context] (do wyboru układu zasobów dla lewego panelu). */
    @JvmStatic
    fun leftWidthDp(context: Context, layout: PiterfyWindowPlan.Layout): Int =
        (context.resources.configuration.screenWidthDp * layout.leftFraction).toInt().coerceAtLeast(1)

    /**
     * Kontekst, w którym zasoby wybierają się tak, jakby ekran był wąski i pionowy o szerokości [paneWidthDp]: lewy panel jest
     * połową okna, więc potrzebuje klasycznego układu „okładka nad sterowaniem” w skali dla swojej szerokości, a nie układu poziomego
     * (`layout-land`) ani tabletowego rozmieszczenia na pełny ekran. Motyw pochodzi z [base], więc kolory i style się zgadzają.
     */
    @JvmStatic
    fun paneContext(base: Context, paneWidthDp: Int): Context {
        val config = Configuration(base.resources.configuration)
        config.orientation = Configuration.ORIENTATION_PORTRAIT
        config.screenWidthDp = paneWidthDp
        config.smallestScreenWidthDp = minOf(paneWidthDp, config.screenHeightDp)
        val wrapper = ContextThemeWrapper(base, 0)
        wrapper.applyOverrideConfiguration(config)   // przed pierwszym użyciem zasobów i motywu
        wrapper.theme.setTo(base.theme)
        return wrapper
    }

    /** Inflater dla lewego panelu (patrz [paneContext]). */
    @JvmStatic
    fun paneInflater(inflater: LayoutInflater, paneWidthDp: Int): LayoutInflater =
        inflater.cloneInContext(paneContext(inflater.context, paneWidthDp))
}
