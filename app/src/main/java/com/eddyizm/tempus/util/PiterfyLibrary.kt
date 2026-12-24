package com.eddyizm.tempus.util

import com.eddyizm.tempus.R
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.eddyizm.tempus.App
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import com.eddyizm.tempus.subsonic.models.Child
import org.json.JSONArray

/** Shared, authenticated discovery and podcast settings with an account-scoped local snapshot. */
object PiterfyLibrary {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()
    private val type = "application/json; charset=utf-8".toMediaType()
    private var token = ""
    private var tokenAccount = ""
    private var tokenAt = 0L
    private fun prefs() = App.getContext().getSharedPreferences("piterfy_library", 0)
    @JvmStatic fun account() = "${Preferences.getServerId()}|${Preferences.getUser()}"
    @JvmStatic fun cached(): JSONObject = runCatching { JSONObject(prefs().getString(account(), "{}")!!) }.getOrDefault(JSONObject())
    private fun execute(url: String, body: JSONObject, bearer: String = ""): JSONObject {
        val request = Request.Builder().url(url).post(body.toString().toRequestBody(type))
        if (bearer.isNotBlank()) request.header("X-ND-Authorization", "Bearer $bearer")
        http.newCall(request.build()).execute().use { response ->
            if (response.code == 401) token = ""
            check(response.isSuccessful) { PiterfyStrings.get(R.string.lib_err_unavailable) }
            return JSONObject(response.body?.string() ?: "{}")
        }
    }
    @JvmStatic fun request(body: JSONObject, done: Consumer<JSONObject>?, failed: Consumer<String>?) = requestAt("library", body, done, failed)
    @JvmStatic fun dj(body: JSONObject, done: Consumer<JSONObject>?, failed: Consumer<String>?) = requestAt("dj", body, done, failed)
    /** Raport awarii na serwer użytkownika (tylko za zgodą, patrz [PiterfyCrashReporter]). */
    @JvmStatic fun crash(body: JSONObject, done: Consumer<JSONObject>?, failed: Consumer<String>?) = requestAt("crash", body, done, failed)
    private fun requestAt(endpoint: String, body: JSONObject, done: Consumer<JSONObject>?, failed: Consumer<String>?) {
        val identity = account()
        val origin = runCatching { (Preferences.getServer() ?: "").toHttpUrl().newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/') }.getOrNull()
        if (origin == null || !origin.startsWith("https://")) { failed?.accept(PiterfyStrings.get(R.string.lib_err_https)); return }
        val user = Preferences.getUser(); val password = Preferences.getPassword()
        io.execute {
            try {
                check(account() == identity)
                if (tokenAccount != identity || SystemClock.elapsedRealtime() - tokenAt > 1800000) token = ""
                if (token.isEmpty()) {
                    token = execute("$origin/auth/login", JSONObject().put("username", user).put("password", password)).getString("token")
                    tokenAccount = identity; tokenAt = SystemClock.elapsedRealtime()
                }
                val result = execute("$origin/piterfy-api/connect/$endpoint", body, token)
                check(account() == identity)
                if (endpoint == "library" && result.has("exploration")) prefs().edit().putString(identity, result.toString()).apply()
                main.post { if (account() == identity) done?.accept(result) }
            } catch (_: Exception) { main.post { if (account() == identity) failed?.accept(PiterfyStrings.get(R.string.lib_err_save)) } }
        }
    }
    @JvmStatic fun refresh(done: Consumer<JSONObject>?) = request(JSONObject().put("action", "get"), done, null)

    /** „Statystyki dla nerdów”: ostatnia odpowiedź serwera dla tego konta (surowy JSON) albo null. */
    @JvmStatic fun cachedStats(): String? = prefs().getString("stats|${account()}", null)

    /**
     * GET /piterfy-api/stats z tym samym tokenem Navidrome co reszta (patrz [requestAt]). [done] dostaje surowy JSON
     * (zapisany też lokalnie, żeby ekran miał co pokazać offline), [failed] jeden z kodów: „https” (adres serwera bez
     * HTTPS), „not_ready” (serwer jeszcze nie policzył statystyk), „network” (reszta).
     */
    @JvmStatic fun stats(done: Consumer<String>?, failed: Consumer<String>?) {
        val identity = account()
        val origin = runCatching { (Preferences.getServer() ?: "").toHttpUrl().newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/') }.getOrNull()
        if (origin == null || !origin.startsWith("https://")) { failed?.accept("https"); return }
        val user = Preferences.getUser(); val password = Preferences.getPassword()
        io.execute {
            try {
                var attempt = 0
                while (true) {
                    check(account() == identity)
                    if (tokenAccount != identity || SystemClock.elapsedRealtime() - tokenAt > 1800000) token = ""
                    if (token.isEmpty()) {
                        token = execute("$origin/auth/login", JSONObject().put("username", user).put("password", password)).getString("token")
                        tokenAccount = identity; tokenAt = SystemClock.elapsedRealtime()
                    }
                    val request = Request.Builder().url("$origin/piterfy-api/stats").header("X-ND-Authorization", "Bearer $token").get().build()
                    val (code, body) = http.newCall(request).execute().use { it.code to (it.body?.string() ?: "") }
                    if (code == 401 && attempt++ == 0) { token = ""; continue }
                    check(account() == identity)
                    when {
                        code == 404 -> main.post { if (account() == identity) failed?.accept("not_ready") }
                        code in 200..299 -> {
                            prefs().edit().putString("stats|$identity", body).apply()
                            main.post { if (account() == identity) done?.accept(body) }
                        }
                        else -> main.post { if (account() == identity) failed?.accept("network") }
                    }
                    return@execute
                }
            } catch (_: Exception) { main.post { if (account() == identity) failed?.accept("network") } }
        }
    }
    /** „Mój gust”: ostatnia odpowiedź (taste.json) i eksport Spotify (spotify-baseline.json) dla tego konta albo null. */
    @JvmStatic fun cachedTaste(): String? = prefs().getString("taste|${account()}", null)
    @JvmStatic fun cachedTasteBaseline(): String? = prefs().getString("taste-baseline|${account()}", null)

    /**
     * Panel gustu to publiczne, statyczne pliki serwera (/gust/data/taste.json i opcjonalnie spotify-baseline.json), więc
     * bez logowania i bez wymogu HTTPS (nie wysyłamy żadnych danych uwierzytelniających). [done] dostaje taste.json
     * i eksport Spotify (null, gdy go nie ma); oba zapisujemy lokalnie, żeby ekran miał co pokazać offline. [failed]:
     * „no_server” (brak adresu), „not_ready” (404: panel jeszcze nie policzony), „network” (reszta).
     */
    @JvmStatic fun taste(done: java.util.function.BiConsumer<String, String?>?, failed: Consumer<String>?) {
        val identity = account()
        val origin = runCatching { (Preferences.getServer() ?: "").toHttpUrl().newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/') }.getOrNull()
        if (origin == null) { failed?.accept("no_server"); return }
        io.execute {
            try {
                val (code, body) = http.newCall(Request.Builder().url("$origin/gust/data/taste.json").header("Cache-Control", "no-cache").get().build())
                    .execute().use { it.code to (it.body?.string() ?: "") }
                when {
                    code == 404 -> main.post { if (account() == identity) failed?.accept("not_ready") }
                    code in 200..299 -> {
                        val baseline = runCatching {
                            http.newCall(Request.Builder().url("$origin/gust/data/spotify-baseline.json").header("Cache-Control", "no-cache").get().build())
                                .execute().use { r -> if (r.code in 200..299) r.body?.string() else null }
                        }.getOrNull()
                        prefs().edit().putString("taste|$identity", body).also { e ->
                            if (baseline != null) e.putString("taste-baseline|$identity", baseline) else e.remove("taste-baseline|$identity")
                        }.apply()
                        main.post { if (account() == identity) done?.accept(body, baseline) }
                    }
                    else -> main.post { if (account() == identity) failed?.accept("network") }
                }
            } catch (_: Exception) { main.post { if (account() == identity) failed?.accept("network") } }
        }
    }
    @JvmStatic fun isPinned(id:String):Boolean = cached().optJSONArray("pins")?.let { pins -> (0 until pins.length()).any { pins.optString(it)==id } }?:false
    @JvmStatic fun pin(id:String,enabled:Boolean,done:Consumer<JSONObject>?,failed:Consumer<String>?) = request(JSONObject().put("action","pin").put("id",id).put("enabled",enabled),done,failed)
    @JvmStatic fun rankSongs(songs: List<Child>, done: Consumer<List<Child>>) {
        val music=songs.filter{!PiterfyMedia.isPodcast(it)}.distinctBy{it.id}.take(1000)
        val items=JSONArray()
        music.forEach{items.put(JSONObject().put("id",it.id).put("artist",it.artist?:"").put("genre",it.genre?:"").put("familiar",(it.playCount?:0)>0))}
        request(JSONObject().put("action","rank").put("items",items), {result->
            val rows=result.optJSONArray("items")?:JSONArray(); val byId=music.associateBy{it.id}
            done.accept((0 until rows.length()).mapNotNull{byId[rows.optJSONObject(it)?.optString("id")]})
        }, {done.accept(music.filter{cached().optJSONObject("feedback")?.optJSONObject(it.id)?.optInt("vote")!=-1})})
    }
    @JvmStatic fun feedback(id: String, artist: String, vote: Int, done: Consumer<JSONObject>?, failed: Consumer<String>?) =
        request(JSONObject().put("action", "feedback").put("id", id).put("artist", artist).put("vote", vote).put("event", UUID.randomUUID().toString()), done, failed)
    @JvmStatic fun skip(id: String, artist: String, position: Long, duration: Long) {
        if (duration <= 0 || position < 3000 || position >= minOf(30000.0, duration * .3)) return
        request(JSONObject().put("action", "skip").put("id", id).put("artist", artist).put("position", position).put("duration", duration).put("event", UUID.randomUUID().toString()), null, null)
    }
}
