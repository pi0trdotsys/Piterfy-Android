package com.eddyizm.tempus.connect

import com.eddyizm.tempus.util.PiterfyStrings
import android.content.Context
import com.eddyizm.tempus.util.PiterfyFeedback
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.lan.LanRemoteSession
import com.eddyizm.tempus.lan.LanRemoteState
import com.eddyizm.tempus.repository.QueueRepository
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.MappingUtil
import com.eddyizm.tempus.util.Preferences
import com.eddyizm.tempus.util.PiterfyOutputLine
import com.eddyizm.tempus.util.PiterfyOutputMonitor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One account-scoped session, tied to the existing playback service's lifetime. */
@androidx.annotation.OptIn(UnstableApi::class)
object ConnectSession {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val mapper = Executors.newSingleThreadExecutor()
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(7, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    val changes = MutableLiveData(0)
    private var context: Context? = null
    private var player: (() -> Player?)? = null
    private var output: PiterfyOutputMonitor? = null
    private var device = ""
    /** Identyfikator tego telefonu sprzed ponownego uruchomienia aplikacji. */
    private var former = ""
    private var account = ""
    private var busy = false
    private var applying: String? = null
    private var applied = ""
    private var stopped = ""
    private var lastOk = 0L
    /** Użytkownik włączył tu odtwarzanie, gdy aktywne urządzenie stoi na pauzie: przejmujemy sesję. */
    private var takingOver = false
    /** Przejęcie samym ▶ (ta sama kolejka i utwór co przy biernym odtwarzaczu): wznawiamy wspólne miejsce. */
    private var resumeShared = false
    private var passiveQueue: Pair<List<String>, Int>? = null
    /** Ostatni meldunek zastąpił pusty odtwarzacz wstrzymaną wspólną kolejką (nie wczytujemy jej z powrotem). */
    private var keptQueue = false
    private var failures = 0
    private var retryAt = 0L
    @Volatile private var generation = 0
    private var snapshot: JSONObject? = null
    private var token = ""
    private var tokenAccount = ""
    private var tokenAt = 0L
    /** Przenoszenie zlecone na tym telefonie: cel, skąd (do „Cofnij”) i czy polecenie już poszło do serwera. */
    private data class Moving(val target: String, val from: String?, val sent: Boolean = false)
    private var moving: Moving? = null
    private var finishedMove: Move? = null
    /** Ostatnie polecenie wydane w trakcie odpytywania serwera: idzie zaraz po nim, zamiast kończyć się komunikatem „poczekaj”. */
    private var queued: (() -> Unit)? = null
    /** Głośność ustawiana suwakiem albo przyciskami: do potwierdzenia przez serwer pokazujemy ją zamiast starej ze stanu. */
    private var volumeWanted: Int? = null
    private var volumeAt = 0L
    var error: String = ""
        private set
    var enabled = false
        private set

    fun state(): JSONObject? = snapshot
    fun deviceId() = device
    fun formerId() = former

    /** Nikt nie gra, a na serwerze czeka inna kolejka niż tutaj (np. z komputera): można ją wznowić na tym telefonie. */
    fun canResumeShared(): Boolean {
        val state = snapshot?.takeIf { it.isNull("owner") } ?: return false
        val items = state.optJSONArray("items") ?: return false
        return ConnectPolicy.resumeShared((0 until items.length()).map { items.getJSONObject(it).optString("id") }, queueOf(player?.invoke())?.first.orEmpty())
    }
    private fun prefs() = App.getContext().getSharedPreferences("piterfy-connect", Context.MODE_PRIVATE)
    private fun identity() = "${Preferences.getServer()}|${Preferences.getUser()}"
    private fun key() = "enabled-" + identity()
    private const val FORMER = "former-device"
    private fun local() = snapshot?.optString("owner") == device
    private fun ownerOf(state: JSONObject?): String? = state?.takeIf { !it.isNull("owner") }?.optString("owner")
    private fun changed() { changes.value = (changes.value ?: 0) + 1 }

    /** Zakończone przenoszenie: dokąd i skąd ([from] = null, gdy przedtem nikt nie grał). */
    data class Move(val from: String?, val name: String)

    /** Urządzenie, na które odtwarzanie się właśnie przenosi (też gdy zleciło to inne urządzenie), albo null. */
    @JvmStatic fun movingTo(): PiterfyOutputLine.Remote? {
        val target = movingId() ?: return null
        return PiterfyOutputLine.Remote(nameOf(target), devices().find { it.id == target }?.kind.orEmpty(), true, true)
    }
    fun movingId(): String? = moving?.target ?: snapshot?.optJSONObject("pending")?.optString("to")?.takeIf { it.isNotEmpty() }

    /** Oddaje zakończone przenoszenie dokładnie raz (komunikat z „Cofnij”). */
    @JvmStatic fun takeFinishedMove(): Move? = finishedMove.also { finishedMove = null }

    fun devices(): List<ConnectDevicePlan.Device> {
        val list = snapshot?.optJSONArray("devices") ?: return emptyList()
        return (0 until list.length()).map { list.getJSONObject(it) }.map {
            ConnectDevicePlan.Device(it.optString("id"), it.optString("name"), it.optString("kind"), it.optString("output"), it.optBoolean("online"))
        }
    }

    private fun nameOf(id: String?): String = when {
        id == device -> context?.getString(R.string.piterfy_device).orEmpty()
        else -> devices().find { it.id == id }?.let { if (it.kind == "web") context?.getString(R.string.piterfy_connect_computer).orEmpty() else it.name }.orEmpty()
    }

    fun guardPlayback(candidate: Player) {
        if (!enabled || !candidate.playWhenReady) return
        val state = snapshot ?: return
        val pending = state.optJSONObject("pending")
        if (pending?.optString("from") == device) { candidate.pause(); return }
        // play w słuchawkach, aucie albo powiadomieniu, gdy tamto urządzenie stoi: gramy tu (jak w Spotify)
        if (ConnectPolicy.takeOver(ownerOf(state), device, state.optBoolean("playing"), pending != null)) {
            if (!takingOver) { takingOver = true; resumeShared = queueOf(candidate) == passiveQueue; main.post { if (!busy && enabled) poll() } }
            return
        }
        if (!takingOver && ConnectPolicy.pauseLocal(ownerOf(state), device)) candidate.pause()
    }

    private fun queueOf(p: Player?): Pair<List<String>, Int>? =
        p?.let { (0 until it.mediaItemCount).map { i -> it.getMediaItemAt(i).mediaId } to it.currentMediaItemIndex }

    fun attach(ctx: Context, provider: () -> Player?) {
        detach()
        context = ctx.applicationContext
        player = provider
        // A service instance is a new receiver. Old in-flight commands cannot target it.
        // serwer pamięta poprzednie jeszcze chwilę: zapisujemy je, żeby nie pokazywać tego telefonu jako innego urządzenia
        former = prefs().getString(FORMER, "").orEmpty()
        device = "android-" + UUID.randomUUID()
        prefs().edit().putString(FORMER, device).apply()
        account = identity()
        output = PiterfyOutputMonitor(ctx) { changed() }
        // domyślnie włączony, jak w Spotify; wyłączenie w oknie urządzeń jest zapamiętane
        enabled = prefs().getBoolean(key(), true)
        if (enabled) output?.start()
        main.post(tick)
    }

    fun detach() {
        generation++
        main.removeCallbacks(tick)
        output?.stop(); output = null
        player = null; context = null
        snapshot = null; applied = ""; stopped = ""; applying = null; busy = false
        moving = null; finishedMove = null; queued = null; volumeWanted = null
        LanRemoteSession.clearConnect()
    }

    fun enable() {
        prefs().edit().putBoolean(key(), true).apply()
        enabled = true; account = identity(); error = ""
        output?.start()
        main.removeCallbacks(tick); main.post(tick)
        changed()
    }

    /** [persist] = false: wyłączenie tylko do ponownego uruchomienia (np. na czas sterowania urządzeniem w sieci LAN). */
    @JvmStatic @JvmOverloads fun disable(persist: Boolean = true) {
        if (local()) player?.invoke()?.pause()
        if (persist) prefs().edit().putBoolean(key(), false).apply()
        enabled = false
        reset()
        output?.stop()
        changed()
    }

    /** Wraca do zapamiętanego ustawienia po chwilowym wyłączeniu. */
    fun resume() {
        if (enabled || context == null || !prefs().getBoolean(key(), true)) return
        enabled = true; error = ""
        output?.start()
        changed()
    }

    private fun reset() {
        generation++; busy = false; applying = null; takingOver = false; keptQueue = false; failures = 0; retryAt = 0L
        moving = null; finishedMove = null; queued = null; volumeWanted = null
        snapshot = null; applied = ""; stopped = ""
        LanRemoteSession.clearConnect()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (player == null) return
            if (account != identity()) {
                // inne konto: czysty stan i jego własne ustawienie
                reset(); token = ""; account = identity()
                enabled = prefs().getBoolean(key(), true)
                if (enabled) output?.start() else output?.stop()
                changed()
            }
            // brak sieci nie zatrzymuje muzyki: gdy w tym czasie sesję weźmie inne urządzenie, wyciszymy się po powrocie
            if (enabled && !busy && SystemClock.elapsedRealtime() >= retryAt && !LanRemoteSession.hasLocalNetworkTarget() &&
                !Preferences.getServer().isNullOrBlank()) poll()
            main.postDelayed(this, 2000)
        }
    }

    private fun report(): JSONObject? {
        val p = player?.invoke() ?: return null
        if (p.mediaItemCount > 500) { error = PiterfyStrings.get(R.string.connect_err_queue_limit); return null }
        val items = JSONArray()
        for (i in 0 until p.mediaItemCount) {
            val item = p.getMediaItemAt(i)
            if (item.mediaMetadata.extras?.getString("type") == "radio" || item.mediaId.startsWith("ir_") || item.mediaId.startsWith("local_piterfy_")) return null
            items.put(encode(MappingUtil.mapToChild(item)))
        }
        return JSONObject().put("items", items).put("index", p.currentMediaItemIndex.coerceAtLeast(0))
            .put("position", p.currentPosition.coerceAtLeast(0)).put("playing", (p.playWhenReady || com.eddyizm.tempus.service.PiterfyDJSession.isNarrating(p)) && p.playbackState != Player.STATE_ENDED)
            .put("repeat", p.repeatMode).put("shuffle", p.shuffleModeEnabled)
            .put("speed", p.playbackParameters.speed.toDouble()).put("volume", com.eddyizm.tempus.service.PiterfyCrossfade.reportedVolume(p).toDouble())
    }

    /** Nazwa z ustawień telefonu (np. „Telefon Ani”), a gdy jej brak, model. */
    private fun deviceName(): String = context?.let { Settings.Global.getString(it.contentResolver, "device_name") }
        ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private fun poll() {
        val body = JSONObject().put("device", JSONObject().put("id", device).put("name", deviceName().take(80))
            .put("kind", "android").put("output", outputLabel().take(120)))
            .put("version", applied).put("stopAck", stopped)
        keptQueue = false
        if (applying == null) report()?.let { body.put("report", keepQueue(it)) }
        request("poll", body, false)
    }

    /** Pusty odtwarzacz (np. zamknięty mini odtwarzacz) nie kasuje wspólnej kolejki innym urządzeniom: to pauza. */
    private fun keepQueue(report: JSONObject): JSONObject {
        val shared = snapshot ?: return report
        if (!ConnectPolicy.keepSharedQueue(report.optJSONArray("items")?.length() ?: 0, local(), shared.optJSONArray("items")?.length() ?: 0)) return report
        keptQueue = true
        return JSONObject(shared.toString()).put("playing", false)
    }

    /** Ten telefon trzyma sesję z kolejką (może się właśnie wczytywać): mini odtwarzacz ma zostać na ekranie. */
    @JvmStatic fun holdsSession(): Boolean = context != null && enabled && local() && (snapshot?.optJSONArray("items")?.length() ?: 0) > 0

    fun outputLabel(): String {
        val phone = context?.getString(R.string.piterfy_device) ?: PiterfyStrings.get(R.string.piterfy_device)
        val route = output?.destination().orEmpty()
        return if (route.isBlank() || route == phone) phone else "$phone · $route"
    }

    private data class Login(val origin: String, val user: String, val password: String, val account: String)
    private fun login(): Login {
        val url = (Preferences.getServer() ?: "").toHttpUrl()
        require(url.isHttps) { PiterfyStrings.get(R.string.connect_err_https) }
        return Login(url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/'),
            Preferences.getUser() ?: "", Preferences.getPassword() ?: "", identity())
    }

    private fun execute(request: Request): JSONObject {
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 401) token = ""
                val reason = runCatching { JSONObject(response.body?.string().orEmpty()).optString("error") }.getOrDefault("")
                Log.w("PiterfyConnect", "Odmowa serwera: ${response.code} $reason")
                throw IllegalStateException(PiterfyStrings.get(ConnectPolicy.refusal(response.code, reason)))
            }
            return JSONObject(response.body?.string() ?: "{}")
        }
    }

    private fun authorize(auth: Login): String {
        if (tokenAccount != auth.account || SystemClock.elapsedRealtime() - tokenAt > 1800000) token = ""
        if (token.isEmpty()) {
            require(auth.password.isNotEmpty()) { PiterfyStrings.get(R.string.connect_err_password) }
            val body = JSONObject().put("username", auth.user).put("password", auth.password)
            token = execute(Request.Builder().url(auth.origin + "/auth/login").post(body.toString().toRequestBody(jsonType)).build()).getString("token")
            tokenAccount = auth.account; tokenAt = SystemClock.elapsedRealtime()
        }
        return token
    }

    private fun request(path: String, body: JSONObject, notify: Boolean, success:((JSONObject)->Unit)?=null) {
        if (busy || !enabled) return
        val auth = try { login() } catch (e: Exception) { error = e.message ?: PiterfyStrings.get(R.string.connect_err_address); changed(); return }
        busy = true
        val guard = generation
        io.execute {
            try {
                val bearer = authorize(auth)
                val result = execute(Request.Builder().url(auth.origin + "/piterfy-api/connect/" + path)
                    .header("X-ND-Authorization", "Bearer $bearer").post(body.toString().toRequestBody(jsonType)).build())
                main.post {
                    if (guard == generation && account == auth.account && identity() == auth.account && enabled) {
                        busy = false; error = ""; lastOk = SystemClock.elapsedRealtime(); failures = 0; retryAt = 0L
                        accept(result, auth, bearer)
                        success?.invoke(result)
                        drain()
                    }
                }
            } catch (e: Exception) {
                main.post { if (guard == generation && identity() == auth.account) {
                    busy = false
                    // serwer odmawia (np. to nie Piterfy): nie ponawiamy logowania co 2 s; zanik sieci bez przerwy
                    if (path == "poll" && e is IllegalStateException) {
                        failures = (failures + 1).coerceAtMost(5)
                        retryAt = SystemClock.elapsedRealtime() + (2000L shl failures).coerceAtMost(60_000L)
                    }
                    error = if (e is IllegalStateException || e is IllegalArgumentException) e.message.orEmpty() else PiterfyStrings.get(R.string.connect_err_no_connection)
                    if (path == "command") { moving = null; volumeWanted = null }
                    if (notify) toast(error)
                    if (LanRemoteSession.isConnect()) LanRemoteSession.connectUnavailable()
                    changed()
                    drain()
                } }
            }
        }
    }

    private fun accept(next: JSONObject, auth: Login, bearer: String) {
        val previousOwner = ownerOf(snapshot)
        snapshot = next
        val pending = next.optJSONObject("pending")
        settleMove(next, pending != null)
        val version = next.getString("version")
        if (pending?.optString("from") == device) {
            com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive()
            com.eddyizm.tempus.service.PiterfyDJSession.stopNarration()
            player?.invoke()?.pause()
            stopped = pending.getString("id"); applied = version; applying = null
            main.post { if (!busy && enabled) poll() }
        } else {
            stopped = ""
            // tamto urządzenie znów gra albo tu już nic nie gra: rezygnujemy z przejęcia
            if (takingOver && (player?.invoke()?.playWhenReady != true || (!local() && pending == null && next.optBoolean("playing")))) takingOver = false
            if (!local()) {
                if (!takingOver && ConnectPolicy.pauseLocal(ownerOf(next), device)) player?.invoke()?.pause()
                applying = null
                applied = version
                if (!takingOver) passiveQueue = queueOf(player?.invoke())
                renderRemote(next)
                if (ownerOf(next) == null) adoptIfPlaying(pending != null)
                else if (takingOver && pending == null) main.post { if (!busy && enabled && takingOver) send("transfer", JSONObject().put("target", device)) }
            } else {
                LanRemoteSession.clearConnect()
                if (takingOver) {
                    takingOver = false
                    if (resumeShared && (next.optJSONArray("items")?.length() ?: 0) > 0) {
                        applyLocal(JSONObject(next.toString()).put("playing", true), auth, bearer, true)
                        changed(); return
                    }
                    // wybrano coś nowego: zostaje to, co włączył użytkownik; następny raport zastąpi tym sesję
                    applied = version; applying = null
                }
                if (keptQueue && !next.optBoolean("playing")) applied = version
                else if (applied != version && applying != version) applyLocal(next, auth, bearer, ConnectPolicy.movedHere(previousOwner, device))
            }
        }
        changed()
    }

    /** Czy zlecone tu przenoszenie już się skończyło: sukces daje „Cofnij”, a brak odpowiedzi urządzenia mówimy wprost. */
    private fun settleMove(next: JSONObject, pending: Boolean) {
        val move = moving ?: return
        when (ConnectDevicePlan.settle(move.target, move.sent, ownerOf(next), pending)) {
            ConnectDevicePlan.Outcome.WAIT -> Unit
            ConnectDevicePlan.Outcome.DONE -> { moving = null; finishedMove = Move(move.from, nameOf(move.target)) }
            ConnectDevicePlan.Outcome.FAILED -> { moving = null; context?.let { PiterfyFeedback.error(it, R.string.piterfy_devices_move_failed) } }
        }
    }

    /** Polecenie wydane, gdy trwało inne zapytanie. */
    private fun drain() { queued?.let { queued = null; main.post(it) } }

    /** Gramy, a nikt nie jest aktywny (np. kolejka z wczoraj na serwerze): ten telefon zostaje aktywnym urządzeniem. */
    private fun adoptIfPlaying(pending: Boolean) {
        val state = report() ?: return
        if (!ConnectPolicy.adopt(null, pending, state.optBoolean("playing") && state.optJSONArray("items")?.length() != 0)) return
        main.post {
            val current = snapshot
            if (busy || !enabled || current == null || !current.isNull("owner")) return@post
            request("command", JSONObject().put("action", "adopt").put("target", device).put("state", state)
                .put("version", current.getString("version")).put("requestId", UUID.randomUUID().toString()), false)
        }
    }

    private fun renderRemote(s: JSONObject) {
        if (s.isNull("owner")) { LanRemoteSession.clearConnect(); return }
        val devices = s.getJSONArray("devices")
        val owner = (0 until devices.length()).map { devices.getJSONObject(it) }.find { it.optString("id") == s.optString("owner") }
        val items = decode(s.getJSONArray("items"))
        val index = s.optInt("index")
        val song = items.getOrNull(index)
        val name = if (owner?.optString("kind") == "web") context?.getString(R.string.piterfy_connect_computer).orEmpty() else owner?.optString("name").orEmpty()
        LanRemoteSession.acceptConnect(LanRemoteState(active = true, connected = owner?.optBoolean("online") == true,
            name = name, kind = owner?.optString("kind").orEmpty(), title = song?.title.orEmpty(), artist = song?.artist.orEmpty(), album = song?.album.orEmpty(),
            coverId = song?.coverArtId.orEmpty(), position = s.optLong("position"), duration = (song?.duration ?: 0) * 1000L,
            playing = s.optBoolean("playing"), playWhenReady = s.optBoolean("playing"), volume = s.optDouble("volume", 1.0).toFloat(),
            index = index, count = items.size, receivedAt = SystemClock.elapsedRealtime(), revision = s.getString("version"),
            shuffle = s.optBoolean("shuffle"), repeat = s.optInt("repeat"), hasNext = index < items.lastIndex || s.optInt("repeat") == 2,
            hasPrevious = index > 0, mediaId = song?.id.orEmpty(), speed = s.optDouble("speed", 1.0).toFloat()), items)
    }

    private fun applyLocal(s: JSONObject, auth: Login, bearer: String, moved: Boolean) {
        val p = player?.invoke() ?: return
        val version = s.getString("version")
        val rows = decode(s.getJSONArray("items"))
        val old = (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId }
        val desired = rows.map { it.id }
        val guard = generation
        if (old == desired) {
            configure(p, s, moved)
            applied = version
            return
        }
        applying = version
        p.pause()
        mapper.execute {
            try {
                // Resolve via the phone's own account. Remote snapshots never provide stream URLs.
                val records = mutableMapOf<String, Child>()
                desired.distinct().chunked(40).forEach { ids ->
                    check(guard == generation && identity() == auth.account)
                    val url = (auth.origin + "/api/song").toHttpUrl().newBuilder()
                    ids.forEach { url.addQueryParameter("id", it) }
                    http.newCall(Request.Builder().url(url.build()).header("X-ND-Authorization", "Bearer $bearer").build()).execute().use { response ->
                        check(response.isSuccessful)
                        val result = JSONArray(response.body?.string() ?: "[]")
                        for (i in 0 until result.length()) {
                            val row = result.getJSONObject(i)
                            row.put("cover", row.getString("id")).put("bitrate", row.optInt("bitRate"))
                            records[row.getString("id")] = decode(JSONArray().put(row)).first()
                        }
                    }
                }
                val songs = desired.map { records[it] ?: error(PiterfyStrings.get(R.string.connect_err_track)) }
                val media = songs.map { MappingUtil.mapMediaItem(it) }
                main.post {
                    if (guard == generation && identity() == auth.account && enabled && local() && snapshot?.optString("version") == version && SystemClock.elapsedRealtime() - lastOk < 9000) {
                        val live = player?.invoke() ?: return@post
                        if(com.eddyizm.tempus.service.PiterfyDJSession.holdQueue(songs,s.optInt("index")))live.pause()
                        if (media.isEmpty()) live.clearMediaItems()
                        else { live.setMediaItems(media, s.optInt("index"), s.optLong("position")); live.prepare() }
                        configure(live, s, true)
                        applied = version; applying = null
                        QueueRepository().insertAll(songs, true, 0)
                        changed()
                    } else if (applying == version) applying = null
                }
            } catch (_: Exception) {
                main.post { if (guard == generation && applying == version) {
                    applying = null; error = PiterfyStrings.get(R.string.connect_err_prepare); toast(error); changed()
                } }
            }
        }
    }

    private fun configure(p: Player, s: JSONObject, moved: Boolean) {
        com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive()
        if(!s.optBoolean("playing"))com.eddyizm.tempus.service.PiterfyDJSession.stopNarration()
        if (p.mediaItemCount > 0) {
            if (moved || p.currentMediaItemIndex != s.optInt("index") || kotlin.math.abs(p.currentPosition - s.optLong("position")) > 1500)
                p.seekTo(s.optInt("index"), s.optLong("position"))
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
        }
        p.repeatMode = s.optInt("repeat")
        p.shuffleModeEnabled = s.optBoolean("shuffle")
        p.playbackParameters = PlaybackParameters(s.optDouble("speed", 1.0).toFloat())
        p.volume = s.optDouble("volume", 1.0).toFloat()
        if(s.optBoolean("playing")&&!p.playWhenReady&&s.optLong("position")<1500)com.eddyizm.tempus.service.PiterfyDJSession.startCurrentIntroduction()
        p.playWhenReady = s.optBoolean("playing") && p.mediaItemCount > 0 && !com.eddyizm.tempus.service.PiterfyDJSession.isNarrating(p)
    }

    fun transfer(target: String) {
        val from = ownerOf(snapshot)
        if (snapshot == null || target == from) return
        moving = Moving(target, from)
        changed()   // „Przenoszę na…” od razu po stuknięciu, a nie po odpowiedzi serwera
        send("transfer", JSONObject().put("target", target))
    }

    /** Głośność aktywnego urządzenia w procentach. */
    fun volume(): Int = volumeWanted?.takeIf { SystemClock.elapsedRealtime() - volumeAt < 3000 }
        ?: ((snapshot?.optDouble("volume", 1.0) ?: 1.0) * 100).toInt()

    /** Ustawia głośność aktywnego urządzenia; szybkie zmiany (suwak, przytrzymany przycisk) łączą się w jedno polecenie. */
    fun setVolume(percent: Int) {
        volumeWanted = percent.coerceIn(0, 100); volumeAt = SystemClock.elapsedRealtime()
        main.removeCallbacks(sendVolume); main.postDelayed(sendVolume, 200)
        changed()
    }
    private val sendVolume = Runnable { volumeWanted?.let { command("volume", it.toLong()) } }

    /** Przyciski głośności telefonu, gdy gra inne urządzenie. */
    fun nudgeVolume(direction: Int) {
        if (!LanRemoteSession.isConnect() || movingId() != null) return
        setVolume(ConnectDevicePlan.nudge(volume(), direction))
        context?.let { PiterfyFeedback.info(it, it.getString(R.string.piterfy_devices_volume_value, LanRemoteSession.current().name, volume())) }
    }

    fun adopt() { report()?.let { send("adopt", JSONObject().put("target", device).put("state", it)) } }
    private fun send(action: String, extra: JSONObject = JSONObject()) {
        if (busy) { queued = { send(action, extra) }; return }
        val s = snapshot ?: return
        if (action == "transfer") moving = moving?.copy(sent = true)
        extra.put("action", action).put("version", s.getString("version")).put("requestId", UUID.randomUUID().toString())
        request("command", extra, true)
    }

    @JvmStatic fun command(name: String, value: Long) {
        val body = JSONObject()
        when (name) {
            "seek" -> body.put("position", value)
            "volume" -> body.put("value", value / 100.0)
            "repeat" -> body.put("value", value)
            "shuffle" -> body.put("enabled", value != 0L)
        }
        send(name, body)
    }
    @JvmStatic fun speed(speed: Float) { send("speed", JSONObject().put("value", speed.toDouble())) }
    @JvmStatic fun songs(songs: List<Child>, action: String, index: Int, position: Long) {
        if (action == "reorder") { toast(PiterfyStrings.get(R.string.connect_err_reorder)); return }
        if (songs.size > 500) { toast(PiterfyStrings.get(R.string.connect_err_queue_limit)); return }
        val items = JSONArray(); songs.forEach { items.put(encode(it)) }
        send("edit", JSONObject().put("edit", action).put("items", items).put("index", index).put("position", position))
    }
    @JvmStatic fun edit(action: String, from: Int, to: Int) {
        send("edit", JSONObject().put("edit", action).put("from", from).put("to", to).put("index", from))
    }
    @JvmStatic fun removeUndoable(index:Int,done:java.util.function.Consumer<JSONObject>){
        val state=snapshot?:return
        if(busy){toast(PiterfyStrings.get(R.string.connect_err_busy));return}
        val items=state.optJSONArray("items")?:return
        if(index !in 0 until items.length()||index==state.optInt("index"))return
        val song=items.getJSONObject(index);val identity=identity()
        val body=JSONObject().put("action","edit").put("edit","remove").put("from",index).put("to",index+1)
            .put("version",state.getString("version")).put("requestId",UUID.randomUUID().toString())
        request("command",body,true){next->done.accept(JSONObject().put("account",identity).put("version",next.getString("version")).put("song",song).put("index",index))}
    }
    @JvmStatic fun restoreRemoved(token:JSONObject){
        val state=snapshot?:return
        if(token.optString("account")!=identity()||token.optString("version")!=state.optString("version")){toast(PiterfyStrings.get(R.string.connect_err_not_restored));return}
        send("edit",JSONObject().put("edit","insert").put("index",token.getInt("index")).put("items",JSONArray().put(token.getJSONObject("song"))))
    }
    @JvmStatic fun unsupported() { toast(PiterfyStrings.get(R.string.connect_err_unsupported)) }
    private fun toast(message: String) { context?.let { PiterfyFeedback.infoLong(it, message)} }

    private fun encode(song: Child) = JSONObject().put("id", song.id).put("title", song.title.orEmpty().take(512))
        .put("artist", song.artist.orEmpty().take(512)).put("album", song.album.orEmpty().take(512))
        .put("albumId", song.albumId.orEmpty()).put("artistId", song.artistId.orEmpty()).put("cover", song.coverArtId.orEmpty())
        .put("type",if(com.eddyizm.tempus.util.PiterfyMedia.isPodcast(song))"podcast" else "music").put("suffix", song.suffix.orEmpty()).put("duration", song.duration ?: 0).put("bitrate", song.bitrate ?: 0)

    private fun decode(items: JSONArray): List<Child> = (0 until items.length()).map { i ->
        val row = items.getJSONObject(i)
        Child(row.getString("id"), type=row.optString("type","music"), title = row.optString("title"), artist = row.optString("artist"), album = row.optString("album"),
            albumId = row.optString("albumId").takeIf { it.isNotBlank() }, artistId = row.optString("artistId").takeIf { it.isNotBlank() },
            coverArtId = row.optString("cover").ifBlank { row.getString("id") }, duration = row.optInt("duration"),
            suffix = row.optString("suffix"), bitrate = row.optInt("bitrate"), genre = row.optString("genre"))
    }
}
