package eu.prosinski.piterfy.wear.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class PiterfyServerTest {
    private val ms = MockWebServer()
    private var clock = 0L
    private lateinit var account: Account
    private lateinit var piterfy: PiterfyServer

    @Before fun setUp() {
        ms.start()
        account = Account(ms.url("/").toString().trimEnd('/'), "tester", "sesame", "salt")
        piterfy = PiterfyServer({ account }, OkHttpClient(), { clock }, allowInsecure = true)
    }

    @After fun tearDown() { ms.shutdown() }

    private fun login(token: String = "T1") = ms.enqueue(MockResponse().setBody("""{"token":"$token"}"""))
    private fun reply(body: String = "{}", code: Int = 200) = ms.enqueue(MockResponse().setResponseCode(code).setBody(body))
    private val ping = JsonObject(mapOf("action" to JsonPrimitive("get")))

    @Test fun `logowanie potem zapytanie z tokenem w naglowku`() = runTest {
        login("ABC"); reply("""{"ok":true}""")
        val result = piterfy.post("library", ping)
        assertEquals(JsonPrimitive(true), result["ok"])
        val loginRequest = ms.takeRequest()
        assertEquals("/auth/login", loginRequest.path)
        assertTrue(loginRequest.body.readUtf8().contains("\"password\":\"sesame\""))
        val call = ms.takeRequest()
        assertEquals("/piterfy-api/connect/library", call.path)
        assertEquals("Bearer ABC", call.getHeader("X-ND-Authorization"))
        assertTrue(call.body.readUtf8().contains("\"action\":\"get\""))
    }

    @Test fun `token jest uzywany ponownie do wygasniecia`() = runTest {
        login(); reply(); reply(); login("T2"); reply()
        piterfy.post("library", ping)
        clock += 29 * 60_000
        piterfy.post("library", ping)
        assertEquals(3, ms.requestCount)
        clock += 2 * 60_000
        piterfy.post("library", ping)
        assertEquals(5, ms.requestCount)
    }

    @Test fun `401 odswieza token i ponawia raz`() = runTest {
        login("old"); reply("{}", 401); login("new"); reply("""{"done":1}""")
        val result = piterfy.post("library", ping)
        assertEquals(JsonPrimitive(1), result["done"])
        ms.takeRequest(); ms.takeRequest(); ms.takeRequest()
        assertEquals("Bearer new", ms.takeRequest().getHeader("X-ND-Authorization"))
    }

    @Test fun `drugie 401 konczy sie bledem uwierzytelnienia`() = runTest {
        login(); reply("{}", 401); login(); reply("{}", 401)
        try { piterfy.post("library", ping); fail() } catch (e: SubsonicException) { assertTrue(e.isAuth) }
    }

    @Test fun `powod bledu z serwera trafia do wyjatku`() = runTest {
        login(); reply("""{"error":"session_changed"}""", 409)
        try { piterfy.post("command", ping); fail() } catch (e: SubsonicException) {
            assertEquals(409, e.code)
            assertEquals("session_changed", e.message)
        }
    }

    @Test fun `odrzucone logowanie`() = runTest {
        reply("{}", 401); reply("{}", 401)
        try { piterfy.post("library", ping); fail() } catch (e: SubsonicException) { assertTrue(e.isAuth) }
    }

    @Test fun `bez HTTPS aplikacja nie wysyla hasla`() = runTest {
        val strict = PiterfyServer({ account }, OkHttpClient(), { clock })
        try { strict.post("library", ping); fail() } catch (e: SubsonicException) { assertEquals(0, e.code) }
        assertEquals(0, ms.requestCount)
    }

    @Test fun `zmiana konta uniewaznia token`() = runTest {
        login("a"); reply(); login("b"); reply()
        piterfy.post("library", ping)
        account = account.copy(user = "inny")
        piterfy.post("library", ping)
        ms.takeRequest(); ms.takeRequest()
        assertTrue(ms.takeRequest().body.readUtf8().contains("\"username\":\"inny\""))
    }
}
