package eu.prosinski.piterfy.wear.ui

import android.content.Context
import androidx.navigation.NavController
import eu.prosinski.piterfy.wear.data.RadioStation
import eu.prosinski.piterfy.wear.data.Song
import eu.prosinski.piterfy.wear.graph
import eu.prosinski.piterfy.wear.playback.QueueEntry

/** Uruchamia odtwarzanie listy utworów (od [index]) i przechodzi do ekranu „Teraz gra”. */
fun playSongs(context: Context, nav: NavController, songs: List<Song>, index: Int = 0, shuffle: Boolean = false) {
    if (songs.isEmpty()) return
    val g = context.graph
    val entries = QueueEntry.forSongs(songs, g.library, g.settings.maxBitRate)
    if (g.hub.playElsewhere(entries, index, shuffle)) { nav.navigate(Routes.REMOTE); return }
    g.player.connect()
    g.player.playAll(entries, index, shuffle)
    nav.navigate(Routes.NOW_PLAYING)
}

fun playStation(context: Context, nav: NavController, station: RadioStation) {
    val g = context.graph
    g.player.connect()
    g.player.playAll(listOf(QueueEntry.forStation(station)))
    nav.navigate(Routes.NOW_PLAYING)
}

fun formatDuration(seconds: Int): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatPosition(ms: Long): String = formatDuration((ms / 1000).toInt().coerceAtLeast(0)).ifEmpty { "0:00" }
