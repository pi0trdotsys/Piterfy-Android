package eu.prosinski.piterfy.wear.data

/** Modele biblioteki na zegarku: małe, niemutowalne, bez zależności od Androida (testy jednostkowe). */

data class Song(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val albumId: String = "",
    val coverArt: String = "",
    val durationSec: Int = 0,
    val track: Int = 0,
    /** Odcinek podcastu: odtwarzanie wznawia się od miejsca, w którym skończono. */
    val isPodcast: Boolean = false,
    val channelId: String = "",
    val channelTitle: String = "",
    /** Identyfikator strumienia, gdy różni się od [id] (odcinek podcastu); puste = użyj [id]. */
    val streamId: String = "",
) {
    /** Identyfikator, pod którym serwer wydaje plik audio. */
    val mediaId: String get() = streamId.ifEmpty { id }
}

data class Album(
    val id: String,
    val name: String,
    val artist: String = "",
    val artistId: String = "",
    val coverArt: String = "",
    val songCount: Int = 0,
    val year: Int = 0,
)

data class Artist(
    val id: String,
    val name: String,
    val coverArt: String = "",
    val albumCount: Int = 0,
)

data class Playlist(
    val id: String,
    val name: String,
    val songCount: Int = 0,
    val coverArt: String = "",
)

data class PodcastChannel(
    val id: String,
    val title: String,
    val coverArt: String = "",
    val description: String = "",
    val episodes: List<Song> = emptyList(),
)

data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val homepageUrl: String = "",
)

data class Starred(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val songs: List<Song> = emptyList(),
)

data class SearchResult(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val songs: List<Song> = emptyList(),
) {
    val isEmpty get() = artists.isEmpty() && albums.isEmpty() && songs.isEmpty()
}

/** Rodzaje list albumów z `getAlbumList2`. */
enum class AlbumListType(val wire: String) {
    Newest("newest"), Recent("recent"), Frequent("frequent"), Random("random"), AlphabeticalByName("alphabeticalByName"), Starred("starred")
}
