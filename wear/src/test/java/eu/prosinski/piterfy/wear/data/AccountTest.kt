package eu.prosinski.piterfy.wear.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTest {
    @Test fun `token to md5 hasla z sola, wektor z dokumentacji Subsonic`() {
        assertEquals("26719a1196d2a940705a59634eb18eab", Account("https://x", "u", "sesame", "c19b2d").token)
    }

    @Test fun `ta sama sol daje stabilny token`() {
        val a = Account("https://x", "u", "p", "abc")
        assertEquals(a.token, a.copy().token)
        assertFalse(a.token == a.copy(salt = "abd").token)
    }

    @Test fun `origin obcina slash i sciezke rest`() {
        assertEquals("https://x.pl", Account("https://x.pl/", "u", "p", "s").origin)
        assertEquals("https://x.pl", Account("https://x.pl/rest", "u", "p", "s").origin)
        assertEquals("https://x.pl/navidrome", Account("https://x.pl/navidrome/", "u", "p", "s").origin)
    }

    @Test fun `isHttps rozpoznaje schemat`() {
        assertTrue(Account("HTTPS://x.pl", "u", "p", "s").isHttps)
        assertFalse(Account("http://x.pl", "u", "p", "s").isHttps)
    }

    @Test fun `normalizeServer dodaje https i przycina`() {
        assertEquals("https://music.example.com", Account.normalizeServer("  music.example.com/ "))
        assertEquals("http://10.0.2.2:4533", Account.normalizeServer("http://10.0.2.2:4533"))
        assertEquals("https://a.b:8443/nd", Account.normalizeServer("a.b:8443/nd/"))
    }

    @Test fun `normalizeServer odrzuca smieci`() {
        assertNull(Account.normalizeServer(""))
        assertNull(Account.normalizeServer("   "))
        assertNull(Account.normalizeServer("a b"))
        assertNull(Account.normalizeServer("ftp://x"))
        assertNull(Account.normalizeServer("https://"))
        assertNull(Account.normalizeServer("https:///x"))
    }

    @Test fun `sol jest losowa i szesnastkowa`() {
        val a = Salt.random()
        val b = Salt.random()
        assertEquals(16, a.length)
        assertTrue(a.all { it in "0123456789abcdef" })
        assertFalse(a == b)
    }
}
