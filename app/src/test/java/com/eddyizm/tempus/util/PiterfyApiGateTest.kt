package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyApiGateTest {
    @Test
    fun opensAfterThreeFailuresInARow() {
        val gate = PiterfyApiGate()
        gate.failure(0); gate.failure(0)
        assertTrue("dwie porażki to jeszcze nie awaria", gate.allows(0))
        gate.failure(1_000)
        assertFalse(gate.allows(30_999))
        assertEquals(29_999L, gate.waitMs(1_001))
        assertTrue(gate.allows(31_000))
    }

    @Test
    fun successBetweenFailuresKeepsItClosed() {
        val gate = PiterfyApiGate()
        repeat(5) { gate.failure(0); gate.failure(0); gate.success() }
        assertTrue(gate.allows(0))
    }

    @Test
    fun oneFailedProbeReopensAndPausesGrowToFiveMinutes() {
        val gate = PiterfyApiGate()
        repeat(3) { gate.failure(0) }
        val until = mutableListOf<Long>()
        repeat(4) { gate.failure(0); until.add(gate.waitMs(0)) }
        assertEquals(listOf(60_000L, 120_000L, 300_000L, 300_000L), until)
    }

    @Test
    fun firstSuccessClosesAndForgetsHistory() {
        val gate = PiterfyApiGate()
        repeat(3) { gate.failure(0) }
        gate.failure(40_000)                       // próba po przerwie nie wyszła
        gate.success()
        assertTrue(gate.allows(0))
        repeat(2) { gate.failure(0) }              // historia zapomniana: znów trzeba trzech porażek
        assertTrue(gate.allows(0))
    }

    @Test
    fun onlyGatewayErrorsCountAsOutage() {
        listOf(502, 503, 504).forEach { assertTrue(PiterfyApiGate.isOutage(it)) }
        listOf(200, 401, 404, 429, 500).forEach { assertFalse(PiterfyApiGate.isOutage(it)) }
    }
}
