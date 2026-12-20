package eu.prosinski.piterfy.wear.complication

import eu.prosinski.piterfy.wear.playback.NowPlayingSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplicationModelTest {
    private val snap = NowPlayingSnapshot("Bohemian Rhapsody", "Queen", "", true, 60_000, 360_000, 0)

    @Test fun `krotki tekst jest skracany z wielokropkiem`() {
        val m = ComplicationModel.from(snap, 0, "Piterfy")
        assertEquals("Bohemi…", m.shortText)
        assertEquals(ComplicationModel.SHORT_LIMIT, m.shortText.length)
        assertEquals("Bohemian Rhapsody", m.longTitle)
        assertEquals("Queen", m.longText)
    }

    @Test fun `krotki tytul zostaje bez zmian`() = assertEquals("Hit", ComplicationModel.from(snap.copy(title = "Hit"), 0, "P").shortText)

    @Test fun `pasek postepu rosnie z uplywem czasu gdy gra`() {
        val m = ComplicationModel.from(snap, 30_000, "P")
        assertTrue(m.hasProgress)
        assertEquals(90f, m.valueSec, 0.01f)
        assertEquals(360f, m.maxSec, 0.01f)
        assertEquals("1:30", m.elapsedText)
    }

    @Test fun `pauza zatrzymuje pasek`() = assertEquals(60f, ComplicationModel.from(snap.copy(isPlaying = false), 30_000, "P").valueSec, 0.01f)

    @Test fun `radio nie ma paska`() = assertFalse(ComplicationModel.from(snap.copy(durationMs = 0), 0, "P").hasProgress)

    @Test fun `gdy nic nie gra, pokazuje nazwe aplikacji`() {
        val m = ComplicationModel.from(NowPlayingSnapshot(), 0, "Piterfy")
        assertEquals("Piterfy", m.shortText); assertEquals("Piterfy", m.longTitle); assertFalse(m.isPlaying); assertFalse(m.hasProgress)
    }

    @Test fun `zegar z godzinami`() {
        assertEquals("1:01:01", ComplicationModel.clock(3_661_000))
        assertEquals("0:05", ComplicationModel.clock(5_000))
        assertEquals("0:00", ComplicationModel.clock(-5))
    }
}

class TileModelTest {
    private val snap = NowPlayingSnapshot("Tytuł", "Artysta", "", true, 50_000, 100_000, 0)

    @Test fun `kafelek z utworem`() {
        val m = TileModel.from(snap, 0, "Piterfy", "Nic nie gra")
        assertEquals("Tytuł", m.title); assertEquals("Artysta", m.subtitle); assertTrue(m.isPlaying); assertTrue(m.hasTrack)
        assertEquals(0.5f, m.progress!!, 0.001f)
    }

    @Test fun `pusty kafelek`() {
        val m = TileModel.from(NowPlayingSnapshot(), 0, "Piterfy", "Nic nie gra")
        assertEquals("Piterfy", m.title); assertEquals("Nic nie gra", m.subtitle); assertFalse(m.hasTrack); assertNull(m.progress)
    }

    @Test fun `odswiezanie tylko gdy gra z paskiem`() {
        assertEquals(30_000L, TileModel.freshnessMs(TileModel.from(snap, 0, "a", "b")))
        assertEquals(0L, TileModel.freshnessMs(TileModel.from(snap.copy(isPlaying = false), 0, "a", "b")))
        assertEquals(0L, TileModel.freshnessMs(TileModel.from(snap.copy(durationMs = 0), 0, "a", "b")))
    }
}
