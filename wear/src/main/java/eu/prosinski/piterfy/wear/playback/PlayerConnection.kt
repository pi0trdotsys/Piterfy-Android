package eu.prosinski.piterfy.wear.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Stan odtwarzacza dla ekranów (bez pozycji: tę ekran odpytuje sam, tylko gdy jest widoczny). */
data class NowPlayingUi(
    val connected: Boolean = false,
    val mediaId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val coverUrl: String = "",
    val isPlaying: Boolean = false,
    val isLive: Boolean = false,
    val durationMs: Long = 0,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queueSize: Int = 0,
    val buffering: Boolean = false,
) {
    val hasTrack get() = title.isNotEmpty()
}

/** Połączenie interfejsu z usługą odtwarzania przez MediaController; usługa żyje dłużej niż ekran. */
class PlayerConnection(private val context: Context) {
    private val state = MutableStateFlow(NowPlayingUi())
    val ui: StateFlow<NowPlayingUi> get() = state
    private var controller: MediaController? = null
    private val pending = mutableListOf<() -> Unit>()
    private var connecting = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { publish(player) }
    }

    /** Łączy się (idempotentnie). Operacje wywołane przed połączeniem czekają na jego koniec. */
    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            connecting = false
            val ready = try { future.get() } catch (e: Exception) { null } ?: return@addListener
            controller = ready
            ready.addListener(listener)
            publish(ready)
            pending.toList().forEach { it() }
            pending.clear()
        }, MoreExecutors.directExecutor())
    }

    private fun withController(block: (MediaController) -> Unit) {
        val ready = controller
        if (ready != null) { block(ready); return }
        pending += { controller?.let(block) }
        connect()
    }

    private fun publish(player: Player) {
        val meta = player.mediaMetadata
        val extras: Bundle? = meta.extras
        state.value = NowPlayingUi(
            connected = true,
            mediaId = player.currentMediaItem?.mediaId.orEmpty(),
            title = meta.title?.toString().orEmpty(),
            artist = meta.artist?.toString().orEmpty(),
            album = meta.albumTitle?.toString().orEmpty(),
            coverUrl = extras?.getString(QueueEntry.EXTRA_COVER).orEmpty(),
            isPlaying = player.isPlaying,
            isLive = extras?.getBoolean(QueueEntry.EXTRA_LIVE) == true,
            durationMs = player.duration.takeIf { it > 0 } ?: extras?.getLong(QueueEntry.EXTRA_DURATION_MS) ?: 0L,
            hasNext = player.hasNextMediaItem(),
            hasPrevious = player.hasPreviousMediaItem(),
            shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            queueSize = player.mediaItemCount,
            buffering = player.playbackState == Player.STATE_BUFFERING,
        )
    }

    /** Bieżąca pozycja w ms (0, gdy brak połączenia). */
    fun positionMs(): Long = controller?.currentPosition ?: 0L

    fun playAll(entries: List<QueueEntry>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (entries.isEmpty()) return
        withController {
            it.setMediaItems(entries.map(QueueEntry::toMediaItem), startIndex.coerceIn(0, entries.lastIndex), 0L)
            it.shuffleModeEnabled = shuffle
            it.prepare()
            it.play()
        }
    }

    fun playPause() = withController { if (it.isPlaying) it.pause() else it.play() }
    fun next() = withController { it.seekToNextMediaItem() }
    fun previous() = withController { if (it.currentPosition > 3000 || !it.hasPreviousMediaItem()) it.seekTo(0) else it.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) = withController { it.seekTo(ms) }
    fun seekBy(deltaMs: Long) = withController { it.seekTo((it.currentPosition + deltaMs).coerceAtLeast(0)) }
    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = withController {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
    fun stop() = withController { it.stop(); it.clearMediaItems() }
    fun addToQueue(entry: QueueEntry) = withController { it.addMediaItem(entry.toMediaItem()) }

    /** Tytuły kolejki z indeksem bieżącego elementu, do ekranu kolejki. */
    fun queue(): Pair<List<MediaItem>, Int> {
        val c = controller ?: return emptyList<MediaItem>() to 0
        return List(c.mediaItemCount) { c.getMediaItemAt(it) } to c.currentMediaItemIndex
    }

    fun playQueueIndex(index: Int) = withController { it.seekTo(index, 0L); it.play() }

    fun release() {
        controller?.removeListener(listener)
        controller?.release()
        controller = null
    }
}
