package eu.prosinski.piterfy.wear.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearSettingsTest {
    private val prefs = FakePrefs()
    private val settings = WearSettings(prefs)

    @Test fun `wartosci domyslne`() {
        assertEquals(0, settings.maxBitRate)
        assertTrue(settings.downloadWifiOnly)
        assertEquals(1024, settings.downloadLimitMb)
    }

    @Test fun `zapis i odczyt`() {
        settings.maxBitRate = 192; settings.downloadWifiOnly = false; settings.downloadLimitMb = 0
        assertEquals(192, settings.maxBitRate); assertEquals(false, settings.downloadWifiOnly); assertEquals(0, settings.downloadLimitMb)
    }

    @Test fun `niedozwolone wartosci wracaja do domyslnych`() {
        settings.maxBitRate = 7; settings.downloadLimitMb = 13
        assertEquals(0, settings.maxBitRate); assertEquals(1024, settings.downloadLimitMb)
        prefs.values["bitrate"] = 999
        assertEquals(0, settings.maxBitRate)
    }

    @Test fun `przelaczanie przechodzi cyklicznie`() {
        assertEquals(96, WearSettings.next(WearSettings.BITRATES, 0))
        assertEquals(0, WearSettings.next(WearSettings.BITRATES, 320))
        assertEquals(0, WearSettings.next(WearSettings.LIMITS_MB, 2048))
        assertEquals(256, WearSettings.next(WearSettings.LIMITS_MB, 0))
    }

    @Test fun `identyfikator urzadzenia jest staly`() {
        val first = settings.deviceId
        assertEquals(first, settings.deviceId)
        assertEquals(first, WearSettings(prefs).deviceId)
    }
}

class ListenLaterTest {
    private fun ep(id: String) = Song(id, "Odcinek $id", isPodcast = true, channelTitle = "Audycja", channelId = "c", streamId = "s$id", durationSec = 60)

    @Test fun `dodaje na koniec i nie dubluje`() {
        val first = ListenLaterList.add(emptyList(), ep("1"))
        assertEquals(ListenLaterList.Status.ADDED, first.status)
        val again = ListenLaterList.add(first.list, ep("1"))
        assertEquals(ListenLaterList.Status.EXISTS, again.status)
        assertEquals(1, again.list.size)
        assertEquals(listOf("1", "2"), ListenLaterList.add(first.list, ep("2")).list.map { it.id })
    }

    @Test fun `pelna lista nie przyjmuje nowych`() {
        val full = (1..ListenLaterList.CAP).map { ep("$it") }
        assertEquals(ListenLaterList.Status.FULL, ListenLaterList.add(full, ep("x")).status)
    }

    @Test fun `pusty identyfikator jest ignorowany`() = assertEquals(ListenLaterList.Status.EXISTS, ListenLaterList.add(emptyList(), ep("")).status)

    @Test fun `usuwanie`() = assertEquals(listOf("2"), ListenLaterList.remove(listOf(ep("1"), ep("2")), "1").map { it.id })

    @Test fun `json w obie strony zachowuje odcinek`() {
        val original = listOf(ep("1"), ep("2"))
        val restored = ListenLaterList.fromJson(ListenLaterList.toJson(original))
        assertEquals(original.map { it.id }, restored.map { it.id })
        assertEquals("s1", restored[0].mediaId)
        assertEquals("Audycja", restored[0].channelTitle)
        assertTrue(restored[0].isPodcast)
        assertEquals(60, restored[0].durationSec)
    }

    @Test fun `uszkodzony json to pusta lista`() {
        assertTrue(ListenLaterList.fromJson("nie json").isEmpty())
        assertTrue(ListenLaterList.fromJson(null).isEmpty())
        assertTrue(ListenLaterList.fromJson("{}").isEmpty())
    }

    @Test fun `magazyn zapisuje i usuwa`() {
        val store = ListenLaterStore(FakePrefs())
        assertEquals(ListenLaterList.Status.ADDED, store.add(ep("1")))
        assertEquals(ListenLaterList.Status.EXISTS, store.add(ep("1")))
        assertEquals(1, store.load().size)
        store.remove("1")
        assertTrue(store.load().isEmpty())
    }
}
