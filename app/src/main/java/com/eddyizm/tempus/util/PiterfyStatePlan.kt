package com.eddyizm.tempus.util

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.eddyizm.tempus.R

/**
 * Piterfy: jeden wspólny wybór stanu ekranu z listą: treść, ładowanie, pusto, błąd albo offline, razem z tytułem, jednym zdaniem
 * wyjaśnienia i JEDNĄ akcją. Czysta logika (testy JVM); rysuje ją `PiterfyStateView`.
 *
 * Zasady: gdy lista ma treść, stan nigdy jej nie zasłania (błąd odświeżania pokazuje pasek, jak dotąd); „ładowanie” tylko bez treści i bez
 * błędu; błąd sieciowy (albo brak sieci na ekranie, który jej wymaga) to „offline” z akcją „Spróbuj ponownie”; pozostałe błędy
 * opisuje [PiterfyErrorExplainer] (tytuł, wskazówka, kod, akcja); pusta lista dostaje tekst swojego ekranu.
 */
object PiterfyStatePlan {
    enum class Kind { CONTENT, LOADING, EMPTY, ERROR, OFFLINE }

    /** Ton ilustracji: kolory z tokenów (neutralny, akcent, ostrzeżenie, błąd). */
    enum class Tone { NEUTRAL, ACCENT, WARNING, ERROR }

    /** Jedna akcja stanu; [labelRes] 0 = brak przycisku. */
    enum class Action(@StringRes val labelRes: Int) {
        NONE(0),
        RETRY(R.string.piterfy_err_action_retry),
        SERVER_SETTINGS(R.string.piterfy_err_action_server_settings),
        SIGN_IN(R.string.piterfy_err_action_sign_in),
        FREE_SPACE(R.string.piterfy_err_action_free_space),
        CLEAR_SEARCH(R.string.piterfy_state_action_clear_search),
        BROWSE_LIBRARY(R.string.piterfy_state_action_browse),
    }

    /** Ekran, dla którego składamy stan: teksty pustej listy, ikona i to, czy bez sieci nic tu nie ma. */
    enum class Screen(
        val needsNetwork: Boolean,
        @DrawableRes val icon: Int,
        @StringRes val emptyTitle: Int,
        @StringRes val emptyMessage: Int,
        val emptyAction: Action = Action.NONE,
    ) {
        SEARCH(true, R.drawable.ic_search, R.string.piterfy_state_search_title, R.string.piterfy_state_search_message, Action.CLEAR_SEARCH),
        PLAYLISTS(true, R.drawable.ic_playlist, R.string.piterfy_state_playlists_title, R.string.piterfy_state_playlists_message),
        PLAYLIST_PAGE(true, R.drawable.ic_playlist, R.string.piterfy_state_playlist_page_title, R.string.piterfy_state_playlist_page_message),
        SONG_LIST(true, R.drawable.ic_albums, R.string.piterfy_state_song_list_title, R.string.piterfy_state_song_list_message),
        FAVORITES(true, R.drawable.ic_favorites_outlined, R.string.piterfy_state_favorites_title, R.string.piterfy_state_favorites_message),
        DOWNLOADS(false, R.drawable.ic_download, R.string.piterfy_state_downloads_title, R.string.piterfy_state_downloads_message, Action.BROWSE_LIBRARY),
        QUEUE(false, R.drawable.ic_queue, R.string.piterfy_state_queue_title, R.string.piterfy_state_queue_message),
        HISTORY(false, R.drawable.ic_history, R.string.piterfy_state_history_title, R.string.piterfy_state_history_message),
        ARTIST(true, R.drawable.ic_artists, R.string.piterfy_state_artist_title, R.string.piterfy_state_artist_message),
        ALBUM(true, R.drawable.ic_albums, R.string.piterfy_state_album_title, R.string.piterfy_state_album_message),
        DISCOVERIES(true, R.drawable.ic_albums, R.string.piterfy_state_discoveries_title, R.string.piterfy_state_discoveries_message, Action.RETRY),
        REVIEWS(true, R.drawable.ic_replay, R.string.piterfy_state_reviews_title, R.string.piterfy_state_reviews_message),
    }

    /** Wynik: co pokazać. Dla [Kind.CONTENT] pozostałe pola są puste (widok się chowa). */
    data class Spec(
        val kind: Kind,
        val tone: Tone,
        @DrawableRes val icon: Int,
        @StringRes val title: Int,
        @StringRes val message: Int,
        /** Krótki kod techniczny (np. „HTTP 503”) pod wyjaśnieniem albo null. */
        val code: String?,
        val action: Action,
    ) {
        val visible: Boolean get() = kind != Kind.CONTENT
    }

    private val NONE_SPEC = Spec(Kind.CONTENT, Tone.NEUTRAL, 0, 0, 0, null, Action.NONE)

    /**
     * @param hasContent lista ma już elementy (z sieci albo z pamięci)
     * @param loading trwa ładowanie
     * @param failure ostatnia porażka ładowania (opis z [PiterfyErrorExplainer]) albo null
     * @param online telefon ma sieć
     */
    @JvmStatic
    fun decide(
        hasContent: Boolean,
        loading: Boolean,
        failure: PiterfyErrorExplainer.Explanation?,
        online: Boolean,
        screen: Screen,
    ): Spec {
        if (hasContent) return NONE_SPEC
        if (failure != null) {
            return if (failure.kind == PiterfyErrorExplainer.Kind.OFFLINE || !online) offline(failure.code)
            else Spec(Kind.ERROR, Tone.ERROR, R.drawable.ic_error, failure.titleRes, failure.hintRes, failure.code, actionOf(failure.action))
        }
        if (loading) return Spec(Kind.LOADING, Tone.NEUTRAL, screen.icon, R.string.piterfy_state_loading_title, R.string.piterfy_state_loading_message, null, Action.NONE)
        if (screen.needsNetwork && !online) return offline(null)
        return Spec(Kind.EMPTY, Tone.NEUTRAL, screen.icon, screen.emptyTitle, screen.emptyMessage, null, screen.emptyAction)
    }

    private fun offline(code: String?) = Spec(
        Kind.OFFLINE, Tone.WARNING, R.drawable.ic_state_offline,
        R.string.piterfy_err_offline_title, R.string.piterfy_err_hint_offline_works, code, Action.RETRY,
    )

    /** Przekłada akcję z [PiterfyErrorExplainer] na akcję stanu. */
    @JvmStatic
    fun actionOf(action: PiterfyErrorExplainer.Action): Action = when (action) {
        PiterfyErrorExplainer.Action.RETRY -> Action.RETRY
        PiterfyErrorExplainer.Action.SERVER_SETTINGS -> Action.SERVER_SETTINGS
        PiterfyErrorExplainer.Action.SIGN_IN -> Action.SIGN_IN
        PiterfyErrorExplainer.Action.FREE_SPACE -> Action.FREE_SPACE
        PiterfyErrorExplainer.Action.NONE -> Action.NONE
    }
}
