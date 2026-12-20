package eu.prosinski.piterfy.wear.data

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class SubsonicApiTest {
    private val server = MockWebServer()
    private lateinit var api: SubsonicApi
    private lateinit var account: Account

    @Before fun setUp() {
        server.start()
        account = Account(server.url("/").toString().trimEnd('/'), "tester", "sesame", "c19b2d")
        api = SubsonicApi({ account }, OkHttpClient())
    }

    @After fun tearDown() { server.shutdown() }

    private fun enqueue(body: String, code: Int = 200) =
        server.enqueue(MockResponse().setResponseCode(code).setBody("""{"subsonic-response":{"status":"ok","version":"1.16.1"${if (body.isBlank()) "" else ",$body"}}}"""))

    @Test fun `zapytanie niesie dane logowania tokenem a nie haslem`() = runTest {
        enqueue("")
        api.ping()
        val url = server.takeRequest().requestUrl!!
        assertEquals("/rest/ping.view", url.encodedPath)
        assertEquals("tester", url.queryParameter("u"))
        assertEquals("26719a1196d2a940705a59634eb18eab", url.queryParameter("t"))
        assertEquals("c19b2d", url.queryParameter("s"))
        assertEquals("json", url.queryParameter("f"))
        assertEquals("PiterfyWear", url.queryParameter("c"))
        assertNull(url.queryParameter("p"))
        assertTrue(!url.toString().contains("sesame"))
    }

    @Test fun `adres serwera ze sciezka rest nie jest podwojony`() = runTest {
        account = account.copy(serverUrl = account.serverUrl + "/rest")
        enqueue("")
        api.ping()
        assertEquals("/rest/ping.view", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun `albumy sa pobierane z typem i rozmiarem`() = runTest {
        enqueue(""""albumList2":{"album":[{"id":"a","name":"A"}]}""")
        val albums = api.albums(AlbumListType.Newest, size = 7, offset = 14)
        val url = server.takeRequest().requestUrl!!
        assertEquals("getAlbumList2.view", url.pathSegments.last())
        assertEquals("newest", url.queryParameter("type"))
        assertEquals("7", url.queryParameter("size"))
        assertEquals("14", url.queryParameter("offset"))
        assertEquals("A", albums.single().name)
    }

    @Test fun `blad logowania Subsonic`() = runTest {
        server.enqueue(MockResponse().setBody("""{"subsonic-response":{"status":"failed","error":{"code":40,"message":"Wrong username or password"}}}"""))
        try { api.ping(); fail() } catch (e: SubsonicException) { assertTrue(e.isAuth) }
    }

    @Test fun `blad HTTP`() = runTest {
        server.enqueue(MockResponse().setResponseCode(502))
        try { api.ping(); fail() } catch (e: SubsonicException) { assertEquals(502, e.code) }
    }

    @Test fun `brak konta to blad uwierzytelnienia`() = runTest {
        val empty = SubsonicApi({ null }, OkHttpClient())
        try { empty.ping(); fail() } catch (e: SubsonicException) { assertTrue(e.isAuth) }
    }

    @Test fun `adres strumienia jest stabilny i ma opcjonalny bitrate`() {
        val plain = api.streamUrl("s1")
        assertEquals(plain, api.streamUrl("s1"))
        assertTrue(plain.contains("/rest/stream.view?"))
        assertTrue(plain.contains("id=s1"))
        assertTrue(!plain.contains("maxBitRate"))
        assertTrue(api.streamUrl("s1", 128).contains("maxBitRate=128"))
    }

    @Test fun `adres okladki jest pusty bez identyfikatora`() {
        assertNull(api.coverUrl(""))
        assertTrue(api.coverUrl("c1", 200)!!.contains("getCoverArt.view"))
        assertTrue(api.coverUrl("c1", 200)!!.contains("size=200"))
    }

    @Test fun `identyfikatory ze znakami specjalnymi sa kodowane`() = runTest {
        enqueue(""""album":{"song":[]}""")
        api.albumSongs("al/b&u=m 1")
        val url = server.takeRequest().requestUrl!!
        assertEquals("al/b&u=m 1", url.queryParameter("id"))
        assertEquals("tester", url.queryParameter("u"))
    }

    @Test fun `ulubione i scrobble uzywaja wlasciwych metod`() = runTest {
        enqueue(""); enqueue(""); enqueue("")
        api.setStarred("s1", true); api.setStarred("s1", false); api.scrobble("s1", true)
        assertEquals("star.view", server.takeRequest().requestUrl!!.pathSegments.last())
        assertEquals("unstar.view", server.takeRequest().requestUrl!!.pathSegments.last())
        val scrobble = server.takeRequest().requestUrl!!
        assertEquals("scrobble.view", scrobble.pathSegments.last())
        assertEquals("true", scrobble.queryParameter("submission"))
    }
}
