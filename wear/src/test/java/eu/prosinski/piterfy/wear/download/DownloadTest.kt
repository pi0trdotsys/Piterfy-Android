package eu.prosinski.piterfy.wear.download

import eu.prosinski.piterfy.wear.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadMetaTest {
    @Test fun `metadane w obie strony`() {
        val song = Song("e1", "Tytuł ąę", "Artysta", "Album", "a1", "c1", 215, 0, true, "ch", "Audycja", "s9")
        val back = DownloadMeta.decode(DownloadMeta.encode(song))!!
        assertEquals(song.copy(track = 0), back)
        assertEquals("s9", back.mediaId)
    }

    @Test fun `puste lub uszkodzone dane to null`() {
        assertNull(DownloadMeta.decode(null)); assertNull(DownloadMeta.decode(ByteArray(0)))
        assertNull(DownloadMeta.decode("nie json".toByteArray())); assertNull(DownloadMeta.decode("{}".toByteArray()))
    }
}

class DownloadPlannerTest {
    @Test fun `szacunek zaklada najgorszy bitrate`() {
        assertEquals(200 * 40_000L, DownloadPlanner.estimateBytes(200))
        assertEquals(300 * 40_000L, DownloadPlanner.estimateBytes(0))
    }

    @Test fun `limit miejsca`() {
        assertTrue(DownloadPlanner.fits(0, 100, 100)); assertFalse(DownloadPlanner.fits(1, 100, 100))
        assertTrue(DownloadPlanner.fits(Long.MAX_VALUE / 2, 0, 1_000_000))
    }

    @Test fun `rozmiar czytelny`() {
        assertEquals("512 kB", DownloadPlanner.formatSize(512_000)); assertEquals("12 MB", DownloadPlanner.formatSize(12_345_678))
        assertEquals("1.5 GB", DownloadPlanner.formatSize(1_500_000_000)); assertEquals("0 kB", DownloadPlanner.formatSize(0))
    }
}
