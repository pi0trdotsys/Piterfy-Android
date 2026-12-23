package com.eddyizm.tempus.repository

import android.content.Context
import android.os.SystemClock
import com.eddyizm.tempus.App
import com.eddyizm.tempus.subsonic.base.ApiResponse
import com.eddyizm.tempus.subsonic.models.AlbumID3
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.PiterfyAutoLight
import com.eddyizm.tempus.util.PiterfyPodcastData
import com.eddyizm.tempus.util.PiterfyPodcastLibrary
import com.eddyizm.tempus.util.PiterfyPodcastStore
import com.eddyizm.tempus.util.Preferences
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.IOException
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response

/**
 * Piterfy: podcasty dla Android Auto. Audycja to w Piterfy album z gatunkiem „Podcast” (Navidrome nie ma API podcastów Subsonic), a odcinki to
 * jego utwory. Lista audycji jest wspólna z zakładką Podcasty w telefonie (`piterfy_podcasts`), więc w samochodzie otwiera się od razu.
 */
@androidx.media3.common.util.UnstableApi
object PiterfyAutoPodcasts {
    private const val FILE = "piterfy_podcasts"
    private const val PAGE = 100
    private const val MAX_PAGES = 5
    private const val REFRESH_MS = 30L * 60_000L

    private val gson = Gson()
    private var refreshedFor: String? = null
    private var refreshedAt = 0L

    private fun prefs() = App.getContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun account() = Preferences.getServerId().toString()

    private fun stored(account: String): List<AlbumID3> = runCatching {
        gson.fromJson<List<AlbumID3>>(prefs().getString(account, "[]"), object : TypeToken<List<AlbumID3>>() {}.type)
            .filter { !it.id.isNullOrEmpty() }
    }.getOrDefault(emptyList())

    /** Audycje, od ostatnio uaktualnionej. Zapisana lista wraca od razu, a nowe audycje dochodzą w tle; bez zapisanej pytamy serwer. */
    fun shows(): ListenableFuture<List<AlbumID3>> {
        val account = account()
        val stored = stored(account)
        val now = SystemClock.elapsedRealtime()
        if (stored.isEmpty()) return Futures.transform(fetchShows(account), { order(it) }, MoreExecutors.directExecutor())
        if (refreshedFor != account || now - refreshedAt > REFRESH_MS) {
            refreshedFor = account
            refreshedAt = now
            fetchShows(account)
        }
        return Futures.immediateFuture(order(stored))
    }

    private fun order(shows: List<AlbumID3>): List<AlbumID3> = PiterfyAutoLight.orderShows(shows, { it.name.orEmpty() }, { latest(it) })

    private fun latest(show: AlbumID3): Long =
        show.id?.let { PiterfyPodcastData.index(it) }?.stubs?.maxOfOrNull { it.createdMs } ?: 0L

    private fun fetchShows(account: String): ListenableFuture<List<AlbumID3>> {
        val future = SettableFuture.create<List<AlbumID3>>()
        val found = ArrayList<AlbumID3>()
        fun page(number: Int) {
            App.getSubsonicClientInstance(false).albumSongListClient.getAlbumListByGenre("Podcast", PAGE, number * PAGE)
                .enqueue(object : Callback<ApiResponse> {
                    override fun onResponse(call: Call<ApiResponse>, response: Response<ApiResponse>) {
                        val list = runCatching { response.body()?.subsonicResponse?.albumList2 }.getOrNull()
                        if (!response.isSuccessful || list == null) {
                            future.setException(IOException("podcast shows: HTTP ${response.code()}"))
                            return
                        }
                        val batch = list.albums.orEmpty()
                        found.addAll(batch.filter { !it.id.isNullOrEmpty() })
                        if (batch.size == PAGE && number + 1 < MAX_PAGES) page(number + 1)
                        else future.set(save(account, found))
                    }

                    override fun onFailure(call: Call<ApiResponse>, t: Throwable) {
                        future.setException(t)
                    }
                })
        }
        page(0)
        return future
    }

    /** Dokłada nowe audycje do zapisanych (telefon zna też te bez gatunku, więc niczego nie usuwamy). */
    private fun save(account: String, found: List<AlbumID3>): List<AlbumID3> {
        val all = LinkedHashMap<String, AlbumID3>()
        (found + stored(account)).forEach { show -> show.id?.let { all.putIfAbsent(it, show) } }
        val merged = all.values.sortedBy { it.name.orEmpty().lowercase() }
        if (merged.isNotEmpty()) prefs().edit().putString(account, gson.toJson(merged)).apply()
        return merged
    }

    private fun songs(showId: String): ListenableFuture<List<Child>> {
        val future = SettableFuture.create<List<Child>>()
        App.getSubsonicClientInstance(false).browsingClient.getAlbum(showId).enqueue(object : Callback<ApiResponse> {
            override fun onResponse(call: Call<ApiResponse>, response: Response<ApiResponse>) {
                val album = runCatching { response.body()?.subsonicResponse?.album }.getOrNull()
                if (!response.isSuccessful || album == null) future.setException(IOException("podcast show: HTTP ${response.code()}"))
                else future.set(album.songs.orEmpty())
            }

            override fun onFailure(call: Call<ApiResponse>, t: Throwable) {
                future.setException(t)
            }
        })
        return future
    }

    /** Odcinki audycji w kolejności wybranej dla niej w telefonie (domyślnie od najnowszego). */
    fun episodes(showId: String): ListenableFuture<List<Child>> = Futures.transform(songs(showId), { list ->
        val byId = list.associateBy { it.id }
        val rows = PiterfyPodcastData.rows(list) { false }
        PiterfyPodcastLibrary.sort(rows, PiterfyPodcastData.viewOrder(showId)).mapNotNull { byId[it.id] }.take(PiterfyAutoLight.EPISODES)
    }, MoreExecutors.directExecutor())

    /** Najnowsze nieodsłuchane odcinki z kilku ostatnio uaktualnionych audycji; audycja, której nie da się pobrać, jest pomijana. */
    fun newest(): ListenableFuture<List<Child>> = Futures.transformAsync(shows(), { shows ->
        val picked = shows.take(PiterfyAutoLight.SHOWS_FOR_NEWEST).mapNotNull { it.id }.map { songs(it) }
        Futures.whenAllComplete(picked).call({
            val lists = picked.mapNotNull { runCatching { Futures.getDone(it) }.getOrNull() }
            if (picked.isNotEmpty() && lists.isEmpty()) throw IOException("no podcast show could be loaded")
            PiterfyAutoLight.newest(lists, { it.id }, { it.created?.time ?: 0L }, { PiterfyPodcastData.progressOf(it.id).completed })
        }, MoreExecutors.directExecutor())
    }, MoreExecutors.directExecutor())

    /** Kolejka „Do posłuchania” z telefonu. */
    fun listenLater(): List<Child> = PiterfyPodcastStore.listenLater().mapNotNull { PiterfyPodcastStore.childOf(it) }

    fun hasListenLater(): Boolean = PiterfyPodcastStore.listenLater().isNotEmpty()

    /** Ile odcinków audycji jest nieodsłuchanych; null, gdy telefon jej jeszcze nie zaindeksował. */
    fun unplayed(showId: String): Int? = PiterfyPodcastData.badge(showId)?.unplayed
}
