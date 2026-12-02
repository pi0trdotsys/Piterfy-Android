package com.eddyizm.tempus.util

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Piterfy: protokół powiadomień o nowościach (`/piterfy-api/notify/feed` i `/piterfy-api/notify/settings`). Czysta logika bez Androida
 * (testy JVM): parsowanie odpowiedzi serwera i budowanie treści zapytań. Serwer już filtruje grupy i wyciszenia, więc aplikacja
 * pokazuje to, co dostanie; lokalnie zostają tylko cisza nocna, limit dzienny, grupowanie i deduplikacja ([PiterfyNotifyPlan]).
 */
object PiterfyNotifyModel {
    const val MAX_ITEMS = 50
    const val MAX_TEXT_CHARS = 300

    /** Grupy zdarzeń: od nich zależą kanał powiadomień, tekst zbiorczy i przełącznik w ustawieniach. */
    enum class Group(val key: String) {
        EPISODE("episode"), ALBUM("album"), DISCOVERY("discovery");

        companion object {
            @JvmStatic fun of(key: String?): Group? = values().firstOrNull { it.key == key?.trim()?.lowercase() }
        }
    }

    /** Cel dotknięcia: [type] to „episode” (utwór-odcinek), „album” albo „playlist”; [id] to id w Navidrome. */
    data class Target(val type: String, val id: String, val show: String? = null, val artist: String? = null) {
        /** Rodzaj zasobu w linku aplikacji (`tempo://asset/<typ>/<id>`): odcinek otwiera się jak utwór, z opcją odtwarzania. */
        fun linkType(): String = if (type == "episode") "song" else type

        /** Kogo dotyczy „Wycisz”: audycję (odcinek) albo wykonawcę (album); null, gdy nie ma czego wyciszyć. */
        fun muteSubject(): Pair<String, String>? = when {
            type == "episode" && !show.isNullOrBlank() -> "show" to show
            type == "album" && !artist.isNullOrBlank() -> "artist" to artist
            else -> null
        }
    }

    data class Item(val id: String, val group: Group, val title: String, val text: String, val atSec: Long, val target: Target?)

    /** [nowSec]: zegar serwera z odpowiedzi; to od niego liczymy następne `since`, żeby różnica zegarów telefonu nie gubiła zdarzeń. */
    data class Feed(val nowSec: Long, val items: List<Item>)

    sealed class FeedResult {
        class Ready(val feed: Feed) : FeedResult()
        object Unavailable : FeedResult()
        class Failed(val httpStatus: Int?, val error: Throwable? = null) : FeedResult()
    }

    data class Settings(val episode: Boolean, val album: Boolean, val discovery: Boolean, val mutedShows: List<String>, val mutedArtists: List<String>) {
        fun enabled(group: Group): Boolean = when (group) { Group.EPISODE -> episode; Group.ALBUM -> album; Group.DISCOVERY -> discovery }
    }

    sealed class SettingsResult {
        class Ready(val settings: Settings) : SettingsResult()
        object Unavailable : SettingsResult()
        class Failed(val httpStatus: Int?, val error: Throwable? = null) : SettingsResult()
    }

    sealed class ActionResult {
        object Ok : ActionResult()
        object Unavailable : ActionResult()
        class Failed(val httpStatus: Int?, val error: Throwable? = null) : ActionResult()
    }

    private fun obj(body: String?): JsonObject? =
        runCatching { JsonParser.parseString(body ?: "") }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject

    private fun str(o: JsonObject, name: String): String? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asString }.getOrNull()?.trim()

    private fun long(o: JsonObject, name: String): Long? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asDouble }.getOrNull()?.takeIf { it.isFinite() && it >= 0 }?.toLong()

    private fun bool(o: JsonObject, name: String): Boolean? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asBoolean }.getOrNull()

    /** 404/501/503 oznaczają starszy serwer bez tej funkcji: nie jest to błąd, tylko „niedostępne”. */
    private fun unavailableCode(code: Int) = code == 404 || code == 501 || code == 503

    // ── zdarzenia ────────────────────────────────────────────────────────────────────────────────────────────────────────

    @JvmStatic
    fun parseFeed(code: Int, body: String?): FeedResult {
        if (unavailableCode(code)) return FeedResult.Unavailable
        if (code !in 200..299) return FeedResult.Failed(code)
        val o = obj(body) ?: return FeedResult.Failed(code)
        val now = long(o, "now") ?: return FeedResult.Failed(code)
        val array: JsonArray = runCatching { o.getAsJsonArray("items") }.getOrNull() ?: return FeedResult.Failed(code)
        val items = ArrayList<Item>()
        for (element in array) {
            if (items.size >= MAX_ITEMS) break
            val item = runCatching { element.asJsonObject }.getOrNull()?.let { item(it) } ?: continue   // nieczytelne zdarzenie pomijamy
            items.add(item)
        }
        items.sortBy { it.atSec }                                // serwer sortuje rosnąco, ale nie polegamy na tym
        return FeedResult.Ready(Feed(now, items))
    }

    private fun item(o: JsonObject): Item? {
        val id = str(o, "id")?.takeIf { it.isNotEmpty() } ?: return null
        val group = Group.of(str(o, "group")) ?: return null     // nieznana grupa (nowszy serwer): bez zgadywania kanału
        val title = str(o, "title")?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT_CHARS) ?: return null
        val text = str(o, "text").orEmpty().take(MAX_TEXT_CHARS)
        val target = runCatching { o.getAsJsonObject("target") }.getOrNull()?.let { t ->
            val type = str(t, "type")?.lowercase()?.takeIf { it == "episode" || it == "album" || it == "playlist" }
            val targetId = str(t, "id")?.takeIf { it.isNotEmpty() }
            if (type == null || targetId == null) null
            else Target(type, targetId, str(t, "show")?.takeIf { it.isNotEmpty() }, str(t, "artist")?.takeIf { it.isNotEmpty() })
        }
        return Item(id, group, title, text, long(o, "at") ?: 0L, target)
    }

    // ── ustawienia ───────────────────────────────────────────────────────────────────────────────────────────────────────

    @JvmStatic
    fun parseSettings(code: Int, body: String?): SettingsResult {
        if (unavailableCode(code)) return SettingsResult.Unavailable
        if (code !in 200..299) return SettingsResult.Failed(code)
        val o = obj(body) ?: return SettingsResult.Failed(code)
        val groups = runCatching { o.getAsJsonObject("groups") }.getOrNull()
        val muted = runCatching { o.getAsJsonObject("muted") }.getOrNull()
        fun names(name: String): List<String> {
            val array = muted?.let { runCatching { it.getAsJsonArray(name) }.getOrNull() } ?: return emptyList()
            return array.mapNotNull { runCatching { it.takeIf { e -> !e.isJsonNull }?.asString }.getOrNull()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .distinct().take(500)
        }
        return SettingsResult.Ready(Settings(
            episode = groups?.let { bool(it, "episode") } ?: true,
            album = groups?.let { bool(it, "album") } ?: true,
            discovery = groups?.let { bool(it, "discovery") } ?: true,
            mutedShows = names("shows"), mutedArtists = names("artists"),
        ))
    }

    @JvmStatic
    fun parseAction(code: Int): ActionResult = when {
        unavailableCode(code) -> ActionResult.Unavailable
        code in 200..299 -> ActionResult.Ok
        else -> ActionResult.Failed(code)
    }

    // ── treści zapytań ───────────────────────────────────────────────────────────────────────────────────────────────────

    /** Częściowy kształt: tylko zmieniona grupa. */
    @JvmStatic
    fun groupBody(group: Group, on: Boolean): String =
        JsonObject().apply { add("groups", JsonObject().apply { addProperty(group.key, on) }) }.toString()

    /** `{"mute":{"type":"show"|"artist","name":"X","on":bool}}`. */
    @JvmStatic
    fun muteBody(type: String, name: String, on: Boolean): String =
        JsonObject().apply { add("mute", JsonObject().apply { addProperty("type", type); addProperty("name", name); addProperty("on", on) }) }.toString()

    @JvmStatic
    fun feedPath(sinceSec: Long, limit: Int = MAX_ITEMS): String =
        "/piterfy-api/notify/feed?since=${sinceSec.coerceAtLeast(0)}&limit=${limit.coerceIn(1, MAX_ITEMS)}"
}
