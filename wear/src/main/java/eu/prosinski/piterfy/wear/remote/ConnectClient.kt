package eu.prosinski.piterfy.wear.remote

import eu.prosinski.piterfy.wear.data.PiterfyServer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.UUID

data class ConnectDevice(val id: String, val name: String, val kind: String, val output: String, val online: Boolean)

data class ConnectItem(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val albumId: String = "",
    val coverArt: String = "",
    val isPodcast: Boolean = false,
    /** Pozycja tak, jak przyszła z serwera; raport oddaje ją bez zmian. */
    val raw: String = "",
)

/** Migawka wspólnej sesji Connect (kolejka na urządzeniu, które aktualnie gra). Pozycja i czas w ms. */
data class ConnectState(
    val version: String,
    val owner: String,
    val pending: Boolean,
    val devices: List<ConnectDevice>,
    val items: List<ConnectItem>,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val repeat: Int,
    val shuffle: Boolean,
    val volume: Double,
    val speed: Double = 1.0,
    val pendingId: String = "",
    val pendingFrom: String = "",
    val pendingTo: String = "",
) {
    val current: ConnectItem? get() = items.getOrNull(index)
    val ownerDevice: ConnectDevice? get() = devices.firstOrNull { it.id == owner }
    val hasNext: Boolean get() = index < items.lastIndex || repeat == 2
    val hasPrevious: Boolean get() = index > 0 || positionMs >= 3000
    val hasOwner: Boolean get() = owner.isNotEmpty() && ownerDevice?.online == true

    /** Pozycja z uwzględnieniem czasu od ostatniego odczytu, dopóki gra (serwer zna tylko ostatnio potwierdzoną). */
    fun estimatedPositionMs(elapsedMs: Long): Long {
        val duration = (current?.durationSec ?: 0) * 1000L
        val raw = if (playing) positionMs + elapsedMs.coerceAtLeast(0) else positionMs
        return if (duration > 0) raw.coerceIn(0, duration) else raw.coerceAtLeast(0)
    }
}

object ConnectParser {
    fun state(o: JsonObject): ConnectState {
        fun s(x: JsonObject, k: String) = (x[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val devices = (o["devices"] as? JsonArray).orEmpty().mapNotNull { e ->
            val d = e as? JsonObject ?: return@mapNotNull null
            ConnectDevice(s(d, "id"), s(d, "name"), s(d, "kind"), s(d, "output"), (d["online"] as? JsonPrimitive)?.booleanOrNull == true)
        }
        val items = (o["items"] as? JsonArray).orEmpty().mapNotNull { e ->
            val i = e as? JsonObject ?: return@mapNotNull null
            ConnectItem(
                s(i, "id"), s(i, "title"), s(i, "artist"), s(i, "album"), (i["duration"] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: 0,
                albumId = s(i, "albumId"), coverArt = s(i, "cover"), isPodcast = s(i, "type") == "podcast", raw = i.toString(),
            )
        }
        val pending = o["pending"] as? JsonObject
        return ConnectState(
            version = s(o, "version"), owner = (o["owner"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            pending = pending != null, devices = devices, items = items,
            index = (o["index"] as? JsonPrimitive)?.intOrNull ?: 0,
            positionMs = (o["position"] as? JsonPrimitive)?.longOrNull ?: 0L,
            playing = (o["playing"] as? JsonPrimitive)?.booleanOrNull == true,
            repeat = (o["repeat"] as? JsonPrimitive)?.intOrNull ?: 0,
            shuffle = (o["shuffle"] as? JsonPrimitive)?.booleanOrNull == true,
            volume = (o["volume"] as? JsonPrimitive)?.doubleOrNull ?: 1.0,
            speed = (o["speed"] as? JsonPrimitive)?.doubleOrNull ?: 1.0,
            pendingId = pending?.let { s(it, "id") }.orEmpty(),
            pendingFrom = pending?.let { s(it, "from") }.orEmpty(),
            pendingTo = pending?.let { s(it, "to") }.orEmpty(),
        )
    }

    /** Treść polecenia dla serwera: [action] z dodatkowymi polami, wersją migawki i identyfikatorem (idempotencja). */
    fun command(state: ConnectState, action: String, requestId: String, extra: Map<String, Any> = emptyMap()): JsonObject {
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
            "action" to JsonPrimitive(action), "version" to JsonPrimitive(state.version), "requestId" to JsonPrimitive(requestId),
        )
        extra.forEach { (k, v) ->
            fields[k] = when (v) {
                is kotlinx.serialization.json.JsonElement -> v
                is Boolean -> JsonPrimitive(v)
                is Int -> JsonPrimitive(v)
                is Long -> JsonPrimitive(v)
                is Double -> JsonPrimitive(v)
                else -> JsonPrimitive(v.toString())
            }
        }
        return JsonObject(fields)
    }

    /** Opis błędu serwera Connect dla użytkownika (klucze `reason` z `connect_core.py`). */
    fun reasonKey(reason: String?): String = when (reason) {
        "session_changed" -> "changed"
        "transfer_pending" -> "pending"
        "device_offline" -> "offline"
        "choose_device" -> "choose"
        else -> "other"
    }
}

/** Zapytania zegarka do sesji Connect (urządzenie typu `wear`, które potrafi grać). */
class ConnectClient(private val server: PiterfyServer, private val deviceId: String = UUID.randomUUID().toString(), private val deviceName: String = "Zegarek") {
    /**
     * Sygnał obecności i odczyt stanu. [report] to własna kolejka (serwer przyjmie ją tylko od aktywnego urządzenia
     * i dla bieżącej [version]); [stopAck] potwierdza zatrzymanie przed przeniesieniem gdzie indziej.
     */
    suspend fun poll(report: JsonObject? = null, version: String = "", stopAck: String = ""): ConnectState {
        val device = JsonObject(mapOf(
            "id" to JsonPrimitive(deviceId), "name" to JsonPrimitive(deviceName.take(80)), "kind" to JsonPrimitive("wear"), "output" to JsonPrimitive(""),
        ))
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
            "device" to device, "version" to JsonPrimitive(version), "stopAck" to JsonPrimitive(stopAck),
        )
        report?.let { fields["report"] = it }
        return ConnectParser.state(server.post("poll", JsonObject(fields)))
    }

    suspend fun command(state: ConnectState, action: String, extra: Map<String, Any> = emptyMap()): ConnectState =
        ConnectParser.state(server.post("command", ConnectParser.command(state, action, UUID.randomUUID().toString(), extra)))

    suspend fun play(s: ConnectState, play: Boolean) = command(s, if (play) "play" else "pause")
    suspend fun next(s: ConnectState) = command(s, "next")
    suspend fun previous(s: ConnectState) = command(s, "previous")
    suspend fun seek(s: ConnectState, positionMs: Long) = command(s, "seek", mapOf("position" to positionMs))
    suspend fun volume(s: ConnectState, value: Double) = command(s, "volume", mapOf("value" to value.coerceIn(0.0, 1.0)))
    suspend fun shuffle(s: ConnectState, enabled: Boolean) = command(s, "shuffle", mapOf("enabled" to enabled))
    suspend fun repeat(s: ConnectState, mode: Int) = command(s, "repeat", mapOf("value" to mode.coerceIn(0, 2)))
    suspend fun transfer(s: ConnectState, target: String) = command(s, "transfer", mapOf("target" to target))
    /** Nowa kolejka na aktywnym urządzeniu, grana od [index]. */
    suspend fun replace(s: ConnectState, items: JsonArray, index: Int) =
        command(s, "edit", mapOf("edit" to "replace", "items" to items, "index" to index, "position" to 0))
    suspend fun selectIndex(s: ConnectState, index: Int) = command(s, "edit", mapOf("edit" to "select", "index" to index))
}
