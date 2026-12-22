package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfySettingsGroups.Group

/**
 * Piterfy: „Przywróć domyślne” dla jednej grupy Ustawień. Czysta logika wyboru kluczy do zresetowania. Reguła nadrzędna: reset nigdy nie
 * dotyka serwera, konta, uprawnień ani pobranej muzyki. Dlatego grupy Serwer i Konto w ogóle nie mają przycisku, a w pozostałych
 * pomijamy klucze z listy [PROTECTED_KEYS] oraz każdy, którego nazwa wskazuje na adres, login, hasło, token, folder albo miejsce zapisu.
 */
object PiterfySettingsReset {
    /** Grupy, w których resetu nie ma wcale. */
    val NO_RESET_GROUPS: Set<Group> = setOf(Group.SERVER, Group.ACCOUNT)

    /** Klucze, które reset zawsze pomija, nawet jeśli leżą w grupie z resetem. */
    val PROTECTED_KEYS: Set<String> = setOf(
        "logout", "permissions", "scan_library", "active_music_folder_id", "set_download_directory", "delete_download_storage",
        "download_storage", "streaming_cache_storage", "share", "piterfy_cache_usage", "piterfy_offline_prep", "piterfy_stats",
        "piterfy_wrapped", "queue_syncing", "piterfy_background", "piterfy_crash_log", "piterfy_watch_setup", "piterfy_watch_app",
    )

    /** Dodatkowa siatka: nazwy kluczy wskazujące na dane, których nie wolno zgubić przy resecie. */
    private val PROTECTED_PATTERN = Regex("server|user|login|password|token|salt|url|uri|address|host|cert|folder|directory|storage|account|lastfm|spotify", RegexOption.IGNORE_CASE)

    @JvmStatic
    fun canReset(group: Group): Boolean = group !in NO_RESET_GROUPS

    @JvmStatic
    fun isProtected(key: String): Boolean = key in PROTECTED_KEYS || PROTECTED_PATTERN.containsMatchIn(key) ||
        key.startsWith("piterfy_group_") || key.startsWith("piterfy_reset_")

    /** Klucze z [keysInGroup], które wolno zresetować w [group] (kolejność zachowana, bez duplikatów). */
    @JvmStatic
    fun keysToReset(group: Group, keysInGroup: List<String?>): List<String> {
        if (!canReset(group)) return emptyList()
        return keysInGroup.filterNotNull().filter { it.isNotEmpty() && !isProtected(it) }.distinct()
    }
}
