package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyWatchContractTest {
    @Test fun roundTripKeepsServerUserAndPassword() {
        val setup = PiterfyWatchContract.decode(PiterfyWatchContract.encode("https://muzyka.example.pl", "ala", "p@ss ąę\"x"))!!
        assertEquals(PiterfyWatchContract.Setup("https://muzyka.example.pl", "ala", "p@ss ąę\"x"), setup)
    }

    @Test fun missingPasswordIsNotSentAndWatchAsksForIt() {
        val bytes = PiterfyWatchContract.encode("https://a.pl", "ala", null)
        assertFalse(String(bytes, Charsets.UTF_8).contains("password"))
        assertNull(PiterfyWatchContract.decode(bytes)!!.password)
        assertNull(PiterfyWatchContract.decode(PiterfyWatchContract.encode("https://a.pl", "ala", ""))!!.password)
    }

    @Test fun fieldsAreTrimmed() {
        val setup = PiterfyWatchContract.decode(PiterfyWatchContract.encode("  https://a.pl/x ", " ala ", "pw"))!!
        assertEquals("https://a.pl/x", setup.server); assertEquals("ala", setup.user)
    }

    @Test fun canSendNeedsHttpServerAndUser() {
        assertTrue(PiterfyWatchContract.canSend("https://a.pl", "ala"))
        assertTrue(PiterfyWatchContract.canSend("HTTP://10.0.0.2:4533", "ala"))
        assertFalse(PiterfyWatchContract.canSend(null, "ala"))
        assertFalse(PiterfyWatchContract.canSend("", "ala"))
        assertFalse(PiterfyWatchContract.canSend("a.pl", "ala"))
        assertFalse(PiterfyWatchContract.canSend("https://", "ala"))
        assertFalse(PiterfyWatchContract.canSend("https://a.pl", null))
        assertFalse(PiterfyWatchContract.canSend("https://a.pl", "  "))
    }

    @Test fun decodeRejectsForeignVersionAndGarbage() {
        assertNull(PiterfyWatchContract.decode(null))
        assertNull(PiterfyWatchContract.decode(ByteArray(0)))
        assertNull(PiterfyWatchContract.decode("nie json".toByteArray()))
        assertNull(PiterfyWatchContract.decode("[]".toByteArray()))
        assertNull(PiterfyWatchContract.decode("""{"v":2,"server":"https://a.pl","user":"u"}""".toByteArray()))
        assertNull(PiterfyWatchContract.decode("""{"server":"https://a.pl","user":"u"}""".toByteArray()))
        assertNull(PiterfyWatchContract.decode("""{"v":1,"server":"a.pl","user":"u"}""".toByteArray()))
        assertNull(PiterfyWatchContract.decode("""{"v":1,"server":"https://a.pl","user":""}""".toByteArray()))
        assertNotNull(PiterfyWatchContract.decode("""{"v":1,"server":"https://a.pl","user":"u","nowe":1}""".toByteArray()))
    }

    @Test fun statusRoundTripAndRejectsGarbage() {
        val status = PiterfyWatchContract.decodeStatus(PiterfyWatchContract.encodeStatus(117, "4.29.0-piterfy.69"))
        assertEquals(PiterfyWatchContract.WatchStatus(117, "4.29.0-piterfy.69"), status)
        assertNull(PiterfyWatchContract.decodeStatus(null))
        assertNull(PiterfyWatchContract.decodeStatus(ByteArray(0)))
        assertNull(PiterfyWatchContract.decodeStatus("""{"v":2,"versionCode":1,"versionName":"a"}""".toByteArray()))
        assertNull(PiterfyWatchContract.decodeStatus("""{"v":1,"versionName":"a"}""".toByteArray()))
        assertNull(PiterfyWatchContract.decodeStatus("""{"v":1,"versionCode":0,"versionName":"a"}""".toByteArray()))
        assertNull(PiterfyWatchContract.decodeStatus("""{"v":1,"versionCode":5,"versionName":""}""".toByteArray()))
    }

    @Test fun updatePathsAreVersionedAndStable() {
        assertEquals("/piterfy/watch/status/v1", PiterfyWatchContract.PATH_STATUS)
        assertEquals("/piterfy/watch/apk/v1", PiterfyWatchContract.PATH_APK)
    }

    @Test fun pathAndCapabilityAreVersionedAndStable() {
        assertEquals("/piterfy/account/v1", PiterfyWatchContract.PATH)
        assertEquals("piterfy_watch", PiterfyWatchContract.CAPABILITY)
        assertEquals(1, PiterfyWatchContract.VERSION)
    }
}
