package eu.prosinski.piterfy.wear.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSetupTest {
    private fun msg(json: String) = json.toByteArray(Charsets.UTF_8)

    @Test fun `poprawna wiadomosc z haslem`() {
        val o = PhoneSetup.parse(msg("""{"v":1,"server":"https://muzyka.example.pl/","user":" ala ","password":"p@ss ąę"}"""), 1000)!!
        assertEquals("https://muzyka.example.pl", o.server); assertEquals("ala", o.user); assertEquals("p@ss ąę", o.password)
        assertFalse(o.needsPassword); assertEquals(1000, o.receivedAt)
    }

    @Test fun `bez hasla zegarek o nie dopyta`() {
        val o = PhoneSetup.parse(msg("""{"v":1,"server":"https://a.pl","user":"ala"}"""), 0)!!
        assertTrue(o.needsPassword); assertNull(o.password)
        assertTrue(PhoneSetup.parse(msg("""{"v":1,"server":"https://a.pl","user":"ala","password":""}"""), 0)!!.needsPassword)
    }

    @Test fun `adres bez schematu dostaje https`() = assertEquals("https://a.pl", PhoneSetup.parse(msg("""{"v":1,"server":"a.pl","user":"u"}"""), 0)!!.server)

    @Test fun `smieci i obca wersja sa odrzucane`() {
        listOf(null, "", "nie json", "[]", """{"server":"https://a.pl","user":"u"}""", """{"v":2,"server":"https://a.pl","user":"u"}""",
            """{"v":1,"server":"","user":"u"}""", """{"v":1,"server":"https://a.pl","user":""}""", """{"v":1,"server":"ftp://a.pl","user":"u"}""",
            """{"v":1,"server":"https://a b","user":"u"}""").forEach { assertNull(it, PhoneSetup.parse(it?.toByteArray(), 0)) }
    }

    @Test fun `za dlugie pola sa odrzucane`() {
        val long = "x".repeat(600)
        assertNull(PhoneSetup.parse(msg("""{"v":1,"server":"https://a.pl","user":"$long"}"""), 0))
        assertNull(PhoneSetup.parse(msg("""{"v":1,"server":"https://a.pl","user":"u","password":"$long"}"""), 0))
    }

    @Test fun `wygasanie po kwadransie`() {
        val o = PhoneSetup.Offer("https://a.pl", "u", "p", 1_000)
        assertFalse(o.expired(1_000 + PhoneSetup.TTL_MS)); assertTrue(o.expired(1_001 + PhoneSetup.TTL_MS))
        assertTrue("zegar cofniety daleko do tylu", o.expired(1_000 - PhoneSetup.TTL_MS - 1))
    }
}

class PendingOfferStoreTest {
    private val prefs = FakePrefs()
    private val box = FakeSecretBox()
    private var clock = 10_000L
    private val store = PendingOfferStore(prefs, box) { clock }
    private val offer get() = PhoneSetup.Offer("https://a.pl", "ala", "sekret", clock)

    @Test fun `zapis i odczyt`() { store.save(offer); assertEquals(offer, store.load()) }

    @Test fun `haslo nie lezy jawnie w pamieci`() {
        store.save(offer)
        val raw = prefs.values.values.joinToString { it.toString() }
        assertFalse(raw.contains("sekret")); assertFalse(raw.contains("ala"))
    }

    @Test fun `wygasla propozycja jest kasowana`() {
        store.save(offer); clock += PhoneSetup.TTL_MS + 1
        assertNull(store.load()); assertTrue(prefs.values.isEmpty())
    }

    @Test fun `utracony klucz kasuje zapis`() {
        store.save(offer); box.broken = true
        assertNull(store.load()); assertTrue(prefs.values.isEmpty())
    }

    @Test fun `uszkodzony zapis nie rzuca`() { prefs.values["offer"] = "!!!"; assertNull(store.load()) }

    @Test fun `czyszczenie`() { store.save(offer); store.clear(); assertNull(store.load()) }

    @Test fun `nowa propozycja zastepuje poprzednia`() {
        store.save(offer); store.save(offer.copy(user = "ola"))
        assertEquals("ola", store.load()!!.user)
    }
}
