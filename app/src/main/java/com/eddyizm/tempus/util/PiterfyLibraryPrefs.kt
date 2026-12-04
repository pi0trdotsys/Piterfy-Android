package com.eddyizm.tempus.util

import com.eddyizm.tempus.App
import com.eddyizm.tempus.util.PiterfyLibraryPlan.Layout
import com.eddyizm.tempus.util.PiterfyLibraryPlan.Sort

/**
 * Piterfy: ustawienia list w Bibliotece zapamiętane osobno dla każdego ekranu (albumy, wykonawcy, playlisty): siatka albo lista
 * oraz sortowanie. Albumy zostają przy dotychczasowym kluczu sortowania ([Preferences.getAlbumSortOrder]), żeby nic nie zmieniło się
 * dla kogoś, kto już wybrał porządek; mapowanie jego stałych na [Sort] jest tutaj (bez Androida, więc testowalne).
 */
object PiterfyLibraryPrefs {
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"
    const val PLAYLISTS = "playlists"

    private const val LAYOUT_PREFIX = "piterfy_lib_layout_"
    private const val SORT_PREFIX = "piterfy_lib_sort_"

    // ── mapowanie dotychczasowych stałych sortowania ──

    @JvmStatic
    fun albumSortFromConstant(value: String?): Sort = when (value) {
        Constants.ALBUM_ORDER_BY_ARTIST -> Sort.ARTIST
        Constants.ALBUM_ORDER_BY_YEAR -> Sort.YEAR
        Constants.ALBUM_ORDER_BY_RANDOM -> Sort.RANDOM
        Constants.ALBUM_ORDER_BY_RECENTLY_ADDED -> Sort.RECENTLY_ADDED
        Constants.ALBUM_ORDER_BY_RECENTLY_PLAYED -> Sort.RECENTLY_PLAYED
        Constants.ALBUM_ORDER_BY_MOST_PLAYED -> Sort.MOST_PLAYED
        else -> Sort.NAME
    }

    @JvmStatic
    fun albumSortToConstant(sort: Sort): String = when (sort) {
        Sort.ARTIST -> Constants.ALBUM_ORDER_BY_ARTIST
        Sort.YEAR -> Constants.ALBUM_ORDER_BY_YEAR
        Sort.RANDOM -> Constants.ALBUM_ORDER_BY_RANDOM
        Sort.RECENTLY_ADDED -> Constants.ALBUM_ORDER_BY_RECENTLY_ADDED
        Sort.RECENTLY_PLAYED -> Constants.ALBUM_ORDER_BY_RECENTLY_PLAYED
        Sort.MOST_PLAYED -> Constants.ALBUM_ORDER_BY_MOST_PLAYED
        else -> Constants.ALBUM_ORDER_BY_NAME
    }

    @JvmStatic
    fun artistSortFromConstant(value: String?): Sort = when (value) {
        Constants.ARTIST_ORDER_BY_RANDOM -> Sort.RANDOM
        Constants.ARTIST_ORDER_BY_ALBUM_COUNT -> Sort.ALBUM_COUNT
        else -> Sort.NAME
    }

    @JvmStatic
    fun artistSortToConstant(sort: Sort): String = when (sort) {
        Sort.RANDOM -> Constants.ARTIST_ORDER_BY_RANDOM
        Sort.ALBUM_COUNT -> Constants.ARTIST_ORDER_BY_ALBUM_COUNT
        else -> Constants.ARTIST_ORDER_BY_NAME
    }

    @JvmStatic
    fun parseLayout(value: String?): Layout = if (value == Layout.LIST.name) Layout.LIST else Layout.GRID

    @JvmStatic
    fun parseSort(value: String?, fallback: Sort): Sort = Sort.values().firstOrNull { it.name == value } ?: fallback

    // ── zapis (SharedPreferences aplikacji) ──

    private fun prefs() = App.getInstance().preferences

    @JvmStatic
    fun layout(screen: String): Layout = runCatching { parseLayout(prefs().getString(LAYOUT_PREFIX + screen, null)) }.getOrDefault(Layout.GRID)

    @JvmStatic
    fun setLayout(screen: String, layout: Layout) {
        runCatching { prefs().edit().putString(LAYOUT_PREFIX + screen, layout.name).apply() }
    }

    /** Sortowanie ekranu zapisane przez Piterfy (albumy mają własny, wcześniejszy klucz — patrz wyżej). */
    @JvmStatic
    fun sort(screen: String, fallback: Sort): Sort =
        runCatching { parseSort(prefs().getString(SORT_PREFIX + screen, null), fallback) }.getOrDefault(fallback)

    @JvmStatic
    fun setSort(screen: String, sort: Sort) {
        runCatching { prefs().edit().putString(SORT_PREFIX + screen, sort.name).apply() }
    }
}
