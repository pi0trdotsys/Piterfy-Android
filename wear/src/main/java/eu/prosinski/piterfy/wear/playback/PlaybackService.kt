package eu.prosinski.piterfy.wear.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import eu.prosinski.piterfy.wear.MainActivity
import eu.prosinski.piterfy.wear.complication.NowPlayingComplicationService
import eu.prosinski.piterfy.wear.graph
import eu.prosinski.piterfy.wear.tile.NowPlayingTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Usługa odtwarzania zegarka: ExoPlayer + MediaSession, powiadomienie z przyciskami i sterowanie z tarczy, kafelka
 * i komplikacji. Zapisuje migawkę „teraz gra” (Tile, komplikacja), wznawia odcinki podcastów od miejsca, w którym
 * skończono, i zapisuje ich postęp na serwerze Piterfy.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var player: ExoPlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private var lastSavedPodcast: String? = null
    private var saving = false
    private var resumeGuard = 0

    private val tick = object : Runnable {
        override fun run() {
            player?.let { if (it.isPlaying) { saveProgress(it); publishSnapshot(it, notifyWidgets = false) } }
            handler.postDelayed(this, PROGRESS_EVERY_MS)
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                )
            ) publishSnapshot(player, notifyWidgets = true)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) player?.let(::saveProgress)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            resumePodcast(mediaItem)
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) scrobblePrevious()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val graph = graph
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(graph.playbackDataSource))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exo.addListener(listener)
        player = exo
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, exo).setSessionActivity(open).build()
        setMediaNotificationProvider(WearNotificationProvider(this, open))
        handler.postDelayed(tick, PROGRESS_EVERY_MS)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Przesunięcie aplikacji z listy ostatnich zatrzymuje odtwarzanie, żeby nie grało „w tle bez śladu”. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        player?.let { saveProgress(it); it.removeListener(listener) }
        session?.release()
        player?.release()
        session = null
        player = null
        scope.cancel()
        super.onDestroy()
    }

    private fun isPodcast(item: MediaItem?) = item?.mediaMetadata?.extras?.getBoolean(QueueEntry.EXTRA_PODCAST) == true

    private fun saveProgress(p: Player) {
        val item = p.currentMediaItem
        if (!isPodcast(item) || item == null || saving) return
        val duration = p.duration.takeIf { it > 0 } ?: item.mediaMetadata.extras?.getLong(QueueEntry.EXTRA_DURATION_MS) ?: 0L
        val position = p.currentPosition
        if (!eu.prosinski.piterfy.wear.data.ResumePolicy.shouldSave(position, duration)) return
        saving = true
        scope.launch {
            try { graph.progress.save(item.mediaId, position, duration) } catch (_: Exception) { /* offline: następny zapis nadrobi */ }
            saving = false
        }
    }

    private fun resumePodcast(item: MediaItem?) {
        lastSavedPodcast = if (isPodcast(item)) item?.mediaId else null
        if (!isPodcast(item) || item == null) return
        val guard = ++resumeGuard
        val id = item.mediaId
        scope.launch {
            val progress = try { graph.progress.refresh()[id] } catch (_: Exception) { graph.progress.cached[id] }
            val p = player ?: return@launch
            if (guard != resumeGuard || p.currentMediaItem?.mediaId != id) return@launch
            eu.prosinski.piterfy.wear.data.ResumePolicy.resumeAt(progress, p.currentPosition)?.let { p.seekTo(it) }
        }
    }

    private var lastScrobbled: String? = null

    private fun scrobblePrevious() {
        // zakończony utwór nie jest już bieżący; scrobble idzie za bieżącym, żeby nie trzymać własnej kolejki
        val id = lastScrobbled ?: return
        scope.launch { try { graph.library.scrobble(id, submission = true) } catch (_: Exception) { } }
    }

    private fun publishSnapshot(p: Player, notifyWidgets: Boolean) {
        val item = p.currentMediaItem
        val extras = item?.mediaMetadata?.extras
        lastScrobbled = if (item == null || isPodcast(item) || item.mediaId.startsWith("radio:")) null else item.mediaId
        val snapshot = NowPlayingSnapshot(
            title = item?.mediaMetadata?.title?.toString().orEmpty(),
            artist = item?.mediaMetadata?.artist?.toString().orEmpty(),
            coverUrl = extras?.getString(QueueEntry.EXTRA_COVER).orEmpty(),
            isPlaying = p.isPlaying,
            positionMs = p.currentPosition.coerceAtLeast(0),
            durationMs = if (extras?.getBoolean(QueueEntry.EXTRA_LIVE) == true) 0 else (p.duration.takeIf { it > 0 } ?: extras?.getLong(QueueEntry.EXTRA_DURATION_MS) ?: 0L),
            updatedAt = System.currentTimeMillis(),
        )
        graph.nowPlayingStore.save(snapshot)
        if (notifyWidgets) {
            NowPlayingTileService.requestUpdate(this)
            NowPlayingComplicationService.requestUpdate(this)
        }
    }

    private companion object { const val PROGRESS_EVERY_MS = 15_000L }
}
