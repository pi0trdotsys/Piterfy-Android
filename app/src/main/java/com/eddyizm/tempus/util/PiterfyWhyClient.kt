package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.function.Consumer

/**
 * Piterfy: klient „Dlaczego to polecone?” — GET /piterfy-api/why/{id} (serwer Piterfy). Logowanie, tylko HTTPS i brak
 * przekierowań dzielimy z [PiterfyRadarClient] (tak samo jak [PiterfyPeaksClient]). Wszystko asynchroniczne i ciche przy błędzie:
 * gdy serwera nie ma, jest stary albo to nie jest odkrycie (404), [load] nie woła [Consumer] i odtwarzacz nic nie pokazuje.
 *
 * Pamięć: znalezione powody (ostatnie [CACHE_SIZE] utworów) i „nic” (404) — to drugie krócej ([MISS_TTL_MS]), żeby po
 * ściągnięciu utworu przez serwer powód się pojawił, ale żeby nie pytać o ten sam utwór przy każdym wejściu do odtwarzacza.
 */
object PiterfyWhyClient {
    private const val CACHE_SIZE = 60
    private const val MISS_TTL_MS = 10 * 60_000L
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val found = object : LinkedHashMap<String, PiterfyWhyModel.Why>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PiterfyWhyModel.Why>?) = size > CACHE_SIZE
    }
    private val missed = object : LinkedHashMap<String, Long>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > CACHE_SIZE
    }

    /** Uchwyt prośby: [cancel] blokuje wywołanie zwrotne (zmiana utworu). */
    class Request internal constructor() {
        @Volatile internal var cancelled = false
        fun cancel() { cancelled = true }
    }

    private fun key(id: String) = "${PiterfyLibrary.account()}|$id"

    @JvmStatic
    fun cached(songId: String): PiterfyWhyModel.Why? = synchronized(found) { found[key(songId)] }

    private fun recentlyMissed(songId: String): Boolean = synchronized(missed) {
        val at = missed[key(songId)] ?: return false
        System.currentTimeMillis() - at < MISS_TTL_MS
    }

    /** Po ocenie albo zmianie na serwerze: zapomnij odpowiedź (np. po 1★ powód i tak zniknie wraz z utworem). */
    @JvmStatic
    fun forget(songId: String) {
        synchronized(found) { found.remove(key(songId)) }
        synchronized(missed) { missed.remove(key(songId)) }
    }

    /**
     * Prosi o powód utworu [songId]; [done] dostaje go na głównym wątku (od razu, gdy jest w pamięci) tylko dla konta, które
     * o niego prosiło, i tylko jeśli prośba nie została anulowana. Brak powodu to brak wywołania.
     */
    @JvmStatic
    fun load(songId: String, done: Consumer<PiterfyWhyModel.Why>): Request {
        val request = Request()
        if (songId.isEmpty()) return request
        cached(songId)?.let { done.accept(it); return request }
        if (recentlyMissed(songId)) return request
        val identity = PiterfyLibrary.account()
        val origin = PiterfyRadarClient.origin() ?: return request
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        val encoded = android.net.Uri.encode(songId)
        io.execute {
            if (request.cancelled) return@execute
            val outcome = try {
                val (code, body) = PiterfyRadarClient.call(origin, identity, user, password) {
                    it.url("$origin/piterfy-api/why/$encoded").get()
                }
                PiterfyWhyModel.parse(code, body)
            } catch (_: Exception) { return@execute }   // błąd sieci: bez zapamiętywania „nic”, spróbujemy przy następnym wejściu
            when (outcome) {
                is PiterfyWhyModel.Outcome.Ready -> {
                    synchronized(found) { found[key(songId)] = outcome.why }
                    main.post {
                        if (!request.cancelled && PiterfyLibrary.account() == identity) done.accept(outcome.why)
                    }
                }
                PiterfyWhyModel.Outcome.Missing -> synchronized(missed) { missed[key(songId)] = System.currentTimeMillis() }
            }
        }
        return request
    }
}
