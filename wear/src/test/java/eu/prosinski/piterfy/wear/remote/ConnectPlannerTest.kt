package eu.prosinski.piterfy.wear.remote

import eu.prosinski.piterfy.wear.playback.PlayerSnapshot
import eu.prosinski.piterfy.wear.playback.SharedItem
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ME = "watch"

private fun state(
    owner: String, playing: Boolean = true, version: String = "v1", ids: List<String> = listOf("a", "b"),
    pendingFrom: String = "", pendingTo: String = "", positionMs: Long = 10_000,
) = ConnectState(
    version, owner, pending = pendingFrom.isNotEmpty(),
    devices = listOfNotNull(owner.takeIf { it.isNotEmpty() }?.let { ConnectDevice(it, it, "android", "", true) }),
    items = ids.map { ConnectItem(it, it, "", "", 200) }, index = 0, positionMs = positionMs, playing = playing,
    repeat = 0, shuffle = false, volume = 1.0, pendingId = if (pendingFrom.isEmpty()) "" else "p1",
    pendingFrom = pendingFrom, pendingTo = pendingTo,
)

private fun local(playing: Boolean, ids: List<String> = listOf("x"), shareable: Boolean = true, positionMs: Long = 0) =
    LocalPlayback(ids = ids, playing = playing, shareable = shareable, positionMs = positionMs)

class ConnectPlannerTest {
    private val planner = ConnectPlanner(ME)
    private fun idle() = local(false, emptyList())

    @Test fun `start muzyki na zegarku przejmuje sesje i nie wycisza zegarka`() {
        assertEquals(Plan(), planner.plan(state("phone"), idle(), null))
        assertTrue(planner.plan(state("phone"), local(true), null).takeOver)
        // telefon jeszcze się zatrzymuje
        assertEquals(Plan(), planner.plan(state("phone", version = "v2", pendingFrom = "phone", pendingTo = ME), local(true), null))
        // sesja jest nasza: zostaje to, co włączył użytkownik, a nie kolejka telefonu
        assertEquals(Plan(), planner.plan(state(ME, version = "v3"), local(true), null))
        assertEquals("v3", planner.applied)
    }

    @Test fun `samo odtwarzaj wznawia wspolne miejsce`() {
        planner.plan(state("phone", playing = false), local(false), null)
        assertTrue(planner.plan(state("phone", playing = false), local(true), null).takeOver)
        val plan = planner.plan(state(ME, playing = false, version = "v2"), local(true), null)
        assertTrue(plan.apply); assertTrue(plan.play); assertTrue(plan.moved)
    }

    @Test fun `po wybraniu muzyki na zegarku zostaje wybrana`() {
        planner.plan(state("phone", playing = false), local(false), null)
        planner.chosen()
        planner.plan(state("phone", playing = false), local(true), null)
        assertEquals(Plan(), planner.plan(state(ME, playing = false, version = "v2"), local(true), null))
    }

    @Test fun `przeniesienie na zegarek przejmuje kolejke i pozycje`() {
        planner.plan(state("phone"), idle(), null)
        val plan = planner.plan(state(ME, version = "v2"), idle(), null)
        assertTrue(plan.apply); assertTrue(plan.moved); assertFalse(plan.startPaused)
        planner.confirm("v2")
        assertEquals(Plan(), planner.plan(state(ME, version = "v2"), local(true, listOf("a", "b")), null))
    }

    @Test fun `inne urzadzenie przejmuje od zegarka po potwierdzeniu zatrzymania`() {
        planner.plan(state(ME), idle(), null)
        val plan = planner.plan(state(ME, version = "v2", pendingFrom = ME, pendingTo = "phone"), local(true), null)
        assertTrue(plan.pause)
        assertEquals("p1", planner.stopAck)
        planner.plan(state("phone", version = "v3"), local(false), null)
        assertEquals("", planner.stopAck)
    }

    @Test fun `polecenie z telefonu trafia do odtwarzacza, a wlasny raport nie`() {
        planner.plan(state("phone"), idle(), null)
        planner.plan(state(ME, version = "v2"), idle(), null); planner.confirm("v2")
        val playing = LocalPlayback(listOf("a", "b"), 0, 10_000, playing = true, shareable = true)
        assertEquals(Plan(), planner.plan(state(ME, version = "v3"), playing, reported = playing))
        assertTrue(planner.plan(state(ME, playing = false, version = "v4"), playing, reported = playing).apply)
    }

    @Test fun `gdy nikt nie gra, zegarek zostaje aktywny`() {
        assertTrue(planner.plan(state("", playing = false), local(true), null).adopt)
        assertEquals(Plan(), planner.plan(state("", playing = false), local(false), null))
    }

    @Test fun `gdy inne urzadzenie wzielo sesje, grajacy zegarek milknie`() {
        planner.plan(state(ME), local(true, listOf("a", "b")), null)
        assertTrue(planner.plan(state("web", version = "v5"), local(true), null).pause)
    }

    @Test fun `radio na zegarku ucisza telefon i ustepuje, gdy telefon wznowi`() {
        planner.plan(state("phone"), idle(), null)
        val radio = local(true, listOf("radio:1"), shareable = false)
        assertEquals(Plan(pauseOther = true), planner.plan(state("phone"), radio, null))
        assertEquals(Plan(), planner.plan(state("phone", playing = false, version = "v2"), radio, null))
        assertEquals(Plan(pause = true), planner.plan(state("phone", version = "v3"), radio, null))
    }

    @Test fun `radio wlaczone na aktywnym zegarku nie jest nadpisywane, ale pauza dziala`() {
        planner.plan(state(ME), idle(), null); planner.confirm("v1")
        val radio = local(true, listOf("radio:1"), shareable = false)
        assertEquals(Plan(), planner.plan(state(ME), radio, null))
        assertEquals(Plan(pause = true), planner.plan(state(ME, playing = false, version = "v2"), radio, null))
    }

    @Test fun `po restarcie aplikacji zegarek nie zaczyna grac sam`() {
        val plan = planner.plan(state(ME), idle(), null)
        assertTrue(plan.apply); assertTrue(plan.startPaused)
    }

    @Test fun `po przerwie w odpytywaniu wznowienie to nowy start`() {
        planner.plan(state("phone"), local(true), null)
        planner.idle()
        assertTrue(planner.plan(state("phone", version = "v2"), local(true), null).takeOver)
    }

    @Test fun `wybor na zegarku idzie na grajace urzadzenie`() {
        assertTrue(playsElsewhere(state("phone"), ME))
        assertFalse(playsElsewhere(state("phone", playing = false), ME))
        assertFalse(playsElsewhere(state(ME), ME))
        assertFalse(playsElsewhere(state(""), ME))
        assertFalse(playsElsewhere(null, ME))
        assertEquals((0 until 500).toList() to 3, remoteQueue((0 until 500).toList(), 3))
        val (cut, at) = remoteQueue((0 until 900).toList(), 600)
        assertEquals(300, cut.size); assertEquals(600, cut.first()); assertEquals(0, at)
    }
}

class PlayerSnapshotTest {
    private fun of(vararg items: SharedItem) = PlayerSnapshot.of(items.toList(), 0, 1500, true, 2, false, 1f, 0.5f)

    @Test fun `kolejka z muzyka i podcastem zostaje w sesji`() {
        val now = of(SharedItem("a"), SharedItem("b", isPodcast = true))
        assertEquals(listOf("\"music\"", "\"podcast\""), now.report!!["items"]!!.jsonArray.map { it.jsonObject["type"].toString() })
        // przyjęta z telefonu i grana tutaj: zegarek jej nie porzuca ani nie zatrzymuje
        val planner = ConnectPlanner(ME)
        planner.plan(state(ME, version = "v2"), now.local, null)
        planner.confirm("v2")
        assertEquals(Plan(), planner.plan(state(ME, version = "v2"), now.local, now.local))
    }

    @Test fun `raport ma pola sesji`() {
        val report = of(SharedItem("a", "T", "A", "Al", "al1", "c1", 200)).report!!
        val item = report["items"]!!.jsonArray.single().jsonObject
        assertEquals(
            setOf("id", "title", "artist", "album", "albumId", "artistId", "cover", "type", "suffix", "duration", "bitrate"), item.keys,
        )
        assertEquals("1500", report["position"].toString())
        assertEquals("2", report["repeat"].toString())
    }

    @Test fun `pozycja przyjeta z sesji wraca bez zmian`() {
        val raw = """{"id":"a","title":"T","genre":"Rock","duration":200}"""
        val item = of(SharedItem("a", raw = raw)).report!!["items"]!!.jsonArray.single()
        assertEquals(raw, item.toString())
    }

    @Test fun `radio, mieszane rodzaje i zbyt dluga kolejka nie sa wspoldzielone`() {
        assertNull(of(SharedItem("radio:1", isLive = true)).report)
        assertNull(of(SharedItem("ir_1")).report)
        assertNull(PlayerSnapshot.of(List(501) { SharedItem("s$it") }, 0, 0, true, 0, false, 1f, 1f).report)
        assertNull(of().report)
    }
}
