package com.eddyizm.tempus.connect

import com.eddyizm.tempus.connect.ConnectDevicePlan.Device
import com.eddyizm.tempus.connect.ConnectDevicePlan.Outcome
import com.eddyizm.tempus.connect.ConnectDevicePlan.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectDevicePlanTest {
    private fun d(id: String, kind: String = "android", online: Boolean = true) = Device(id, id, kind, "", online)
    private val all = listOf(d("zegarek", "wear"), d("stary", "web", online = false), d("komputer", "web"), d("ja"), d("pilot", "remote"))

    @Test fun activeDeviceIsInTheHeaderAndTheRestIsOrderedThisPhoneFirstOfflineLast() {
        val rows = ConnectDevicePlan.rows(all, "ja", "komputer", null)
        assertEquals(listOf("ja", "zegarek", "stary"), rows.map { it.device.id })
        assertEquals(listOf(Status.READY, Status.READY, Status.OFFLINE), rows.map { it.status })
        assertTrue(rows[0].here)
        assertFalse(rows[2].enabled)
    }

    @Test fun deadCopyOfThisPhoneAfterARestartIsHiddenButALiveNamesakeStays() {
        val me = Device("ja", "Telefon Ani", "android", "", true)
        val dead = Device("ja-sprzed-restartu", "Telefon Ani", "android", "", false)
        val twin = Device("drugi", "Telefon Ani", "android", "", true)
        assertEquals(listOf("ja", "drugi"), ConnectDevicePlan.rows(listOf(dead, twin, me), "ja", "komputer", null).map { it.device.id })
    }

    @Test fun thisPhoneBeforeTheRestartIsNeverAnotherDevice() {
        val me = Device("ja", "Telefon Ani", "android", "", true)
        val former = Device("ja-przed", "Telefon Ani", "android", "", true)
        assertEquals("jeszcze „dostępny”, bo restart był przed chwilą", listOf("ja"),
            ConnectDevicePlan.rows(listOf(former, me), "ja", "komputer", null, former = "ja-przed").map { it.device.id })
    }

    @Test fun whenNobodyPlaysThisPhoneIsListedOnlyIfItCanResumeSomething() {
        assertEquals(listOf("komputer", "zegarek", "stary"), ConnectDevicePlan.rows(all, "ja", null, null, resume = false).map { it.device.id })
        assertEquals("ja", ConnectDevicePlan.rows(all, "ja", null, null, resume = true).first().device.id)
        assertEquals("gra komputer: zawsze można przenieść tutaj", "ja", ConnectDevicePlan.rows(all, "ja", "komputer", null, resume = false).first().device.id)
        assertEquals(Status.MOVING, ConnectDevicePlan.rows(all, "ja", null, "ja", resume = false).first().status)
    }

    @Test fun whileMovingOnlyTheTargetSpinsAndNothingCanBeTapped() {
        val rows = ConnectDevicePlan.rows(all, "ja", "komputer", "zegarek")
        assertEquals(Status.MOVING, rows.first { it.device.id == "zegarek" }.status)
        assertEquals(Status.WAITING, rows.first { it.device.id == "ja" }.status)
        assertTrue(rows.none { it.enabled })
    }

    @Test fun moveIsJudgedOnlyAfterTheCommandWasSentAndThePauseConfirmed() {
        assertEquals("odpowiedź na odpytywanie sprzed polecenia", Outcome.WAIT, ConnectDevicePlan.settle("b", sent = false, owner = "a", pending = false))
        assertEquals(Outcome.WAIT, ConnectDevicePlan.settle("b", sent = true, owner = "a", pending = true))
        assertEquals(Outcome.DONE, ConnectDevicePlan.settle("b", sent = true, owner = "b", pending = false))
        assertEquals("cel zniknął, serwer zwolnił sesję", Outcome.FAILED, ConnectDevicePlan.settle("b", sent = true, owner = null, pending = false))
    }

    @Test fun volumeKeysMoveByFivePercentAndStayInRange() {
        assertEquals(55, ConnectDevicePlan.nudge(50, 1))
        assertEquals(45, ConnectDevicePlan.nudge(50, -1))
        assertEquals("z wartości pośredniej do najbliższej", 55, ConnectDevicePlan.nudge(53, 1))
        assertEquals(50, ConnectDevicePlan.nudge(53, -1))
        assertEquals(100, ConnectDevicePlan.nudge(100, 1))
        assertEquals(0, ConnectDevicePlan.nudge(3, -1))
        assertEquals(0, ConnectDevicePlan.nudge(0, -1))
    }
}
