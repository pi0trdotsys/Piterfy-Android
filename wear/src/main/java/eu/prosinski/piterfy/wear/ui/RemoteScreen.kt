package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.graph

/**
 * Urządzenia: co gra w Piterfy Connect (telefon, przeglądarka, zegarek), sterowanie tym i przenoszenie odtwarzania,
 * także na zegarek. Stan i polecenia obsługuje [eu.prosinski.piterfy.wear.remote.ConnectHub].
 */
@Composable
fun RemoteScreen() {
    val g = LocalContext.current.graph
    val hub = g.hub
    val ui by hub.ui.collectAsState()
    LaunchedEffect(Unit) { hub.refresh() }

    val retry = stringResource(R.string.action_retry)
    val s = ui.state
    val here = stringResource(R.string.remote_play_here)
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
        ui.error?.let { messageRow(messages.getValue(it)); if (it == "network" || it == "other") listRow(spec, retry) { hub.refresh() } }
        if (s == null) { if (ui.error == null) messageRow(searching) } else {
            if (s.pending) messageRow(messages.getValue("pending"))
            val item = s.current
            if (s.hasOwner && item != null) {
                val elapsed = System.currentTimeMillis() - ui.readAt
                val position = s.estimatedPositionMs(elapsed)
                listRow(spec, item.title, listOf(item.artist, "${formatPosition(position)} / ${formatDuration(item.durationSec)}").filter { it.isNotBlank() }.joinToString(" · "), icon = if (s.playing) R.drawable.ic_pause else R.drawable.ic_play) {
                    hub.send { c -> play(c, !c.playing) }
                }
                messageRow("$playingOn ${s.ownerDevice?.name.orEmpty()}")
                listRow(spec, previous, icon = R.drawable.ic_previous) { hub.send { c -> previous(c) } }
                if (s.playing) listRow(spec, pause, icon = R.drawable.ic_pause) { hub.send { c -> play(c, false) } }
                else listRow(spec, play, icon = R.drawable.ic_play) { hub.send { c -> play(c, true) } }
                if (s.hasNext) listRow(spec, next, icon = R.drawable.ic_next) { hub.send { c -> next(c) } }
                listRow(spec, volumeUp, "${(s.volume * 100).toInt()}%", icon = R.drawable.ic_volume_up) { hub.send { c -> volume(c, c.volume + 0.1) } }
                listRow(spec, volumeDown, icon = R.drawable.ic_volume_down) { hub.send { c -> volume(c, c.volume - 0.1) } }
                listRow(spec, shuffle, if (s.shuffle) on else off, icon = R.drawable.ic_shuffle) { hub.send { c -> shuffle(c, !c.shuffle) } }
                listRow(spec, repeat, listOf(off, "∞", "1")[s.repeat.coerceIn(0, 2)], icon = R.drawable.ic_repeat) { hub.send { c -> repeat(c, (c.repeat + 1) % 3) } }
            } else messageRow(none)
            val targets = s.devices.filter { it.online && it.kind != "remote" && it.id != s.owner }
            if (targets.isNotEmpty() && !s.pending) {
                item { androidx.wear.compose.material3.ListHeader { androidx.wear.compose.material3.Text(devicesTitle) } }
                targets.forEach { d ->
                    listRow(spec, if (d.id == hub.deviceId) here else "$moveHere ${d.name}", d.output, icon = R.drawable.ic_cast) { hub.send { c -> transfer(c, d.id) } }
                }
            }
        }
    }
}
