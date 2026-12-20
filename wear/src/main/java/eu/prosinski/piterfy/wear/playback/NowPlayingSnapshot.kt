package eu.prosinski.piterfy.wear.playback

import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * Migawka „teraz gra” zapisywana przez usługę odtwarzania. Czyta ją Tile i komplikacja: działają w osobnych
 * wywołaniach systemu i nie mogą czekać na połączenie z odtwarzaczem.
 */
data class NowPlayingSnapshot(
    val title: String = "",
    val artist: String = "",
    val coverUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = 0,
) {
    val hasTrack get() = title.isNotEmpty()

    /** Postęp 0..1 albo null, gdy długość nieznana (radio). */
    val progress: Float? get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else null

    /** Pozycja odtwarzania z uwzględnieniem czasu od zapisu, dopóki muzyka gra. */
    fun estimatedPositionMs(nowMs: Long): Long {
        if (!isPlaying || durationMs <= 0) return positionMs
        return (positionMs + (nowMs - updatedAt).coerceAtLeast(0)).coerceAtMost(durationMs)
    }

    fun toJson(): String = JsonObject(mapOf(
        "title" to JsonPrimitive(title), "artist" to JsonPrimitive(artist), "cover" to JsonPrimitive(coverUrl),
        "playing" to JsonPrimitive(isPlaying), "position" to JsonPrimitive(positionMs),
        "duration" to JsonPrimitive(durationMs), "at" to JsonPrimitive(updatedAt),
    )).toString()

    companion object {
        fun fromJson(text: String?): NowPlayingSnapshot {
            if (text.isNullOrBlank()) return NowPlayingSnapshot()
            return try {
                val o = Json.parseToJsonElement(text).jsonObject
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                fun l(k: String) = (o[k] as? JsonPrimitive)?.longOrNull ?: 0L
                NowPlayingSnapshot(
                    s("title"), s("artist"), s("cover"), (o["playing"] as? JsonPrimitive)?.booleanOrNull == true,
                    l("position"), l("duration"), l("at"),
                )
            } catch (e: Exception) {
                NowPlayingSnapshot()
            }
        }
    }
}

class NowPlayingStore(private val prefs: SharedPreferences) {
    fun load() = NowPlayingSnapshot.fromJson(prefs.getString(KEY, null))
    fun save(snapshot: NowPlayingSnapshot) { prefs.edit().putString(KEY, snapshot.toJson()).apply() }
    private companion object { const val KEY = "snapshot" }
}
