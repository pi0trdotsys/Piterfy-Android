package eu.prosinski.piterfy.wear.data

import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray

/** Lista „Do posłuchania” na zegarku: odcinki z różnych audycji w jednej kolejce (lokalna, jak na telefonie). */
object ListenLaterList {
    const val CAP = 100

    enum class Status { ADDED, EXISTS, FULL }
    data class Result(val list: List<Song>, val status: Status)

    fun add(list: List<Song>, song: Song): Result = when {
        song.id.isEmpty() || list.any { it.id == song.id } -> Result(list, Status.EXISTS)
        list.size >= CAP -> Result(list, Status.FULL)
        else -> Result(list + song, Status.ADDED)
    }

    fun remove(list: List<Song>, id: String): List<Song> = list.filterNot { it.id == id }

    fun toJson(list: List<Song>): String = JsonArray(list.map {
        JsonObject(mapOf(
            "id" to JsonPrimitive(it.id), "title" to JsonPrimitive(it.title), "channel" to JsonPrimitive(it.channelTitle),
            "channelId" to JsonPrimitive(it.channelId), "cover" to JsonPrimitive(it.coverArt),
            "stream" to JsonPrimitive(it.streamId), "duration" to JsonPrimitive(it.durationSec),
        ))
    }).toString()

    fun fromJson(text: String?): List<Song> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            Json.parseToJsonElement(text).jsonArray.mapNotNull { element ->
                val o = element as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val id = s("id")
                if (id.isEmpty()) null else Song(
                    id = id, title = s("title"), artist = s("channel"), album = s("channel"), coverArt = s("cover"),
                    durationSec = (o["duration"] as? JsonPrimitive)?.intOrNull ?: 0, isPodcast = true,
                    channelId = s("channelId"), channelTitle = s("channel"), streamId = s("stream"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

class ListenLaterStore(private val prefs: SharedPreferences) {
    fun load(): List<Song> = ListenLaterList.fromJson(prefs.getString(KEY, null))

    fun add(song: Song): ListenLaterList.Status {
        val result = ListenLaterList.add(load(), song)
        if (result.status == ListenLaterList.Status.ADDED) prefs.edit().putString(KEY, ListenLaterList.toJson(result.list)).apply()
        return result.status
    }

    fun remove(id: String) { prefs.edit().putString(KEY, ListenLaterList.toJson(ListenLaterList.remove(load(), id))).apply() }

    private companion object { const val KEY = "list" }
}
