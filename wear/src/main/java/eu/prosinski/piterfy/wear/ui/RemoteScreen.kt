package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.data.SubsonicException
import eu.prosinski.piterfy.wear.graph
import eu.prosinski.piterfy.wear.remote.ConnectParser
import eu.prosinski.piterfy.wear.remote.ConnectState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pilot: steruje odtwarzaniem na telefonie albo w przeglądarce przez Piterfy Connect. Zegarek tylko odpytuje serwer
 * i wysyła polecenia; nie przejmuje kolejki. Odpytywanie trwa wyłącznie, gdy ten ekran jest widoczny.
 */
@Composable
fun RemoteScreen() {
    val g = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ConnectState?>(null) }
    var readAt by remember { mutableLongStateOf(0L) }
    var errorKey by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableLongStateOf(0L) }
    var busy by remember { mutableStateOf(false) }

    fun fail(e: Throwable) {
        errorKey = when {
            e is SubsonicException && e.isAuth -> "auth"
            e is SubsonicException && e.code == 0 -> "https"
            e is SubsonicException -> ConnectParser.reasonKey(e.message)
            else -> "network"
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            try {
                if (!busy) { state = g.connect.poll(); readAt = System.currentTimeMillis(); errorKey = null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
            tick++
            delay(2000)
        }
    }

    fun send(block: suspend (ConnectState) -> ConnectState) {
        val current = state ?: return
        if (busy) return
        busy = true
        scope.launch {
            try { state = block(current); readAt = System.currentTimeMillis(); errorKey = null } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e) }
            busy = false
        }
    }

    val retry = stringResource(R.string.action_retry)
    val s = state
    val messages = mapOf(
        "auth" to stringResource(R.string.error_auth), "https" to stringResource(R.string.remote_error_https),
        "network" to stringResource(R.string.error_offline), "changed" to stringResource(R.string.remote_error_changed),
        "pending" to stringResource(R.string.remote_error_pending), "offline" to stringResource(R.string.remote_error_offline),
        "choose" to stringResource(R.string.remote_error_choose), "other" to stringResource(R.string.error_server),
    )
    val none = stringResource(R.string.remote_nothing)
    val searching = stringResource(R.string.remote_searching)
    val playingOn = stringResource(R.string.remote_playing_on)
    val moveHere = stringResource(R.string.remote_move_to)
    val devicesTitle = stringResource(R.string.remote_devices)
    val pause = stringResource(R.string.now_pause)
    val play = stringResource(R.string.now_play)
    val next = stringResource(R.string.now_next)
    val previous = stringResource(R.string.now_previous)
    val shuffle = stringResource(R.string.action_shuffle)
    val repeat = stringResource(R.string.now_repeat)
    val volumeUp = stringResource(R.string.remote_volume_up)
    val volumeDown = stringResource(R.string.remote_volume_down)
    val on = stringResource(R.string.settings_on)
    val off = stringResource(R.string.settings_off)

    ScreenList(stringResource(R.string.home_remote)) { spec ->
        errorKey?.let { messageRow(messages.getValue(it)); if (it == "network" || it == "other") listRow(spec, retry) { tick++ } }
        if (s == null) { if (errorKey == null) messageRow(searching) } else {
            if (s.pending) messageRow(messages.getValue("pending"))
            val item = s.current
            if (s.hasOwner && item != null) {
                val elapsed = System.currentTimeMillis() - readAt
                val position = s.estimatedPositionMs(elapsed)
                listRow(spec, item.title, listOf(item.artist, "${formatPosition(position)} / ${formatDuration(item.durationSec)}").filter { it.isNotBlank() }.joinToString(" · "), icon = if (s.playing) R.drawable.ic_pause else R.drawable.ic_play) {
                    send { c -> g.connect.play(c, !c.playing) }
                }
                messageRow("$playingOn ${s.ownerDevice?.name.orEmpty()}")
                listRow(spec, previous, icon = R.drawable.ic_previous) { send { c -> g.connect.previous(c) } }
                if (s.playing) listRow(spec, pause, icon = R.drawable.ic_pause) { send { c -> g.connect.play(c, false) } }
                else listRow(spec, play, icon = R.drawable.ic_play) { send { c -> g.connect.play(c, true) } }
                if (s.hasNext) listRow(spec, next, icon = R.drawable.ic_next) { send { c -> g.connect.next(c) } }
                listRow(spec, volumeUp, "${(s.volume * 100).toInt()}%", icon = R.drawable.ic_volume_up) { send { c -> g.connect.volume(c, c.volume + 0.1) } }
                listRow(spec, volumeDown, icon = R.drawable.ic_volume_down) { send { c -> g.connect.volume(c, c.volume - 0.1) } }
                listRow(spec, shuffle, if (s.shuffle) on else off, icon = R.drawable.ic_shuffle) { send { c -> g.connect.shuffle(c, !c.shuffle) } }
                listRow(spec, repeat, listOf(off, "∞", "1")[s.repeat.coerceIn(0, 2)], icon = R.drawable.ic_repeat) { send { c -> g.connect.repeat(c, (c.repeat + 1) % 3) } }
            } else messageRow(none)
            val targets = s.devices.filter { it.online && it.kind != "remote" && it.id != s.owner }
            if (targets.isNotEmpty() && !s.pending) {
                item { androidx.wear.compose.material3.ListHeader { androidx.wear.compose.material3.Text(devicesTitle) } }
                targets.forEach { d -> listRow(spec, "$moveHere ${d.name}", d.output, icon = R.drawable.ic_cast) { send { c -> g.connect.command(c, "transfer", mapOf("target" to d.id)) } } }
            }
        }
    }
}
