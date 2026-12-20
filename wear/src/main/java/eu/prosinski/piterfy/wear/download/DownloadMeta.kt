package eu.prosinski.piterfy.wear.download

import eu.prosinski.piterfy.wear.data.Song
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** Metadane utworu w polu `data` żądania pobrania: lista „Pobrane” działa bez sieci i bez zapytań do serwera. */
object DownloadMeta {
    fun encode(song: Song): ByteArray = JsonObject(mapOf(
        "id" to JsonPrimitive(song.id), "title" to JsonPrimitive(song.title), "artist" to JsonPrimitive(song.artist),
        "album" to JsonPrimitive(song.album), "albumId" to JsonPrimitive(song.albumId), "cover" to JsonPrimitive(song.coverArt),
        "duration" to JsonPrimitive(song.durationSec), "podcast" to JsonPrimitive(song.isPodcast),
        "channelId" to JsonPrimitive(song.channelId), "channel" to JsonPrimitive(song.channelTitle), "stream" to JsonPrimitive(song.streamId),
    )).toString().toByteArray(Charsets.UTF_8)

    fun decode(data: ByteArray?): Song? {
        if (data == null || data.isEmpty()) return null
        return try {
            val o = Json.parseToJsonElement(data.toString(Charsets.UTF_8)).jsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val id = s("id")
            if (id.isEmpty()) null else Song(
                id = id, title = s("title"), artist = s("artist"), album = s("album"), albumId = s("albumId"), coverArt = s("cover"),
                durationSec = (o["duration"] as? JsonPrimitive)?.intOrNull ?: 0,
                isPodcast = (o["podcast"] as? JsonPrimitive)?.booleanOrNull == true,
                channelId = s("channelId"), channelTitle = s("channel"), streamId = s("stream"),
            )
        } catch (e: Exception) {
            null
        }
    }
}

/** Reguły miejsca: czyste funkcje. */
object DownloadPlanner {
    /** Zakładamy najgorszy przypadek (320 kb/s = 40 kB/s), bo rozmiaru przed pobraniem nie znamy. */
    fun estimateBytes(durationSec: Int): Long = (if (durationSec > 0) durationSec else 300) * 40_000L

    /** [limitBytes] 0 = bez limitu. */
    fun fits(usedBytes: Long, limitBytes: Long, estimateBytes: Long): Boolean = limitBytes <= 0 || usedBytes + estimateBytes <= limitBytes

    fun formatSize(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.1f GB".format(java.util.Locale.US, bytes / 1e9)
        bytes >= 1_000_000L -> "${bytes / 1_000_000L} MB"
        else -> "${bytes / 1000L} kB"
    }
}
