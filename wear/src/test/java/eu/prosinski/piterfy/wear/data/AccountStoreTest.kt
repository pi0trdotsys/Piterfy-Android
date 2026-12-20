package eu.prosinski.piterfy.wear.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountStoreTest {
    private val prefs = FakePrefs()
    private val box = FakeSecretBox()
    private val store = EncryptedAccountStore(prefs, box)

    @Test fun `zapis i odczyt konta`() {
        store.save(TEST_ACCOUNT)
        assertEquals(TEST_ACCOUNT, store.load())
    }

    @Test fun `haslo nie lezy w pamieci jawnym tekstem`() {
        store.save(TEST_ACCOUNT)
        val raw = prefs.values.values.joinToString { it.toString() }
        assertFalse(raw.contains("sesame"))
        assertFalse(raw.contains("tester"))
    }

    @Test fun `brak konta zwraca null`() { assertNull(store.load()) }

    @Test fun `utracony klucz kasuje zapis i wymaga ponownego logowania`() {
        store.save(TEST_ACCOUNT)
        box.broken = true
        assertNull(store.load())
        box.broken = false
        assertNull(store.load())
    }

    @Test fun `uszkodzony zapis nie rzuca wyjatku`() {
        prefs.values["account"] = "nie-base64!!"
        assertNull(store.load())
        assertTrue(prefs.values.isEmpty())
    }

    @Test fun `wylogowanie czyści konto`() {
        store.save(TEST_ACCOUNT)
        store.clear()
        assertNull(store.load())
    }

    @Test fun `konto bez soli jest odrzucane`() {
        store.save(TEST_ACCOUNT.copy(salt = ""))
        assertNull(store.load())
    }
}
