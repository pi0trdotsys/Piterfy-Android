package eu.prosinski.piterfy.wear.playback

import eu.prosinski.piterfy.wear.remote.LocalPlayback
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Element kolejki zegarka widziany przez Connect. */
data class SharedItem(
    val id: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumId: String = "",
    val coverArt: String = "",
    val durationSec: Long = 0,
    val isPodcast: Boolean = false,
    val isLive: Boolean = false,
    val raw: String = "",
) {
    /** Format pozycji sesji (jak `encode` w telefonie); pozycja przyjęta z sesji wraca bez zmian. */
    fun json(): JsonElement = raw.takeIf { it.isNotEmpty() }?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: JsonObject(
        mapOf(
            "id" to JsonPrimitive(id), "title" to JsonPrimitive(title.take(512)), "artist" to JsonPrimitive(artist.take(512)),
            "album" to JsonPrimitive(album.take(512)), "albumId" to JsonPrimitive(albumId), "artistId" to JsonPrimitive(""),
            "cover" to JsonPrimitive(coverArt), "type" to JsonPrimitive(if (isPodcast) "podcast" else "music"),
            "suffix" to JsonPrimitive(""), "duration" to JsonPrimitive(durationSec), "bitrate" to JsonPrimitive(0),
        ),
    )
}

/** Stan odtwarzacza: [local] do decyzji, [report] do wysłania (tylko gdy kolejka nadaje się do wspólnej sesji). */
data class PlayerSnapshot(val local: LocalPlayback = LocalPlayback(), val report: JsonObject? = null) {
    companion object {
        const val LIMIT = 500

        fun of(
            items: List<SharedItem>, index: Int, positionMs: Long, playing: Boolean, repeat: Int, shuffle: Boolean,
            speed: Float, volume: Float,
        ): PlayerSnapshot {
            // serwer przyjmuje tylko utwory z biblioteki, jeden rodzaj naraz
            val shareable = items.isNotEmpty() && items.size <= LIMIT && items.map { it.isPodcast }.distinct().size == 1 &&
                items.none { it.isLive || it.id.isEmpty() || it.id.startsWith("radio:") || it.id.startsWith("ir_") || it.id.startsWith("local_") }
            val local = LocalPlayback(
                ids = items.map { it.id }, index = index.coerceAtLeast(0), positionMs = positionMs.coerceAtLeast(0), playing = playing,
                shuffle = shuffle, repeat = repeat, volume = volume.toDouble(), shareable = shareable,
            )
            val report = if (!shareable) null else JsonObject(
                mapOf(
                    "items" to JsonArray(items.map { it.json() }), "index" to JsonPrimitive(local.index),
                    "position" to JsonPrimitive(local.positionMs), "playing" to JsonPrimitive(playing), "repeat" to JsonPrimitive(repeat),
                    "shuffle" to JsonPrimitive(shuffle), "speed" to JsonPrimitive(speed.toDouble()), "volume" to JsonPrimitive(local.volume),
                ),
            )
            return PlayerSnapshot(local, report)
        }
    }
}
