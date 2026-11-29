package com.eddyizm.tempus.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import com.eddyizm.tempus.App
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.Executors
import java.util.function.Consumer

/**
 * Piterfy: klient cech DJ (tempo, tonacja, energia) — POST /piterfy-api/features z listą id (serwer Piterfy). Logowanie, tylko HTTPS
 * i brak przekierowań dzielimy z [PiterfyRadarClient]. Cechy są pamiętane w pamięci (ostatnie [CACHE_SIZE] utworów na konto);
 * id oznaczone przez serwer jako „pending” pytamy ponownie z rosnącym opóźnieniem ([PiterfyDjModel.retryDelayMs]), a błędy są ciche
 * (brak cech to dotychczasowe zachowanie). Nic tu nie blokuje odtwarzania: wszystko idzie przez jeden wątek w tle.
 */
object PiterfyDjFeatures {
    private const val CACHE_SIZE = 500
    private const val FAILURE_COOLDOWN_MS = 600_000L
    private const val AHEAD = 10
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val json = "application/json; charset=utf-8".toMediaType()

    private val cache = object : LinkedHashMap<String, PiterfyDjModel.Features>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PiterfyDjModel.Features>?) = size > CACHE_SIZE
    }

    /** Ledger próśb: id → kiedy najwcześniej pytać znowu (po błędzie albo „pending”) i która to próba. */
    private class Ledger(var nextAt: Long, var attempt: Int)
    private val ledger = HashMap<String, Ledger>()
    private val listeners = HashMap<String, MutableList<Consumer<PiterfyDjModel.Features>>>()

    private fun key(id: String) = "${PiterfyLibrary.account()}|$id"

    private fun prefs() = App.getContext().getSharedPreferences("piterfy_playback", Context.MODE_PRIVATE)

    /** Przejścia z analizą tempa i tonacji (domyślnie włączone). */
    @JvmStatic fun transitionsEnabled(): Boolean = prefs().getBoolean("dj_transitions_enabled", true)
    /** Rekomendacje i „Po energii” biorą pod uwagę płynność energii (domyślnie włączone). */
    @JvmStatic fun energyEnabled(): Boolean = prefs().getBoolean("dj_energy_enabled", true)
    /** Tryb fali: energia kolejnych utworów faluje w górę i w dół (domyślnie wyłączony). */
    @JvmStatic fun waveEnabled(): Boolean = prefs().getBoolean("dj_energy_wave", false)

    /** Cechy z pamięci, jeśli już je mamy. */
    @JvmStatic
    fun cached(songId: String?): PiterfyDjModel.Features? =
        if (songId.isNullOrEmpty()) null else synchronized(cache) { cache[key(songId)] }

    /** Uchwyt oczekiwania na cechy: [cancel] wyłącza wywołanie zwrotne. */
    class Watch internal constructor(private val id: String, private val listener: Consumer<PiterfyDjModel.Features>) {
        fun cancel() { synchronized(listeners) { listeners[id]?.remove(listener) } }
    }

    /**
     * Wywołuje [done] na głównym wątku, gdy cechy utworu są znane (od razu, jeśli już są w pamięci), i prosi serwer o nie, jeśli
     * ich brakuje. Gdy serwer ich nie ma, [done] nie jest wołane (podpis w odtwarzaczu po prostu się nie pojawia).
     */
    @JvmStatic
    fun whenReady(songId: String, done: Consumer<PiterfyDjModel.Features>): Watch {
        val key = key(songId)
        val watch = Watch(key, done)
        cached(songId)?.let { done.accept(it); return watch }
        synchronized(listeners) { listeners.getOrPut(key) { ArrayList() }.add(done) }
        prefetch(listOf(songId))
        return watch
    }

    /** Prosi o cechy utworów, których jeszcze nie mamy (po jednej paczce na wywołanie, w tle). */
    @JvmStatic
    fun prefetch(ids: Collection<String>) {
        val origin = PiterfyRadarClient.origin() ?: return
        val now = SystemClock.elapsedRealtime()
        val wanted = ArrayList<String>()
        synchronized(cache) {
            for (id in ids) {
                if (id.isEmpty() || id.startsWith("local_piterfy_") || wanted.size >= PiterfyDjModel.MAX_IDS) continue
                val k = key(id)
                if (cache.containsKey(k)) continue
                val entry = synchronized(ledger) { ledger[k] }
                if (entry != null && entry.nextAt > now) continue
                if (!wanted.contains(id)) wanted.add(id)
            }
        }
        if (wanted.isEmpty()) return
        val identity = PiterfyLibrary.account()
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        // zarezerwuj od razu, żeby kolejne wywołania nie wysyłały tego samego drugi raz, zanim przyjdzie odpowiedź
        synchronized(ledger) { wanted.forEach { ledger.getOrPut(key(it)) { Ledger(0, 0) }.nextAt = now + 30_000L } }
        io.execute {
            val batch = try {
                val (code, body) = PiterfyRadarClient.call(origin, identity, user, password) {
                    it.url("$origin/piterfy-api/features").post(PiterfyDjModel.requestBody(wanted).toRequestBody(json))
                }
                PiterfyDjModel.parseBatch(code, body)
            } catch (_: Exception) { null }
            if (PiterfyLibrary.account() != identity) return@execute
            applyBatch(wanted, batch, identity)
        }
    }

    /** Wynik paczki: zapis cech, odpalenie czekających, ponowienia dla „pending”, cooldown po błędzie. */
    private fun applyBatch(asked: List<String>, batch: PiterfyDjModel.Batch?, identity: String) {
        val now = SystemClock.elapsedRealtime()
        if (batch == null) {
            synchronized(ledger) { asked.forEach { ledger.getOrPut("$identity|$it") { Ledger(0, 0) }.nextAt = now + FAILURE_COOLDOWN_MS } }
            return
        }
        val ready = ArrayList<Pair<String, PiterfyDjModel.Features>>()
        val retry = ArrayList<String>()
        var retryDelay = Long.MAX_VALUE
        synchronized(cache) {
            for ((id, features) in batch.features) { cache["$identity|$id"] = features; ready.add(id to features) }
        }
        synchronized(ledger) {
            for (id in asked) {
                val k = "$identity|$id"
                if (batch.features.containsKey(id)) { ledger.remove(k); continue }
                val entry = ledger.getOrPut(k) { Ledger(0, 0) }
                if (id in batch.pending) {
                    val delay = PiterfyDjModel.retryDelayMs(entry.attempt)
                    entry.attempt += 1
                    if (delay == null) { entry.nextAt = now + FAILURE_COOLDOWN_MS; continue }
                    entry.nextAt = now + delay
                    retry.add(id); retryDelay = minOf(retryDelay, delay)
                } else {
                    entry.nextAt = now + FAILURE_COOLDOWN_MS   // serwer ich nie zna (brak pliku itp.)
                }
            }
        }
        if (ready.isNotEmpty()) main.post {
            ready.forEach { (id, features) ->
                val waiting = synchronized(listeners) { listeners.remove("$identity|$id") }
                waiting?.forEach { runCatching { it.accept(features) } }
            }
        }
        if (retry.isNotEmpty()) main.postDelayed({ if (PiterfyLibrary.account() == identity) prefetch(retry) }, retryDelay + 500L)
    }

    /** Cechy bieżącego utworu i najbliższych [AHEAD] w kolejce — wołane przy każdej zmianie utworu. */
    @JvmStatic
    fun prefetchAround(player: Player) {
        runCatching {
            val ids = ArrayList<String>()
            val current = player.currentMediaItemIndex
            val count = player.mediaItemCount
            if (current < 0 || count == 0) return
            var i = current
            while (i < count && ids.size <= AHEAD) { ids.add(player.getMediaItemAt(i).mediaId); i++ }
            prefetch(ids)
        }
    }
}
