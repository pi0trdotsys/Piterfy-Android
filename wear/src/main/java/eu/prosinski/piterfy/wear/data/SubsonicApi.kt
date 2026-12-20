package eu.prosinski.piterfy.wear.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Błąd odpowiedzi Subsonic (`status: failed`) albo HTTP. [code] 40/41 = złe dane logowania. */
class SubsonicException(val code: Int, message: String) : IOException(message) {
    val isAuth get() = code == 40 || code == 41 || code == 401
}

/** Operacje biblioteki: interfejs, żeby ekrany i testy nie zależały od sieci. */
interface Library {
    suspend fun ping()
    suspend fun albums(type: AlbumListType, size: Int = 30, offset: Int = 0): List<Album>
    suspend fun artists(): List<Artist>
    suspend fun artistAlbums(id: String): List<Album>
    suspend fun albumSongs(id: String): List<Song>
    suspend fun playlists(): List<Playlist>
    suspend fun playlistSongs(id: String): List<Song>
    suspend fun starred(): Starred
    suspend fun search(query: String): SearchResult
    suspend fun podcasts(): List<PodcastChannel>
    suspend fun newestEpisodes(count: Int = 20): List<Song>
    suspend fun radioStations(): List<RadioStation>
    suspend fun randomSongs(size: Int = 30): List<Song>
    suspend fun setStarred(id: String, starred: Boolean)
    suspend fun scrobble(id: String, submission: Boolean)

    fun coverUrl(coverArt: String, size: Int = 300): String?
    fun streamUrl(songId: String, maxBitRate: Int = 0): String
}

class SubsonicApi(
    private val account: () -> Account?,
    private val client: OkHttpClient,
) : Library {

    private fun requireAccount(): Account = account() ?: throw SubsonicException(40, "Brak konta")

    /** Adres metody REST z parametrami uwierzytelniania. Osobna funkcja: łatwo ją przetestować. */
    fun url(method: String, vararg params: Pair<String, String>): HttpUrl = buildUrl(requireAccount(), method, params.toList())

    private suspend fun call(method: String, vararg params: Pair<String, String>): JsonObject {
        val request = Request.Builder().url(url(method, *params)).get().build()
        val body = withContext(Dispatchers.IO) {
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) throw SubsonicException(response.code, "HTTP ${response.code}")
                response.body?.string().orEmpty()
            }
        }
        return SubsonicParser.response(body)
    }

    override suspend fun ping() { call("ping") }

    override suspend fun albums(type: AlbumListType, size: Int, offset: Int): List<Album> =
        SubsonicParser.albumList(call("getAlbumList2", "type" to type.wire, "size" to "$size", "offset" to "$offset"))

    override suspend fun artists(): List<Artist> = SubsonicParser.artists(call("getArtists"))

    override suspend fun artistAlbums(id: String): List<Album> = SubsonicParser.artistAlbums(call("getArtist", "id" to id))

    override suspend fun albumSongs(id: String): List<Song> = SubsonicParser.albumSongs(call("getAlbum", "id" to id))

    override suspend fun playlists(): List<Playlist> = SubsonicParser.playlists(call("getPlaylists"))

    override suspend fun playlistSongs(id: String): List<Song> = SubsonicParser.playlistSongs(call("getPlaylist", "id" to id))

    override suspend fun starred(): Starred = SubsonicParser.starred(call("getStarred2"))

    override suspend fun search(query: String): SearchResult =
        SubsonicParser.search(call("search3", "query" to query, "artistCount" to "5", "albumCount" to "8", "songCount" to "15"))

    override suspend fun podcasts(): List<PodcastChannel> =
        SubsonicParser.podcasts(call("getPodcasts", "includeEpisodes" to "true"))

    override suspend fun newestEpisodes(count: Int): List<Song> =
        SubsonicParser.newestEpisodes(call("getNewestPodcasts", "count" to "$count"))

    override suspend fun radioStations(): List<RadioStation> = SubsonicParser.radio(call("getInternetRadioStations"))

    override suspend fun randomSongs(size: Int): List<Song> = SubsonicParser.randomSongs(call("getRandomSongs", "size" to "$size"))

    override suspend fun setStarred(id: String, starred: Boolean) { call(if (starred) "star" else "unstar", "id" to id) }

    override suspend fun scrobble(id: String, submission: Boolean) {
        call("scrobble", "id" to id, "submission" to "$submission")
    }

    override fun coverUrl(coverArt: String, size: Int): String? {
        if (coverArt.isBlank()) return null
        return account()?.let { buildUrl(it, "getCoverArt", listOf("id" to coverArt, "size" to "$size")).toString() }
    }

    override fun streamUrl(songId: String, maxBitRate: Int): String {
        val params = mutableListOf("id" to songId)
        if (maxBitRate > 0) params += "maxBitRate" to "$maxBitRate"
        return buildUrl(requireAccount(), "stream", params).toString()
    }

    companion object {
        fun buildUrl(account: Account, method: String, params: List<Pair<String, String>>): HttpUrl {
            val base = account.serverUrl.trim().trimEnd('/').let { if (it.endsWith("/rest")) it else "$it/rest" }
            val builder = "$base/$method.view".toHttpUrlOrNull()?.newBuilder()
                ?: throw SubsonicException(0, "Zły adres serwera")
            builder.addQueryParameter("u", account.user)
            builder.addQueryParameter("t", account.token)
            builder.addQueryParameter("s", account.salt)
            builder.addQueryParameter("v", Account.API_VERSION)
            builder.addQueryParameter("c", Account.CLIENT)
            builder.addQueryParameter("f", "json")
            params.forEach { (k, v) -> builder.addQueryParameter(k, v) }
            return builder.build()
        }
    }
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
