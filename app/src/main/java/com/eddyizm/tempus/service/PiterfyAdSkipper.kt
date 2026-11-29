package com.eddyizm.tempus.service

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyAdSkipHub
import com.eddyizm.tempus.util.PiterfyAdSkipPlan
import com.eddyizm.tempus.util.PiterfyAdSkipPrefs
import com.eddyizm.tempus.util.PiterfyChapterHub
import com.eddyizm.tempus.util.PiterfyChapters
import com.eddyizm.tempus.util.PiterfyMarkersClient
import com.eddyizm.tempus.util.PiterfyPodcastStore

/**
 * Piterfy: wykonawca pomijania reklam w podcastach po stronie usługi mediów. Przy starcie odcinka prosi serwer o rozdziały i
 * przedziały do pominięcia ([PiterfyMarkersClient]), a gdy odcinek gra, co ok. pół sekundy (dokładniej tuż przed reklamą) pyta
 * [PiterfyAdSkipPlan.decide], czy trzeba przeskoczyć. Decyzje o tym, KIEDY skakać, są w planie (testowane); tu jest tylko klej:
 * zegar, odtwarzacz, zdarzenie dla paska „Cofnij” i obsługa samego „Cofnij”.
 * Wszystko dzieje się na wątku aplikacji odtwarzacza.
 */
@UnstableApi
class PiterfyAdSkipper(
    private val player: ExoPlayer,
    private val active: () -> Boolean,
    /** Wołane tuż przed każdym naszym przewinięciem, żeby podpowiedź powrotu po przewinięciu nie brała go za ruch użytkownika. */
    private val onProgrammaticSeek: () -> Unit = {},
) {
    private val handler = Handler(player.applicationLooper)
    private val state = PiterfyAdSkipPlan.State()
    private var episodeId: String? = null
    private var showKey: String? = null
    private val skippedLengths = HashMap<Long, Long>()
    private var request: PiterfyMarkersClient.Request? = null
    private var running = false
    private var lastTickAt = 0L
    private var closed = false

    private var cachedFor: List<PiterfyAdSkipPlan.Segment>? = null
    private var cachedSettings: PiterfyAdSkipPlan.Settings? = null
    private var cachedDuration = -1L
    private var cachedEligible: List<PiterfyAdSkipPlan.Segment> = emptyList()

    private val tick = Runnable { check() }

    /** Zmiana odcinka: zaczynamy od zera i prosimy serwer o znaczniki (dla muzyki i radia nic). */
    fun onEpisode(item: MediaItem?, podcast: Boolean) {
        if (closed) return
        stop()
        request?.cancel()
        request = null
        state.reset()
        skippedLengths.clear()
        PiterfyAdSkipHub.clear()
        val id = if (podcast) item?.mediaId?.takeIf { it.isNotEmpty() } else null
        episodeId = id
        showKey = if (id != null) PiterfyPodcastStore.keyFor(item) else null
        if (id == null) return
        request = PiterfyMarkersClient.load(
            id,
            { raw ->
                if (episodeId == id) {
                    val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
                    val context = App.getContext()
                    val chapters = PiterfyChapters.build(raw, duration) { n -> context.getString(R.string.podcast_chapter_fallback, n) }
                    PiterfyChapterHub.setServer(id, chapters)
                }
            },
            { status, segments -> if (episodeId == id) PiterfyAdSkipHub.set(id, status, segments) },
        )
        if (player.isPlaying) start()
    }

    fun onPlayingChanged(playing: Boolean) {
        if (closed) return
        if (playing && episodeId != null) start() else { stop(); state.forgetPosition() }
    }

    /** Przewinięcie (ręczne albo z naszego skoku): następna kontrola nie zna poprzedniej pozycji. */
    fun onSeek() {
        if (!closed) { state.forgetPosition(); lastTickAt = 0L }
    }

    /**
     * „Cofnij” po pominięciu: wracamy na początek przedziału i nie pomijamy go więcej w tym odcinku.
     * Ignorowane, gdy gra już inny odcinek.
     */
    fun undo(id: String, segmentStartMs: Long) {
        if (closed || id != episodeId) return
        state.decline(segmentStartMs)
        skippedLengths.remove(segmentStartMs)?.let { PiterfyAdSkipPrefs.addSkippedMs(-it) }   // licznik „Pominięto łącznie” nie liczy cofniętych
        onProgrammaticSeek()
        player.seekTo(segmentStartMs)
        state.forgetPosition()
        lastTickAt = 0L
    }

    /**
     * Powrót do zapamiętanej pozycji („Wróć” po przewinięciu): jeśli ląduje w przedziale do pominięcia, nie pomijamy go w tym skoku
     * (to była decyzja użytkownika), więc odrzucamy go jak po „Cofnij”.
     */
    fun suppressAt(positionMs: Long, durationMs: Long) {
        if (closed) return
        val id = episodeId ?: return
        for (segment in eligible(id, durationMs)) if (positionMs >= segment.startMs && positionMs < segment.endMs) state.decline(segment.startMs)
        state.forgetPosition()
        lastTickAt = 0L
    }

    private fun start() {
        if (running) return
        running = true
        lastTickAt = 0L
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private fun eligible(id: String, duration: Long): List<PiterfyAdSkipPlan.Segment> {
        val raw = PiterfyAdSkipHub.segmentsFor(id)
        val settings = PiterfyAdSkipPrefs.settings(showKey)
        if (raw != cachedFor || settings != cachedSettings || duration != cachedDuration) {
            cachedFor = raw
            cachedSettings = settings
            cachedDuration = duration
            cachedEligible = PiterfyAdSkipPlan.eligible(raw, settings, duration)
        }
        return cachedEligible
    }

    private fun check() {
        if (!running || closed) return
        val id = episodeId ?: return
        if (!active()) { handler.postDelayed(tick, REGULAR_MS); return }
        val now = SystemClock.elapsedRealtime()
        val elapsed = if (lastTickAt == 0L) 0L else now - lastTickAt
        lastTickAt = now
        val position = player.currentPosition
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val speed = player.playbackParameters.speed
        val segments = eligible(id, duration)
        val decision = PiterfyAdSkipPlan.decide(segments, state, position, player.isPlaying, speed, elapsed, duration)
        if (decision is PiterfyAdSkipPlan.Decision.Skip) {
            onProgrammaticSeek()
            player.seekTo(decision.toMs)
            state.forgetPosition()
            lastTickAt = 0L
            skippedLengths[decision.segment.startMs] = decision.skippedMs
            PiterfyAdSkipPrefs.addSkippedMs(decision.skippedMs)
            PiterfyAdSkipHub.report(id, decision.segment.startMs, decision.skippedMs, decision.segment.kind, now)
            handler.postDelayed(tick, REGULAR_MS)
            return
        }
        handler.postDelayed(tick, PiterfyAdSkipPlan.nextCheckDelayMs(segments, position, speed, REGULAR_MS))
    }

    fun close() {
        closed = true
        stop()
        request?.cancel()
        request = null
    }

    private companion object {
        const val REGULAR_MS = 500L
    }
}
