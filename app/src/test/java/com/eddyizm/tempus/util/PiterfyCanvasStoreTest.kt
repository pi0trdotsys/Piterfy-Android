package com.eddyizm.tempus.util

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress

class PiterfyCanvasStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val answers = HashMap<String, Pair<Int, ByteArray>>()
    private val asked = ArrayList<String>()
    private lateinit var server: HttpServer
    private lateinit var origin: String
    private val json = """{"calm":{"clips":["a"]},"themes":{},"clips":{"a":{"n":"a","f":"a.0123abcd"}}}""".toByteArray()

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            asked.add(x.requestURI.toString())
            val (code, body) = answers[x.requestURI.toString()] ?: (404 to ByteArray(0))
            x.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
            if (body.isNotEmpty()) x.responseBody.write(body)
            x.close()
        }
        server.start()
        origin = "http://127.0.0.1:${server.address.port}"
    }
    @After fun stop() = server.stop(0)

    private fun store(limit: Long = 1000) = PiterfyCanvasStore(File(temp.root, "canvas"), OkHttpClient(), limit)
    private fun clip(name: String, size: Int) { answers["/piterfy-ui/klipy/$name"] = 200 to ByteArray(size) { 7 } }

    @Test fun libraryIsSavedForOfflineUseAndPerServer() {
        answers["/piterfy-ui/canvas-clips.json"] = 200 to json
        assertNotNull(store().library(origin, true))
        assertEquals(1, asked.size)
        assertNotNull(store().library(origin, false))
        assertNull(store().library("http://inny", false))
        answers["/piterfy-ui/canvas-clips.json"] = 503 to ByteArray(0)
        assertNotNull("chwilowy błąd: ostatni zapis", store().library(origin, true))
        answers["/piterfy-ui/canvas-clips.json"] = 200 to "<html>".toByteArray()
        assertNotNull("obca odpowiedź nie niszczy zapisu", store().library(origin, true))
    }

    @Test fun serverWithoutFilmsHasNoLibrary() {
        assertNull(store().library(origin, true))
        assertNull(store().library(null, true))
    }

    @Test fun clipIsDownloadedOnceAndPlaysOffline() {
        clip("a.mp4", 50)
        val s = store()
        assertNull(s.file(origin, "a.mp4", false))
        assertArrayEquals(ByteArray(50) { 7 }, s.file(origin, "a.mp4", true)!!.readBytes())
        assertNotNull(s.file(origin, "a.mp4", true)); assertNotNull(s.file(null, "a.mp4", false))
        assertEquals(1, asked.size)
        assertNull(s.file(origin, "brak.mp4", true)); assertNull(s.cached("brak.mp4"))
        assertTrue(File(temp.root, "canvas").listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test fun leastRecentlyUsedClipsGoFirstAndTheLibraryStays() {
        answers["/piterfy-ui/canvas-clips.json"] = 200 to json
        for (n in listOf("a", "b", "c")) clip("$n.mp4", 400)
        val s = store()
        s.library(origin, true)
        s.file(origin, "a.mp4", true)!!.setLastModified(1000)
        s.file(origin, "b.mp4", true)!!.setLastModified(2000)
        s.file(origin, "a.mp4", true)          // użyty ponownie, więc nowszy niż b
        s.file(origin, "c.mp4", true)
        assertNotNull(s.cached("a.mp4")); assertNull(s.cached("b.mp4")); assertNotNull(s.cached("c.mp4"))
        assertNotNull(s.library(origin, false))
    }
}
