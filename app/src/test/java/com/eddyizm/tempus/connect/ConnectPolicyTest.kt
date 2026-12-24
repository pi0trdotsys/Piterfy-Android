package com.eddyizm.tempus.connect

import com.eddyizm.tempus.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConnectPolicyTest {
    @Test fun onlyAnotherActiveDeviceSilencesThisOne() {
        assertTrue(ConnectPolicy.pauseLocal("web-1", "android-1"))
        assertFalse(ConnectPolicy.pauseLocal("android-1", "android-1"))
        assertFalse("utrata sieci nie może zatrzymać muzyki", ConnectPolicy.pauseLocal(null, "android-1"))
    }

    @Test fun aPausedDeviceElsewhereDoesNotBlockPlayHere() {
        assertTrue(ConnectPolicy.takeOver("web-1", "android-1", ownerPlaying = false, pending = false))
        assertFalse(ConnectPolicy.takeOver("web-1", "android-1", ownerPlaying = true, pending = false))
        assertFalse(ConnectPolicy.takeOver("web-1", "android-1", ownerPlaying = false, pending = true))
        assertFalse(ConnectPolicy.takeOver("android-1", "android-1", ownerPlaying = false, pending = false))
        assertFalse(ConnectPolicy.takeOver(null, "android-1", ownerPlaying = false, pending = false))
    }

    @Test fun pressingPlayWhenNobodyPlaysTakesTheSession() {
        assertTrue(ConnectPolicy.adopt(null, pending = false, playing = true))
        assertFalse(ConnectPolicy.adopt(null, pending = false, playing = false))
        assertFalse(ConnectPolicy.adopt(null, pending = true, playing = true))
        assertFalse(ConnectPolicy.adopt("web-1", pending = false, playing = true))
    }

    @Test fun positionIsTakenOverOnlyFromAnotherDevice() {
        assertTrue(ConnectPolicy.movedHere("web-1", "android-1"))
        assertFalse(ConnectPolicy.movedHere(null, "android-1"))
        assertFalse(ConnectPolicy.movedHere("android-1", "android-1"))
    }

    @Test fun anEmptyPlayerNeverWipesTheSharedQueue() {
        assertTrue(ConnectPolicy.keepSharedQueue(0, owned = true, sharedCount = 3))
        assertFalse(ConnectPolicy.keepSharedQueue(3, owned = true, sharedCount = 3))
        assertFalse(ConnectPolicy.keepSharedQueue(0, owned = false, sharedCount = 3))
        assertFalse(ConnectPolicy.keepSharedQueue(0, owned = true, sharedCount = 0))
        assertTrue("samo schowanie paska nie może resetować przejmowanej kolejki", src("navigation/BottomSheetHelper.java").contains("ConnectSession.holdsSession()"))
    }

    @Test fun remoteOnlyDevicesAreNotTargets() {
        assertFalse(ConnectPolicy.canPlay("remote"))
        listOf("android", "web", "wear").forEach { assertTrue(it, ConnectPolicy.canPlay(it)) }
    }

    @Test fun refusalSaysWhatIsWrongAndOnlyOutagesAreTemporary() {
        assertEquals(R.string.connect_err_unavailable, ConnectPolicy.refusal(503, "storage_unavailable"))
        assertEquals(R.string.connect_err_unavailable, ConnectPolicy.refusal(502, ""))
        for (reason in listOf("invalid_text", "invalid_media_type", "")) assertEquals(reason, R.string.connect_err_bad_queue, ConnectPolicy.refusal(400, reason))
        assertEquals(R.string.connect_err_queue_limit, ConnectPolicy.refusal(400, "queue_limit"))
        assertEquals(R.string.connect_err_separate_queues, ConnectPolicy.refusal(400, "separate_queues"))
        assertEquals(R.string.connect_err_sign_in, ConnectPolicy.refusal(401, ""))
    }

    @Test fun sharedQueueIsOfferedOnlyWhenItDiffersFromThePhone() {
        assertTrue(ConnectPolicy.resumeShared(listOf("a", "b"), listOf("c")))
        assertTrue("pusty odtwarzacz", ConnectPolicy.resumeShared(listOf("a"), emptyList()))
        assertFalse(ConnectPolicy.resumeShared(listOf("a", "b"), listOf("a", "b")))
        assertFalse(ConnectPolicy.resumeShared(emptyList(), listOf("a")))
    }

    private fun src(path: String) = sequenceOf(File("src/main/java/com/eddyizm/tempus/$path"), File("app/src/main/java/com/eddyizm/tempus/$path"))
        .first { it.exists() }.readText()

    @Test fun connectIsOnUnlessTheUserTurnsItOffAndLanDoesNotDisableItForGood() {
        val session = src("connect/ConnectSession.kt")
        assertFalse(session.contains("getBoolean(key(), false)"))
        assertTrue(session.contains("getBoolean(key(), true)"))
        assertFalse(src("lan/LanRemoteSession.kt").contains("ConnectSession.disable()"))
        assertTrue(src("connect/ConnectDevicePlan.kt").contains("ConnectPolicy.canPlay"))
        assertTrue("odtwarzacz mówi, gdzie gra", src("ui/components/PiterfyOutputUi.kt").contains("R.string.piterfy_connect_playing_on"))
    }
}
