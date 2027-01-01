package com.eddyizm.tempus.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import com.eddyizm.tempus.App
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Pliki filmowego Canvasu na dysku: słownik i klipy z /piterfy-ui/ na serwerze Piterfy. Wywołania blokują (wątek w tle).
 * Nazwa klipu ma skrót treści, więc raz pobrany plik jest ważny zawsze. Nie wysyłamy konta ani tokenu: te pliki są jawne.
 */
class PiterfyCanvasStore(private val dir: File, private val http: OkHttpClient, private val limitBytes: Long = LIMIT) {
    /** Słownik: świeży z serwera, a bez sieci ostatnio zapisany. Każdy serwer ma własny zapis. */
    fun library(origin: String?, online: Boolean): PiterfyCanvasPlan.Library? {
        if (origin == null) return null
        val saved = File(dir, "slownik-" + PiterfyCanvasScene.hash32(origin) + ".json")
        if (online) try {
            val body = get("$origin/piterfy-ui/canvas-clips.json", MAX_JSON) ?: return null   // 404: ten serwer nie ma filmów
            val parsed = PiterfyCanvasPlan.parse(String(body, Charsets.UTF_8))
            if (parsed != null) { write(saved, body); return parsed }
        } catch (_: IOException) { /* bez sieci: ostatni zapis */ }
        return if (saved.isFile) PiterfyCanvasPlan.parse(saved.readText()) else null
    }

    /** Nazwy plików na dysku. */
    fun names(): Set<String> = dir.list()?.toSet() ?: emptySet()

    fun cached(name: String): File? = File(dir, name).takeIf { it.isFile && it.length() > 0 }

    /** Plik z pamięci albo z serwera; null, gdy się nie udało. */
    fun file(origin: String?, name: String, online: Boolean): File? {
        cached(name)?.let { it.setLastModified(System.currentTimeMillis()); return it }
        if (origin == null || !online) return null
        return try {
            val body = get("$origin/piterfy-ui/klipy/$name", MAX_CLIP) ?: return null
            File(dir, name).also { write(it, body); trim(it) }
        } catch (_: IOException) { null }
    }

    private fun get(url: String, max: Long): ByteArray? = http.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (!response.isSuccessful) { if (response.code in 400..499) return null else throw IOException("HTTP ${response.code}") }
        val source = (response.body ?: throw IOException("pusto")).source()
        if (source.request(max + 1)) throw IOException("plik ponad limit")
        source.buffer.readByteArray().also { if (it.isEmpty()) throw IOException("pusto") }
    }

    private fun write(target: File, body: ByteArray) {
        dir.mkdirs()
        val part = File(dir, target.name + ".part")
        part.writeBytes(body)
        if (!part.renameTo(target)) { part.delete(); throw IOException("zapis") }
    }

    /** Najdawniej używane klipy odpadają, gdy pamięć przekracza limit; świeżo pobrany zostaje. */
    private fun trim(keep: File) {
        val files = dir.listFiles()?.filter { it.extension != "json" }?.sortedBy { it.lastModified() } ?: return
        var size = files.sumOf { it.length() }
        for (f in files) {
            if (size <= limitBytes) return
            if (f == keep) continue
            val length = f.length()
            if (f.delete()) size -= length
        }
    }

    companion object {
        const val LIMIT = 100L * 1024 * 1024
        private const val MAX_JSON = 1L * 1024 * 1024
        private const val MAX_CLIP = 8L * 1024 * 1024
    }
}

/** Filmowy Canvas w aplikacji: pobieranie w tle z odpowiedzią na głównym wątku, ręczne wybory i rodzaj sieci. */
object PiterfyCanvasClips {
    class Media(val video: File?, val poster: Bitmap?)

    private const val REFRESH_MS = 6 * 3600_000L
    private const val RETRY_MS = 5 * 60_000L
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val store by lazy {
        PiterfyCanvasStore(File(App.getContext().cacheDir, PiterfyCacheTargets.CANVAS_DIR), OkHttpClient.Builder().followRedirects(false)
            .connectTimeout(6, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build())
    }
    private var library: PiterfyCanvasPlan.Library? = null   // tylko wątek główny
    private var libraryOrigin: String? = null
    private var checkedAt = 0L
    @Volatile private var ready: Set<String> = emptySet()   // pliki na dysku; główny wątek nie czyta dysku

    /** Adres serwera bez ścieżki. Także http: pobieramy tylko jawne pliki i niczego o użytkowniku nie wysyłamy. */
    private fun origin(): String? = runCatching {
        (Preferences.getServer() ?: "").toHttpUrl().newBuilder().username("").password("").encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
    }.getOrNull()

    private fun online() = !NetworkUtil.isOffline()

    /** Jedna pętla na utwór przy danych komórkowych (i każdej sieci z limitem). */
    fun metered(context: Context): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    /** Słownik (null = serwer bez filmów albo brak sieci i zapisu: zostaje animacja). */
    fun library(done: (PiterfyCanvasPlan.Library?) -> Unit) {
        val origin = origin()
        val now = android.os.SystemClock.elapsedRealtime()
        if (origin == libraryOrigin && checkedAt != 0L && now - checkedAt < (if (library != null) REFRESH_MS else RETRY_MS)) { done(library); return }
        val online = online()
        io.execute {
            val found = runCatching { store.library(origin, online) }.getOrNull()
            ready = store.names()
            prefs().all   // wczytane tutaj, żeby główny wątek nie czekał na dysk
            main.post { library = found; libraryOrigin = origin; checkedAt = now; done(found) }
        }
    }

    /** Klip z plakatem; [moving] = false pobiera sam plakat (oszczędzanie energii, wyłączone animacje). */
    fun load(clip: PiterfyCanvasPlan.Clip, moving: Boolean, done: (Media?) -> Unit) {
        val origin = origin()
        val online = online()
        io.execute {
            val media = runCatching {
                val poster = store.file(origin, clip.file + ".jpg", online)?.let { decode(it) }
                val video = if (moving) store.file(origin, clip.file + ".mp4", online) else null
                if (if (moving) video == null else poster == null) null else Media(video, poster)
            }.getOrNull()
            ready = store.names()
            main.post { done(media) }
        }
    }

    fun cached(clip: PiterfyCanvasPlan.Clip, moving: Boolean): Boolean = (clip.file + if (moving) ".mp4" else ".jpg") in ready

    private fun decode(file: File): Bitmap? = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })

    // ── ręczne wybory: osobno dla konta ──
    private fun prefs() = App.getContext().getSharedPreferences("piterfy_canvas_film", 0)
    private fun allPicks(): Map<String, Map<String, String>> = try {
        Gson().fromJson<LinkedHashMap<String, LinkedHashMap<String, String>>>(prefs().getString(PiterfyLibrary.account(), "{}"),
            object : TypeToken<LinkedHashMap<String, LinkedHashMap<String, String>>>() {}.type) ?: emptyMap()
    } catch (_: RuntimeException) { emptyMap() }

    fun picks(song: String): Map<String, String> = allPicks()[song] ?: emptyMap()

    fun pick(song: String, id: String, clip: String) {
        prefs().edit().putString(PiterfyLibrary.account(), Gson().toJson(PiterfyCanvasPlan.withPick(allPicks(), song, id, clip))).apply()
    }
}
