package com.eddyizm.tempus.service

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.MappingUtil
import com.eddyizm.tempus.util.PiterfyChapterHub
import com.eddyizm.tempus.util.PiterfyChapters
import com.eddyizm.tempus.util.PiterfyListenLater
import com.eddyizm.tempus.util.PiterfyMedia
import com.eddyizm.tempus.util.PiterfyPodcastPlan
import com.eddyizm.tempus.util.PiterfyPodcastStore

/**
 * Piterfy: odtwarzacz podcastów po stronie usługi mediów.
 *  - prędkość i pomijanie ciszy zapamiętane dla audycji stosują się same przy starcie jej odcinka, a dla muzyki wracają ustawienia
 *    globalne i brak pomijania ciszy;
 *  - rozdziały odcinka (ramki ID3 CHAP i z serwera) trafiają do [PiterfyChapterHub], a reklamy z serwera pomija [PiterfyAdSkipper];
 *  - kolejka „Do posłuchania”: odsłuchany odcinek znika z listy, a gdy odcinek z listy skończy się na końcu kolejki, gra następny z listy.
 * [active] mówi, czy ten odtwarzacz jest teraz tym, który gra (nie Chromecast i nie zdalne sterowanie).
 */
@UnstableApi
class PiterfyPodcastPlayback(
    private val player: ExoPlayer,
    private val globalParams: () -> PlaybackParameters,
    private val active: () -> Boolean,
) : Player.Listener {
    companion object {
        private const val ADVANCE_BATCH = 20
        @Volatile private var instance: PiterfyPodcastPlayback? = null

        /** Wywoływane z interfejsu (wątek główny): od razu włącza lub wyłącza pomijanie ciszy w odtwarzaczu. */
        @JvmStatic fun setSkipSilence(enabled: Boolean) { instance?.applySkipSilence(enabled) }

        /** Wywoływane z interfejsu po zmianie prędkości audycji. */
        @JvmStatic fun setSpeed(speed: Float) { instance?.applySpeed(speed) }

        /** „Cofnij” po pominięciu reklamy: wraca na początek przedziału i nie pomija go więcej w tym odcinku. */
        @JvmStatic fun undoAdSkip(episodeId: String, segmentStartMs: Long) { instance?.skipper?.undo(episodeId, segmentStartMs) }

        /** „Wróć do 12:03” po przewinięciu (pasek albo chip): przewija do zapamiętanej pozycji i odwraca znacznik. */
        @JvmStatic fun seekBack(episodeId: String) { instance?.seekBackTracker?.seekBack(episodeId) }

        /** Tryb nauki: zaczyna pętlę A–B (zdanie, rozdział) albo jednorazowe odtworzenie fragmentu; gra od początku fragmentu. */
        @JvmStatic fun startLoop(loop: com.eddyizm.tempus.util.PiterfyLoopPlan.Loop) { instance?.loopRunner?.start(loop) }

        /** Tryb nauki: zatrzymuje pętlę (odtwarzanie toczy się dalej). */
        @JvmStatic fun stopLoop() { instance?.loopRunner?.stop() }
    }

    private var closed = false
    private var currentItemInList = false
    private val loopRunner: PiterfyLoopRunner = PiterfyLoopRunner(player, active) { seekBackTracker.expectProgrammaticSeek() }
    private val skipper: PiterfyAdSkipper = PiterfyAdSkipper(player, active) { seekBackTracker.expectProgrammaticSeek() }
    private val seekBackTracker: PiterfySeekBackTracker = PiterfySeekBackTracker(player, active) { position ->
        skipper.suppressAt(position, player.duration.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0 } ?: 0L)
    }

    init {
        instance = this
        player.addListener(this)
    }

    private fun isPodcast(item: MediaItem?): Boolean =
        item?.mediaMetadata?.extras?.getString("type") == Constants.MEDIA_TYPE_PODCAST ||
            PiterfyMedia.isPodcast(item?.mediaMetadata?.extras?.getString("genre"))

    private fun applySkipSilence(enabled: Boolean) {
        if (closed || !active()) return
        runCatching { player.skipSilenceEnabled = enabled && isPodcast(player.currentMediaItem) }
    }

    private fun applySpeed(speed: Float) {
        if (closed || !active()) return
        runCatching { player.playbackParameters = PlaybackParameters(PiterfyPodcastPlan.clamp(speed), 1f) }
    }

    private fun applyFor(item: MediaItem?) {
        if (closed || item == null || !active()) return
        runCatching {
            if (isPodcast(item)) {
                val settings = PiterfyPodcastStore.settings(PiterfyPodcastStore.keyFor(item))
                val params = settings.speed?.let { PlaybackParameters(PiterfyPodcastPlan.clamp(it), 1f) } ?: globalParams()
                if (player.playbackParameters != params) player.playbackParameters = params
                if (player.skipSilenceEnabled != settings.skipSilence) player.skipSilenceEnabled = settings.skipSilence
            } else {
                val params = globalParams()
                if (player.playbackParameters != params) player.playbackParameters = params
                if (player.skipSilenceEnabled) player.skipSilenceEnabled = false
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (closed) return
        currentItemInList = isPodcast(mediaItem) && PiterfyPodcastStore.contains(mediaItem?.mediaId)
        applyFor(mediaItem)
        PiterfyChapterHub.clear()
        skipper.onEpisode(mediaItem, isPodcast(mediaItem))   // rozdziały z serwera i przedziały do pominięcia
        seekBackTracker.onItem(mediaItem)                    // zapamiętany powrót po przewinięciu (też długie utwory i miksy)
        loopRunner.onEpisode(mediaItem)                      // pętla trybu nauki dotyczyła innego odcinka
        publishChapters(player.currentTracks)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (closed) return
        skipper.onPlayingChanged(isPlaying)
        seekBackTracker.onPlayingChanged(isPlaying)
        loopRunner.onPlayingChanged(isPlaying)
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (!closed) publishChapters(tracks)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (closed) return
        if (playbackState == Player.STATE_READY) publishChapters(player.currentTracks)
        if (playbackState == Player.STATE_ENDED) finished(player.currentMediaItem, queueEnded = true)
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (closed) return
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) skipper.onSeek()
        seekBackTracker.onDiscontinuity(oldPosition, newPosition, reason)
        loopRunner.onDiscontinuity(newPosition.positionMs, reason)
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) finished(oldPosition.mediaItem, queueEnded = false)
    }

    // ── rozdziały ──

    private fun publishChapters(tracks: Tracks) {
        val item = player.currentMediaItem
        if (!isPodcast(item)) return
        runCatching {
            val raw = ArrayList<PiterfyChapters.Raw>()
            for (group in tracks.groups) {
                for (i in 0 until group.length) {
                    val metadata = group.getTrackFormat(i).metadata ?: continue
                    for (j in 0 until metadata.length()) {
                        val entry = metadata.get(j)
                        if (entry is ChapterFrame) raw.add(PiterfyChapters.Raw(entry.startTimeMs.toLong(), entry.endTimeMs.toLong(), chapterTitle(entry)))
                    }
                }
            }
            val duration = player.duration.takeIf { it > 0 } ?: 0L
            val context = App.getContext()
            val chapters = PiterfyChapters.build(raw, duration) { n -> context.getString(R.string.podcast_chapter_fallback, n) }
            PiterfyChapterHub.set(item?.mediaId, chapters)
        }
    }

    private fun chapterTitle(frame: ChapterFrame): String? {
        for (k in 0 until frame.subFrameCount) {
            val sub = frame.getSubFrame(k)
            if (sub is TextInformationFrame && sub.id == "TIT2") return sub.values.firstOrNull()
        }
        return null
    }

    // ── „Do posłuchania” ──

    /** Odcinek się skończył: znika z listy, a na końcu kolejki gra następny z listy (tylko jeśli ten pochodził z listy). */
    private fun finished(item: MediaItem?, queueEnded: Boolean) {
        if (item == null || !isPodcast(item)) return
        val id = item.mediaId
        val result = PiterfyListenLater.finish(PiterfyPodcastStore.listenLater(), id, queueEnded, currentItemInList)
        if (PiterfyPodcastStore.contains(id)) PiterfyPodcastStore.remove(id)
        if (result.advance && active()) advance()
    }

    private fun advance() {
        val entries = PiterfyPodcastStore.listenLater().take(ADVANCE_BATCH)
        val children = entries.mapNotNull { PiterfyPodcastStore.childOf(it) }
        if (children.isEmpty()) return
        runCatching {
            player.setMediaItems(MappingUtil.mapMediaItems(children), 0, 0L)
            player.prepare()
            player.play()
        }
    }

    fun close() {
        closed = true
        loopRunner.close()
        skipper.close()
        seekBackTracker.close()
        if (instance === this) instance = null
        player.removeListener(this)
    }
}
