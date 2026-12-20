package eu.prosinski.piterfy.wear.ui

import eu.prosinski.piterfy.wear.data.SubsonicException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

class UiLogicTest {
    @Test fun `format czasu`() {
        assertEquals("", formatDuration(0)); assertEquals("0:09", formatDuration(9)); assertEquals("3:05", formatDuration(185))
        assertEquals("1:01:01", formatDuration(3661)); assertEquals("0:00", formatPosition(0)); assertEquals("1:30", formatPosition(90_000))
        assertEquals("0:00", formatPosition(-5))
    }

    @Test fun `rodzaje bledow`() {
        assertEquals(ErrorKind.Auth, ErrorKind.of(SubsonicException(40, "x")))
        assertEquals(ErrorKind.Auth, ErrorKind.of(SubsonicException(401, "x")))
        assertEquals(ErrorKind.Offline, ErrorKind.of(UnknownHostException()))
        assertEquals(ErrorKind.Offline, ErrorKind.of(IOException()))
        assertEquals(ErrorKind.Server, ErrorKind.of(SubsonicException(500, "x")))
        assertEquals(ErrorKind.Server, ErrorKind.of(IllegalStateException()))
    }

    @Test fun `kazdy blad ma osobny komunikat`() = assertEquals(ErrorKind.values().size, ErrorKind.values().map { it.message }.toSet().size)

    @Test fun `trasy z identyfikatorami sa kodowane procentowo`() {
        assertEquals("album/a%2Fb", Routes.album("a/b"))
        assertEquals("album/al-1_2.3~x", Routes.album("al-1_2.3~x"))
        assertEquals("artist/%C5%BC%20%26%3F", Routes.artist("ż &?"))
        assertEquals("podcast/", Routes.podcast(""))
    }

    @Test fun `tryb ambient odswieza rzadko`() {
        assertEquals(60_000L, AmbientPolicy.tickMs(true)); assertEquals(1_000L, AmbientPolicy.tickMs(false))
    }

    @Test fun `przesuniecie przeciw wypaleniu jest male i cykliczne`() {
        val offsets = (0L..7L).map { AmbientPolicy.burnInOffset(it) }
        assertEquals(offsets.take(4), offsets.drop(4))
        offsets.forEach { (x, y) -> assert(x in -3..3 && y in -3..3) }
        assertEquals(4, offsets.toSet().size)
    }
}
