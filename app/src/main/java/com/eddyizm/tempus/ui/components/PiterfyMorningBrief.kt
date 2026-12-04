package com.eddyizm.tempus.ui.components

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import com.eddyizm.tempus.R
import com.eddyizm.tempus.repository.PodcastRepository
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.subsonic.models.PodcastEpisode
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.DownloadUtil
import com.eddyizm.tempus.util.MappingUtil
import com.eddyizm.tempus.util.PiterfyAdSkipPrefs
import com.eddyizm.tempus.util.PiterfyConnectionMonitor
import com.eddyizm.tempus.util.PiterfyErrorBus
import com.eddyizm.tempus.util.PiterfyErrorExplainer
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyMorningBriefPlan
import com.eddyizm.tempus.util.PiterfyMorningBriefPrefs
import com.eddyizm.tempus.util.PiterfyPodcastData
import com.eddyizm.tempus.util.PiterfyPodcastPlan
import com.eddyizm.tempus.util.Preferences
import com.google.android.material.button.MaterialButton
import com.google.common.util.concurrent.ListenableFuture
import java.util.WeakHashMap

/**
 * Piterfy: „Poranny przegląd podcastów”. Jeden przycisk składa kolejkę z nowych odcinków ulubionych audycji, od najkrótszych, z
 * pominiętymi reklamami (pomijanie liczy się z odcinkiem, więc działa tak jak zawsze) i pozwala ją cofnąć. Wybór odcinków robi czysty
 * [PiterfyMorningBriefPlan]; tu są dane aplikacji (najnowsze odcinki, postęp z biblioteki, ulubione z historii), przycisk i start kolejki.
 */
@OptIn(markerClass = [UnstableApi::class])
object PiterfyMorningBrief {
    /** Ile najnowszych odcinków pobieramy z serwera do wyboru (wszystkie audycje razem). */
    private const val FETCH = 60

    /** Wynik przygotowania: plan, odcinki w kolejności planu oraz wszystkie pobrane (do przeliczenia offline). */
    class Prepared(val brief: PiterfyMorningBriefPlan.Brief, val ordered: List<PodcastEpisode>, val all: List<PodcastEpisode>)

    // ── dane ──

    /**
     * Ulubione audycje: te, z których coś było słuchane (punkty wznowienia podcastów), jak w sekcji „Nowe odcinki” strony głównej.
     * Klucz liczymy z nazw (jak dla odcinków), bo odcinki z listy najnowszych nie mają id audycji.
     */
    @JvmStatic
    fun favoriteShows(): Set<String> {
        val out = HashSet<String>()
        for (point in Preferences.getContinueListening()) {
            if (Constants.MEDIA_TYPE_PODCAST != point.type) continue
            PiterfyPodcastPlan.showKey(null, point.album, point.artist)?.let { out.add(it) }
        }
        return out
    }

    private fun publishedMs(e: PodcastEpisode): Long = e.publishDate?.time ?: e.created?.time ?: 0L

    @JvmStatic
    fun candidates(episodes: List<PodcastEpisode>): List<PiterfyMorningBriefPlan.Candidate> = episodes.mapNotNull { e ->
        val id = e.id ?: return@mapNotNull null
        PiterfyMorningBriefPlan.Candidate(
            id = id,
            show = PiterfyPodcastPlan.showKey(null, e.album, e.artist),
            title = e.title ?: "",
            publishedMs = publishedMs(e),
            durationSec = e.duration ?: 0,
            ready = "completed" == e.status,
            progress = PiterfyPodcastData.progressOf(id),
        )
    }

    @JvmStatic
    @JvmOverloads
    fun prepare(episodes: List<PodcastEpisode>, now: Long = System.currentTimeMillis()): Prepared {
        val brief = PiterfyMorningBriefPlan.plan(candidates(episodes), favoriteShows(), PiterfyMorningBriefPrefs.settings(), now)
        val byId = HashMap<String, PodcastEpisode>()
        for (e in episodes) e.id?.let { byId[it] = e }
        return Prepared(brief, brief.items.mapNotNull { byId[it.id] }, episodes)
    }

    /** Pobiera najnowsze odcinki i woła [onResult] przy każdej odpowiedzi (pierwsza bywa pusta: repozytorium zaczyna od pustej listy). */
    @JvmStatic
    fun load(owner: LifecycleOwner, onResult: (Prepared) -> Unit) {
        PodcastRepository().getNewestPodcastEpisodes(FETCH).observe(owner) { list -> onResult(prepare(list.orEmpty())) }
    }

    // ── przycisk ──

    private val buttonTokens = WeakHashMap<View, Long>()
    private var nextToken = 0L

    /** Przycisk z układu `piterfy_morning_brief_button` (ukryty do czasu, aż plan nie będzie pusty). */
    @JvmStatic
    fun inflateButton(parent: ViewGroup): MaterialButton =
        LayoutInflater.from(parent.context).inflate(R.layout.piterfy_morning_brief_button, parent, false) as MaterialButton

    /**
     * Wiąże [button] z danymi: pokazuje „Poranny przegląd · N odcinków · ~M min”, gdy jest co zagrać, a przy pustym planie go ukrywa.
     * [browser] dostarcza połączenie z odtwarzaczem w chwili stuknięcia. Ponowne wywołanie (np. po powrocie na ekran) unieważnia
     * poprzednie odpowiedzi, więc przycisk nie miga starym stanem.
     */
    @JvmStatic
    fun bind(button: MaterialButton, owner: LifecycleOwner, browser: () -> ListenableFuture<MediaBrowser>?) {
        val token = ++nextToken
        buttonTokens[button] = token
        load(owner) { prepared ->
            if (buttonTokens[button] != token) return@load
            render(button, prepared, browser)
        }
    }

    private fun render(button: MaterialButton, prepared: Prepared, browser: () -> ListenableFuture<MediaBrowser>?) {
        if (prepared.brief.isEmpty) {
            button.visibility = View.GONE
            button.setOnClickListener(null)
            return
        }
        val text = summary(button, prepared.brief)
        button.text = text
        button.contentDescription = text
        button.visibility = View.VISIBLE
        button.setOnClickListener { start(button, browser(), prepared) }
    }

    @JvmStatic
    fun summary(view: View, brief: PiterfyMorningBriefPlan.Brief): String =
        view.resources.getQuantityString(R.plurals.morning_brief_button, brief.count, brief.count, brief.minutes)

    // ── start i cofanie ──

    private class Snapshot(val songs: List<Child>, val index: Int, val position: Long)

    /** Poprzednia kolejka (do „Cofnij”); null, gdy odtwarzacz jest pusty albo połączenie jeszcze nieobecne. */
    private fun snapshot(future: ListenableFuture<MediaBrowser>?): Snapshot? {
        if (future == null || !future.isDone) return null
        return runCatching {
            val player = future.get()
            val count = player.mediaItemCount
            if (count == 0 || count > 500) return null
            val songs = (0 until count).mapNotNull { MappingUtil.mapToChild(player.getMediaItemAt(it)) }
            if (songs.size != count) return null
            Snapshot(songs, player.currentMediaItemIndex.coerceIn(0, count - 1), player.currentPosition)
        }.getOrNull()
    }

    private fun undo(future: ListenableFuture<MediaBrowser>?, snapshot: Snapshot?) {
        if (future == null) return
        if (snapshot != null) {
            MediaManager.startQueue(future, snapshot.songs, snapshot.index, snapshot.position)
        } else if (future.isDone) {
            runCatching {
                val player = future.get()
                player.stop()
                player.clearMediaItems()
            }
        }
    }

    /**
     * Buduje kolejkę przeglądu i ją uruchamia. Bez sieci wchodzą tylko odcinki pobrane na telefon; gdy żaden nie jest pobrany, pokazuje
     * wyjaśnienie z [PiterfyErrorExplainer] zamiast cichej porażki. Pasek „Cofnij” przywraca poprzednią kolejkę.
     */
    @JvmStatic
    fun start(host: View, future: ListenableFuture<MediaBrowser>?, prepared: Prepared) {
        var chosen = prepared
        if (PiterfyConnectionMonitor.isUnavailable()) {
            val tracker = DownloadUtil.getDownloadTracker(host.context)
            val downloaded = prepared.all.filter { e -> e.streamId?.let { tracker.isDownloaded(it) } == true }
            chosen = prepare(downloaded)
            if (chosen.brief.isEmpty) {
                PiterfyHaptics.reject(host)
                PiterfyErrorBus.report(PiterfyErrorExplainer.failureOf(PiterfyErrorExplainer.Source.LIST, null, false))
                return
            }
        }
        val brief = chosen.brief
        if (brief.isEmpty || future == null) return
        val before = snapshot(future)
        val resume = HashMap<String, Long>()
        for (item in brief.items) if (item.resumeMs > 0L) resume[item.id] = item.resumeMs
        MediaManager.startPodcastQueue(future, chosen.ordered, resume)
        PiterfyHaptics.confirm(host)
        var message = host.resources.getQuantityString(R.plurals.morning_brief_started, brief.count, brief.count, brief.minutes)
        if (!PiterfyAdSkipPrefs.enabled()) message += " " + host.context.getString(R.string.morning_brief_ads_off)
        PiterfyUndo.show(host, message) { undo(future, before) }
    }

    // ── wznawianie zaczętych odcinków w kolejce ──

    /**
     * Zaczęte odcinki przeglądu wznawiają się od swojej pozycji, gdy dojdzie ich kolej (pierwszy startuje od niej już przy
     * `setMediaItems`). Nasłuch sam znika, gdy wszystkie pozycje wykorzystano albo kolejka została zastąpiona czymś innym.
     */
    @JvmStatic
    fun attachResume(player: Player, items: List<MediaItem>, resume: Map<String, Long>) {
        val pending = resume.filterValues { it > 0L }.toMutableMap()
        if (pending.isEmpty()) return
        val ids = items.map { it.mediaId }.toSet()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId
                if (id == null || id !in ids) { player.removeListener(this); return }
                val position = pending.remove(id)
                if (position != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) player.seekTo(position)
                if (pending.isEmpty()) player.removeListener(this)
            }
        })
    }
}
