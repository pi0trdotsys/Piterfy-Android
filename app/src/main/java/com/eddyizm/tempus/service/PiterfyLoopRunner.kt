package com.eddyizm.tempus.service

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.eddyizm.tempus.util.PiterfyLoopHub
import com.eddyizm.tempus.util.PiterfyLoopPlan

/**
 * Piterfy: wykonawca pętli A–B w podcastach po stronie usługi mediów (tryb nauki). Decyzje o tym, KIEDY wrócić na początek i kiedy
 * pętla się kończy, są w [PiterfyLoopPlan] (testowane); tu jest klej: zegar, odtwarzacz, stan dla interfejsu ([PiterfyLoopHub]).
 * Pętla kończy się sama, gdy: użytkownik przewinie poza nią, zmieni się odcinek, minie [PiterfyLoopPlan.Loop.maxRepeats] powtórzeń
 * (wtedy odtwarzanie się zatrzymuje) albo ktoś ją zatrzyma. Pauza wstrzymuje zegar, ale pętla zostaje.
 * Wszystko dzieje się na wątku aplikacji odtwarzacza.
 */
@UnstableApi
class PiterfyLoopRunner(
    private val player: ExoPlayer,
    private val active: () -> Boolean,
    /** Wołane tuż przed każdym naszym przewinięciem, żeby inne mechanizmy (podpowiedź powrotu) nie brały go za ruch użytkownika. */
    private val onProgrammaticSeek: () -> Unit = {},
) {
    private val handler = Handler(player.applicationLooper)
    private var loop: PiterfyLoopPlan.Loop? = null
    private var programmaticUntil = 0L
    private var closed = false
    private val tick = Runnable { check() }

    /** Zaczyna pętlę [value]: przewija na jej początek i gra (także z pauzy). */
    fun start(value: PiterfyLoopPlan.Loop) {
        if (closed || !active()) return
        if (player.currentMediaItem?.mediaId != value.episodeId) return
        handler.removeCallbacks(tick)
        loop = value
        PiterfyLoopHub.set(value)
        seekTo(value.startMs)
        if (!player.playWhenReady) player.playWhenReady = true
        schedule(0L)
    }

    /** Zatrzymuje pętlę; odtwarzanie toczy się dalej od bieżącego miejsca. */
    fun stop() {
        handler.removeCallbacks(tick)
        if (loop != null) { loop = null; PiterfyLoopHub.set(null) }
    }

    /** Zmiana odcinka: pętla dotyczyła innego. */
    fun onEpisode(item: MediaItem?) {
        if (closed) return
        val current = loop ?: return
        if (item?.mediaId != current.episodeId) stop()
    }

    fun onPlayingChanged(playing: Boolean) {
        if (closed || loop == null) return
        handler.removeCallbacks(tick)
        if (playing) schedule(0L)
    }

    /** Przewinięcie: nasze własne ignorujemy, a przewinięcie użytkownika poza pętlę kończy ją. */
    fun onDiscontinuity(newPositionMs: Long, reason: Int) {
        val current = loop ?: return
        if (closed || reason != Player.DISCONTINUITY_REASON_SEEK) return
        if (programmaticUntil > SystemClock.elapsedRealtime()) return
        if (PiterfyLoopPlan.afterUserSeek(current, newPositionMs) == null) stop()
    }

    private fun seekTo(positionMs: Long) {
        onProgrammaticSeek()
        programmaticUntil = SystemClock.elapsedRealtime() + PROGRAMMATIC_WINDOW_MS
        player.seekTo(positionMs)
    }

    private fun schedule(delayMs: Long) {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, delayMs)
    }

    private fun check() {
        if (closed) return
        var current = loop ?: return
        if (!active()) { schedule(IDLE_MS); return }
        if (!player.isPlaying) return                                  // pauza: zegar ruszy z onPlayingChanged
        when (val decision = PiterfyLoopPlan.decide(current, player.currentPosition, player.playbackParameters.speed)) {
            is PiterfyLoopPlan.Decision.Wait -> schedule(decision.delayMs)
            PiterfyLoopPlan.Decision.Restart -> {
                if (PiterfyLoopPlan.finished(current)) {                // np. „Odtwórz zdanie”: raz i koniec
                    stop()
                    player.pause()
                    return
                }
                current = PiterfyLoopPlan.restarted(current)
                loop = current
                PiterfyLoopHub.set(current)
                seekTo(current.startMs)
                schedule(MIN_RESTART_MS)
            }
        }
    }

    fun close() {
        closed = true
        stop()
    }

    private companion object {
        const val PROGRAMMATIC_WINDOW_MS = 1_500L
        const val IDLE_MS = 1_000L
        /** Po powrocie na początek dajemy odtwarzaczowi chwilę, zanim znów sprawdzimy pozycję. */
        const val MIN_RESTART_MS = 120L
    }
}
