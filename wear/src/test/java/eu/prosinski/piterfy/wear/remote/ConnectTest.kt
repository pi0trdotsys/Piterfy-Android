package eu.prosinski.piterfy.wear.remote

import eu.prosinski.piterfy.wear.data.Account
import eu.prosinski.piterfy.wear.data.PiterfyServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val STATE = """{"version":"1:4","owner":"phone","pending":null,"index":1,"position":65000,"playing":true,"repeat":2,"shuffle":false,"volume":0.5,"speed":1,
 "items":[{"id":"a","title":"Jeden","artist":"X","album":"Y","duration":200},{"id":"b","title":"Dwa","artist":"Z","album":"Y","duration":180.0}],
 "devices":[{"id":"phone","name":"Pixel","kind":"android","output":"Głośnik","online":true},{"id":"watch","name":"Zegarek","kind":"remote","output":"","online":true},{"id":"off","name":"Stary","kind":"web","online":false}],
 "leaseMs":9000,"limit":500}"""

class ConnectParserTest {
    private val state = ConnectParser.state(Json.parseToJsonElement(STATE).jsonObject)

    @Test fun `parsuje migawke sesji`() {
        assertEquals("1:4", state.version); assertEquals("phone", state.owner)
        assertEquals(2, state.items.size); assertEquals("Dwa", state.current!!.title); assertEquals(180, state.current!!.durationSec)
        assertEquals(65_000, state.positionMs); assertTrue(state.playing); assertEquals(2, state.repeat); assertEquals(0.5, state.volume, 0.0)
        assertFalse(state.pending)
        assertEquals(3, state.devices.size)
    }

    @Test fun `wlasciciel i jego dostepnosc`() {
        assertEquals("Pixel", state.ownerDevice!!.name)
        assertTrue(state.hasOwner)
        assertFalse(state.copy(owner = "off").hasOwner)
        assertFalse(state.copy(owner = "").hasOwner)
    }

    @Test fun `nastepny i poprzedni zalezy od kolejki i powtarzania`() {
        assertTrue(state.hasNext)
        assertFalse(state.copy(repeat = 0).hasNext)
        assertTrue(state.copy(index = 0, positionMs = 0).hasNext)
        assertFalse(state.copy(index = 0, positionMs = 1000).hasPrevious)
        assertTrue(state.copy(index = 0, positionMs = 4000).hasPrevious)
    }

    @Test fun `przenoszenie w toku`() {
        val pending = ConnectParser.state(Json.parseToJsonElement("""{"version":"v","pending":{"id":"x","from":"a","to":"b"},"items":[],"devices":[]}""").jsonObject)
        assertTrue(pending.pending)
        assertTrue(pending.items.isEmpty()); assertNull(pending.current)
    }

    @Test fun `pusta sesja nie rzuca wyjatku`() {
        val empty = ConnectParser.state(Json.parseToJsonElement("{}").jsonObject)
        assertEquals("", empty.version); assertFalse(empty.hasOwner); assertEquals(1.0, empty.volume, 0.0)
    }

    @Test fun `pozycja szacowana w czasie`() {
        assertEquals(70_000, state.estimatedPositionMs(5_000))
        assertEquals(65_000, state.copy(playing = false).estimatedPositionMs(5_000))
        assertEquals(180_000, state.estimatedPositionMs(900_000))
        assertEquals(65_000, state.estimatedPositionMs(-100))
    }

    @Test fun `polecenie niesie wersje i identyfikator zadania`() {
        val body = ConnectParser.command(state, "seek", "req-1", mapOf("position" to 1234L)).toString()
        assertTrue(body.contains("\"action\":\"seek\"")); assertTrue(body.contains("\"version\":\"1:4\""))
        assertTrue(body.contains("\"requestId\":\"req-1\"")); assertTrue(body.contains("\"position\":1234"))
    }

    @Test fun `powody bledow serwera`() {
        assertEquals("changed", ConnectParser.reasonKey("session_changed"))
        assertEquals("pending", ConnectParser.reasonKey("transfer_pending"))
        assertEquals("offline", ConnectParser.reasonKey("device_offline"))
        assertEquals("choose", ConnectParser.reasonKey("choose_device"))
        assertEquals("other", ConnectParser.reasonKey("coś innego"))
        assertEquals("other", ConnectParser.reasonKey(null))
    }
}

class ConnectClientTest {
    private val ms = MockWebServer()
    private lateinit var client: ConnectClient

    @Before fun setUp() {
        ms.start()
        val account = Account(ms.url("/").toString().trimEnd('/'), "u", "p", "s")
        client = ConnectClient(PiterfyServer({ account }, OkHttpClient(), allowInsecure = true), "watch-1", "Zegarek")
        ms.enqueue(MockResponse().setBody("""{"token":"T"}"""))
    }

    @After fun tearDown() { ms.shutdown() }

    @Test fun `poll zglasza zegarek jako urzadzenie, ktore gra, bez raportu gdy nie ma kolejki`() = runTest {
        ms.enqueue(MockResponse().setBody(STATE))
        val state = client.poll()
        ms.takeRequest()
        val request = ms.takeRequest()
        assertEquals("/piterfy-api/connect/poll", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("wear", body["device"]!!.jsonObject["kind"].toString().trim('"'))
        assertEquals("watch-1", body["device"]!!.jsonObject["id"].toString().trim('"'))
        assertFalse(body.containsKey("report"))
        assertEquals("phone", state.owner)
    }

    @Test fun `polecenia graj, pauza i nastepny`() = runTest {
        val state = ConnectParser.state(Json.parseToJsonElement(STATE).jsonObject)
        ms.enqueue(MockResponse().setBody(STATE)); ms.enqueue(MockResponse().setBody(STATE)); ms.enqueue(MockResponse().setBody(STATE))
        client.play(state, true); client.play(state, false); client.next(state)
        ms.takeRequest()
        val actions = (1..3).map { Json.parseToJsonElement(ms.takeRequest().body.readUtf8()).jsonObject["action"].toString().trim('"') }
        assertEquals(listOf("play", "pause", "next"), actions)
    }

    @Test fun `glosnosc i powtarzanie sa ograniczane do dopuszczalnych wartosci`() = runTest {
        val state = ConnectParser.state(Json.parseToJsonElement(STATE).jsonObject)
        ms.enqueue(MockResponse().setBody(STATE)); ms.enqueue(MockResponse().setBody(STATE))
        client.volume(state, 1.7); client.repeat(state, 9)
        ms.takeRequest()
        assertTrue(ms.takeRequest().body.readUtf8().contains("\"value\":1.0"))
        assertTrue(ms.takeRequest().body.readUtf8().contains("\"value\":2"))
    }

    @Test fun `wybor utworu w kolejce to edit select`() = runTest {
        val state = ConnectParser.state(Json.parseToJsonElement(STATE).jsonObject)
        ms.enqueue(MockResponse().setBody(STATE))
        client.selectIndex(state, 3)
        ms.takeRequest()
        val body = ms.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"edit\":\"select\"")); assertTrue(body.contains("\"index\":3"))
    }
}
