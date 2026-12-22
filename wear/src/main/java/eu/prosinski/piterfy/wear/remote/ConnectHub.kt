package eu.prosinski.piterfy.wear.remote

import android.content.Context
import android.os.Build
import android.provider.Settings
import eu.prosinski.piterfy.wear.data.Account
import eu.prosinski.piterfy.wear.data.Library
import eu.prosinski.piterfy.wear.data.PiterfyServer
import eu.prosinski.piterfy.wear.data.SubsonicException
import eu.prosinski.piterfy.wear.data.WearSettings
import eu.prosinski.piterfy.wear.playback.PlayerConnection
import eu.prosinski.piterfy.wear.playback.PlayerSnapshot
import eu.prosinski.piterfy.wear.playback.SharedItem
import eu.prosinski.piterfy.wear.playback.QueueEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray

/** Stan Connect dla ekranów: [readAt] to chwila odczytu (do szacowania pozycji), [error] to klucz komunikatu. */
data class ConnectUi(val state: ConnectState? = null, val readAt: Long = 0, val error: String? = null)

/**
 * Zegarek jako urządzenie Connect. Odpytuje serwer co 2 s, dopóki aplikacja jest na ekranie albo zegarek gra;
 * pokazuje, co gra gdzie indziej, i sam może być celem przeniesienia. Wszystko dzieje się na wątku głównym
 * (MediaController), sieć w funkcjach zawieszających.
 */
class ConnectHub(
    private val context: Context,
    piterfy: PiterfyServer,
    private val player: PlayerConnection,
    private val library: Library,
    private val settings: WearSettings,
    private val account: () -> Account?,
) {
    val deviceId = settings.deviceId
    private val client = ConnectClient(piterfy, deviceId, deviceName())
    private var planner = ConnectPlanner(deviceId)
    private var identity = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private var loop: Job? = null
    private var failures = 0
    private var retryAt = 0L

    private val uiState = MutableStateFlow(ConnectUi())
    val ui: StateFlow<ConnectUi> get() = uiState

    /** Aplikacja jest na ekranie (nie w trybie ambient). */
    var visible = false
        set(value) {
            field = value
            if (value) scope.launch { tick() }
        }

    fun start() {
        if (loop != null) return
        loop = scope.launch {
            while (true) {
                // w tle rzadziej (bateria), ale w granicach, w których serwer uważa zegarek za obecny (12 s)
                delay(if (visible || planner.stopAck.isNotEmpty()) INTERVAL_MS else BACKGROUND_INTERVAL_MS)
                if (System.currentTimeMillis() >= retryAt) tick()
            }
        }
    }

    private suspend fun tick() = lock.withLock {
        val acc = account()
        val now = player.snapshot()
        // zatrzymane przed przeniesieniem gdzie indziej musi jeszcze to potwierdzić, nawet z wygaszonym ekranem
        if (acc == null || (!visible && !now.local.playing && planner.stopAck.isEmpty())) {
            planner.idle()
            if (uiState.value != ConnectUi()) uiState.value = ConnectUi()
            return@withLock
        }
        val current = "${acc.origin}|${acc.user}"
        if (current != identity) { identity = current; planner = ConnectPlanner(deviceId) }
        // usługa odtwarzania jest potrzebna, żeby wiedzieć, co gra, i przyjąć przeniesienie
        player.connect()
        val report = now.report.takeIf { now.local.shareable }
        attempt {
            val state = try {
                client.poll(report, planner.applied, planner.stopAck)
            } catch (e: SubsonicException) {
                // serwer odmawia (np. to nie Piterfy): nie logujemy się co 2 s; zanik sieci bez przerwy
                failures = (failures + 1).coerceAtMost(5)
                retryAt = System.currentTimeMillis() + (2000L shl failures).coerceAtMost(60_000L)
                throw e
            }
            failures = 0
            retryAt = 0
            handle(state, now.local.takeIf { report != null })
        }
    }

    /** Odczyt od razu (przycisk „Spróbuj ponownie”). */
    fun refresh() { retryAt = 0; scope.launch { tick() } }

    /**
     * Wybór muzyki, gdy gra inne urządzenie: jak w Spotify trafia tam. Zwraca false, gdy ma zagrać na zegarku.
     */
    fun playElsewhere(entries: List<QueueEntry>, index: Int, shuffle: Boolean): Boolean {
        val state = uiState.value.takeIf { it.error == null }?.state
        if (!playsElsewhere(state, deviceId)) { planner.chosen(); return false }
        val items = entries.map { SharedItem(it.cacheKey, it.title, it.artist, it.album, it.albumId, it.coverArt, it.durationMs / 1000, it.isPodcast, it.isLive) }
        val (queue, at) = remoteQueue(if (shuffle) items.shuffled() else items, if (shuffle) 0 else index)
        if (!PlayerSnapshot.of(queue, at, 0, true, 0, false, 1f, 1f).local.shareable) return false
        send { replace(it, JsonArray(queue.map(SharedItem::json)), at) }
        return true
    }

    /** Polecenie z ekranu (pauza, następny, przeniesienie…). */
    fun send(block: suspend ConnectClient.(ConnectState) -> ConnectState) {
        scope.launch {
            lock.withLock {
                val state = uiState.value.state ?: return@withLock
                attempt { handle(client.block(state), null) }
            }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val key = when {
                e is SubsonicException && e.isAuth -> "auth"
                e is SubsonicException && e.code == 0 -> "https"
                e is SubsonicException -> ConnectParser.reasonKey(e.message)
                else -> "network"
            }
            uiState.value = uiState.value.copy(error = key)
        }
    }

    private suspend fun handle(state: ConnectState, reported: LocalPlayback?) {
        uiState.value = ConnectUi(state, System.currentTimeMillis())
        val now = player.snapshot()
        val plan = planner.plan(state, now.local, reported)
        if (plan.pause) player.pause()
        if (plan.apply) {
            player.applyRemote(
                state.items.map(::entry), state.index, state.positionMs, plan.play || (state.playing && !plan.startPaused),
                state.repeat, state.shuffle, state.speed.toFloat(), state.volume.toFloat(), plan.moved,
            )
            planner.confirm(state.version)
        }
        if (plan.pauseOther) handleCommand(client.play(state, false))
        if (plan.takeOver) handleCommand(client.command(state, "transfer", mapOf("target" to deviceId)))
        if (plan.adopt) now.report?.let { handleCommand(client.command(state, "adopt", mapOf("target" to deviceId, "state" to it))) }
    }

    /** Odpowiedź na polecenie wysłane przez samego planistę: tylko odświeża ekran, decyzje zapadną przy następnym odczycie. */
    private fun handleCommand(state: ConnectState) { uiState.value = ConnectUi(state, System.currentTimeMillis()) }

    private fun entry(item: ConnectItem): QueueEntry = QueueEntry(
        mediaId = item.id,
        uri = library.streamUrl(item.id, settings.maxBitRate),
        title = item.title,
        artist = item.artist,
        album = item.album,
        artworkUrl = library.coverUrl(item.coverArt.ifEmpty { item.id }),
        durationMs = item.durationSec * 1000L,
        isPodcast = item.isPodcast,
        cacheKey = item.id,
        coverArt = item.coverArt,
        albumId = item.albumId,
        itemJson = item.raw,
    )

    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private companion object {
        const val INTERVAL_MS = 2_000L
        const val BACKGROUND_INTERVAL_MS = 5_000L
    }
}
