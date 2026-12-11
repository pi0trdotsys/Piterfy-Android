package com.eddyizm.tempus.ui.components

import android.content.Context
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.ClickablePreferenceCategory
import com.eddyizm.tempus.util.PiterfySettingsFrequent
import com.eddyizm.tempus.util.PiterfySettingsGroups
import com.eddyizm.tempus.util.PiterfySettingsGroups.Group
import com.eddyizm.tempus.util.PiterfySettingsReset
import com.eddyizm.tempus.util.PiterfySettingsUsage

/**
 * Piterfy: porządek w Ustawieniach na ekranie. Wołane raz po zbudowaniu ekranu (XML + opcje dodawane w kodzie): przenosi opcje ze starych
 * kategorii do dziewięciu grup według zadań ([PiterfySettingsGroups]), nie ruszając ich kluczy ani wartości domyślnych, dokłada krótkie
 * opisy tam, gdzie ich brakowało ([applySummaries]) i ustawia kolejność nagłówków. Kategorie, których nie znamy (np. nowe sekcje innych
 * wydań), zostają nietknięte i trafiają między „Konto i prywatność” a „Zaawansowane”.
 */
object PiterfySettingsLayout {
    private const val PITERFY_CATEGORY_KEY = "piterfy_playback_preferences"
    private const val GITHUB_UPDATE_KEY = "settings_github_update_category_key"
    private val ROW_KEYS = setOf("lan_playback", "piterfy_connect")

    /** Tytuł (tekst) → grupa dla opcji dodawanych w kodzie bez klucza (PiterfyPlaybackPreferences). */
    private fun titleGroups(context: Context): Map<String, Group> {
        val map = LinkedHashMap<String, Group>()
        fun put(group: Group, vararg ids: Int) = ids.forEach { map[context.getString(it)] = group }
        put(Group.PLAYBACK, R.string.piterfy_dj_transitions_title, R.string.piterfy_dj_energy_title, R.string.piterfy_dj_wave_title)
        put(Group.APPEARANCE, R.string.settings_canvas_title, R.string.piterfy_skeletons_title)
        put(Group.SERVER, R.string.piterfy_conn_banner_title, R.string.piterfy_auto_offline_title)
        put(Group.DOWNLOADS, R.string.piterfy_prefetch_title)
        put(Group.PODCASTS, R.string.piterfy_adskip_title, R.string.piterfy_adskip_intro_title, R.string.piterfy_adskip_total_title,
            R.string.piterfy_seekback_title)
        // literały z PiterfyPlaybackPreferences (bez zasobów)
        map["Płynne przejścia"] = Group.PLAYBACK
        map["Długość przejścia · sekundy"] = Group.PLAYBACK
        map["Odkrywaj · dopasuj swój gust"] = Group.PLAYBACK
        return map
    }

    private fun categoryIds(context: Context): Map<String, String> = mapOf(
        context.getString(R.string.settings_title_general) to "general",
        context.getString(R.string.settings_title_ui) to "ui",
        context.getString(R.string.settings_title_sound) to "sound",
        context.getString(R.string.settings_title_players) to "players",
        context.getString(R.string.settings_title_playlist) to "playlist",
        context.getString(R.string.settings_title_data) to "data",
        context.getString(R.string.settings_title_transcoding) to "transcoding",
        context.getString(R.string.settings_title_misc) to "misc",
    )

    @JvmStatic
    fun regroup(screen: PreferenceScreen) {
        val context = screen.context
        val top = (0 until screen.preferenceCount).map { screen.getPreference(it) }
        val ids = categoryIds(context)
        val known = LinkedHashMap<PreferenceCategory, String>()
        for (pref in top) {
            if (pref !is PreferenceCategory) continue
            val id = if (pref.key == PITERFY_CATEGORY_KEY) "piterfy" else ids[pref.title?.toString()]
            if (id != null) known[pref] = id
        }
        if (known.isEmpty()) return

        // węzły: opcje i podkategorie bezpośrednio pod znanymi kategoriami
        val byId = HashMap<String, Preference>()
        val sources = ArrayList<PiterfySettingsGroups.Source>()
        var serial = 0
        for ((category, categoryId) in known) {
            val nodes = ArrayList<PiterfySettingsGroups.Node>()
            for (i in 0 until category.preferenceCount) {
                val child = category.getPreference(i)
                nodes.add(node(child, "n${serial++}", byId))
            }
            sources.add(PiterfySettingsGroups.Source(categoryId, nodes))
        }
        val rawPlan = PiterfySettingsGroups.plan(sources, titleGroups(context))

        // „Najczęściej zmieniane”: kilka opcji z różnych grup przenosimy pod własny nagłówek na samej górze (wybór: [PiterfySettingsFrequent])
        val topIds = rawPlan.values.flatten().toSet()
        val idByKey = LinkedHashMap<String, String>()
        for (id in topIds) {
            val pref = byId[id] ?: continue
            val key = pref.key
            if (pref !is PreferenceGroup && !key.isNullOrEmpty()) idByKey[key] = id
        }
        val frequentIds = PiterfySettingsFrequent.pick(idByKey.keys, PiterfySettingsUsage.counts(context)).mapNotNull { idByKey[it] }
        val plan = rawPlan.mapValues { (_, ids) -> ids.filter { it !in frequentIds } }

        // odepnij przenoszone węzły z kategorii źródłowych
        for (category in known.keys) {
            for (i in category.preferenceCount - 1 downTo 0) category.removePreference(category.getPreference(i))
        }

        // nowe nagłówki grup z zawartością
        val headers = LinkedHashMap<Group, ClickablePreferenceCategory>()
        for (group in PiterfySettingsGroups.ORDER) {
            val members = plan[group].orEmpty()
            if (members.isEmpty()) continue
            val header = ClickablePreferenceCategory(context, null)
            header.key = PiterfySettingsGroups.headerKey(group)
            header.setGroupHeader(true)
            header.title = context.getString(titleOf(group))
            header.summary = context.getString(summaryOf(group))
            header.setIcon(iconOf(group))
            header.isIconSpaceReserved = true
            header.order = Preference.DEFAULT_ORDER
            headers[group] = header
        }

        var frequentHeader: ClickablePreferenceCategory? = null
        if (frequentIds.isNotEmpty()) {
            frequentHeader = ClickablePreferenceCategory(context, null).also { header ->
                header.key = PiterfySettingsFrequent.HEADER_KEY
                header.setGroupHeader(true)
                header.title = context.getString(R.string.ps_group_frequent)
                header.summary = context.getString(R.string.ps_group_frequent_summary)
                header.setIcon(R.drawable.ic_settings_group_frequent)
                header.isIconSpaceReserved = true
                header.order = Preference.DEFAULT_ORDER
            }
        }

        // kolejność końcowa: najczęściej zmieniane, grupy, wiersze akcji, konto, nieznane kategorie, zaawansowane, aktualizacje i „O aplikacji”
        val others = top.filter { it !in known.keys }
        val rows = others.filter { it.key in ROW_KEYS }
        val tail = others.filter { it.key == GITHUB_UPDATE_KEY || it.title?.toString() == context.getString(R.string.settings_about_title) }
        val middle = others.filter { it !in rows && it !in tail }
        val ordered = ArrayList<Preference>()
        frequentHeader?.let { ordered.add(it) }
        for (group in PiterfySettingsGroups.ORDER) {
            if (group == Group.ACCOUNT) {
                ordered.addAll(rows)
            }
            if (group == Group.ADVANCED) {
                ordered.addAll(middle)
            }
            headers[group]?.let { ordered.add(it) }
        }
        ordered.addAll(tail)

        screen.removeAll()
        for (pref in ordered) {
            pref.order = Preference.DEFAULT_ORDER
            screen.addPreference(pref)
        }
        for ((group, header) in headers) {
            for (id in plan[group].orEmpty()) {
                val pref = byId[id] ?: continue
                pref.order = Preference.DEFAULT_ORDER
                header.addPreference(pref)
            }
        }
        frequentHeader?.let { header ->
            for (id in frequentIds) {
                val pref = byId[id] ?: continue
                pref.order = Preference.DEFAULT_ORDER
                header.addPreference(pref)
            }
        }
    }

    // ── „Przywróć domyślne” ───────────────────────────────────────────────────────────────────────────────────────

    /** Klucz wiersza „Przywróć domyślne” w grupie (nie zapisuje żadnej wartości). */
    @JvmStatic
    fun resetRowKey(group: Group) = "piterfy_reset_${group.id}"

    /** Grupa, do której należy nagłówek o tym kluczu (`piterfy_group_*`), albo null (np. „Najczęściej zmieniane”). */
    @JvmStatic
    fun groupOfHeader(key: String?): Group? = PiterfySettingsGroups.ORDER.firstOrNull { PiterfySettingsGroups.headerKey(it) == key }

    /**
     * Dokłada na końcu każdej grupy, która na to pozwala ([PiterfySettingsReset.canReset]), wiersz „Przywróć domyślne”. Samo kliknięcie
     * obsługuje [onReset] (ekran pyta o potwierdzenie i kasuje zapisane wartości). Wołać po [regroup].
     */
    @JvmStatic
    fun installResetRows(screen: PreferenceScreen, onReset: (Group, List<String>) -> Unit) {
        val context = screen.context
        for (i in 0 until screen.preferenceCount) {
            val header = screen.getPreference(i) as? PreferenceGroup ?: continue
            val group = groupOfHeader(header.key) ?: continue
            if (!PiterfySettingsReset.canReset(group) || header.findPreference<Preference>(resetRowKey(group)) != null) continue
            val keys = resettableKeys(group, header)
            if (keys.isEmpty()) continue
            val row = Preference(context)
            row.key = resetRowKey(group)
            row.title = context.getString(R.string.ps_reset_title)
            row.summary = context.getString(R.string.ps_reset_summary)
            row.isPersistent = false
            row.isIconSpaceReserved = false
            row.order = Preference.DEFAULT_ORDER
            row.setOnPreferenceClickListener {
                onReset(group, resettableKeys(group, header))
                true
            }
            header.addPreference(row)
        }
    }

    /** Klucze opcji z wartością, które reset danej grupy może przywrócić (bez akcji, serwera, konta i pobrań). */
    @JvmStatic
    fun resettableKeys(group: Group, header: PreferenceGroup): List<String> {
        val keys = ArrayList<String?>()
        fun visit(g: PreferenceGroup) {
            for (i in 0 until g.preferenceCount) {
                val pref = g.getPreference(i)
                if (pref is PreferenceGroup) visit(pref)
                else if (pref.isPersistent && pref.javaClass != Preference::class.java) keys.add(pref.key)
            }
        }
        visit(header)
        return PiterfySettingsReset.keysToReset(group, keys)
    }

    private fun node(pref: Preference, id: String, byId: MutableMap<String, Preference>): PiterfySettingsGroups.Node {
        byId[id] = pref
        if (pref is PreferenceGroup) {
            val children = (0 until pref.preferenceCount).map { node(pref.getPreference(it), "$id.$it", byId) }
            return PiterfySettingsGroups.Node(id, pref.key, pref.title?.toString(), true, children)
        }
        return PiterfySettingsGroups.Node(id, pref.key, pref.title?.toString())
    }

    private fun titleOf(group: Group): Int = when (group) {
        Group.APPEARANCE -> R.string.ps_group_appearance
        Group.PLAYBACK -> R.string.ps_group_playback
        Group.PODCASTS -> R.string.ps_group_podcasts
        Group.LEARNING -> R.string.ps_group_learning
        Group.NOTIFICATIONS -> R.string.ps_group_notifications
        Group.DOWNLOADS -> R.string.ps_group_downloads
        Group.SERVER -> R.string.ps_group_server
        Group.ACCOUNT -> R.string.ps_group_account
        Group.ADVANCED -> R.string.ps_group_advanced
    }

    private fun summaryOf(group: Group): Int = when (group) {
        Group.APPEARANCE -> R.string.ps_group_appearance_summary
        Group.PLAYBACK -> R.string.ps_group_playback_summary
        Group.PODCASTS -> R.string.ps_group_podcasts_summary
        Group.LEARNING -> R.string.ps_group_learning_summary
        Group.NOTIFICATIONS -> R.string.ps_group_notifications_summary
        Group.DOWNLOADS -> R.string.ps_group_downloads_summary
        Group.SERVER -> R.string.ps_group_server_summary
        Group.ACCOUNT -> R.string.ps_group_account_summary
        Group.ADVANCED -> R.string.ps_group_advanced_summary
    }

    private fun iconOf(group: Group): Int = when (group) {
        Group.APPEARANCE -> R.drawable.ic_settings_group_appearance
        Group.PLAYBACK -> R.drawable.ic_settings_group_playback
        Group.PODCASTS -> R.drawable.ic_settings_group_podcasts
        Group.LEARNING -> R.drawable.ic_settings_group_learning
        Group.NOTIFICATIONS -> R.drawable.ic_settings_group_notifications
        Group.DOWNLOADS -> R.drawable.ic_settings_group_downloads
        Group.SERVER -> R.drawable.ic_settings_group_server
        Group.ACCOUNT -> R.drawable.ic_settings_group_account
        Group.ADVANCED -> R.drawable.ic_settings_group_advanced
    }

    // ── krótkie opisy ────────────────────────────────────────────────────────────────────────────────────────────

    private fun summaries(): Map<String, Int> = mapOf(
        "logout" to R.string.ps_sum_logout, "scan_library" to R.string.ps_sum_scan_library,
        "active_music_folder_id" to R.string.ps_sum_active_music_folder_id, "language" to R.string.ps_sum_language,
        "theme" to R.string.ps_sum_theme, "always_on_display" to R.string.ps_sum_always_on_display,
        "custom_command_first_button" to R.string.ps_sum_custom_command_first_button,
        "custom_command_second_button" to R.string.ps_sum_custom_command_second_button,
        "replay_gain_mode" to R.string.ps_sum_replay_gain_mode, "streaming_cache_size" to R.string.ps_sum_streaming_cache_size,
        "image_cache_size" to R.string.ps_sum_image_cache_size, "image_size" to R.string.ps_sum_image_size,
        "streaming_cache_storage" to R.string.ps_sum_streaming_cache_storage, "download_storage" to R.string.ps_sum_download_storage,
        "audio_transcode_format_wifi" to R.string.ps_sum_audio_transcode_format_wifi, "max_bitrate_wifi" to R.string.ps_sum_max_bitrate_wifi,
        "audio_transcode_format_mobile" to R.string.ps_sum_audio_transcode_format_mobile,
        "max_bitrate_mobile" to R.string.ps_sum_max_bitrate_mobile,
        "audio_transcode_format_download" to R.string.ps_sum_audio_transcode_format_download,
        "max_bitrate_download" to R.string.ps_sum_max_bitrate_download, "scrobbling" to R.string.ps_sum_scrobbling,
        "share" to R.string.ps_sum_share, "queue_syncing_countdown" to R.string.ps_sum_queue_syncing_countdown,
        "androidauto_first_tab" to R.string.ps_sum_androidauto_first_tab, "androidauto_second_tab" to R.string.ps_sum_androidauto_second_tab,
        "androidauto_third_tab" to R.string.ps_sum_androidauto_third_tab, "androidauto_fourth_tab" to R.string.ps_sum_androidauto_fourth_tab,
        "androidauto_home_view" to R.string.ps_sum_androidauto_home_view, "androidauto_album_view" to R.string.ps_sum_androidauto_album_view,
        "androidauto_playlist_view" to R.string.ps_sum_androidauto_playlist_view,
        "androidauto_radio_view" to R.string.ps_sum_androidauto_radio_view, "androidauto_podcast_view" to R.string.ps_sum_androidauto_podcast_view,
        "androidauto_shuffle_genre_songs" to R.string.ps_sum_androidauto_shuffle_genre_songs,
        "androidauto_shuffle_starred_tracks" to R.string.ps_sum_androidauto_shuffle_starred_tracks,
        "androidauto_shuffle_playlists" to R.string.ps_sum_androidauto_shuffle_playlists,
        "androidauto_shuffle_downloaded_tracks" to R.string.ps_sum_androidauto_shuffle_downloaded_tracks,
        "androidauto_starred_for_made_for_you" to R.string.ps_sum_androidauto_starred_for_made_for_you,
        "github_update_check" to R.string.ps_sum_github_update_check, "github_update_check_now" to R.string.ps_sum_github_update_check_now,
    )

    /** Klucze, dla których mamy dodatkowy opis (do testów kompletności). */
    @JvmStatic
    fun summaryKeys(): Set<String> = summaries().keys

    /**
     * Dokłada krótki opis tam, gdzie opcja nie ma żadnego (ani własnego, ani dostawcy opisu z bieżącą wartością). Nie ustawia dostawców.
     */
    @JvmStatic
    fun applySummaries(screen: PreferenceScreen) {
        val context = screen.context
        val map = summaries()
        fun visit(group: PreferenceGroup) {
            for (i in 0 until group.preferenceCount) {
                val pref = group.getPreference(i)
                val resource = pref.key?.let { map[it] }
                if (resource != null && pref.summary.isNullOrEmpty()) {
                    // Tylko statyczny opis, NIGDY dostawca opisu: kod ustawień (język, folder biblioteki, pamięć podręczna…) sam woła
                    // setSummary na tych opcjach, a przy ustawionym dostawcy rzuca to IllegalStateException („Preference already has a
                    // SummaryProvider set”) i wywala ekran ustawień. Opcje z prostym dostawcą mają opis (pref.summary nie jest puste).
                    if (pref.summaryProvider == null) pref.summary = context.getString(resource)
                }
                if (pref is PreferenceGroup) visit(pref)
            }
        }
        visit(screen)
    }
}
