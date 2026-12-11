package com.eddyizm.tempus.ui.fragment

import android.content.ComponentName
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.navigation.fragment.NavHostFragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.eddyizm.tempus.R
import com.eddyizm.tempus.databinding.FragmentPiterfyPodcastShowBinding
import com.eddyizm.tempus.glide.CustomGlideRequest
import com.eddyizm.tempus.model.Download
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.service.MediaService
import com.eddyizm.tempus.subsonic.models.AlbumID3
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.ui.adapter.PiterfyEpisodeAdapter
import com.eddyizm.tempus.ui.adapter.PiterfyEpisodeAdapter.Item
import com.eddyizm.tempus.ui.components.PiterfyEpisodeDetail
import com.eddyizm.tempus.ui.components.PiterfyStateView
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.DownloadUtil
import com.eddyizm.tempus.util.ExternalAudioWriter
import com.eddyizm.tempus.util.MappingUtil
import com.eddyizm.tempus.util.PiterfyActionMenu
import com.eddyizm.tempus.util.PiterfyActionMenuUi
import com.eddyizm.tempus.util.PiterfyLibrary
import com.eddyizm.tempus.util.PiterfyMarkersClient
import com.eddyizm.tempus.util.PiterfyPodcastData
import com.eddyizm.tempus.util.PiterfyPodcastLibrary
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Filter
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Order
import com.eddyizm.tempus.util.PiterfyConnectionMonitor
import com.eddyizm.tempus.util.PiterfyStatePlan
import com.eddyizm.tempus.util.PiterfyTranscriptClient
import com.eddyizm.tempus.util.PiterfyTranscriptJump
import com.eddyizm.tempus.util.Preferences
import com.eddyizm.tempus.viewmodel.AlbumPageViewModel
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import com.google.common.util.concurrent.ListenableFuture

/**
 * Piterfy: strona audycji podcastowej, jak w dobrej aplikacji podcastowej. Nagłówek z „Odtwórz”, chipy filtrów (wszystkie,
 * nieodsłuchane, pobrane, z rozdziałami, z transkrypcją; zapamiętane osobno dla każdej audycji), sortowanie, lista odcinków z paskiem
 * postępu i szczegóły odcinka. Na telefonie szczegóły są arkuszem od dołu; od 600 dp szerokości (tablet, składany, poziom)
 * układ jest dwupanelowy: lista po lewej, szczegóły po prawej. Odcinki i pobrania biorą się z tego samego źródła co zwykła strona
 * albumu ([AlbumPageViewModel]), więc pobrania, tryb offline i kolejka podcastów działają tak jak dotąd.
 */
@UnstableApi
class PiterfyPodcastShowFragment : Fragment(), PiterfyEpisodeAdapter.Listener, PiterfyEpisodeDetail.Actions {
    private var bind: FragmentPiterfyPodcastShowBinding? = null
    private lateinit var model: AlbumPageViewModel
    private lateinit var adapter: PiterfyEpisodeAdapter
    private var browser: ListenableFuture<MediaBrowser>? = null
    private val main = Handler(Looper.getMainLooper())

    private var album: AlbumID3? = null
    private var songs: List<Child> = emptyList()
    private var filter = Filter.ALL
    private var order = Order.NEWEST
    private var probeToken = 0
    private var probing = false
    private var episodesLoaded = false                    // pierwsza odpowiedź modelu już była (pusta lista przed nią to ładowanie, nie „brak odcinków”)
    private var episodesState: PiterfyStateView? = null   // pusto, filtr bez wyników, sprawdzanie i brak sieci w jednym wspólnym wyglądzie

    private var detail: PiterfyEpisodeDetail? = null      // panel szczegółów (szeroki ekran)
    private var sheetDetail: PiterfyEpisodeDetail? = null // treść arkusza szczegółów (telefon)
    private var sheet: BottomSheetDialog? = null
    private var openId: String? = null

    private val activity get() = requireActivity() as MainActivity
    private val wide get() = bind?.piterfyShowDetailPane != null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        bind = FragmentPiterfyPodcastShowBinding.inflate(inflater, container, false)
        return bind!!.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val args = arguments
        val show: AlbumID3? = args?.getParcelable(Constants.ALBUM_OBJECT)
        val showId = show?.id
        if (show == null || showId == null) { NavHostFragment.findNavController(this).navigateUp(); return }
        album = show
        filter = PiterfyPodcastData.viewFilter(showId)
        order = PiterfyPodcastData.viewOrder(showId)

        val b = bind!!
        activity.setSupportActionBar(b.piterfyShowToolbar)
        activity.supportActionBar?.setDisplayHomeAsUpEnabled(true)
        activity.supportActionBar?.setDisplayShowHomeEnabled(true)
        b.piterfyShowToolbar.title = show.name
        b.piterfyShowToolbar.setNavigationOnClickListener { activity.navController.navigateUp() }

        val list = b.piterfyShowList
        list.piterfyShowTitle.text = show.name
        CustomGlideRequest.Builder.from(requireContext(), show.coverArtId, CustomGlideRequest.ResourceType.Album)
            .label(show.name, show.artist).size(252).build().into(list.piterfyShowHeaderCover)

        adapter = PiterfyEpisodeAdapter(this)
        list.piterfyShowEpisodes.layoutManager = LinearLayoutManager(requireContext())
        list.piterfyShowEpisodes.adapter = adapter
        episodesState = PiterfyStateView.twin(list.piterfyShowEpisodes).also { state ->
            state.setActionListener { action ->
                when (action) {
                    PiterfyStatePlan.Action.CLEAR_FILTERS -> {
                        filter = Filter.ALL
                        PiterfyPodcastData.saveView(showId, filter, order)
                        selectChip(filter); render(); startProbe()
                    }
                    PiterfyStatePlan.Action.RETRY -> load()
                    else -> Unit
                }
            }
        }

        selectChip(filter)
        val chips = mapOf(
            list.piterfyChipAll to Filter.ALL, list.piterfyChipUnplayed to Filter.UNPLAYED, list.piterfyChipDownloaded to Filter.DOWNLOADED,
            list.piterfyChipChapters to Filter.CHAPTERS, list.piterfyChipTranscript to Filter.TRANSCRIPT,
        )
        list.piterfyShowFilters.setOnCheckedStateChangeListener { _, checked ->
            val chosen = checked.firstOrNull()?.let { id -> chips.entries.firstOrNull { it.key.id == id }?.value } ?: Filter.ALL
            if (chosen != filter) { filter = chosen; PiterfyPodcastData.saveView(showId, filter, order); render(); startProbe() }
        }
        updateSortLabel()
        list.piterfyShowSort.setOnClickListener {
            order = if (order == Order.NEWEST) Order.OLDEST else Order.NEWEST
            PiterfyPodcastData.saveView(showId, filter, order)
            updateSortLabel(); render()
        }
        list.piterfyShowPlay.setOnClickListener { playNext() }

        model = ViewModelProvider(this)[AlbumPageViewModel::class.java]
        load()
    }

    /** Wczytuje odcinki audycji (też po „Spróbuj ponownie” przy braku sieci); model podaje nową listę, więc obserwujemy ją od nowa. */
    private fun load() {
        val show = album ?: return
        episodesLoaded = false
        model.setAlbum(viewLifecycleOwner, show, arguments?.getBoolean("piterfy_downloaded_only", false) == true)
        model.albumSongLiveList?.observe(viewLifecycleOwner) { loaded ->
            episodesLoaded = true
            songs = loaded.orEmpty(); render(); startProbe()
        }
        render()
    }

    override fun onStart() {
        super.onStart()
        browser = MediaBrowser.Builder(requireContext(), SessionToken(requireContext(), ComponentName(requireContext(), MediaService::class.java))).buildAsync()
    }

    override fun onResume() {
        super.onResume()
        // postęp z biblioteki (wspólnej z serwerem): po powrocie z odtwarzania paski i znaczniki „ukończone” są świeże
        PiterfyLibrary.refresh { main.post { if (bind != null) render() } }
        render()
    }

    override fun onStop() {
        browser?.let { MediaBrowser.releaseFuture(it) }
        browser = null
        super.onStop()
    }

    override fun onDestroyView() {
        probeToken++
        sheet?.dismiss(); sheet = null
        sheetDetail?.release(); sheetDetail = null
        detail?.release(); detail = null
        episodesState = null
        bind = null
        super.onDestroyView()
    }

    // ── widok ──

    private fun selectChip(f: Filter) {
        val list = bind?.piterfyShowList ?: return
        val id = when (f) {
            Filter.ALL -> list.piterfyChipAll.id
            Filter.UNPLAYED -> list.piterfyChipUnplayed.id
            Filter.DOWNLOADED -> list.piterfyChipDownloaded.id
            Filter.CHAPTERS -> list.piterfyChipChapters.id
            Filter.TRANSCRIPT -> list.piterfyChipTranscript.id
        }
        list.piterfyShowFilters.check(id)
    }

    private fun updateSortLabel() {
        bind?.piterfyShowList?.piterfyShowSort?.setText(if (order == Order.NEWEST) R.string.piterfy_sort_newest else R.string.piterfy_sort_oldest)
    }

    private fun rows(): List<PiterfyPodcastLibrary.Row> =
        PiterfyPodcastData.rows(songs) { id -> DownloadUtil.getDownloadTracker(requireContext()).isDownloaded(id) }

    private fun render() {
        val b = bind ?: return
        if (!isAdded) return
        val all = rows()
        val byId = songs.associateBy { it.id }
        val shown = PiterfyPodcastLibrary.apply(all, filter, order).mapNotNull { row -> byId[row.id]?.let { Item(it, row) } }
        adapter.setItems(shown)
        adapter.select(openId)
        val list = b.piterfyShowList
        val unplayed = PiterfyPodcastLibrary.unplayedCount(all)
        list.piterfyShowSubtitle.text = if (all.isEmpty()) "" else getString(R.string.piterfy_show_counts,
            resources.getQuantityString(R.plurals.piterfy_show_episodes, all.size, all.size),
            resources.getQuantityString(R.plurals.piterfy_show_unplayed, unplayed, unplayed))
        list.piterfyShowPlay.isEnabled = all.isNotEmpty()
        // jeden wybór stanu (PiterfyStatePlan): brak odcinków, filtr bez wyników z „Wyczyść filtry”, sprawdzanie w tle i brak sieci
        val checking = all.isNotEmpty() && probing && (filter == Filter.CHAPTERS || filter == Filter.TRANSCRIPT)
        val narrowing = if (all.isEmpty()) PiterfyStatePlan.Narrowing.NONE else PiterfyStatePlan.Narrowing.of(filter != Filter.ALL, false)
        episodesState?.render(
            if (shown.isEmpty() && checking) PiterfyStatePlan.checking(PiterfyStatePlan.Screen.PODCAST_EPISODES, R.string.piterfy_show_empty_probe)
            else PiterfyStatePlan.decideNarrowed(shown.isNotEmpty(), !episodesLoaded, null, !PiterfyConnectionMonitor.isUnavailable(),
                PiterfyStatePlan.Screen.PODCAST_EPISODES, narrowing, narrowedMessage()))
        list.piterfyShowProbe.visibility = if (probing) View.VISIBLE else View.INVISIBLE
        list.piterfyShowProbe.setText(R.string.piterfy_show_empty_probe)
    }

    /** Konkretna wskazówka dla filtra, który nic nie zwrócił (0 = ogólna z PiterfyStatePlan). */
    private fun narrowedMessage(): Int = when (filter) {
        Filter.UNPLAYED -> R.string.piterfy_show_empty_unplayed
        Filter.DOWNLOADED -> R.string.piterfy_show_empty_downloaded
        Filter.CHAPTERS -> R.string.piterfy_show_empty_chapters
        Filter.TRANSCRIPT -> R.string.piterfy_show_empty_transcript
        Filter.ALL -> 0
    }

    // ── sprawdzanie rozdziałów i transkrypcji (serwer nie podaje listy odcinków, które je mają) ──

    /**
     * Przy wyborze filtra „Z rozdziałami” / „Z transkrypcją” sprawdza (najwyżej [PROBE_LIMIT] najnowszych, jeszcze niesprawdzonych)
     * odcinki; wyniki zostają zapamiętane i odświeżają listę na bieżąco. Bez sieci niczego nie robi.
     */
    private fun startProbe() {
        if (filter != Filter.CHAPTERS && filter != Filter.TRANSCRIPT) { probing = false; return }
        if (com.eddyizm.tempus.util.NetworkUtil.isOffline()) { probing = false; return }
        val todo = PiterfyPodcastLibrary.toProbe(rows(), filter, PROBE_LIMIT)
        if (todo.isEmpty()) { probing = false; render(); return }
        val token = ++probeToken
        probing = true
        render()
        todo.forEachIndexed { index, row ->
            main.postDelayed({
                if (token != probeToken || bind == null) return@postDelayed
                if (filter == Filter.CHAPTERS) {
                    PiterfyMarkersClient.load(row.id, onChapters = { raw ->
                        if (raw.isNotEmpty()) { PiterfyPodcastData.noteChapters(row.id, true); if (bind != null) render() }
                    }, onSkips = { _, _ -> })
                } else {
                    PiterfyTranscriptClient.load(row.id, onReady = { PiterfyPodcastData.noteTranscript(row.id, true); if (bind != null) render() }, onNone = { })
                }
            }, index * PROBE_GAP_MS)
        }
        main.postDelayed({ if (token == probeToken && bind != null) { probing = false; render() } }, todo.size * PROBE_GAP_MS + PROBE_SETTLE_MS)
    }

    // ── odtwarzanie ──

    private fun playFrom(list: List<Child>, index: Int, startMs: Long = 0L) {
        val future = browser ?: return
        if (index < 0 || index >= list.size) return
        if (startMs > 0L) MediaManager.startQueue(future, list, index, startMs) else MediaManager.startQueue(future, list, index)
        activity.setBottomSheetInPeek(true)
    }

    /** „Odtwórz” z nagłówka: odcinek w trakcie, a w serii najstarszy nieodsłuchany; kolejka idzie chronologicznie. */
    private fun playNext() {
        val all = rows()
        val target = PiterfyPodcastLibrary.playNext(all) ?: return
        val chronological = PiterfyPodcastLibrary.sort(all, Order.OLDEST).mapNotNull { r -> songs.firstOrNull { it.id == r.id } }
        playFrom(chronological, chronological.indexOfFirst { it.id == target.id })
    }

    override fun onPlay(item: Item) {
        val list = adapter.items().map { it.child }
        playFrom(list, list.indexOfFirst { it.id == item.child.id })
    }

    override fun play(item: Item, startMs: Long) {
        sheet?.dismiss()
        val list = adapter.items().map { it.child }.ifEmpty { listOf(item.child) }
        playFrom(list, list.indexOfFirst { it.id == item.child.id }.coerceAtLeast(0), startMs)
    }

    // ── szczegóły ──

    override fun onOpen(item: Item) {
        openId = item.row.id
        adapter.select(openId)
        val pane = bind?.piterfyShowDetailPane
        if (pane != null) {
            val view = detail ?: PiterfyEpisodeDetail(requireContext(), pane).also { detail = it; bind?.piterfyShowDetailPlaceholder?.visibility = View.GONE; pane.addView(it.root) }
            view.bind(item, album?.name, this)
        } else {
            sheet?.dismiss()
            val content = PiterfyEpisodeDetail(requireContext(), null)
            content.bind(item, album?.name, this)
            val dialog = BottomSheetDialog(requireContext())
            dialog.setContentView(content.root)
            dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
            dialog.setOnDismissListener {
                content.release()
                if (sheet === dialog) { sheet = null; sheetDetail = null; openId = null; adapter.select(null) }
            }
            sheet = dialog
            sheetDetail = content
            dialog.show()
        }
    }

    override fun onMore(item: Item, anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        // jedno menu akcji (docs/ui-actions.md): tu pokazujemy tylko te akcje odcinka, które ta strona obsługuje
        val handled = setOf(
            PiterfyActionMenu.Action.PLAY_NEXT, PiterfyActionMenu.Action.ADD_TO_QUEUE, PiterfyActionMenu.Action.DOWNLOAD,
            PiterfyActionMenu.Action.MARK_PLAYED, PiterfyActionMenu.Action.MARK_UNPLAYED, PiterfyActionMenu.Action.DETAILS,
        )
        val state = PiterfyActionMenu.State(downloaded = item.row.downloaded, played = item.row.progress.completed, hasShow = false)
        PiterfyActionMenuUi.populate(popup.menu, requireContext(), PiterfyActionMenu.Kind.EPISODE,
            PiterfyActionMenu.actions(PiterfyActionMenu.Kind.EPISODE, state).filter { it in handled })
        popup.setOnMenuItemClickListener { entry ->
            when (PiterfyActionMenuUi.actionOf(entry.itemId)) {
                PiterfyActionMenu.Action.PLAY_NEXT, PiterfyActionMenu.Action.ADD_TO_QUEUE -> {
                    val future = browser
                    if (future != null) {
                        MediaManager.enqueue(future, item.child, PiterfyActionMenuUi.actionOf(entry.itemId) == PiterfyActionMenu.Action.PLAY_NEXT)
                        activity.setBottomSheetInPeek(true)
                        snack(R.string.piterfy_episode_queued)
                    }
                }
                PiterfyActionMenu.Action.DOWNLOAD -> download(item)
                PiterfyActionMenu.Action.MARK_PLAYED, PiterfyActionMenu.Action.MARK_UNPLAYED -> setPlayed(item, !item.row.progress.completed)
                PiterfyActionMenu.Action.DETAILS -> onOpen(item)
                else -> Unit
            }
            true
        }
        popup.show()
    }

    override fun download(item: Item) {
        val context = requireContext()
        if (Preferences.getDownloadDirectoryUri() == null) {
            DownloadUtil.getDownloadTracker(context).download(MappingUtil.mapDownloads(listOf(item.child)), listOf(Download(item.child)))
        } else {
            ExternalAudioWriter.downloadToUserDirectory(context, item.child)
        }
        snack(R.string.piterfy_episode_download_started)
    }

    override fun setPlayed(item: Item, played: Boolean) {
        PiterfyPodcastData.markPlayed(item.row.id, item.row.durationSec, played) { ok ->
            if (bind == null) return@markPlayed
            snack(if (!ok) R.string.piterfy_episode_mark_failed else if (played) R.string.piterfy_episode_marked_played else R.string.piterfy_episode_marked_unplayed)
            render()
            // odśwież przyciski w otwartych szczegółach (te same widoki, bez zamykania arkusza)
            adapter.items().firstOrNull { it.row.id == openId }?.let { (detail ?: sheetDetail)?.bind(it, album?.name, this) }
        }
    }

    /** „Otwórz pełną”: zaczyna odcinek i otwiera pełny odtwarzacz na stronie tekstu (przewiniętej do początku). */
    override fun openTranscript(item: Item) {
        PiterfyTranscriptJump.request(item.child.id, 0L)
        play(item, 0L)
        main.postDelayed({
            if (!isAdded) return@postDelayed
            activity.expandBottomSheet()
            main.postDelayed({
                (activity.supportFragmentManager.findFragmentByTag("PlayerBottomSheet") as? PlayerBottomSheetFragment)?.goToLyricsPage()
            }, 450L)
        }, 350L)
    }

    private fun snack(message: Int) {
        val view = view ?: return
        Snackbar.make(view, message, Snackbar.LENGTH_SHORT).setAnchorView(activity.snackbarAnchor).show()
    }

    private companion object {
        const val PROBE_LIMIT = 25
        const val PROBE_GAP_MS = 150L
        const val PROBE_SETTLE_MS = 2500L
        const val MENU_NEXT = 1
        const val MENU_QUEUE = 2
        const val MENU_DOWNLOAD = 3
        const val MENU_PLAYED = 4
        const val MENU_DETAILS = 5
    }
}
