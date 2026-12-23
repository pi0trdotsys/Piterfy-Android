package com.eddyizm.tempus.util

/**
 * Piterfy: porządek w Ustawieniach. Opcje z wielu wydań (Tempus, Piterfy) leżały w kategoriach według pochodzenia; tu przydzielamy je do
 * dziewięciu grup według zadań. Czysta logika (bez Androida): klucze preferencji i ich wartości domyślne są nietykalne, zmienia się tylko
 * to, pod jakim nagłówkiem opcja się pojawia. Ustawienia dodawane później (powiadomienia, nauka, widżet) trafiają do swojej grupy po
 * kluczu albo po prefiksie klucza ([groupOfKey]); nieznane zostają tam, gdzie je dodano.
 */
object PiterfySettingsGroups {
    enum class Group(val id: String) {
        APPEARANCE("appearance"),
        PLAYBACK("playback"),
        PODCASTS("podcasts"),
        LEARNING("learning"),
        NOTIFICATIONS("notifications"),
        DOWNLOADS("downloads"),
        SERVER("server"),
        ACCOUNT("account"),
        ADVANCED("advanced"),
    }

    /** Kolejność grup na ekranie. */
    val ORDER: List<Group> = Group.values().toList()

    /** Klucz grupy-nagłówka na ekranie (do akordeonu i testów). */
    fun headerKey(group: Group) = "piterfy_group_${group.id}"

    private fun keys(group: Group, vararg names: String): List<Pair<String, Group>> = names.map { it to group }

    private val byKey: Map<String, Group> = (
        // Wygląd: motyw, kolory, listy, sposób pokazywania elementów
        keys(Group.APPEARANCE,
            "language", "theme", "piterfy_appearance", "always_on_display", "tile_size", "enable_drawer_on_portrait",
            "hide_bottom_navbar_on_portrait", "rounded_corner", "rounded_corner_size", "audio_quality_per_item", "song_rating_per_item",
            "track_number_visible", "album_year_visible", "rating_per_item", "radio_section_visibility", "music_directory_section_visibility",
            "album_detail", "artist_sort_by_album_count", "sort_search_chronologically", "piterfy_lyrics_karaoke", "piterfy_lyrics_size",
            "home_sort_playlists") +
        // Odtwarzanie: przejścia, dźwięk, kolejka
        keys(Group.PLAYBACK,
            "selected_equalizer", "system_equalizer", "builtin_equalizer", "replay_gain_mode", "replay_gain_prevent_clipping",
            "loudness_preamp", "continuous_play", "fallback_to_random_tracks", "min_star_rating", "allow_playlist_duplicates", "piterfy_background") +
        // Podcasty
        keys(Group.PODCASTS, "podcast_section_visibility") +
        // Pobieranie i pamięć: offline, pamięć podręczna, miejsce
        keys(Group.DOWNLOADS,
            "streaming_cache_size", "image_cache_size", "streaming_cache_storage", "download_storage", "set_download_directory",
            "delete_download_storage", "sync_starred_tracks_for_offline_use", "sync_starred_albums_for_offline_use",
            "sync_starred_artists_for_offline_use", "download_wifi_only", "precache_tracks_count", "precache_wifi_only",
            "audio_transcode_download", "audio_transcode_format_download", "max_bitrate_download", "piterfy_offline_prep", "piterfy_cache_usage",
            "auto_download_lyrics") +
        // Serwer i połączenie: biblioteka, sieć, jakość strumienia
        keys(Group.SERVER,
            "scan_library", "active_music_folder_id", "wifi_only", "data_saving_mode", "audio_transcode_format_wifi", "max_bitrate_wifi",
            "audio_transcode_format_mobile", "max_bitrate_mobile", "queue_syncing") +
        // Konto i prywatność: wylogowanie, uprawnienia, scrobbling, udostępnianie, własne statystyki
        keys(Group.ACCOUNT, "logout", "permissions", "scrobbling", "share", "piterfy_stats", "piterfy_wrapped", "piterfy_watch_setup", "piterfy_watch_app") +
        // Zaawansowane: rzadko potrzebne
        keys(Group.ADVANCED,
            "network_ping_timeout_base", "image_size", "song_preload_buffer", "number_tracks_keep_in_queue",
            "custom_command_first_button", "custom_command_second_button", "audio_transcode_priority",
            "audio_transcode_download_priority", "queue_syncing_countdown", "piterfy_crash_log", "piterfy_crash_reports_auto")
        ).toMap()

    /** Prefiksy kluczy opcji dodawanych w nowszych wydaniach: trafiają do swojej grupy bez zmian w tej tabeli. */
    private val prefixes: List<Pair<String, Group>> = listOf(
        "notify_" to Group.NOTIFICATIONS, "piterfy_notify" to Group.NOTIFICATIONS, "notification" to Group.NOTIFICATIONS,
        "learn_" to Group.LEARNING, "piterfy_learn" to Group.LEARNING, "lang_" to Group.LEARNING,
        "podcast_" to Group.PODCASTS, "piterfy_podcast" to Group.PODCASTS, "adskip_" to Group.PODCASTS,
        "piterfy_home" to Group.APPEARANCE, "piterfy_widget" to Group.APPEARANCE,
    )

    /** Grupa dla klucza opcji albo null, gdy klucz jest nieznany. */
    @JvmStatic
    fun groupOfKey(key: String?): Group? {
        if (key.isNullOrEmpty()) return null
        byKey[key]?.let { return it }
        return prefixes.firstOrNull { key.startsWith(it.first) }?.second
    }

    /** Wszystkie klucze przydzielone wprost (do testów kompletności). */
    fun assignedKeys(): Set<String> = byKey.keys

    /** Domyślna grupa dla opcji bez znanego klucza, według kategorii, w której leżała. */
    private val defaultByCategory: Map<String, Group> = mapOf(
        "general" to Group.SERVER,
        "ui" to Group.APPEARANCE,
        "sound" to Group.PLAYBACK,
        "players" to Group.PLAYBACK,
        "playlist" to Group.PLAYBACK,
        "data" to Group.DOWNLOADS,
        "transcoding" to Group.SERVER,
        "misc" to Group.ACCOUNT,
        "piterfy" to Group.PLAYBACK,
    )

    /** Identyfikatory kategorii, które porządkujemy (reszta zostaje nietknięta). */
    val KNOWN_CATEGORIES: Set<String> = defaultByCategory.keys

    /** Węzeł drzewa preferencji: opcja albo podkategoria z dziećmi. [id] jednoznacznie wskazuje węzeł w ekranie. */
    data class Node(
        val id: String,
        val key: String? = null,
        val title: String? = null,
        val isCategory: Boolean = false,
        val children: List<Node> = emptyList(),
    )

    /** Kategoria źródłowa: [categoryId] z [KNOWN_CATEGORIES] i jej bezpośrednie dzieci w kolejności z ekranu. */
    data class Source(val categoryId: String, val nodes: List<Node>)

    /**
     * Plan: dla każdej grupy lista identyfikatorów węzłów (opcji albo całych podkategorii) w kolejności źródłowej. Opcja trafia do grupy
     * z tabeli kluczy, potem z tabeli tytułów ([titleGroups]: opcje dodawane w kodzie nie mają kluczy), potem do domyślnej grupy swojej
     * kategorii. Podkategoria idzie w całości do grupy pierwszego rozpoznanego dziecka. Wiersz bez klucza i tytułu (opis nad
     * sekcją) podąża za następnym rozpoznanym sąsiadem, żeby opis został przy swoich opcjach.
     */
    @JvmStatic
    fun plan(sources: List<Source>, titleGroups: Map<String, Group> = emptyMap()): Map<Group, List<String>> {
        val result = LinkedHashMap<Group, MutableList<String>>()
        for (group in ORDER) result[group] = mutableListOf()
        for (source in sources) {
            val fallback = defaultByCategory[source.categoryId] ?: Group.ADVANCED
            val resolved = source.nodes.map { resolve(it, titleGroups) }
            for ((index, node) in source.nodes.withIndex()) {
                val group = resolved[index] ?: resolved.drop(index + 1).firstOrNull { it != null }
                    ?: resolved.take(index).lastOrNull { it != null } ?: fallback
                result.getValue(group).add(node.id)
            }
        }
        return result
    }

    private fun resolve(node: Node, titleGroups: Map<String, Group>): Group? {
        if (node.isCategory) {
            return node.children.firstNotNullOfOrNull { resolve(it, titleGroups) }
        }
        groupOfKey(node.key)?.let { return it }
        val title = node.title
        if (!title.isNullOrEmpty()) titleGroups[title]?.let { return it }
        return null
    }
}
