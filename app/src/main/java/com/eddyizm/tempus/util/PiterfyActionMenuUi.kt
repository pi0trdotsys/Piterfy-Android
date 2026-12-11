package com.eddyizm.tempus.util

import android.content.Context
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityViewCommand
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyActionMenu.Action
import com.eddyizm.tempus.util.PiterfyActionMenu.Kind

/**
 * Piterfy: wygląd i podpięcie jednego menu akcji ([PiterfyActionMenu]) do ekranów: wspólne nazwy akcji, wypełnianie menu
 * podręcznych w kolejności kanonicznej, porządkowanie wierszy arkuszy z układów XML i dodatkowa czynność dla czytników ekranu tam,
 * gdzie menu otwiera się długim przytrzymaniem.
 */
object PiterfyActionMenuUi {
    /** Nazwa akcji: ta sama w każdym menu. Radio ma nazwę zależną od rodzaju elementu (utwór, wykonawca). */
    @StringRes
    @JvmStatic
    @JvmOverloads
    fun labelRes(action: Action, kind: Kind? = null): Int = when (action) {
        Action.PLAY -> R.string.action_play
        Action.PLAY_SHUFFLE -> R.string.action_play_shuffle
        Action.INSTANT_MIX -> R.string.action_instant_mix
        Action.PITERFY_RADIO -> when (kind) {
            Kind.SONG -> R.string.piterfy_radio_song_start
            Kind.ARTIST -> R.string.piterfy_radio_artist_start
            else -> R.string.action_piterfy_radio
        }
        Action.PLAY_NEXT -> R.string.action_play_next
        Action.ADD_TO_QUEUE -> R.string.action_add_to_queue
        Action.DOWNLOAD -> R.string.action_download
        Action.DOWNLOAD_ALL -> R.string.action_download_all
        Action.REMOVE_DOWNLOAD -> R.string.action_remove_download
        Action.REMOVE_ALL_DOWNLOADS -> R.string.action_remove_all_downloads
        Action.ADD_TO_PLAYLIST -> R.string.action_add_to_playlist
        Action.RATE -> R.string.action_rate
        Action.MARK_PLAYED -> R.string.action_mark_played
        Action.MARK_UNPLAYED -> R.string.action_mark_unplayed
        Action.KEEP_ON_MOOD_CHANGE -> R.string.action_keep_on_mood_change
        Action.RELEASE_MOOD_KEEP -> R.string.action_release_mood_keep
        Action.MOVE_FIRST -> R.string.action_move_first
        Action.PIN -> R.string.action_pin
        Action.UNPIN -> R.string.action_unpin
        Action.SHARE -> R.string.action_share
        Action.GO_TO_ALBUM -> R.string.action_go_to_album
        Action.GO_TO_ARTIST -> R.string.action_go_to_artist
        Action.GO_TO_SHOW -> R.string.action_go_to_show
        Action.DETAILS -> R.string.action_details
        Action.EDIT_PLAYLIST -> R.string.action_edit_playlist
        Action.EDIT_DETAILS -> R.string.action_edit_details
        Action.REMOVE_FROM_PLAYLIST -> R.string.action_remove_from_playlist
        Action.REMOVE_FROM_QUEUE -> R.string.action_remove_from_queue
        Action.REMOVE_FROM_HISTORY -> R.string.action_remove_from_history
        Action.REMOVE_FROM_LIST -> R.string.action_remove_from_list
        Action.DELETE -> R.string.action_delete
    }

    @JvmStatic
    @JvmOverloads
    fun label(context: Context, action: Action, kind: Kind? = null): String = context.getString(labelRes(action, kind))

    /**
     * Wypełnia menu podręczne akcjami w kolejności kanonicznej, z jednakowymi nazwami. Identyfikator pozycji to [Action.ordinal];
     * odczytaj go przez [actionOf].
     */
    @JvmStatic
    fun populate(menu: Menu, context: Context, kind: Kind, actions: List<Action>) {
        PiterfyActionMenu.canonical(actions).forEachIndexed { index, action ->
            menu.add(0, action.ordinal, index, label(context, action, kind))
        }
    }

    @JvmStatic
    fun actionOf(menuItemId: Int): Action? = Action.values().getOrNull(menuItemId)

    /**
     * Ustawia wiersze z [rows] w kolejności kanonicznej w ich kontenerach: wiersze zajmują te same miejsca co dotąd, tylko
     * w innej kolejności, a inne dzieci kontenera zostają, gdzie były. Widoczność wierszy nie jest zmieniana.
     */
    @JvmStatic
    fun arrange(rows: Map<Action, View>) {
        rows.entries.groupBy { it.value.parent as? ViewGroup }.forEach { (parent, entries) ->
            if (parent == null) return@forEach
            val ordered = entries.sortedBy { parent.indexOfChild(it.value) }
            if (ordered.size < 2) return@forEach
            val slots = ordered.map { parent.indexOfChild(it.value) }
            val order = PiterfyActionMenu.arrangement(ordered.map { it.key })
            val views = ordered.map { it.value }
            views.forEach { parent.removeView(it) }
            order.forEachIndexed { slot, source -> parent.addView(views[source], slots[slot]) }
        }
    }

    /** Wiersze arkusza (identyfikatory z układów `bottom_sheet_*`) i ich akcje; widoki, których w układzie nie ma, są pomijane. */
    private fun sheetRows(kind: Kind): List<Pair<Int, Action>> = when (kind) {
        Kind.SONG -> listOf(
            R.id.play_radio_text_view to Action.INSTANT_MIX, R.id.piterfy_radio_text_view to Action.PITERFY_RADIO,
            R.id.play_next_text_view to Action.PLAY_NEXT, R.id.add_to_queue_text_view to Action.ADD_TO_QUEUE,
            R.id.download_text_view to Action.DOWNLOAD, R.id.remove_text_view to Action.REMOVE_DOWNLOAD,
            R.id.add_to_playlist_text_view to Action.ADD_TO_PLAYLIST, R.id.rate_text_view to Action.RATE,
            R.id.share_text_view to Action.SHARE, R.id.go_to_album_text_view to Action.GO_TO_ALBUM,
            R.id.go_to_artist_text_view to Action.GO_TO_ARTIST, R.id.remove_from_playlist_text_view to Action.REMOVE_FROM_PLAYLIST,
        )
        Kind.ALBUM -> listOf(
            R.id.play_random_text_view to Action.PLAY_SHUFFLE, R.id.play_radio_text_view to Action.INSTANT_MIX,
            R.id.play_next_text_view to Action.PLAY_NEXT, R.id.add_to_queue_text_view to Action.ADD_TO_QUEUE,
            R.id.download_all_text_view to Action.DOWNLOAD_ALL, R.id.remove_all_text_view to Action.REMOVE_ALL_DOWNLOADS,
            R.id.add_to_playlist_text_view to Action.ADD_TO_PLAYLIST, R.id.share_text_view to Action.SHARE,
            R.id.go_to_artist_text_view to Action.GO_TO_ARTIST,
        )
        Kind.ARTIST -> listOf(
            R.id.play_random_text_view to Action.PLAY_SHUFFLE, R.id.play_radio_text_view to Action.INSTANT_MIX,
            R.id.piterfy_radio_text_view to Action.PITERFY_RADIO, R.id.play_next_text_view to Action.PLAY_NEXT,
            R.id.add_to_queue_text_view to Action.ADD_TO_QUEUE, R.id.add_to_playlist_text_view to Action.ADD_TO_PLAYLIST,
        )
        Kind.PLAYLIST -> listOf(
            R.id.play_next_text_view to Action.PLAY_NEXT, R.id.add_to_queue_text_view to Action.ADD_TO_QUEUE,
            R.id.share_text_view to Action.SHARE,
        )
        Kind.PLAYLIST_ROW -> listOf(
            R.id.play_row to Action.PLAY, R.id.play_shuffle_row to Action.PLAY_SHUFFLE, R.id.play_next_row to Action.PLAY_NEXT,
            R.id.add_to_queue_row to Action.ADD_TO_QUEUE, R.id.download_all_row to Action.DOWNLOAD_ALL,
            R.id.pin_row to Action.PIN, R.id.unpin_row to Action.UNPIN,
            R.id.edit_playlist_row to Action.EDIT_PLAYLIST, R.id.edit_playlist_details_row to Action.EDIT_DETAILS,
            R.id.delete_row to Action.DELETE,
        )
        Kind.DOWNLOAD_GROUP -> listOf(
            R.id.play_random_text_view to Action.PLAY_SHUFFLE, R.id.play_next_text_view to Action.PLAY_NEXT,
            R.id.add_to_queue_text_view to Action.ADD_TO_QUEUE, R.id.remove_all_text_view to Action.REMOVE_ALL_DOWNLOADS,
        )
        Kind.EPISODE -> listOf(
            R.id.play_next_text_view to Action.PLAY_NEXT, R.id.add_to_queue_text_view to Action.ADD_TO_QUEUE,
            R.id.download_text_view to Action.DOWNLOAD, R.id.remove_text_view to Action.REMOVE_DOWNLOAD,
            R.id.go_to_channel_text_view to Action.GO_TO_SHOW, R.id.delete_text_view to Action.DELETE,
        )
        Kind.SHOW -> listOf(R.id.delete_text_view to Action.DELETE)
        Kind.QUEUE_ITEM, Kind.HISTORY_ITEM, Kind.LISTEN_LATER_ITEM -> emptyList()
    }

    /**
     * Arkusz z układu XML: nadaje wierszom wspólne nazwy akcji i ustawia je w kolejności kanonicznej. Zachowanie (kliknięcia,
     * widoczność zależna od stanu) zostaje w arkuszu; tu zmienia się tylko nazwa i kolejność. Wołaj po tym, jak arkusz ustawił
     * widoczność i obsługę kliknięć.
     */
    @JvmStatic
    fun applySheet(root: View, kind: Kind) {
        val rows = LinkedHashMap<Action, View>()
        for ((id, action) in sheetRows(kind)) {
            val view = root.findViewById<View>(id) ?: continue
            (view as? android.widget.TextView)?.setText(labelRes(action, kind))
            rows[action] = view
        }
        arrange(rows)
    }

    /**
     * Dodatkowa czynność „Więcej opcji” dla czytników ekranu: tam, gdzie menu otwiera się długim przytrzymaniem, osoba z TalkBackiem
     * nie ma jak go wywołać gestem. [onMore] to ta sama funkcja, która obsługuje długie przytrzymanie.
     */
    @JvmStatic
    fun exposeLongPress(view: View) = exposeMore(view) { view.performLongClick() }

    @JvmStatic
    fun exposeMore(view: View, onMore: Runnable) {
        ViewCompat.addAccessibilityAction(view, view.context.getString(R.string.action_more_options), AccessibilityViewCommand { _, _ ->
            onMore.run()
            true
        })
    }
}
