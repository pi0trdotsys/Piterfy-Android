package com.eddyizm.tempus.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.DownloadUtil
import com.eddyizm.tempus.util.PiterfyContinueSource
import com.eddyizm.tempus.util.PiterfyLibrary
import com.eddyizm.tempus.util.PiterfyOfflinePolicy
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Cand
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Pick
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan.Prepared
import com.eddyizm.tempus.util.PiterfyOfflinePrepStore
import com.eddyizm.tempus.util.PiterfyQueues
import com.eddyizm.tempus.util.Preferences
import com.google.gson.Gson
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * Piterfy: „Przygotuj offline”. Okresowe zadanie (co ok. 6 h, tylko Wi-Fi bez limitu transferu, domyślnie przy ładowarce), które
 * dociąga na zapas to, co zaraz zagra: kolejkę, „Kontynuuj”, najnowsze odcinki ulubionych audycji, miks pasujący do pory dnia i,
 * gdy zostaje dużo miejsca, ulubione. Co i ile, rozstrzyga czysty [PiterfyOfflinePrepPlan]; pliki zamawia istniejący
 * downloader ([DownloadUtil.downloadMissing]), więc indeks Media3 i Room zostają spójne.
 *
 * Zadanie nie robi nic, gdy funkcja jest wyłączona (domyślnie) albo wybrano zewnętrzny folder pobierania.
 * Używa JobScheduler jak pozostałe zadania pobierania w aplikacji (nie ma tu WorkManagera).
 */
@UnstableApi
class PiterfyOfflinePrep : JobService() {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopped = false
    @Volatile private var active: JobParameters? = null

    companion object {
        private const val JOB = 72861
        private const val JOB_NOW = 72862
        private const val PERIOD_MS = 6L * 60 * 60 * 1000
        private const val FLEX_MS = 60L * 60 * 1000
        private const val BATCH = 10
        private const val CONTINUE_POINTS = 8
        private const val CONTINUE_MAX = 25
        private const val ALBUM_TRACKS = 10
        private const val SUBSCRIPTIONS_MAX = 25
        private const val SHOW_EPISODES_MAX = 5
        private const val RECENT_PLAYS_MS = 30L * 24 * 60 * 60 * 1000

        /** Planuje okresowe zadanie zgodnie z ustawieniami albo je usuwa, gdy funkcja jest wyłączona. Bezpieczne przy każdym starcie. */
        @JvmStatic
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!PiterfyOfflinePrepStore.enabled(context) || PiterfyOfflinePrepStore.externalFolder()) {
                scheduler.cancel(JOB)
                return
            }
            val charging = PiterfyOfflinePrepStore.chargingOnly(context)
            val existing = scheduler.getPendingJob(JOB)
            if (existing != null && existing.isRequireCharging == charging && existing.isPersisted) return   // nie zerujemy okresu przy każdym starcie
            val job = JobInfo.Builder(JOB, ComponentName(context, PiterfyOfflinePrep::class.java))
                .setPeriodic(PERIOD_MS, FLEX_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(charging)
                .setPersisted(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                job.setRequiresBatteryNotLow(true)
                job.setRequiresStorageNotLow(true)
            }
            scheduler.schedule(job.build())
        }

        /** „Przygotuj teraz”: jednorazowo, bez wymogu ładowania, ale nadal tylko przez Wi-Fi bez limitu. */
        @JvmStatic
        fun runSoon(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!PiterfyOfflinePrepStore.enabled(context) || PiterfyOfflinePrepStore.externalFolder()) return
            val job = JobInfo.Builder(JOB_NOW, ComponentName(context, PiterfyOfflinePrep::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setMinimumLatency(1000)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) job.setRequiresStorageNotLow(true)
            scheduler.schedule(job.build())
        }

        @JvmStatic
        fun cancel(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            scheduler.cancel(JOB)
            scheduler.cancel(JOB_NOW)
        }
    }

    private class Gathered(val sources: PiterfyOfflinePrepPlan.Sources, val children: Map<String, Child>)

    private fun valid(params: JobParameters, account: String) =
        !stopped && active === params && account == PiterfyLibrary.account() && PiterfyOfflinePrepStore.enabled(this)

    private fun finish(params: JobParameters, retry: Boolean) {
        if (active !== params) return
        stopped = true
        active = null
        jobFinished(params, retry)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        if (active != null) return false
        if (!PiterfyOfflinePrepStore.enabled(this) || PiterfyOfflinePrepStore.externalFolder() ||
            Preferences.getServerId() == null || Preferences.getUser() == null) return false
        active = params
        stopped = false
        val account = PiterfyLibrary.account()
        val executor = Executors.newSingleThreadExecutor()
        executor.execute {
            try {
                val gathered = gather()
                main.post {
                    if (valid(params, account)) run(params, account, gathered) else finish(params, false)
                }
            } catch (_: Exception) {
                main.post {
                    if (valid(params, account)) {
                        PiterfyOfflinePrepStore.setLastRun(this, System.currentTimeMillis(), 0, 0, "server")
                    }
                    finish(params, true)
                }
            } finally {
                executor.shutdown()
            }
        }
        // zawieszone zapytanie do serwera nie może trzymać usługi w nieskończoność
        main.postDelayed({ finish(params, true) }, 180_000)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (active === params) {
            stopped = true
            active = null
        }
        return true    // wróci przy następnym spełnieniu warunków (utracone Wi-Fi albo ładowarka)
    }

    // ── zbieranie kandydatów (wątek w tle, zapytania synchroniczne) ──

    private fun cand(child: Child, children: MutableMap<String, Child>, completed: (String) -> Boolean): Cand {
        children[child.id] = child
        val podcast = PiterfyQueues.podcast(child)
        return Cand(
            child.id,
            PiterfyOfflinePrepPlan.estimateBytes(child.size, child.duration, child.bitrate, podcast),
            podcast,
            podcast && completed(child.id),
        )
    }

    private fun savedQueue(podcasts: Boolean, ahead: Int): List<Child> = try {
        val key = PiterfyLibrary.account() + ":" + (if (podcasts) "podcasts" else "music")
        val data = JSONObject(getSharedPreferences("piterfy_queues", 0).getString(key, "{}") ?: "{}")
        val songs = Gson().fromJson(data.getJSONArray("songs").toString(), Array<Child>::class.java)
        val start = data.optInt("index").coerceIn(0, maxOf(0, songs.size - 1))
        songs.drop(start).take(ahead)
    } catch (_: Exception) {
        emptyList()
    }

    private fun gather(): Gathered {
        val client = App.getSubsonicClientInstance(false)
        val children = LinkedHashMap<String, Child>()
        val library = PiterfyLibrary.cached()
        val episodes = library.optJSONObject("episodes")
        val completed: (String) -> Boolean = { id -> episodes?.optJSONObject(id)?.optBoolean("completed") == true }
        val now = System.currentTimeMillis()

        // 1) kolejka: kolejne utwory muzyczne i kilka odcinków z kolejki podcastów
        val queue = (savedQueue(false, PiterfyOfflinePrepPlan.QUEUE_AHEAD) + savedQueue(true, PiterfyOfflinePrepPlan.PODCAST_QUEUE_AHEAD))
            .map { cand(it, children, completed) }

        // 2) „Kontynuuj”: rozpoczęty odcinek albo reszta albumu od miejsca przerwania
        val continueItems = ArrayList<Cand>()
        for (point in PiterfyContinueSource.points(null, CONTINUE_POINTS)) {
            if (continueItems.size >= CONTINUE_MAX) break
            try {
                val albumId = point.albumId
                if (point.type != Constants.MEDIA_TYPE_PODCAST && !albumId.isNullOrBlank()) {
                    val album = client.browsingClient.getAlbum(albumId).execute().body()?.subsonicResponse?.album?.songs.orEmpty()
                    val from = album.indexOfFirst { it.id == point.id }.coerceAtLeast(0)
                    album.drop(from).take(ALBUM_TRACKS).forEach { continueItems.add(cand(it, children, completed)) }
                } else {
                    client.browsingClient.getSong(point.id).execute().body()?.subsonicResponse?.song
                        ?.let { continueItems.add(cand(it, children, completed)) }
                }
            } catch (_: Exception) { /* jeden niedostępny element nie psuje reszty */ }
        }

        // 3) audycje: najnowsze odcinki; ranking po odcinkach słuchanych w ostatnich 30 dniach
        val shows = ArrayList<PiterfyOfflinePrepPlan.Show>()
        val subscriptions = library.optJSONArray("subscriptions")
        if (subscriptions != null) {
            for (i in 0 until minOf(subscriptions.length(), SUBSCRIPTIONS_MAX)) {
                val id = subscriptions.optString(i)
                if (id.isBlank()) continue
                try {
                    val songs = client.browsingClient.getAlbum(id).execute().body()?.subsonicResponse?.album?.songs.orEmpty()
                        .filter { PiterfyQueues.podcast(it) }
                        .sortedByDescending { it.created?.time ?: 0L }
                    val plays = songs.count { (episodes?.optJSONObject(it.id)?.optLong("updatedAt") ?: 0L) >= now - RECENT_PLAYS_MS }
                    shows.add(PiterfyOfflinePrepPlan.Show(id, plays, songs.take(SHOW_EPISODES_MAX).map { cand(it, children, completed) }))
                } catch (_: Exception) { /* audycja chwilowo niedostępna */ }
            }
        }

        // 4) miks pasujący do pory dnia (playlista serwera po nazwie); brak playlisty to po prostu brak etapu
        val mix = ArrayList<Cand>()
        try {
            val playlists = client.playlistClient.getPlaylists().execute().body()?.subsonicResponse?.playlists?.playlists.orEmpty()
            val wanted = PiterfyOfflinePrepPlan.featuredMixes(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
            val found = wanted.mapNotNull { name -> playlists.firstOrNull { it.name?.trim().equals(name, ignoreCase = true) } }.take(2)
            for (playlist in found) {
                client.playlistClient.getPlaylist(playlist.id).execute().body()?.subsonicResponse?.playlist?.entries.orEmpty()
                    .filter { !PiterfyQueues.podcast(it) }
                    .forEach { mix.add(cand(it, children, completed)) }
            }
        } catch (_: Exception) { /* bez miksów */ }

        // 5) ulubione (tylko muzyka)
        val starred = ArrayList<Cand>()
        try {
            client.albumSongListClient.getStarred2().execute().body()?.subsonicResponse?.starred2?.songs.orEmpty()
                .filter { !PiterfyQueues.podcast(it) }
                .forEach { starred.add(cand(it, children, completed)) }
        } catch (_: Exception) { /* bez ulubionych */ }

        return Gathered(PiterfyOfflinePrepPlan.Sources(queue, continueItems, shows, mix, starred), children)
    }

    // ── wykonanie planu (wątek główny, jak reszta pobierania) ──

    private fun run(params: JobParameters, account: String, gathered: Gathered) {
        val tracker = DownloadUtil.getDownloadTracker(this)
        val now = System.currentTimeMillis()
        val reconciled = PiterfyOfflinePrepPlan.reconcile(
            PiterfyOfflinePrepStore.index(this), { tracker.isDownloaded(it) }, { tracker.isRequested(it) }, now,
        )
        val budget = PiterfyOfflinePrepPlan.budgetBytes(PiterfyOfflinePrepStore.budgetMb(this))
        val plan = PiterfyOfflinePrepPlan.plan(
            gathered.sources, reconciled.kept, { tracker.isDownloaded(it) || tracker.isRequested(it) },
            PiterfyOfflinePrepPlan.Config(budget),
        )
        // wyrzucamy najstarsze przygotowane pliki przez DownloaderManager (Media3 + Room), nigdy nic spoza indeksu
        plan.evict.forEach { tracker.removeById(it) }
        PiterfyOfflinePrepStore.saveIndex(this, PiterfyOfflinePrepPlan.without(reconciled.kept, plan.evict))
        if (plan.picks.isEmpty()) {
            PiterfyOfflinePrepStore.setLastRun(this, now, 0, 0, if (plan.skippedForBudget > 0) "budget" else "")
            finish(params, false)
            return
        }
        next(params, account, gathered, plan.picks, 0, 0, 0L, plan.skippedForBudget)
    }

    private fun next(params: JobParameters, account: String, gathered: Gathered, picks: List<Pick>, offset: Int, queued: Int, bytes: Long, skipped: Int) {
        if (!valid(params, account)) {
            record(queued, bytes, "interrupted")
            finish(params, false)
            return
        }
        if (offset >= picks.size) {
            record(queued, bytes, if (skipped > 0) "budget" else "")
            finish(params, false)
            return
        }
        if (!PiterfyOfflinePolicy.allow(this)) {   // globalny limit miejsca offline też obowiązuje
            record(queued, bytes, "limit")
            finish(params, false)
            return
        }
        val end = minOf(offset + BATCH, picks.size)
        val batch = picks.subList(offset, end)
        val songs = batch.mapNotNull { gathered.children[it.id] }
        DownloadUtil.downloadMissing(this, songs, null, getString(R.string.offprep_playlist_name), { count ->
            if (count < 0) {
                record(queued, bytes, "paused")
                finish(params, true)
            } else {
                val tracker = DownloadUtil.getDownloadTracker(this)
                val at = System.currentTimeMillis()
                // tylko to, co faktycznie trafiło do downloadera, wchodzi do indeksu (i wolno to później wyrzucić)
                val added = batch.filter { tracker.isRequested(it.id) || tracker.isDownloaded(it.id) }
                    .map { Prepared(it.id, at, it.bytes) }
                if (added.isNotEmpty()) {
                    PiterfyOfflinePrepStore.saveIndex(this, PiterfyOfflinePrepPlan.withAdded(PiterfyOfflinePrepStore.index(this), added))
                }
                main.postDelayed(
                    { next(params, account, gathered, picks, end, queued + added.size, bytes + added.sumOf { it.bytes }, skipped) },
                    50,
                )
            }
        }, true)
    }

    private fun record(count: Int, bytes: Long, note: String) {
        PiterfyOfflinePrepStore.setLastRun(this, System.currentTimeMillis(), count, bytes, note)
    }
}
