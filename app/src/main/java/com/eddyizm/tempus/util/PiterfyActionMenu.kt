package com.eddyizm.tempus.util

/**
 * Piterfy: jedno menu akcji dla utworu, albumu, wykonawcy, playlisty, odcinka, pozycji kolejki, historii i listy „Do posłuchania”.
 * Czysta logika bez Androida (testy jednostkowe): KTÓRE akcje i W JAKIEJ KOLEJNOŚCI pokazać. Wygląd i podpięcie do ekranów:
 * [PiterfyActionMenuUi]. Zasady i tabela per rodzaj: `docs/ui-actions.md`.
 *
 * Kolejność kanoniczna to kolejność deklaracji w [Action]: odtwarzanie → zbieranie (pobrania) → porządkowanie (playlista, ocena,
 * odsłuchanie) → udostępnianie i nawigacja → edycja → usuwanie (zawsze na końcu).
 */
object PiterfyActionMenu {
    enum class Kind { SONG, ALBUM, ARTIST, PLAYLIST, PLAYLIST_ROW, DOWNLOAD_GROUP, EPISODE, SHOW, QUEUE_ITEM, HISTORY_ITEM, LISTEN_LATER_ITEM }

    /** [key] to końcówka nazwy napisu `action_<key>` (test pilnuje, żeby każda akcja miała napis po angielsku i po polsku). */
    enum class Action(val key: String) {
        PLAY("play"),
        PLAY_SHUFFLE("play_shuffle"),
        INSTANT_MIX("instant_mix"),
        PITERFY_RADIO("piterfy_radio"),
        PLAY_NEXT("play_next"),
        ADD_TO_QUEUE("add_to_queue"),

        DOWNLOAD("download"),
        DOWNLOAD_ALL("download_all"),
        REMOVE_DOWNLOAD("remove_download"),
        REMOVE_ALL_DOWNLOADS("remove_all_downloads"),

        ADD_TO_PLAYLIST("add_to_playlist"),
        RATE("rate"),
        MARK_PLAYED("mark_played"),
        MARK_UNPLAYED("mark_unplayed"),
        KEEP_ON_MOOD_CHANGE("keep_on_mood_change"),
        RELEASE_MOOD_KEEP("release_mood_keep"),
        MOVE_FIRST("move_first"),
        PIN("pin"),
        UNPIN("unpin"),

        SHARE("share"),
        GO_TO_ALBUM("go_to_album"),
        GO_TO_ARTIST("go_to_artist"),
        GO_TO_SHOW("go_to_show"),
        DETAILS("details"),

        EDIT_PLAYLIST("edit_playlist"),
        EDIT_DETAILS("edit_details"),

        REMOVE_FROM_PLAYLIST("remove_from_playlist"),
        REMOVE_FROM_QUEUE("remove_from_queue"),
        REMOVE_FROM_HISTORY("remove_from_history"),
        REMOVE_FROM_LIST("remove_from_list"),
        DELETE("delete");

        /** Akcje, które usuwają coś albo zmieniają trwale: są zawsze na końcu i nigdy przed akcjami bezpiecznymi. */
        val destructive: Boolean get() = ordinal >= REMOVE_FROM_PLAYLIST.ordinal
    }

    /**
     * Stan elementu, który wybiera pozycje. Wartości domyślne opisują „zwykły” element, więc ekran podaje tylko to, co się różni.
     * [canEdit] – playlista należy do użytkownika; [hasShow] – odcinek jest poza stroną swojej audycji (poza nią „Przejdź do audycji”
     * nic nie daje); [deletable] – odcinek z serwera Subsonic, który można usunąć.
     */
    data class State(
        val downloaded: Boolean = false,
        val played: Boolean = false,
        val pinned: Boolean = false,
        val inPlaylist: Boolean = false,
        val canMoveFirst: Boolean = false,
        val keptOnMoodChange: Boolean = false,
        val hasAlbum: Boolean = true,
        val hasArtist: Boolean = true,
        val hasShow: Boolean = true,
        val canEdit: Boolean = true,
        val deletable: Boolean = false,
    )

    /** Pozycja akcji w kolejności kanonicznej (mniejsza = wyżej). */
    @JvmStatic fun rank(action: Action): Int = action.ordinal

    /** Ten sam zbiór w kolejności kanonicznej; stabilne dla powtórzeń (duplikaty znikają). */
    @JvmStatic fun canonical(actions: Collection<Action>): List<Action> = actions.distinct().sortedBy { rank(it) }

    /** Akcje dla danego rodzaju elementu i jego stanu, w kolejności kanonicznej. */
    @JvmStatic
    @JvmOverloads
    fun actions(kind: Kind, state: State = State()): List<Action> {
        val out = LinkedHashSet<Action>()
        fun add(action: Action, show: Boolean = true) { if (show) out.add(action) }
        fun downloadToggle(single: Boolean) {
            if (single) { add(Action.DOWNLOAD, !state.downloaded); add(Action.REMOVE_DOWNLOAD, state.downloaded) }
            else { add(Action.DOWNLOAD_ALL, !state.downloaded); add(Action.REMOVE_ALL_DOWNLOADS, state.downloaded) }
        }
        when (kind) {
            Kind.SONG -> {
                add(Action.INSTANT_MIX); add(Action.PITERFY_RADIO); add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE)
                downloadToggle(single = true)
                add(Action.ADD_TO_PLAYLIST); add(Action.RATE); add(Action.SHARE)
                add(Action.GO_TO_ALBUM, state.hasAlbum); add(Action.GO_TO_ARTIST, state.hasArtist)
                add(Action.REMOVE_FROM_PLAYLIST, state.inPlaylist)
            }
            Kind.ALBUM -> {
                add(Action.PLAY_SHUFFLE); add(Action.INSTANT_MIX); add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE)
                downloadToggle(single = false)
                add(Action.ADD_TO_PLAYLIST); add(Action.SHARE); add(Action.GO_TO_ARTIST, state.hasArtist)
            }
            Kind.ARTIST -> {
                add(Action.PLAY_SHUFFLE); add(Action.INSTANT_MIX); add(Action.PITERFY_RADIO)
                add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE); add(Action.ADD_TO_PLAYLIST)
            }
            Kind.PLAYLIST -> {
                add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE); add(Action.SHARE)
            }
            Kind.PLAYLIST_ROW -> {
                add(Action.PLAY); add(Action.PLAY_SHUFFLE); add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE)
                add(Action.DOWNLOAD_ALL)
                add(Action.PIN, !state.pinned); add(Action.UNPIN, state.pinned)
                add(Action.EDIT_PLAYLIST, state.canEdit); add(Action.EDIT_DETAILS, state.canEdit)
                add(Action.DELETE, state.canEdit)
            }
            Kind.DOWNLOAD_GROUP -> {
                add(Action.PLAY_SHUFFLE); add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE); add(Action.REMOVE_ALL_DOWNLOADS)
            }
            Kind.EPISODE -> {
                add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE)
                downloadToggle(single = true)
                add(Action.MARK_PLAYED, !state.played); add(Action.MARK_UNPLAYED, state.played)
                add(Action.GO_TO_SHOW, state.hasShow); add(Action.DETAILS)
                add(Action.DELETE, state.deletable)
            }
            Kind.SHOW -> {
                add(Action.DELETE)
            }
            Kind.QUEUE_ITEM -> {
                add(Action.PLAY_NEXT)
                add(Action.KEEP_ON_MOOD_CHANGE, !state.keptOnMoodChange); add(Action.RELEASE_MOOD_KEEP, state.keptOnMoodChange)
                add(Action.REMOVE_FROM_QUEUE)
            }
            Kind.HISTORY_ITEM -> {
                add(Action.PLAY); add(Action.PLAY_NEXT); add(Action.ADD_TO_QUEUE); add(Action.REMOVE_FROM_HISTORY)
            }
            Kind.LISTEN_LATER_ITEM -> {
                add(Action.PLAY); add(Action.MOVE_FIRST, state.canMoveFirst); add(Action.REMOVE_FROM_LIST)
            }
        }
        return canonical(out)
    }

    // Skróty dla Javy (klasa State ma wiele parametrów z wartościami domyślnymi, które Java widzi tylko w całości).
    @JvmStatic fun queueItem(keptOnMoodChange: Boolean): List<Action> = actions(Kind.QUEUE_ITEM, State(keptOnMoodChange = keptOnMoodChange))
    @JvmStatic fun listenLaterItem(canMoveFirst: Boolean): List<Action> = actions(Kind.LISTEN_LATER_ITEM, State(canMoveFirst = canMoveFirst))
    @JvmStatic fun historyItem(): List<Action> = actions(Kind.HISTORY_ITEM)

    /**
     * Przestawia widoki o znanych akcjach w kolejność kanoniczną, nie ruszając pozycji, które nie są akcjami. [slots] to indeksy
     * dzieci kontenera zajmowane przez akcje (rosnąco), [actions] to ich akcje w obecnej kolejności; wynik: dla każdego miejsca z
     * [slots] indeks na liście [actions], który ma tam trafić.
     */
    @JvmStatic
    fun arrangement(actions: List<Action>): List<Int> = actions.indices.sortedBy { rank(actions[it]) }
}
