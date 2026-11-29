package com.eddyizm.tempus.service

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.eddyizm.tempus.util.PiterfySeekBackHub
import com.eddyizm.tempus.util.PiterfySeekBackPlan

/**
 * Piterfy: wykrywa przewinięcia użytkownika w długich odcinkach, utworach i miksach i zapamiętuje pozycję sprzed skoku
 * ([PiterfySeekBackPlan]). „Przewinięcie użytkownika” to każde `DISCONTINUITY_REASON_SEEK` w obrębie tego samego elementu, które nie
 * pochodzi od nas ([expectProgrammaticSeek]: skok z pomijania reklam i „Wróć”): pasek, skok o rozdział, tap w rozdział albo transkrypt,
 * a także słuchawki i powiadomienie, bo wszystkie kończą się wywołaniem seek na tym samym odtwarzaczu. Zwykłe odtwarzanie nie jest SEEK.
 * Wszystko dzieje się na wątku aplikacji odtwarzacza.
 */
@UnstableApi
class PiterfySeekBackTracker(
    private val player: ExoPlayer,
    private val active: () -> Boolean,
    /** Wołane przed „Wróć”: skok w środek przedziału reklamy nie ma jej pomijać. */
    private val suppressAds: (positionMs: Long) -> Unit = {},
) {
    private val handler = Handler(player.applicationLooper)
    private var episodeId: String? = null
    private var mark: PiterfySeekBackPlan.Mark? = null
    private var programmaticUntil = 0L
    private var playedMs = 0L
    private var lastTickAt = 0L
    private var running = false
    private var closed = false
    private val tick = Runnable { check() }

    /** Następne SEEK (przez [PROGRAMMATIC_WINDOW_MS]) pochodzi od nas, nie od użytkownika. */
    fun expectProgrammaticSeek() {
        programmaticUntil = SystemClock.elapsedRealtime() + PROGRAMMATIC_WINDOW_MS
    }

    /** Zmiana elementu: wczytujemy zapamiętany znacznik tego odcinka (np. po restarcie albo powrocie do odcinka). */
    fun onItem(item: MediaItem?) {
        if (closed) return
        val id = item?.mediaId?.takeIf { it.isNotEmpty() }
        episodeId = id
        playedMs = 0L
        mark = if (id != null && PiterfySeekBackHub.enabled()) PiterfySeekBackHub.stored(id) else null
        PiterfySeekBackHub.set(id, mark)
        if (player.isPlaying) start()
    }

    fun onPlayingChanged(playing: Boolean) {
        if (closed) return
        if (playing && mark != null) start() else stop()
    }

    fun onDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (closed || reason != Player.DISCONTINUITY_REASON_SEEK || !active()) return
        val id = new.mediaItem?.mediaId?.takeIf { it.isNotEmpty() } ?: return
        if (id != old.mediaItem?.mediaId) return                      // przejście do innego elementu, nie przewinięcie w obrębie jednego
        val now = SystemClock.elapsedRealtime()
        if (programmaticUntil > now) { programmaticUntil = 0L; return }  // nasz własny skok (pomijanie reklamy, „Wróć”)
        if (!PiterfySeekBackHub.enabled()) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val prev = if (id == episodeId) mark else PiterfySeekBackHub.stored(id)
        val next = PiterfySeekBackPlan.onUserSeek(prev, id, old.positionMs, new.positionMs, duration, now)
        if (next == prev) return
        publish(id, next)
        if (next != null) PiterfySeekBackHub.report(next, now)
    }

    /** „Wróć”: przewija do zapamiętanej pozycji i odwraca znacznik (kolejne „Do 45:10” wraca w drugą stronę). */
    fun seekBack(id: String) {
        if (closed || id != episodeId) return
        val current = mark ?: return
        val now = SystemClock.elapsedRealtime()
        suppressAds(current.fromMs)
        programmaticUntil = now + PROGRAMMATIC_WINDOW_MS
        player.seekTo(current.fromMs)
        publish(id, PiterfySeekBackPlan.swap(current, now))
    }

    private fun publish(id: String, next: PiterfySeekBackPlan.Mark?) {
        episodeId = id
        mark = next
        playedMs = 0L
        PiterfySeekBackHub.store(next, id)
        PiterfySeekBackHub.set(id, next)
        if (next != null && player.isPlaying) start()
    }

    private fun start() {
        if (running) return
        running = true
        lastTickAt = SystemClock.elapsedRealtime()
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, TICK_MS)
    }

    private fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    /** Liczy czas odtwarzania od nowej pozycji; po minucie podpowiedź znika. */
    private fun check() {
        if (!running || closed) return
        val now = SystemClock.elapsedRealtime()
        if (player.isPlaying && active()) playedMs += now - lastTickAt
        lastTickAt = now
        val id = episodeId
        if (id != null && mark != null && PiterfySeekBackPlan.shouldClear(playedMs)) {
            publish(id, null)
            stop()
            return
        }
        handler.postDelayed(tick, TICK_MS)
    }

    fun close() {
        closed = true
        stop()
    }

    private companion object {
        const val TICK_MS = 5_000L
        const val PROGRAMMATIC_WINDOW_MS = 1_500L
    }
}
