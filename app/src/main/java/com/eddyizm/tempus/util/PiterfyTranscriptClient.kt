package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import com.eddyizm.tempus.App
import java.io.File
import java.util.concurrent.Executors

/**
 * Piterfy: klient transkrypcji podcastów — `GET /piterfy-api/transcript/{id}` i `GET /piterfy-api/transcript/search?q=…`
 * (serwer Piterfy). Logowanie, tylko HTTPS i brak przekierowań dzielimy z [PiterfyRadarClient] (tak jak [PiterfyWhyClient]).
 * Wszystko asynchroniczne i ciche przy błędzie: gdy serwera nie ma, jest stary albo odcinek nie ma transkrypcji, [load] woła tylko
 * `onNone`, a odtwarzacz zostaje przy zwykłym widoku tekstu.
 *
 * Pamięć: kilka ostatnich transkrypcji w RAM (są duże, więc tylko [MEMORY_SIZE]) i plik na dysku w pamięci podręcznej aplikacji
 * ([DISK_FILES] najnowszych), żeby transkrypcję dało się czytać bez sieci i żeby nie pobierać jej przy każdym wejściu do odtwarzacza.
 * Transkrypcja odcinka się nie zmienia, więc plik nie wygasa. Brak transkrypcji (404) pamiętamy [MISS_TTL_MS], bo serwer może ją
 * dociągnąć później; 202 („jeszcze liczę”) ponawiamy raz po [PENDING_RETRY_MS].
 */
object PiterfyTranscriptClient {
    private const val MEMORY_SIZE = 6
    private const val DISK_FILES = 40
    private const val MISS_CACHE = 60
    private const val MISS_TTL_MS = 10 * 60_000L
    private const val PENDING_RETRY_MS = 20_000L
    private const val DIR = "piterfy-transcripts"

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LinkedHashMap<String, PiterfyTranscriptModel.Transcript>(MEMORY_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PiterfyTranscriptModel.Transcript>?) = size > MEMORY_SIZE
    }
    private val missed = object : LinkedHashMap<String, Long>(MISS_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > MISS_CACHE
    }

    /** Uchwyt prośby: [cancel] blokuje wywołania zwrotne (zmiana odcinka, zamknięcie widoku). */
    class Request internal constructor() {
        @Volatile internal var cancelled = false
        fun cancel() { cancelled = true }
    }

    private fun key(id: String) = "${PiterfyLibrary.account()}|$id"

    private fun dir(): File = File(App.getContext().cacheDir, DIR).apply { mkdirs() }

    /** Transkrypcja z pamięci (bez sieci i dysku); null, gdy jej tam nie ma. */
    @JvmStatic
    fun cached(songId: String): PiterfyTranscriptModel.Transcript? = synchronized(memory) { memory[key(songId)] }

    private fun remember(songId: String, transcript: PiterfyTranscriptModel.Transcript) {
        synchronized(memory) { memory[key(songId)] = transcript }
    }

    private fun recentlyMissed(songId: String): Boolean = synchronized(missed) {
        val at = missed[key(songId)] ?: return false
        System.currentTimeMillis() - at < MISS_TTL_MS
    }

    /** Wyrzuca z pamięci i z dysku to, czego już nie potrzeba (np. po usunięciu odcinka). */
    @JvmStatic
    fun forget(songId: String) {
        synchronized(memory) { memory.remove(key(songId)) }
        synchronized(missed) { missed.remove(key(songId)) }
        runCatching { File(dir(), PiterfyTranscriptModel.cacheName(PiterfyLibrary.account(), songId)).delete() }
    }

    private fun diskFile(songId: String) = File(dir(), PiterfyTranscriptModel.cacheName(PiterfyLibrary.account(), songId))

    private fun readDisk(songId: String): PiterfyTranscriptModel.Transcript? = runCatching {
        val file = diskFile(songId)
        if (!file.isFile) return null
        val outcome = PiterfyTranscriptModel.parse(200, file.readText(Charsets.UTF_8))
        if (outcome is PiterfyTranscriptModel.Outcome.Ready) outcome.transcript else { file.delete(); null }
    }.getOrNull()

    private fun writeDisk(songId: String, body: String) {
        runCatching {
            val folder = dir()
            diskFile(songId).writeText(body, Charsets.UTF_8)
            val files = folder.listFiles()?.filter { it.isFile }?.associate { it.name to it.lastModified() }.orEmpty()
            for (name in PiterfyTranscriptModel.evict(files, DISK_FILES)) File(folder, name).delete()
        }
    }

    /**
     * Prosi o transkrypcję odcinka [songId]. [onReady] dostaje ją na głównym wątku (od razu, gdy jest w pamięci), [onNone], gdy
     * odcinek jej nie ma albo nie da się jej pobrać; oba tylko dla konta, które pytało, i tylko jeśli prośba nie została anulowana.
     */
    @JvmStatic
    fun load(songId: String, onReady: (PiterfyTranscriptModel.Transcript) -> Unit, onNone: () -> Unit): Request {
        val request = Request()
        if (songId.isEmpty()) { onNone(); return request }
        cached(songId)?.let { onReady(it); return request }
        val identity = PiterfyLibrary.account()
        fun deliver(action: () -> Unit) = main.post { if (!request.cancelled && PiterfyLibrary.account() == identity) action() }
        io.execute {
            if (request.cancelled) return@execute
            readDisk(songId)?.let { transcript ->
                remember(songId, transcript)
                deliver { onReady(transcript) }
                return@execute
            }
            if (recentlyMissed(songId)) { deliver(onNone); return@execute }
            fetch(songId, request, identity, retry = true, onReady = { transcript -> deliver { onReady(transcript) } }, onNone = { deliver(onNone) })
        }
        return request
    }

    private fun fetch(
        songId: String, request: Request, identity: String, retry: Boolean,
        onReady: (PiterfyTranscriptModel.Transcript) -> Unit, onNone: () -> Unit,
    ) {
        val origin = PiterfyRadarClient.origin() ?: return onNone()
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        val encoded = android.net.Uri.encode(songId)
        val answer = try {
            PiterfyRadarClient.call(origin, identity, user, password) { it.url("$origin/piterfy-api/transcript/$encoded").get() }
        } catch (_: Exception) { return onNone() }       // błąd sieci: bez zapamiętywania „brak”, spróbujemy przy następnym wejściu
        if (request.cancelled) return
        when (val outcome = PiterfyTranscriptModel.parse(answer.first, answer.second)) {
            is PiterfyTranscriptModel.Outcome.Ready -> {
                remember(songId, outcome.transcript)
                writeDisk(songId, answer.second)
                onReady(outcome.transcript)
            }
            PiterfyTranscriptModel.Outcome.Pending ->
                if (retry) main.postDelayed({
                    if (!request.cancelled) io.execute { if (!request.cancelled) fetch(songId, request, identity, false, onReady, onNone) }
                }, PENDING_RETRY_MS)
                else onNone()
            PiterfyTranscriptModel.Outcome.Missing -> {
                synchronized(missed) { missed[key(songId)] = System.currentTimeMillis() }
                onNone()
            }
        }
    }

    /**
     * Szuka [query] we wszystkich transkrypcjach na serwerze; [done] dostaje wyniki na głównym wątku (pusta lista, gdy nic nie ma, a
     * null, gdy zapytanie się nie udało). Zapytania krótsze niż [PiterfyTranscriptModel.MIN_QUERY_CHARS] nie idą do sieci.
     */
    @JvmStatic @JvmOverloads
    fun search(query: String, done: (List<PiterfyTranscriptModel.Hit>?) -> Unit, limit: Int = 30): Request {
        val request = Request()
        val needle = query.trim()
        if (PiterfyTranscriptModel.foldQuery(needle).isEmpty()) { done(emptyList()); return request }
        val identity = PiterfyLibrary.account()
        val origin = PiterfyRadarClient.origin()
        if (origin == null) { done(null); return request }
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        val encoded = android.net.Uri.encode(needle)
        io.execute {
            if (request.cancelled) return@execute
            val hits = try {
                val (code, body) = PiterfyRadarClient.call(origin, identity, user, password) {
                    it.url("$origin/piterfy-api/transcript/search?q=$encoded&limit=${limit.coerceIn(1, PiterfyTranscriptModel.MAX_HITS)}").get()
                }
                if (code in 200..299) PiterfyTranscriptModel.parseSearch(code, body) else null
            } catch (_: Exception) { null }
            main.post { if (!request.cancelled && PiterfyLibrary.account() == identity) done(hits) }
        }
        return request
    }
}
