package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import com.eddyizm.tempus.App
import java.io.File
import java.util.concurrent.Executors

/**
 * Piterfy: klient znaczników odcinka podcastu — `GET /piterfy-api/podcast/{id}/chapters` i `/skips` (serwer Piterfy; kontrakt i
 * parsowanie: [PiterfyMarkersModel]). Logowanie, tylko HTTPS i brak przekierowań dzielimy z [PiterfyRadarClient].
 * Wszystko asynchroniczne i ciche przy błędzie: gdy serwera nie ma, jest stary albo odcinek nie ma danych, odtwarzacz dalej gra
 * bez rozdziałów z serwera i bez pomijania (rozdziały z pliku nadal działają).
 *
 * Pamięć podręczna: gotowe odpowiedzi (rozdziały i „gotowe” przedziały do pominięcia) leżą na dysku w pamięci podręcznej aplikacji
 * ([DISK_FILES] najnowszych każdego rodzaju), więc pobrane odcinki dostają je także bez sieci i nie pytamy serwera przy każdym
 * odtworzeniu. Brak danych (404) pamiętamy [MISS_TTL_MS]; „jeszcze analizuję” ponawiamy z rosnącym odstępem ([PENDING_DELAYS_MS]),
 * dopóki prośba nie zostanie anulowana (zmiana odcinka).
 */
object PiterfyMarkersClient {
    private const val DISK_FILES = 120
    private const val MISS_CACHE = 80
    private const val MISS_TTL_MS = 10 * 60_000L
    private const val DIR = "piterfy-podcast-markers"

    /** Odstępy między kolejnymi próbami przy „pending”: 20 s, 1 min, 3 min, 6 min, potem rezygnujemy do następnego odcinka. */
    private val PENDING_DELAYS_MS = longArrayOf(20_000L, 60_000L, 180_000L, 360_000L)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val missed = object : LinkedHashMap<String, Long>(MISS_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > MISS_CACHE
    }

    /** Uchwyt prośby: [cancel] blokuje wywołania zwrotne (zmiana odcinka, zamknięcie odtwarzacza). */
    class Request internal constructor() {
        @Volatile internal var cancelled = false
        fun cancel() { cancelled = true }
    }

    private fun dir(): File = File(App.getContext().cacheDir, DIR).apply { mkdirs() }

    private fun file(episodeId: String, suffix: String) = File(dir(), PiterfyMarkersModel.cacheName(PiterfyLibrary.account(), episodeId, suffix))

    private fun missKey(episodeId: String, suffix: String) = "${PiterfyLibrary.account()}|$suffix|$episodeId"

    private fun recentlyMissed(episodeId: String, suffix: String): Boolean = synchronized(missed) {
        val at = missed[missKey(episodeId, suffix)] ?: return false
        System.currentTimeMillis() - at < MISS_TTL_MS
    }

    private fun markMissed(episodeId: String, suffix: String) {
        synchronized(missed) { missed[missKey(episodeId, suffix)] = System.currentTimeMillis() }
    }

    private fun writeDisk(episodeId: String, suffix: String, body: String) {
        runCatching {
            val folder = dir()
            file(episodeId, suffix).writeText(body, Charsets.UTF_8)
            val files = folder.listFiles()?.filter { it.isFile && it.name.endsWith("-$suffix.json") }?.associate { it.name to it.lastModified() }.orEmpty()
            for (name in PiterfyTranscriptModel.evict(files, DISK_FILES)) File(folder, name).delete()
        }
    }

    private fun readDisk(episodeId: String, suffix: String): String? =
        runCatching { file(episodeId, suffix).takeIf { it.isFile }?.readText(Charsets.UTF_8) }.getOrNull()

    private fun get(episodeId: String, what: String, identity: String): Pair<Int, String>? {
        val origin = PiterfyRadarClient.origin() ?: return null
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        val encoded = android.net.Uri.encode(episodeId)
        return try {
            PiterfyRadarClient.call(origin, identity, user, password) { it.url("$origin/piterfy-api/podcast/$encoded/$what").get() }
        } catch (_: Exception) { null }      // błąd sieci: bez zapamiętywania „brak”, spróbujemy przy następnym odcinku
    }

    /**
     * Prosi o rozdziały i przedziały do pominięcia odcinka [episodeId]. [onChapters] dostaje rozdziały z serwera (tylko gdy są,
     * na głównym wątku), [onSkips] stan i przedziały (także „pending” i „none”, żeby interfejs wiedział, co pokazać); oba tylko
     * dla konta, które pytało, i tylko jeśli prośba nie została anulowana. Gotowe odpowiedzi z dysku przychodzą bez sieci.
     */
    @JvmStatic
    fun load(
        episodeId: String,
        onChapters: (List<PiterfyChapters.Raw>) -> Unit,
        onSkips: (PiterfyAdSkipHub.Status, List<PiterfyAdSkipPlan.Segment>) -> Unit,
    ): Request {
        val request = Request()
        if (episodeId.isEmpty()) return request
        val identity = PiterfyLibrary.account()
        fun deliver(action: () -> Unit) { main.post { if (!request.cancelled && PiterfyLibrary.account() == identity) action() } }
        io.execute {
            if (request.cancelled) return@execute
            loadChapters(episodeId, request, identity, ::deliver, onChapters)
            if (request.cancelled) return@execute
            loadSkips(episodeId, request, identity, 0, ::deliver, onSkips)
        }
        return request
    }

    private fun loadChapters(
        episodeId: String, request: Request, identity: String,
        deliver: (() -> Unit) -> Unit, onChapters: (List<PiterfyChapters.Raw>) -> Unit,
    ) {
        readDisk(episodeId, "c")?.let { body ->
            val outcome = PiterfyMarkersModel.parseChapters(200, body)
            if (outcome is PiterfyMarkersModel.ChaptersOutcome.Ready) { deliver { onChapters(outcome.chapters) }; return }
            runCatching { file(episodeId, "c").delete() }
        }
        if (recentlyMissed(episodeId, "c")) return
        val answer = get(episodeId, "chapters", identity) ?: return
        if (request.cancelled) return
        when (val outcome = PiterfyMarkersModel.parseChapters(answer.first, answer.second)) {
            is PiterfyMarkersModel.ChaptersOutcome.Ready -> { writeDisk(episodeId, "c", answer.second); deliver { onChapters(outcome.chapters) } }
            PiterfyMarkersModel.ChaptersOutcome.Missing -> markMissed(episodeId, "c")
        }
    }

    private fun loadSkips(
        episodeId: String, request: Request, identity: String, attempt: Int,
        deliver: (() -> Unit) -> Unit, onSkips: (PiterfyAdSkipHub.Status, List<PiterfyAdSkipPlan.Segment>) -> Unit,
    ) {
        if (attempt == 0) {
            readDisk(episodeId, "s")?.let { body ->
                val outcome = PiterfyMarkersModel.parseSkips(200, body)
                if (outcome is PiterfyMarkersModel.SkipsOutcome.Ready) {
                    deliver { onSkips(PiterfyAdSkipHub.Status.READY, outcome.segments) }
                    return
                }
                runCatching { file(episodeId, "s").delete() }
            }
            if (recentlyMissed(episodeId, "s")) { deliver { onSkips(PiterfyAdSkipHub.Status.NONE, emptyList()) }; return }
        }
        val answer = get(episodeId, "skips", identity) ?: return
        if (request.cancelled) return
        when (val outcome = PiterfyMarkersModel.parseSkips(answer.first, answer.second)) {
            is PiterfyMarkersModel.SkipsOutcome.Ready -> {
                writeDisk(episodeId, "s", answer.second)
                deliver { onSkips(PiterfyAdSkipHub.Status.READY, outcome.segments) }
            }
            PiterfyMarkersModel.SkipsOutcome.Pending -> {
                deliver { onSkips(PiterfyAdSkipHub.Status.PENDING, emptyList()) }
                val delay = PENDING_DELAYS_MS.getOrNull(attempt) ?: return
                main.postDelayed({
                    if (!request.cancelled) io.execute { if (!request.cancelled) loadSkips(episodeId, request, identity, attempt + 1, deliver, onSkips) }
                }, delay)
            }
            PiterfyMarkersModel.SkipsOutcome.None -> {
                markMissed(episodeId, "s")
                deliver { onSkips(PiterfyAdSkipHub.Status.NONE, emptyList()) }
            }
        }
    }
}
