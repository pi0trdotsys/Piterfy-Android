package eu.prosinski.piterfy.wear.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import eu.prosinski.piterfy.wear.data.Library
import eu.prosinski.piterfy.wear.data.RadioStation
import eu.prosinski.piterfy.wear.data.Song

/** Jeden element kolejki w postaci czystych danych (testowalnej bez Androida); [toMediaItem] robi z niego element Media3. */
data class QueueEntry(
    val mediaId: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artworkUrl: String? = null,
    val durationMs: Long = 0,
    val isPodcast: Boolean = false,
    val isLive: Boolean = false,
    /** Klucz w pamięci podręcznej i na liście pobrań; puste dla radia. */
    val cacheKey: String = "",
) {
    @androidx.annotation.OptIn(UnstableApi::class)
    fun toMediaItem(): MediaItem {
        val extras = Bundle().apply {
            putBoolean(EXTRA_PODCAST, isPodcast)
            putBoolean(EXTRA_LIVE, isLive)
            putLong(EXTRA_DURATION_MS, durationMs)
            putString(EXTRA_COVER, artworkUrl)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(title).setArtist(artist).setAlbumTitle(album.ifEmpty { null })
            .setIsPlayable(true).setIsBrowsable(false).setExtras(extras)
            .apply { artworkUrl?.let { setArtworkUri(Uri.parse(it)) } }
            .build()
        return MediaItem.Builder().setMediaId(mediaId).setUri(uri).setMediaMetadata(metadata)
            .apply { if (cacheKey.isNotEmpty()) setCustomCacheKey(cacheKey) }.build()
    }

    companion object {
        const val EXTRA_PODCAST = "piterfy.podcast"
        const val EXTRA_LIVE = "piterfy.live"
        const val EXTRA_DURATION_MS = "piterfy.durationMs"
        const val EXTRA_COVER = "piterfy.cover"

        fun forSong(song: Song, library: Library, maxBitRate: Int = 0) = QueueEntry(
            mediaId = song.id, uri = library.streamUrl(song.mediaId, maxBitRate), title = song.title,
            artist = song.artist, album = song.album, artworkUrl = library.coverUrl(song.coverArt),
            durationMs = song.durationSec * 1000L, isPodcast = song.isPodcast, cacheKey = song.mediaId,
        )

        fun forStation(station: RadioStation) = QueueEntry(
            mediaId = "radio:${station.id}", uri = station.streamUrl, title = station.name, artist = "Radio", isLive = true,
        )

        fun forSongs(songs: List<Song>, library: Library, maxBitRate: Int = 0) = songs.map { forSong(it, library, maxBitRate) }
    }
}
