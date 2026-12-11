package com.eddyizm.tempus.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.eddyizm.tempus.App
import com.eddyizm.tempus.repository.AlbumRepository
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Progress
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.ShowIndex
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Stub
import org.json.JSONObject

/**
 * Piterfy: dane biblioteki podcastów, czyli klej z Androidem dla [PiterfyPodcastLibrary]: postęp odcinków z biblioteki
 * synchronizowanej z serwerem, oznaczanie „odsłuchane”, indeks odcinków audycji (znaczki na siatce) i wiedza o rozdziałach i
 * transkrypcjach. Wszystko po stronie klienta; serwer niczego nowego nie musi znać.
 */
object PiterfyPodcastData {
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(name: String) = App.getContext().getSharedPreferences(name, Context.MODE_PRIVATE)

    // ── postęp odcinków (biblioteka z serwera: episodes[id] = {position, duration, completed, revision}) ──

    // Biblioteka bywa duża (do 2000 odcinków), a postęp pytamy dla każdego wiersza listy i każdego odcinka znaczków siatki, więc
    // JSON parsujemy raz na zmianę zapisu (SharedPreferences oddaje ten sam obiekt String, dopóki nic się nie zmieni).
    private var progressRaw: String? = null
    private var progressMap: Map<String, Progress> = emptyMap()

    @Synchronized
    private fun progressMap(): Map<String, Progress> {
        val raw = prefs("piterfy_library").getString(PiterfyLibrary.account(), null)
        if (raw !== progressRaw) {
            progressRaw = raw
            progressMap = runCatching {
                val episodes = JSONObject(raw ?: "{}").optJSONObject("episodes")
                val map = HashMap<String, Progress>()
                if (episodes != null) for (key in episodes.keys()) {
                    val episode = episodes.optJSONObject(key) ?: continue
                    map[key] = Progress(episode.optLong("position", 0L), episode.optLong("duration", 0L), episode.optBoolean("completed", false))
                }
                map
            }.getOrDefault(emptyMap())
        }
        return progressMap
    }

    @JvmStatic
    fun progressOf(id: String): Progress = progressMap()[id] ?: Progress.NONE

    /**
     * Oznacza odcinek jako odsłuchany (pozycja = długość, serwer liczy „ukończony”) albo nieodsłuchany (pozycja 0). Konflikt wersji
     * (inne urządzenie zapisało w międzyczasie) odświeża bibliotekę i próbuje jeszcze raz. [done] dostaje true po zapisie na serwerze.
     */
    @JvmStatic
    @JvmOverloads
    fun markPlayed(id: String, durationSec: Int, played: Boolean, done: ((Boolean) -> Unit)? = null) {
        val known = progressOf(id).durationMs
        val durationMs = if (known > 0L) known else durationSec * 1000L
        if (durationMs <= 0L) { done?.invoke(false); return }
        fun send(retry: Boolean) {
            val revision = PiterfyLibrary.cached().optJSONObject("episodes")?.optJSONObject(id)?.optInt("revision", 0) ?: 0
            PiterfyLibrary.request(
                JSONObject().put("action", "progress").put("id", id).put("duration", durationMs)
                    .put("position", if (played) durationMs else 0L).put("revision", revision),
                { result ->
                    if (result.optBoolean("conflict") && retry) PiterfyLibrary.refresh { send(false) }
                    else {
                        // odcinek oznaczony jako odsłuchany albo nieodsłuchany nie ma już czego „kontynuować”: kasujemy punkt wznowienia
                        // lokalnie i zakładkę na serwerze, żeby nie wrócił po synchronizacji (jedna zasada: PiterfyContinue)
                        if (!result.optBoolean("conflict")) com.eddyizm.tempus.repository.QueueRepository().deleteServerBookmark(id)
                        // biblioteka w pamięci podręcznej odświeża się przy następnym „get”; do tego czasu stan zna tylko serwer
                        PiterfyLibrary.refresh { done?.invoke(!result.optBoolean("conflict")) }
                    }
                },
                { done?.invoke(false) },
            )
        }
        send(true)
    }

    // ── widok audycji: filtr i sortowanie zapamiętane osobno dla każdej audycji ──

    private fun viewKey(showId: String, what: String) = "${PiterfyLibrary.account()}|$showId|$what"

    @JvmStatic
    fun viewFilter(showId: String): PiterfyPodcastLibrary.Filter =
        PiterfyPodcastLibrary.Filter.of(prefs("piterfy_podcast_view").getString(viewKey(showId, "filter"), null))

    @JvmStatic
    fun viewOrder(showId: String): PiterfyPodcastLibrary.Order =
        PiterfyPodcastLibrary.Order.of(prefs("piterfy_podcast_view").getString(viewKey(showId, "order"), null))

    @JvmStatic
    fun saveView(showId: String, filter: PiterfyPodcastLibrary.Filter, order: PiterfyPodcastLibrary.Order) {
        prefs("piterfy_podcast_view").edit().putString(viewKey(showId, "filter"), filter.key).putString(viewKey(showId, "order"), order.key).apply()
    }

    // ── wiedza o rozdziałach i transkrypcjach odcinków ──

    private fun flagKey(id: String) = "${PiterfyLibrary.account()}|$id"

    @JvmStatic
    fun flags(id: String): Int = prefs("piterfy_podcast_flags").getInt(flagKey(id), 0)

    @JvmStatic
    fun noteChapters(id: String, has: Boolean) {
        val current = flags(id)
        val next = PiterfyPodcastLibrary.withChapters(current, has)
        if (next != current) prefs("piterfy_podcast_flags").edit().putInt(flagKey(id), next).apply()
    }

    @JvmStatic
    fun noteTranscript(id: String, has: Boolean) {
        val current = flags(id)
        val next = PiterfyPodcastLibrary.withTranscript(current, has)
        if (next != current) prefs("piterfy_podcast_flags").edit().putInt(flagKey(id), next).apply()
    }

    // ── opis odcinka (serwer zapisuje go w tagu „comment”; Navidrome oddaje go w getSong, ale model Child go nie zna) ──

    private const val DESC_MAX = 120
    private const val DESC_CHARS = 6000
    private val descriptions = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > DESC_MAX
    }

    private fun descKey(id: String) = "${PiterfyLibrary.account()}|$id"

    /**
     * Opis odcinka jako zwykły tekst (po [PiterfyPodcastLibrary.plainDescription]); [done] dostaje go na głównym wątku, null, gdy opisu
     * nie ma albo nie da się go pobrać. Wynik (także „brak”) zostaje w pamięci (ostatnie [DESC_MAX] odcinków), więc w jednej sesji
     * serwer pytamy raz na odcinek; na dysk nie zapisujemy, żeby opisy nie rosły bez końca.
     */
    @JvmStatic
    fun description(id: String, done: (String?) -> Unit) {
        val key = descKey(id)
        val cached = synchronized(descriptions) { descriptions[key] }
        if (cached != null) { done(cached.ifEmpty { null }); return }
        if (NetworkUtil.isOffline()) { done(null); return }
        App.getSubsonicClientInstance(false).browsingClient.getSongRaw(id).enqueue(object : retrofit2.Callback<okhttp3.ResponseBody> {
            override fun onResponse(call: retrofit2.Call<okhttp3.ResponseBody>, response: retrofit2.Response<okhttp3.ResponseBody>) {
                val text = runCatching {
                    val body = response.body()?.string().orEmpty()
                    val song = JSONObject(body).optJSONObject("subsonic-response")?.optJSONObject("song")
                    PiterfyPodcastLibrary.plainDescription(song?.optString("comment"))?.take(DESC_CHARS)
                }.getOrNull()
                if (response.isSuccessful) {
                    synchronized(descriptions) { descriptions[key] = text.orEmpty() }
                }
                main.post { done(text) }
            }

            override fun onFailure(call: retrofit2.Call<okhttp3.ResponseBody>, t: Throwable) { main.post { done(null) } }
        })
    }

    // ── indeks odcinków audycji (liczniki „nieodsłuchane” na siatce) ──

    private const val INDEX_PREFS = "piterfy_podcast_index"
    private var memoryAccount: String? = null
    private var memory: MutableMap<String, ShowIndex> = mutableMapOf()
    private val queue = ArrayDeque<String>()
    private var running = false
    private var changeListener: (() -> Unit)? = null

    @Synchronized
    private fun loaded(): MutableMap<String, ShowIndex> {
        val account = PiterfyLibrary.account()
        if (memoryAccount != account) {
            memoryAccount = account
            memory = PiterfyPodcastLibrary.decodeIndex(prefs(INDEX_PREFS).getString(account, null)).toMutableMap()
        }
        return memory
    }

    @JvmStatic
    @Synchronized
    fun index(showId: String): ShowIndex? = loaded()[showId]

    /** Znaczek audycji z zapamiętanego indeksu i bieżącego postępu; null, gdy audycji jeszcze nie zaindeksowano. */
    @JvmStatic
    fun badge(showId: String, nowMs: Long = System.currentTimeMillis()): PiterfyPodcastLibrary.Badge? {
        val index = index(showId) ?: return null
        return PiterfyPodcastLibrary.badge(index.stubs, ::progressOf, nowMs)
    }

    /** Wiersze listy odcinków audycji z odcinków Subsonic: postęp z biblioteki, pobranie z trackera, wiedza o rozdziałach/transkrypcji. */
    @JvmStatic
    fun rows(songs: List<Child>, isDownloaded: (String) -> Boolean): List<PiterfyPodcastLibrary.Row> =
        songs.map { song ->
            val flags = flags(song.id)
            PiterfyPodcastLibrary.Row(
                id = song.id,
                title = song.title ?: "",
                createdMs = song.created?.time ?: 0L,
                durationSec = song.duration ?: 0,
                downloaded = isDownloaded(song.id),
                progress = progressOf(song.id),
                chapters = PiterfyPodcastLibrary.chaptersKnown(flags),
                transcript = PiterfyPodcastLibrary.transcriptKnown(flags),
            )
        }

    /**
     * Uzupełnia indeks odcinków dla audycji [showIds], które go nie mają albo mają stary (po [PiterfyPodcastLibrary.INDEX_TTL_MS]).
     * Pobiera po jednej audycji naraz, z krótką przerwą, więc nie obciąża serwera ani sieci; [changed] woła się na głównym wątku po
     * każdej zapisanej audycji (kilka razy na sekundę co najwyżej). Pierwszy przebieg po instalacji trwa kilka sekund.
     */
    @JvmStatic
    @Synchronized
    fun ensureIndex(showIds: List<String>, changed: () -> Unit) {
        if (NetworkUtil.isOffline()) return
        val now = System.currentTimeMillis()
        val index = loaded()
        changeListener = changed
        for (id in showIds) if (id.isNotEmpty() && PiterfyPodcastLibrary.indexStale(index[id], now) && id !in queue) queue.addLast(id)
        if (!running && queue.isNotEmpty()) { running = true; main.post { pump(PiterfyLibrary.account()) } }
    }

    private fun pump(account: String) {
        val id = synchronized(this) { if (queue.isEmpty() || account != PiterfyLibrary.account()) { running = false; queue.clear(); null } else queue.removeFirst() } ?: return
        AlbumRepository().getAlbumTracks(id) { tracks ->
            // pusta odpowiedź = błąd albo audycja bez odcinków: nie nadpisujemy dobrego indeksu pustym
            if (tracks.isNotEmpty()) {
                val stubs = tracks.map { Stub(it.id, it.created?.time ?: 0L, it.duration ?: 0) }
                synchronized(this) {
                    loaded()[id] = ShowIndex(System.currentTimeMillis(), stubs)
                    prefs(INDEX_PREFS).edit().putString(account, PiterfyPodcastLibrary.encodeIndex(memory)).apply()
                }
                runCatching { changeListener?.invoke() }
            }
            main.postDelayed({ pump(account) }, 80L)
        }
    }
}
