package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * Piterfy: klient tłumaczenia transkrypcji — `GET /piterfy-api/transcript/{id}/translate?lang=pl` (logowanie, tylko HTTPS i brak
 * przekierowań dzielimy z [PiterfyRadarClient], tak jak [PiterfyTranscriptClient]). Jedno wywołanie = jedna odpowiedź; ponawianie, gdy
 * tłumaczenie jeszcze się robi, planuje widok ([PiterfyTranscriptReader.pollDelayMs]). Gotowe tłumaczenia trzymamy w pamięci
 * (kilka ostatnich odcinków), a serwer i tak zapamiętuje je na dysku.
 */
object PiterfyTranscriptTranslateClient {
    private const val MEMORY_SIZE = 6

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LinkedHashMap<String, PiterfyTranscriptTranslate.Result.Ready>(MEMORY_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PiterfyTranscriptTranslate.Result.Ready>?) = size > MEMORY_SIZE
    }

    private fun key(id: String) = "${PiterfyLibrary.account()}|$id|${PiterfyTranscriptTranslate.TARGET}"

    /** Gotowe tłumaczenie z pamięci (bez sieci); null, gdy go tam nie ma. */
    @JvmStatic
    fun cached(songId: String): PiterfyTranscriptTranslate.Result.Ready? = synchronized(memory) { memory[key(songId)] }

    /**
     * Pyta serwer o tłumaczenie odcinka [songId]; [done] dostaje wynik na głównym wątku (od razu, gdy gotowe tłumaczenie jest w pamięci),
     * tylko dla konta, które pytało, i tylko jeśli prośba nie została anulowana.
     */
    @JvmStatic
    fun load(songId: String, done: (PiterfyTranscriptTranslate.Result) -> Unit): PiterfyTranscriptClient.Request {
        val request = PiterfyTranscriptClient.Request()
        if (songId.isEmpty()) { done(PiterfyTranscriptTranslate.Result.Unavailable); return request }
        cached(songId)?.let { done(it); return request }
        val identity = PiterfyLibrary.account()
        val origin = PiterfyRadarClient.origin()
        if (origin == null) { done(PiterfyTranscriptTranslate.Result.Unavailable); return request }
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        val encoded = android.net.Uri.encode(songId)
        io.execute {
            if (request.cancelled) return@execute
            val result: PiterfyTranscriptTranslate.Result = try {
                val (code, body) = PiterfyRadarClient.call(origin, identity, user, password) {
                    it.url("$origin/piterfy-api/transcript/$encoded/translate?lang=${PiterfyTranscriptTranslate.TARGET}").get()
                }
                PiterfyTranscriptTranslate.parse(code, body)
            } catch (e: Exception) { PiterfyTranscriptTranslate.Result.Failed(null, e) }
            if (result is PiterfyTranscriptTranslate.Result.Ready) synchronized(memory) { memory[key(songId)] = result }
            main.post { if (!request.cancelled && PiterfyLibrary.account() == identity) done(result) }
        }
        return request
    }
}
