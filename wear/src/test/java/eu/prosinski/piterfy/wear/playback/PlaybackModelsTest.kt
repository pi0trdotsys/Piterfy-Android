package eu.prosinski.piterfy.wear.playback

import eu.prosinski.piterfy.wear.data.FakePrefs
import eu.prosinski.piterfy.wear.data.Library
import eu.prosinski.piterfy.wear.data.RadioStation
import eu.prosinski.piterfy.wear.data.Song
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingSnapshotTest {
    private val playing = NowPlayingSnapshot("T", "A", "c", true, 10_000, 100_000, 1_000)

    @Test fun `json w obie strony`() = assertEquals(playing, NowPlayingSnapshot.fromJson(playing.toJson()))

    @Test fun `uszkodzone dane to pusta migawka`() {
        assertEquals(NowPlayingSnapshot(), NowPlayingSnapshot.fromJson("śmieci"))
        assertEquals(NowPlayingSnapshot(), NowPlayingSnapshot.fromJson(null))
        assertFalse(NowPlayingSnapshot.fromJson("").hasTrack)
    }

    @Test fun `pozycja jest szacowana tylko gdy gra`() {
        assertEquals(15_000, playing.estimatedPositionMs(6_000))
        assertEquals(10_000, playing.copy(isPlaying = false).estimatedPositionMs(6_000))
    }

    @Test fun `pozycja nie przekracza dlugosci ani nie cofa sie`() {
        assertEquals(100_000, playing.estimatedPositionMs(10_000_000))
        assertEquals(10_000, playing.estimatedPositionMs(0))
    }

    @Test fun `radio bez dlugosci nie ma postepu`() {
        val radio = playing.copy(durationMs = 0)
        assertNull(radio.progress)
        assertEquals(10_000, radio.estimatedPositionMs(60_000))
    }

    @Test fun `postep jest w przedziale 0 do 1`() {
        assertEquals(0.1f, playing.progress!!, 0.001f)
        assertEquals(1f, playing.copy(positionMs = 500_000).progress!!, 0f)
    }

    @Test fun `magazyn zapisuje migawke`() {
        val store = NowPlayingStore(FakePrefs())
        assertFalse(store.load().hasTrack)
        store.save(playing)
        assertEquals(playing, store.load())
    }
}

class QueueEntryTest {
    private val library = mockk<Library>().also {
        every { it.streamUrl(any(), any()) } answers { "https://s/stream?id=${firstArg<String>()}&br=${secondArg<Int>()}" }
        every { it.coverUrl(any(), any()) } answers { firstArg<String>().takeIf { id -> id.isNotEmpty() }?.let { id -> "https://s/cover?id=$id" } }
    }

    @Test fun `utwor`() {
        val entry = QueueEntry.forSong(Song("s1", "Tytuł", "Artysta", "Album", "a1", "c1", 200), library, maxBitRate = 128)
        assertEquals("s1", entry.mediaId)
        assertEquals("https://s/stream?id=s1&br=128", entry.uri)
        assertEquals("https://s/cover?id=c1", entry.artworkUrl)
        assertEquals(200_000L, entry.durationMs)
        assertEquals("s1", entry.cacheKey)
        assertFalse(entry.isPodcast); assertFalse(entry.isLive)
    }

    @Test fun `odcinek podcastu strumieniuje przez streamId, ale ma wlasny identyfikator`() {
        val entry = QueueEntry.forSong(Song("e1", "Odcinek", isPodcast = true, streamId = "s9"), library)
        assertEquals("e1", entry.mediaId)
        assertTrue(entry.uri.contains("id=s9"))
        assertEquals("s9", entry.cacheKey)
        assertTrue(entry.isPodcast)
    }

    @Test fun `stacja radiowa to transmisja bez klucza pamieci`() {
        val entry = QueueEntry.forStation(RadioStation("7", "Jedynka", "http://r/1"))
        assertEquals("radio:7", entry.mediaId)
        assertEquals("http://r/1", entry.uri)
        assertTrue(entry.isLive)
        assertEquals("", entry.cacheKey)
    }

    @Test fun `lista utworow zachowuje kolejnosc`() {
        val songs = listOf(Song("a", "A"), Song("b", "B"), Song("c", "C"))
        assertEquals(listOf("a", "b", "c"), QueueEntry.forSongs(songs, library).map { it.mediaId })
    }
}
