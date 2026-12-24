package com.eddyizm.tempus.service

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import com.eddyizm.tempus.util.PiterfyAutoCache
import com.eddyizm.tempus.util.PiterfyAutoLight
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

private typealias Page = LibraryResult<ImmutableList<MediaItem>>

/**
 * Piterfy: wczytywanie list dla Android Auto przez pamięć [PiterfyAutoCache]. Świeża lista wraca od razu; równoległe prośby o tę samą listę
 * (kolejne strony) dzielą jedno zapytanie; przy błędzie albo zbyt długim czekaniu wraca starsza lista, jeżeli jest.
 */
@UnstableApi
class PiterfyAutoLoader(
    now: () -> Long = { SystemClock.elapsedRealtime() },
    private val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "piterfy-auto-timer").apply { isDaemon = true }
    },
) {
    private val cache = PiterfyAutoCache<Page>(now = now)
    private val running = HashMap<String, ListenableFuture<Page>>()

    fun load(key: String, freshMs: Long, fetch: () -> ListenableFuture<Page>): ListenableFuture<Page> {
        cache.get(key, freshMs)?.let { return Futures.immediateFuture(it) }
        val stale = cache.get(key, PiterfyAutoLight.STALE_MS)
        val request = synchronized(running) { running[key] } ?: start(key, fetch)
        val wait = if (stale != null) PiterfyAutoLight.WAIT_WITH_STALE_MS else PiterfyAutoLight.WAIT_MS
        // limit czekania nie przerywa zapytania: spóźniona odpowiedź i tak trafi do pamięci na następny raz
        val limited = Futures.withTimeout(Futures.nonCancellationPropagating(request), wait, TimeUnit.MILLISECONDS, timer)
        if (stale == null) return limited
        val safe = Futures.catching(limited, Throwable::class.java, { t ->
            Log.w(TAG, "showing a stored list for $key", t)
            stale
        }, MoreExecutors.directExecutor())
        return Futures.transform(safe, { if (it.resultCode == LibraryResult.RESULT_SUCCESS) it else stale }, MoreExecutors.directExecutor())
    }

    /** Lista się zmieniła: następna prośba wczyta ją od nowa, a odpowiedź na wcześniejsze zapytanie nie wróci już do pamięci. */
    fun forget(key: String) {
        synchronized(running) { running.remove(key) }
        cache.remove(key)
    }

    private fun start(key: String, fetch: () -> ListenableFuture<Page>): ListenableFuture<Page> {
        val request = runCatching(fetch).getOrElse { return Futures.immediateFailedFuture(it) }
        synchronized(running) { running[key] = request }
        request.addListener({
            val current = synchronized(running) { (running[key] === request).also { if (it) running.remove(key) } }
            val result = runCatching { Futures.getDone(request) }.getOrNull()
            if (current && result != null && result.resultCode == LibraryResult.RESULT_SUCCESS) cache.put(key, result)
        }, MoreExecutors.directExecutor())
        return request
    }

    private companion object {
        const val TAG = "PiterfyAutoLoader"
    }
}
