package com.eddyizm.tempus.util

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyEndpointSupportTest {
    private var now = 1_000_000L
    private val server = "https://piterfy.example:443/rest"

    private class MemoryStore(var text: String? = null) : PiterfyEndpointSupport.Store {
        var saves = 0
        override fun load() = text
        override fun save(text: String) { this.text = text; saves++ }
    }

    private fun support(store: PiterfyEndpointSupport.Store? = null) = PiterfyEndpointSupport({ now }, store)

    @Test
    fun a501IsRememberedAndSkipsTheNextCall() {
        val s = support()
        assertFalse(s.isUnsupported(server, "getNewestPodcasts"))
        assertTrue(s.record(server, "getNewestPodcasts", 501, hasIdParam = false))
        assertTrue(s.isUnsupported(server, "getNewestPodcasts"))
        assertFalse("inna funkcja tego samego serwera nie jest dotknięta", s.isUnsupported(server, "getAlbumList2"))
    }

    @Test
    fun a501IsRememberedForAnyNonBinaryEndpointEvenWithAnId() {
        assertTrue(support().record(server, "deletePodcastChannel", 501, hasIdParam = true))
    }

    @Test
    fun serverFailuresAndNetworkStatusesNeverMarkAnEndpointUnsupported() {
        val s = support()
        for (code in listOf(200, 204, 301, 400, 401, 403, 408, 429, 500, 502, 503, 504)) {
            assertFalse("status $code", s.record(server, "getNewestPodcasts", code, hasIdParam = false))
        }
        assertFalse(s.isUnsupported(server, "getNewestPodcasts"))
    }

    @Test
    fun a404MarksOnlyOptionalListEndpointsWithoutAnId() {
        val s = support()
        assertTrue(s.record(server, "getPodcasts", 404, hasIdParam = false))
        assertTrue(s.record(server, "getInternetRadioStations", 404, hasIdParam = false))
        // 404 dla zwykłej funkcji albo z identyfikatorem to najpewniej „nie ma takiego obiektu”, a nie brak funkcji
        assertFalse(s.record(server, "getAlbum", 404, hasIdParam = true))
        assertFalse(s.record(server, "getPlaylist", 404, hasIdParam = false))
        assertFalse(s.record(server, "getPodcasts", 404, hasIdParam = true))
        assertFalse(s.isUnsupported(server, "getAlbum"))
    }

    @Test
    fun binaryEndpointsAreNeverRemembered() {
        val s = support()
        for (e in listOf("stream", "download", "getCoverArt", "getAvatar", "hls")) {
            assertFalse(e, s.record(server, e, 501, hasIdParam = true))
            assertFalse(e, s.record(server, e, 404, hasIdParam = true))
        }
    }

    @Test
    fun theMemoryExpiresAfterADay() {
        val s = support()
        s.record(server, "getNewestPodcasts", 501, false)
        now += PiterfyEndpointSupport.TTL_MS - 1
        assertTrue(s.isUnsupported(server, "getNewestPodcasts"))
        now += 1
        assertFalse("po dobie funkcja jest pytana ponownie (serwer mógł zostać zaktualizowany)", s.isUnsupported(server, "getNewestPodcasts"))
    }

    @Test
    fun anotherServerStartsWithAClearSlate() {
        val s = support()
        s.record(server, "getNewestPodcasts", 501, false)
        assertFalse(s.isUnsupported("https://other.example:443/rest", "getNewestPodcasts"))
        assertFalse(s.isUnsupported("http://piterfy.example:80/rest", "getNewestPodcasts"))
    }

    @Test
    fun clearForgetsOneServerOrAll() {
        val s = support()
        val other = "https://other.example:443/rest"
        s.record(server, "getNewestPodcasts", 501, false)
        s.record(other, "getNewestPodcasts", 501, false)
        s.clear(server)
        assertFalse(s.isUnsupported(server, "getNewestPodcasts"))
        assertTrue(s.isUnsupported(other, "getNewestPodcasts"))
        s.clear()
        assertFalse(s.isUnsupported(other, "getNewestPodcasts"))
    }

    @Test
    fun theMemorySurvivesARestartThroughTheStore() {
        val store = MemoryStore()
        support(store).record(server, "getNewestPodcasts", 501, false)
        assertTrue(store.saves > 0)

        val restarted = support(store)
        assertTrue(restarted.isUnsupported(server, "getNewestPodcasts"))
        now += PiterfyEndpointSupport.TTL_MS + 1
        assertFalse("wygasły wpis nie wraca po restarcie", support(store).isUnsupported(server, "getNewestPodcasts"))
    }

    @Test
    fun corruptedStoreLinesAreIgnored() {
        val good = now + 5_000
        val store = MemoryStore("garbage\n\t\nabc\tkey\n$good\t$server\tgetNewestPodcasts\n$good\tnoendpoint\n$good\t\tx\n")
        val s = support(store)
        assertTrue(s.isUnsupported(server, "getNewestPodcasts"))
        assertFalse(s.isUnsupported(server, "noendpoint"))
    }

    @Test
    fun aFailingStoreNeverBreaksTheCall() {
        val broken = object : PiterfyEndpointSupport.Store {
            override fun load(): String? = throw IllegalStateException("prefs")
            override fun save(text: String) = throw IllegalStateException("prefs")
        }
        val s = support(broken)
        assertTrue(s.record(server, "getNewestPodcasts", 501, false))
        assertTrue(s.isUnsupported(server, "getNewestPodcasts"))
    }

    @Test
    fun theMemoryIsBounded() {
        val s = support()
        repeat(PiterfyEndpointSupport.MAX_ENTRIES + 10) { s.record("https://h$it.example:443/rest", "getNewestPodcasts", 501, false) }
        assertFalse(s.isUnsupported("https://h0.example:443/rest", "getNewestPodcasts"))
        assertTrue(s.isUnsupported("https://h${PiterfyEndpointSupport.MAX_ENTRIES + 9}.example:443/rest", "getNewestPodcasts"))
    }

    @Test
    fun parsesEndpointAndServerFromSubsonicUrls() {
        val plain = "https://piterfy.example/rest/getNewestPodcasts?c=Tempus&count=20".toHttpUrl()
        assertEquals("getNewestPodcasts", PiterfyEndpointSupport.endpointName(plain))
        assertEquals("https://piterfy.example:443/rest", PiterfyEndpointSupport.serverKey(plain))

        val view = "http://192.168.1.5:4533/rest/getPodcasts.view?u=a".toHttpUrl()
        assertEquals("getPodcasts", PiterfyEndpointSupport.endpointName(view))
        assertEquals("http://192.168.1.5:4533/rest", PiterfyEndpointSupport.serverKey(view))

        val prefixed = "https://host.example/navidrome/rest/ping".toHttpUrl()
        assertEquals("ping", PiterfyEndpointSupport.endpointName(prefixed))
        assertEquals("https://host.example:443/navidrome/rest", PiterfyEndpointSupport.serverKey(prefixed))
    }

    @Test
    fun nonSubsonicUrlsAreIgnored() {
        for (u in listOf("https://h.example/piterfy-api/radar", "https://h.example/auth/login", "https://h.example/rest/", "https://h.example/rest/a/b")) {
            assertNull(u, PiterfyEndpointSupport.endpointName(u.toHttpUrl()))
            assertNull(u, PiterfyEndpointSupport.serverKey(u.toHttpUrl()))
        }
    }
}
