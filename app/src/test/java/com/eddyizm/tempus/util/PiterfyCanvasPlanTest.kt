package com.eddyizm.tempus.util

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Dobór ujęć zgodny ze stroną: wzorce z tools/canvas_clips_vectors.cjs (connect/web/canvas-clips-core.js). */
class PiterfyCanvasPlanTest {
    private class L(val start: Long?, val value: String)
    private class Case(val name: String, val seed: String, val duration: Long, val lines: List<L>, val single: Boolean?, val picks: Map<String, String>?,
                       val shots: List<PiterfyCanvasPlan.Shot>)

    private val root = JsonParser.parseString(javaClass.classLoader!!.getResourceAsStream("piterfy_canvas_clips_vectors.json")!!.bufferedReader().readText()).asJsonObject

    /** Słownik wzorców ma skrócone nazwy plików; parser przyjmuje tylko „nazwa.skrót”, więc je uzupełniamy. */
    private fun library(): PiterfyCanvasPlan.Library {
        val data = root.getAsJsonObject("data").deepCopy()
        data.getAsJsonObject("clips").entrySet().forEach { (_, c) -> c.asJsonObject.addProperty("f", c.asJsonObject.get("f").asString + ".0123abcd") }
        return PiterfyCanvasPlan.parse(data.toString())!!
    }

    @Test fun shotsMatchTheWebImplementation() {
        val lib = library()
        val cases = root.getAsJsonArray("cases").map { Gson().fromJson(it, Case::class.java) }
        assertTrue(cases.size >= 12)
        cases.forEach { c ->
            assertEquals(c.name, c.shots, lib.plan(c.lines.map { PiterfyCanvasPlan.Line(it.start, it.value) }, c.duration, c.seed, c.single == true, c.picks ?: emptyMap()))
        }
    }

    @Test fun theRealDictionaryParsesCompletely() {
        val file = listOf("../connect/web/canvas-clips.json", "connect/web/canvas-clips.json").map(::File).first { it.exists() }
        val lib = PiterfyCanvasPlan.parse(file.readText())!!
        val json = JsonParser.parseString(file.readText()).asJsonObject
        assertEquals(json.getAsJsonObject("clips").size(), lib.clips.size)
        assertEquals(json.getAsJsonObject("themes").size(), lib.themes.size)
        assertEquals(json.getAsJsonObject("langs").keySet(), lib.langs.keys)
        assertTrue(lib.clips.values.all { it.pl.isNotEmpty() && it.en.isNotEmpty() })
    }

    @Test fun rejectsForeignAnswersAndUnsafeFileNames() {
        listOf(null, "", "<html></html>", "{}", "[]", """{"calm":{"clips":[]},"themes":{},"clips":{}}""").forEach { assertNull(PiterfyCanvasPlan.parse(it)) }
        val lib = PiterfyCanvasPlan.parse("""{"calm":{"clips":["a","b"]},"themes":{"t":{"stems":["x"],"clips":["b"]}},
            "clips":{"a":{"n":"a","f":"a.0123abcd"},"b":{"n":"b","f":"../../b.0123abcd"}}}""")
        assertNotNull(lib)
        assertEquals(setOf("a"), lib!!.clips.keys)
        assertTrue(lib.themes.isEmpty())
    }

    @Test fun captionFollowsTheLyricsAndDisappearsInBreaks() {
        fun l(start: Long?, text: String) = PiterfyCanvasPlan.Line(start, text)
        val lines = listOf(l(5000, " Pada deszcz "), l(8000, "nad miastem"), l(30000, "♪"), l(40000, "koniec"))
        fun at(ms: Long) = PiterfyCanvasPlan.caption(lines, ms).let { it.text to it.until }
        assertEquals("" to 5000L, at(0))
        assertEquals("Pada deszcz" to 8000L, at(5000))
        assertEquals("nad miastem" to 18000L, at(8000))      // długa przerwa: linijka nie stoi do następnego wersu
        assertEquals("" to 30000L, at(18000))
        assertEquals("" to 40000L, at(31000))
        assertEquals("koniec" to 50000L, at(40000))
        assertEquals("" to null, at(50000))
        assertEquals("" to null, PiterfyCanvasPlan.caption(listOf(l(null, "bez czasów")), 1000).let { it.text to it.until })
        assertEquals("" to null, PiterfyCanvasPlan.caption(emptyList(), 0).let { it.text to it.until })
    }

    @Test fun shotLookupNextClipAndPicks() {
        val lib = library()
        val shots = lib.plan(listOf(PiterfyCanvasPlan.Line(10000, "noc")), 60000, "q")
        assertEquals(2, shots.size)
        assertEquals(0, PiterfyCanvasPlan.shotAt(shots, -5)); assertEquals(0, PiterfyCanvasPlan.shotAt(shots, 9649)); assertEquals(1, PiterfyCanvasPlan.shotAt(shots, 9650))
        var clip = shots[1].clip
        repeat(3) { clip = lib.nextClip(shots[1].copy(clip = clip)) }
        assertEquals(shots[1].clip, clip)
        var saved: Map<String, Map<String, String>> = emptyMap()
        repeat(301) { saved = PiterfyCanvasPlan.withPick(saved, "s$it", "noc#0", "neon") }
        assertEquals(300, saved.size); assertTrue("s0" !in saved)
        saved = PiterfyCanvasPlan.withPick(saved, "s1", "noc#1", "auto")
        assertEquals("s1", saved.keys.last()); assertEquals(mapOf("noc#0" to "neon", "noc#1" to "auto"), saved["s1"])
    }
}
