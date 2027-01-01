package com.eddyizm.tempus.ui.fragment

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.transition.Fade
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import com.eddyizm.tempus.R
import com.eddyizm.tempus.databinding.InnerFragmentPlayerCoverBinding
import com.eddyizm.tempus.glide.CustomGlideRequest
import com.eddyizm.tempus.model.Download
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.lan.LanRemoteSession
import com.eddyizm.tempus.service.MediaService
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.ui.components.NowPlayingArtworkPager
import com.eddyizm.tempus.ui.dialog.PlaylistChooserDialog
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.DownloadUtil
import com.eddyizm.tempus.util.ExternalAudioWriter
import com.eddyizm.tempus.util.MappingUtil
import com.eddyizm.tempus.util.PiterfyGesturePlan
import com.eddyizm.tempus.util.Preferences
import com.eddyizm.tempus.viewmodel.PlayerBottomSheetViewModel
import com.google.android.material.snackbar.Snackbar
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.ArrayList

@OptIn(markerClass = [UnstableApi::class])
class PlayerCoverFragment : Fragment() {

    private var bind: InnerFragmentPlayerCoverBinding? = null
    private lateinit var playerBottomSheetViewModel: PlayerBottomSheetViewModel
    private var mediaBrowserListenableFuture: ListenableFuture<MediaBrowser>? = null
    private var mediaBrowser: MediaBrowser? = null

    private val handler = Handler(Looper.getMainLooper())

    private var queueItems by mutableStateOf<List<Child>>(emptyList())
    private var localQueue: List<Child> = emptyList()
    private var currentPlayingIndex by mutableIntStateOf(0)
    private var filmMode by mutableStateOf(false)
    private var isRadioStation by mutableStateOf(false)
    private var radioStationArtworkUri by mutableStateOf<Uri?>(null)
    private var radioStationCoverArtId by mutableStateOf<String?>(null)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val binding = InnerFragmentPlayerCoverBinding.inflate(inflater, container, false)
        bind = binding

        playerBottomSheetViewModel = ViewModelProvider(requireActivity())[PlayerBottomSheetViewModel::class.java]

        binding.nowPlayingArtworkPager.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // filmowy Canvas: okładka jest niewidoczna, ale gesty na niej działają (alfę samego widoku zmienia lot okładki)
                Box(Modifier.alpha(if (filmMode) 0f else 1f)) {
                    NowPlayingArtworkPager(
                        queue = queueItems,
                        currentIndex = currentPlayingIndex,
                        isRadio = isRadioStation,
                        radioArtworkUri = radioStationArtworkUri,
                        radioCoverArtId = radioStationCoverArtId,
                        onPageSelected = pageSelected@ { page ->
                            if (page in queueItems.indices) {
                                if (LanRemoteSession.isActive()) {
                                    if (LanRemoteSession.queueIsCurrent()) LanRemoteSession.routeEdit("select", page, page)
                                    return@pageSelected
                                }
                                currentPlayingIndex = page
                                val browser = mediaBrowser
                                if (browser != null && browser.mediaItemCount > 0 && page in 0 until browser.mediaItemCount) {
                                    browser.seekToDefaultPosition(page)
                                    browser.play()
                                } else {
                                    mediaBrowserListenableFuture?.let { future ->
                                        MediaManager.startQueue(future, queueItems, page)
                                    }
                                }
                            }
                        },
                        onCoverClick = {
                            toggleOverlayVisibility(true)
                        },
                        onDoubleTapSeek = { zone -> seekBy(zone) }
                    )
                }
            }
        }

        initOverlay()
        initInnerButton()
        observeQueue()

        return binding.root
    }

    override fun onStart() {
        super.onStart()
        initializeBrowser()
        bindMediaController()
        toggleOverlayVisibility(false)
    }

    override fun onStop() {
        releaseBrowser()
        super.onStop()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        handler.removeCallbacksAndMessages(null)
        filmCoverId = null
        bind = null
    }

    private fun observeQueue() {
        playerBottomSheetViewModel.getQueueSong().observe(viewLifecycleOwner) { queue ->
            localQueue = queue?.map { it as Child } ?: emptyList()
            if (!LanRemoteSession.isActive()) queueItems = localQueue
        }
        LanRemoteSession.queueState().observe(viewLifecycleOwner) { if (LanRemoteSession.isActive()) refreshRemoteArtwork() }
        LanRemoteSession.state().observe(viewLifecycleOwner) { state ->
            if (state.active) refreshRemoteArtwork()
            else {
                queueItems = localQueue
                mediaBrowser?.let { updatePlaybackState(it.mediaMetadata, it.currentMediaItemIndex) }
            }
        }
        playerBottomSheetViewModel.getCanvasFilm().observe(viewLifecycleOwner) { showFilmCover() }
        playerBottomSheetViewModel.getCanvasCaption().observe(viewLifecycleOwner) { showCaption(it.orEmpty()) }
        playerBottomSheetViewModel.getLiveMedia().observe(viewLifecycleOwner) { song ->
            if (!LanRemoteSession.isActive() && song != null && queueItems.isNotEmpty()) {
                val idx = queueItems.indexOfFirst { it.id == song.id }
                if (idx >= 0 && idx != currentPlayingIndex) {
                    currentPlayingIndex = idx
                }
            }
        }
    }

    private var filmCoverId: String? = null
    private val captionMs = 220L

    /** Filmowy Canvas: duża okładka znika (gesty na niej działają dalej), a jej mała wersja staje nad tytułem. */
    private fun showFilmCover() {
        val binding = bind ?: return
        val film = playerBottomSheetViewModel.getCanvasFilm().value == true
        filmMode = film
        binding.nowPlayingFilmCover.visibility = if (film) View.VISIBLE else View.GONE
        if (!film) return
        val cover = mediaBrowser?.mediaMetadata?.extras?.getString("coverArtId")
        if (cover == filmCoverId && binding.nowPlayingFilmCover.drawable != null) return
        filmCoverId = cover
        CustomGlideRequest.Builder.from(requireContext(), cover, CustomGlideRequest.ResourceType.Song).build().into(binding.nowPlayingFilmCover)
    }

    /** Linijka tekstu na filmie: nowa wyłania się z lekkim wjazdem, a w przerwie gaśnie. Przy wyłączonych animacjach zmienia się od razu. */
    private fun showCaption(line: String) {
        val view = bind?.nowPlayingFilmLyrics ?: return
        view.animate().cancel()
        val motion = com.eddyizm.tempus.util.PiterfyMotion.enabled()
        if (line.isEmpty()) {
            if (motion && view.isShown) view.animate().alpha(0f).setDuration(captionMs).withEndAction { view.visibility = View.GONE }.start()
            else view.visibility = View.GONE
            return
        }
        view.text = line
        view.visibility = View.VISIBLE
        view.alpha = if (motion) 0f else 1f
        view.translationY = if (motion) 8 * resources.displayMetrics.density else 0f
        if (motion) view.animate().alpha(1f).translationY(0f).setDuration(captionMs).start()
    }

    private fun initTapButtonHideTransition() {
        bind?.let { binding ->
            binding.nowPlayingTapButton.visibility = View.VISIBLE
            handler.removeCallbacksAndMessages(null)
            val runnable = Runnable {
                bind?.nowPlayingTapButton?.visibility = View.GONE
            }
            handler.postDelayed(runnable, 10000)
        }
    }

    private fun refreshRemoteArtwork() {
        val state = LanRemoteSession.current()
        isRadioStation = false
        queueItems = if (LanRemoteSession.queueIsCurrent()) LanRemoteSession.queueItems()
            else if (state.count > 0) listOf(LanRemoteSession.currentSong()) else emptyList()
        currentPlayingIndex = if (LanRemoteSession.queueIsCurrent()) state.index.coerceAtLeast(0) else 0
    }

    private fun initOverlay() {
        bind?.let { binding ->
            binding.nowPlayingSongCoverButtonGroup.setOnClickListener { toggleOverlayVisibility(false) }
            binding.nowPlayingTapButton.setOnClickListener { toggleOverlayVisibility(true) }
        }
    }

    private fun toggleOverlayVisibility(isVisible: Boolean) {
        val binding = bind ?: return
        val transition = Fade().apply {
            duration = 200
            addTarget(binding.nowPlayingSongCoverButtonGroup)
        }

        TransitionManager.beginDelayedTransition(binding.root, transition)
        binding.nowPlayingSongCoverButtonGroup.visibility = if (isVisible) View.VISIBLE else View.GONE
        binding.nowPlayingTapButton.visibility = if (isVisible) View.GONE else View.VISIBLE

        binding.innerButtonBottomRight.visibility = if (Preferences.isSyncronizationEnabled()) View.VISIBLE else View.GONE
        binding.innerButtonBottomRightAlternative.visibility = if (Preferences.isSyncronizationEnabled()) View.GONE else View.VISIBLE

        if (!isVisible) {
            initTapButtonHideTransition()
        }
    }

    private fun initInnerButton() {
        playerBottomSheetViewModel.getLiveMedia().observe(viewLifecycleOwner) { song ->
            val binding = bind ?: return@observe
            if (song != null) {
                binding.innerButtonTopLeft.setOnClickListener {
                    if (Preferences.getDownloadDirectoryUri() == null) {
                        DownloadUtil.getDownloadTracker(requireContext()).download(
                            MappingUtil.mapDownload(song),
                            Download(song)
                        )
                    } else {
                        ExternalAudioWriter.downloadToUserDirectory(requireContext(), song)
                    }
                }

                binding.innerButtonTopRight.setOnClickListener {
                    val tracks = ArrayList<Child>().apply { add(song) }
                    val bundle = Bundle().apply {
                        putParcelableArrayList(Constants.TRACKS_OBJECT, tracks)
                    }
                    val dialog = PlaylistChooserDialog().apply {
                        arguments = bundle
                    }
                    dialog.show(requireActivity().supportFragmentManager, null)
                }

                binding.innerButtonBottomLeft.setOnClickListener {
                    playerBottomSheetViewModel.getMediaInstantMix(viewLifecycleOwner, song).observe(viewLifecycleOwner) { media ->
                        val future = mediaBrowserListenableFuture
                        if (future != null && media != null) {
                            MediaManager.enqueue(future, media, true)
                        }
                    }
                }

                binding.innerButtonBottomRight.setOnClickListener {
                    if (playerBottomSheetViewModel.savePlayQueue()) {
                        Snackbar.make(requireView(), R.string.player_queue_save_queue_success, Snackbar.LENGTH_LONG).show()
                    }
                }

                binding.innerButtonBottomRightAlternative.setOnClickListener {
                    val playerBottomSheetFragment = requireActivity().supportFragmentManager
                        .findFragmentByTag("PlayerBottomSheet") as? PlayerBottomSheetFragment
                    playerBottomSheetFragment?.goToLyricsPage()
                }
            }
        }
    }

    /** Podwójne stuknięcie w lewą/prawą część okładki: przewiń o 10 s (nie dla radia, strumieni na żywo i zdalnego odtwarzacza). */
    private fun seekBy(zone: PiterfyGesturePlan.Zone) {
        if (LanRemoteSession.isActive() || isRadioStation) return
        val browser = mediaBrowser ?: return
        if (browser.isCurrentMediaItemLive) return
        browser.seekTo(PiterfyGesturePlan.seekTarget(browser.currentPosition, browser.duration, zone))
    }

    private fun initializeBrowser() {
        mediaBrowserListenableFuture = MediaBrowser.Builder(
            requireContext(),
            SessionToken(requireContext(), ComponentName(requireContext(), MediaService::class.java))
        ).buildAsync()
    }

    private fun releaseBrowser() {
        mediaBrowserListenableFuture?.let { MediaBrowser.releaseFuture(it) }
        mediaBrowserListenableFuture = null
        mediaBrowser = null
    }

    private fun bindMediaController() {
        mediaBrowserListenableFuture?.let { future ->
            future.addListener({
                try {
                    val browser = future.get()
                    mediaBrowser = browser
                    setMediaBrowserListener(browser)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }, MoreExecutors.directExecutor())
        }
    }

    private fun setMediaBrowserListener(browser: MediaBrowser) {
        updatePlaybackState(browser.mediaMetadata, browser.currentMediaItemIndex)

        bind?.nowPlayingArtworkPager?.let { com.eddyizm.tempus.util.PiterfyMotion.cover(it, browser.isPlaying, animate = false) }
        browser.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                bind?.nowPlayingArtworkPager?.let { com.eddyizm.tempus.util.PiterfyMotion.cover(it, isPlaying) }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                updatePlaybackState(mediaMetadata, browser.currentMediaItemIndex)
                toggleOverlayVisibility(false)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updatePlaybackState(browser.mediaMetadata, browser.currentMediaItemIndex)
                toggleOverlayVisibility(false)
            }
        })
    }

    private fun updatePlaybackState(mediaMetadata: MediaMetadata, itemIndex: Int) {
        showFilmCover()
        if (LanRemoteSession.isActive()) return
        val extras = mediaMetadata.extras
        val isRadio = extras != null && Constants.MEDIA_TYPE_RADIO == extras.getString("type")

        isRadioStation = isRadio
        radioStationArtworkUri = mediaMetadata.artworkUri
        radioStationCoverArtId = extras?.getString("coverArtId")

        val mediaId = mediaBrowser?.currentMediaItem?.mediaId ?: extras?.getString("id")
        if (mediaId != null && queueItems.isNotEmpty()) {
            val idx = queueItems.indexOfFirst { it.id == mediaId }
            if (idx >= 0) {
                currentPlayingIndex = idx
                return
            }
        }
        currentPlayingIndex = itemIndex.coerceAtLeast(0)
    }
}
