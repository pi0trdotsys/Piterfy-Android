package com.eddyizm.tempus.util

import com.eddyizm.tempus.App

/**
 * Piterfy: zapamiętany układ centrum „Teraz dla Ciebie” na stronie głównej (kolejność i ukryte sekcje, patrz
 * [PiterfyHomePlan.HubLayout]) oraz to, czy część „Więcej” jest rozwinięta. Własne klucze w ustawieniach aplikacji; błąd odczytu
 * daje układ domyślny, więc strona główna zawsze się pokaże.
 */
object PiterfyHomeHubPrefs {
    private const val LAYOUT = "piterfy_home_hub_layout"
    private const val MORE_EXPANDED = "piterfy_home_hub_more_expanded"

    @JvmStatic
    fun layout(): PiterfyHomePlan.HubLayout = try {
        PiterfyHomePlan.decodeHub(App.getInstance().preferences.getString(LAYOUT, null))
    } catch (_: Exception) {
        PiterfyHomePlan.defaultHub()
    }

    @JvmStatic
    fun saveLayout(layout: PiterfyHomePlan.HubLayout) {
        try {
            App.getInstance().preferences.edit().putString(LAYOUT, PiterfyHomePlan.encodeHub(layout)).apply()
        } catch (_: Exception) {
        }
    }

    @JvmStatic
    fun resetLayout() {
        try {
            App.getInstance().preferences.edit().remove(LAYOUT).apply()
        } catch (_: Exception) {
        }
    }

    /** „Więcej” (półki biblioteki pod centrum) domyślnie rozwinięte, żeby po aktualizacji nic nie zniknęło z oczu. */
    @JvmStatic
    fun moreExpanded(): Boolean = try {
        App.getInstance().preferences.getBoolean(MORE_EXPANDED, true)
    } catch (_: Exception) {
        true
    }

    @JvmStatic
    fun setMoreExpanded(expanded: Boolean) {
        try {
            App.getInstance().preferences.edit().putBoolean(MORE_EXPANDED, expanded).apply()
        } catch (_: Exception) {
        }
    }
}
