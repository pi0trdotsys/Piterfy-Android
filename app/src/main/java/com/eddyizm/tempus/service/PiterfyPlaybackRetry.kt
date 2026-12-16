package com.eddyizm.tempus.service

import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.eddyizm.tempus.util.PiterfyPlaybackRetryPlan
import com.eddyizm.tempus.util.PiterfyPlaybackRetryPlan.Action
import com.eddyizm.tempus.util.PiterfyPlaybackRetryPlan.Resume

/**
 * Piterfy: ponawianie odtwarzania po przejściowym błędzie sieci (zob. [PiterfyPlaybackRetryPlan]). Cienka nakładka na plan:
 * trzyma zegar, jeden oczekujący timer i miejsce, do którego wracamy. Wszystko na głównym wątku ([handler]); sygnał „sieć wróciła”
 * trafia tu przez [onNetworkAvailable] z istniejącego callbacku serwisu, więc nie rejestrujemy drugiego.
 *
 * Nie ponawia, gdy plan mówi „poddaj się” (błąd trwały, pauza, limit prób): wtedy [onError] zwraca false, a serwis robi to, co robił
 * dotąd (pasek z błędem, ewentualny przeskok). Seria błędów starsza niż [FRESH_AFTER_MS] od ostatniej próby liczy się od nowa, więc
 * licznik nie rośnie przez całe godziny słuchania, a utwór, który pada co sekundę po krótkim graniu, i tak się poddaje po limicie.
 */
class PiterfyPlaybackRetry(
    private val player: ExoPlayer,
    private val handler: Handler,
    private val networkAvailable: () -> Boolean,
    private val onGiveUp: (PlaybackException) -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private var attempt = 0
    private var lastAttemptAt = 0L
    private var waitingSince = 0L
    private var saved: Resume? = null
    private var lastError: PlaybackException? = null
    private var pending: Runnable? = null

    /** true, gdy zaplanowaliśmy ponowienie (albo czekamy na sieć) i serwis nie ma nic więcej robić z tym błędem. */
    @OptIn(markerClass = [UnstableApi::class])
    fun onError(error: PlaybackException): Boolean {
        val now = clock()
        if (lastAttemptAt != 0L && now - lastAttemptAt > FRESH_AFTER_MS && waitingSince == 0L) attempt = 0
        val http = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val waited = if (waitingSince == 0L) 0L else now - waitingSince
        val action = PiterfyPlaybackRetryPlan.decide(
            PiterfyPlaybackRetryPlan.classify(error.errorCode, http), attempt, player.playWhenReady, networkAvailable(), waited,
        )
        cancelTimer()
        return when (action) {
            is Action.RetryIn -> {
                waitingSince = 0L
                remember(error)
                schedule(action.delayMs) { retry() }
                true
            }
            is Action.WaitForNetwork -> {
                if (waitingSince == 0L) waitingSince = now
                remember(error)
                schedule(action.pollMs) { poll() }
                true
            }
            Action.GiveUp -> {
                reset()
                false
            }
        }
    }

    /** Z callbacku sieci serwisu: jeśli coś czeka na ponowienie (odstęp albo brak sieci), robimy je od razu. */
    fun onNetworkAvailable() {
        if (pending == null) return
        cancelTimer()
        retry()
    }

    /** Użytkownik spauzował, wybrał inny utwór albo serwis się zamyka: nic nie ma się wznowić samo. */
    fun cancel() = reset()

    /** Granie ruszyło: oczekujący timer jest zbędny (licznik prób zostaje, patrz [FRESH_AFTER_MS]). */
    fun onPlaying() {
        cancelTimer()
        waitingSince = 0L
    }

    private fun remember(error: PlaybackException) {
        lastError = error
        saved = Resume(player.currentMediaItem?.mediaId, player.currentPosition, player.isCurrentMediaItemLive)
    }

    private fun poll() {
        pending = null
        if (networkAvailable()) { retry(); return }
        val error = lastError
        val waited = if (waitingSince == 0L) 0L else clock() - waitingSince
        val action = PiterfyPlaybackRetryPlan.decide(PiterfyPlaybackRetryPlan.Kind.TRANSIENT, attempt, player.playWhenReady, false, waited)
        if (action is Action.WaitForNetwork) {
            schedule(action.pollMs) { poll() }
        } else {
            reset()
            if (error != null) onGiveUp(error)
        }
    }

    private fun retry() {
        pending = null
        val resume = saved ?: return
        val stillFailed = player.playerError != null
        if (!PiterfyPlaybackRetryPlan.canResume(resume, player.currentMediaItem?.mediaId, player.playWhenReady, stillFailed)) {
            reset()
            return
        }
        attempt++
        lastAttemptAt = clock()
        waitingSince = 0L
        PiterfyPlaybackRetryPlan.seekTarget(resume)?.let { player.seekTo(player.currentMediaItemIndex, it) }
        player.prepare()
    }

    private fun schedule(delayMs: Long, block: () -> Unit) {
        val task = Runnable { block() }
        pending = task
        handler.postDelayed(task, delayMs)
    }

    private fun cancelTimer() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }

    private fun reset() {
        cancelTimer()
        attempt = 0
        lastAttemptAt = 0L
        waitingSince = 0L
        saved = null
        lastError = null
    }

    companion object {
        /** Po tylu ms od ostatniej próby nowy błąd to nowa seria (licznik od zera). */
        const val FRESH_AFTER_MS = 60_000L   // dłużej niż przekroczenie czasu połączenia, więc nieudana próba nie zeruje licznika
    }
}
