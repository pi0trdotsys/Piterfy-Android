package eu.prosinski.piterfy.wear.data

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

class ResumePolicyTest {
    private fun p(pos: Long, done: Boolean = false) = EpisodeProgress(pos, 3_600_000, done, 1)

    @Test fun `wznawia od zapisanej pozycji gdy odcinek dopiero sie zaczal`() = assertEquals(120_000L, ResumePolicy.resumeAt(p(120_000), 0))
    @Test fun `nie wznawia ukonczonego odcinka`() = assertNull(ResumePolicy.resumeAt(p(120_000, true), 0))
    @Test fun `nie wznawia bez postepu`() = assertNull(ResumePolicy.resumeAt(null, 0))
    @Test fun `nie wznawia, gdy odtwarzanie juz ruszylo dalej`() = assertNull(ResumePolicy.resumeAt(p(120_000), 5_000))
    @Test fun `nie wznawia krotkiego fragmentu`() = assertNull(ResumePolicy.resumeAt(p(4_000), 0))
    @Test fun `granica pieciu sekund jest wylaczna`() { assertNull(ResumePolicy.resumeAt(p(5_000), 0)); assertEquals(5_001L, ResumePolicy.resumeAt(p(5_001), 0)) }
    @Test fun `zapis dopiero po trzech sekundach i ze znana dlugoscia`() {
        assertFalse(ResumePolicy.shouldSave(2_999, 1000)); assertTrue(ResumePolicy.shouldSave(3_000, 1000))
        assertFalse(ResumePolicy.shouldSave(10_000, 0)); assertFalse(ResumePolicy.shouldSave(10_000, -1))
    }
}

class ContinueListTest {
    private fun ep(id: String) = Song(id, id, isPodcast = true)

    @Test fun `wybiera rozpoczete i niedokonczone`() {
        val progress = mapOf(
            "a" to EpisodeProgress(60_000, 100_000, false, 1), "b" to EpisodeProgress(60_000, 100_000, true, 1),
            "c" to EpisodeProgress(2_000, 100_000, false, 1),
        )
        assertEquals(listOf("a"), ContinueList.pick(listOf(ep("a"), ep("b"), ep("c"), ep("d")), progress).map { it.id })
    }

    @Test fun `bez duplikatow`() {
        val progress = mapOf("a" to EpisodeProgress(60_000, 100_000, false, 1))
        assertEquals(1, ContinueList.pick(listOf(ep("a"), ep("a")), progress).size)
    }

    @Test fun `opis postepu`() {
        val fmt = { ms: Long -> "${ms / 1000}s" }
        assertEquals("Played", ContinueList.label(EpisodeProgress(0, 1, true, 1), fmt, "Played"))
        assertEquals("60s", ContinueList.label(EpisodeProgress(60_000, 1, false, 1), fmt, "Played"))
        assertNull(ContinueList.label(EpisodeProgress(1_000, 1, false, 1), fmt, "Played"))
        assertNull(ContinueList.label(null, fmt, "Played"))
    }
}

class PodcastProgressClientTest {
    private val ms = MockWebServer()
    private lateinit var client: PodcastProgressClient

    @Before fun setUp() {
        ms.start()
        val account = Account(ms.url("/").toString().trimEnd('/'), "u", "p", "s")
        client = PodcastProgressClient(PiterfyServer({ account }, OkHttpClient(), allowInsecure = true))
    }

    @After fun tearDown() { ms.shutdown() }

    private fun login() = ms.enqueue(MockResponse().setBody("""{"token":"T"}"""))

    @Test fun `parsowanie postepu z serwera`() {
        val parsed = PodcastProgressClient.parse(Json.parseToJsonElement("""{"episodes":{"e1":{"position":90000,"duration":600000,"completed":false,"revision":3},"e2":{"position":"5","completed":true}},"exploration":{}}""").jsonObject)
        assertEquals(EpisodeProgress(90000, 600000, false, 3), parsed["e1"])
        assertTrue(parsed["e2"]!!.completed)
        assertEquals(5L, parsed["e2"]!!.positionMs)
    }

    @Test fun `brak sekcji episodes to pusta mapa`() = assertTrue(PodcastProgressClient.parse(Json.parseToJsonElement("{}").jsonObject).isEmpty())

    @Test fun `odswiezenie wysyla action get`() = runTest {
        login(); ms.enqueue(MockResponse().setBody("""{"episodes":{"e1":{"position":9000,"duration":60000,"revision":2}}}"""))
        val map = client.refresh()
        ms.takeRequest()
        assertTrue(ms.takeRequest().body.readUtf8().contains("\"action\":\"get\""))
        assertEquals(2, map["e1"]!!.revision)
    }

    @Test fun `zapis niesie pozycje czas i rewizje`() = runTest {
        login(); ms.enqueue(MockResponse().setBody("""{"episodes":{"e1":{"position":9000,"duration":60000,"revision":2}}}"""))
        client.refresh()
        ms.enqueue(MockResponse().setBody("{}"))
        val conflict = client.save("e1", 30_000, 60_000)
        ms.takeRequest(); ms.takeRequest()
        val body = Json.parseToJsonElement(ms.takeRequest().body.readUtf8()).jsonObject.toString()
        assertFalse(conflict)
        assertTrue(body.contains("\"action\":\"progress\""))
        assertTrue(body.contains("\"id\":\"e1\""))
        assertTrue(body.contains("\"position\":30000"))
        assertTrue(body.contains("\"duration\":60000"))
        assertTrue(body.contains("\"revision\":2"))
        assertEquals(3, client.cached["e1"]!!.revision)
    }

    @Test fun `pozycja jest ograniczona do dlugosci odcinka`() = runTest {
        login(); ms.enqueue(MockResponse().setBody("{}"))
        client.save("e1", 90_000, 60_000)
        ms.takeRequest()
        assertTrue(ms.takeRequest().body.readUtf8().contains("\"position\":60000"))
    }

    @Test fun `za krotki fragment nie jest zapisywany`() = runTest {
        client.save("e1", 1_000, 60_000)
        assertEquals(0, ms.requestCount)
    }

    @Test fun `konflikt rewizji odswieza stan`() = runTest {
        login()
        ms.enqueue(MockResponse().setBody("""{"conflict":true}"""))
        ms.enqueue(MockResponse().setBody("""{"episodes":{"e1":{"position":50000,"duration":60000,"revision":7}}}"""))
        val conflict = client.save("e1", 30_000, 60_000)
        assertTrue(conflict)
        assertEquals(7, client.cached["e1"]!!.revision)
    }
}
