package eu.prosinski.piterfy.wear.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Czyta odpowiedzi Subsonic/OpenSubsonic (`f=json`) z drzewa JSON, a nie z klas danych: serwery różnią się polami
 * (Navidrome, Gonic, Piterfy), więc brakujące i dodatkowe klucze nie mogą psuć ekranu.
 */
object SubsonicParser {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    /** Zwraca treść `subsonic-response` albo rzuca [SubsonicException] (status `failed`, zły JSON). */
    fun response(text: String): JsonObject {
        val root = try {
            json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw SubsonicException(0, "Nieprawidłowa odpowiedź serwera")
        }
        val body = root["subsonic-response"] as? JsonObject ?: throw SubsonicException(0, "To nie jest serwer Subsonic")
        if (body.str("status") != "ok") {
            val error = body["error"] as? JsonObject
            throw SubsonicException(error?.int("code") ?: 0, error?.str("message").orEmpty().ifEmpty { "Błąd serwera" })
        }
        return body
    }

    fun albumList(body: JsonObject): List<Album> = body.obj("albumList2").list("album").map(::album)

    fun artists(body: JsonObject): List<Artist> =
        body.obj("artists").list("index").flatMap { it.list("artist") }.map(::artist)

    fun artistAlbums(body: JsonObject): List<Album> = body.obj("artist").list("album").map(::album)

    fun albumSongs(body: JsonObject): List<Song> = body.obj("album").list("song").map(::song)

    fun playlists(body: JsonObject): List<Playlist> = body.obj("playlists").list("playlist").map {
        Playlist(it.str("id"), it.str("name"), it.int("songCount") ?: 0, it.str("coverArt"))
    }

    fun playlistSongs(body: JsonObject): List<Song> = body.obj("playlist").list("entry").map(::song)

    fun starred(body: JsonObject): Starred {
        val node = body.obj("starred2")
        return Starred(node.list("artist").map(::artist), node.list("album").map(::album), node.list("song").map(::song))
    }

    fun search(body: JsonObject): SearchResult {
        val node = body.obj("searchResult3")
        return SearchResult(node.list("artist").map(::artist), node.list("album").map(::album), node.list("song").map(::song))
    }

    fun randomSongs(body: JsonObject): List<Song> = body.obj("randomSongs").list("song").map(::song)

    fun podcasts(body: JsonObject): List<PodcastChannel> = body.obj("podcasts").list("channel").map { channel ->
        val id = channel.str("id")
        val title = channel.str("title")
        PodcastChannel(
            id = id, title = title, coverArt = channel.str("coverArt"), description = channel.str("description"),
            episodes = channel.list("episode").filter(::isReady).map { episode(it, id, title) },
        )
    }

    fun newestEpisodes(body: JsonObject): List<Song> =
        body.obj("newestPodcasts").list("episode").filter(::isReady).map { episode(it, it.str("channelId"), "") }

    fun radio(body: JsonObject): List<RadioStation> =
        body.obj("internetRadioStations").list("internetRadioStation").mapNotNull {
            val url = it.str("streamUrl")
            if (url.isBlank()) null else RadioStation(it.str("id"), it.str("name").ifEmpty { url }, url, it.str("homePageUrl"))
        }

    // --- pojedyncze elementy ---

    fun album(o: JsonObject) = Album(
        id = o.str("id"), name = o.str("name").ifEmpty { o.str("title") }, artist = o.str("artist"), artistId = o.str("artistId"),
        coverArt = o.str("coverArt"), songCount = o.int("songCount") ?: 0, year = o.int("year") ?: 0,
    )

    fun artist(o: JsonObject) = Artist(o.str("id"), o.str("name"), o.str("coverArt"), o.int("albumCount") ?: 0)

    fun song(o: JsonObject) = Song(
        id = o.str("id"), title = o.str("title"), artist = o.str("artist"), album = o.str("album"), albumId = o.str("albumId"),
        coverArt = o.str("coverArt"), durationSec = o.int("duration") ?: 0, track = o.int("track") ?: 0,
    )

    fun episode(o: JsonObject, channelId: String, channelTitle: String) = Song(
        id = o.str("id"), title = o.str("title"), artist = channelTitle.ifEmpty { o.str("artist") }, album = channelTitle,
        coverArt = o.str("coverArt"), durationSec = parseDuration(o["duration"]),
        isPodcast = true, channelId = channelId.ifEmpty { o.str("channelId") }, channelTitle = channelTitle,
        streamId = o.str("streamId"),
    )

    /** Odcinek bez pobranego pliku (`status` inny niż completed/brak) nie ma strumienia. */
    private fun isReady(o: JsonObject): Boolean {
        val status = o.str("status")
        return (status.isEmpty() || status == "completed") && (o.str("streamId").isNotEmpty() || o.str("id").isNotEmpty())
    }

    private fun parseDuration(element: JsonElement?): Int {
        val primitive = element as? JsonPrimitive ?: return 0
        primitive.intOrNull?.let { return it }
        val text = primitive.contentOrNull ?: return 0
        text.toDoubleOrNull()?.let { return it.toInt() }
        val parts = text.split(':').mapNotNull { it.toIntOrNull() }
        return if (parts.size == text.split(':').size) parts.fold(0) { acc, n -> acc * 60 + n } else 0
    }

    // --- pomocnicy drzewa ---

    private fun JsonObject?.str(key: String): String = (this?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject?.int(key: String): Int? = (this?.get(key) as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }

    private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject

    /** Tablica obiektów; pojedynczy obiekt zamiast tablicy (zdarza się w starszych serwerach) też działa. */
    private fun JsonObject?.list(key: String): List<JsonObject> = when (val element = this?.get(key)) {
        is JsonArray -> element.mapNotNull { it as? JsonObject }
        is JsonObject -> listOf(element)
        else -> emptyList()
    }
}
