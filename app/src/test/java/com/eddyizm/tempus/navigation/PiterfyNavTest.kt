package com.eddyizm.tempus.navigation

import android.os.Bundle
import androidx.navigation.NavAction
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavGraph
import androidx.navigation.NavOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** [PiterfyNav] na atrapach kontrolera: sprawdza, że przejście bez ważnej akcji nie rzuca, a powtórka nie otwiera ekranu dwa razy. */
class PiterfyNavTest {
    private var now = 1_000L
    private val home = 11
    private val album = 22
    private val actionToAlbum = 33
    private val actionUnknown = 44

    private lateinit var controller: NavController
    private lateinit var current: NavDestination
    private lateinit var graph: NavGraph

    @Before fun setUp() {
        PiterfyNav.clock = { now }
        PiterfyNav.reset()
        current = mock { on { id } doReturn home }
        whenever(current.getAction(actionToAlbum)).thenReturn(mock<NavAction>())
        graph = mock()
        whenever(graph.findNode(any<Int>())).thenReturn(null)
        controller = mock {
            on { currentDestination } doReturn current
            on { this.graph } doReturn graph
        }
    }

    @After fun tearDown() {
        PiterfyNav.reset()
        PiterfyNav.clock = { android.os.SystemClock.elapsedRealtime() }
    }

    @Test fun knownActionNavigatesWithArgumentsAndOptions() {
        val args = mock<Bundle>()
        val options = mock<NavOptions>()
        assertTrue(PiterfyNav.go(controller, actionToAlbum, args, options))
        verify(controller).navigate(actionToAlbum, args, options)
    }

    @Test fun unknownActionIsSkippedWithoutThrowing() {
        assertFalse(PiterfyNav.go(controller, actionUnknown))
        verify(controller, never()).navigate(any<Int>(), anyOrNull(), anyOrNull())
    }

    @Test fun destinationIdKnownToTheGraphIsReachableWithoutAnAction() {
        whenever(graph.findNode(album)).thenReturn(mock<NavDestination>())
        assertTrue(PiterfyNav.go(controller, album))
        verify(controller).navigate(album, null, null)
    }

    @Test fun missingControllerOrScreenIsSkipped() {
        assertFalse(PiterfyNav.go(null, actionToAlbum))
        whenever(controller.currentDestination).thenReturn(null)
        assertFalse(PiterfyNav.go(controller, actionToAlbum))
        verify(controller, never()).navigate(any<Int>(), anyOrNull(), anyOrNull())
    }

    @Test fun graphNotSetYetDoesNotCrashTheCheck() {
        whenever(controller.graph).thenThrow(IllegalStateException("no graph"))
        assertFalse(PiterfyNav.go(controller, actionUnknown))
        assertTrue("akcja znana bieżącemu ekranowi nie wymaga grafu", PiterfyNav.go(controller, actionToAlbum))
    }

    @Test fun doubleTapOpensTheScreenOnlyOnce() {
        assertTrue(PiterfyNav.go(controller, actionToAlbum))
        now += 40
        assertFalse(PiterfyNav.go(controller, actionToAlbum))
        verify(controller, times(1)).navigate(actionToAlbum, null, null)
    }

    @Test fun sameRequestAfterTheWindowNavigatesAgain() {
        assertTrue(PiterfyNav.go(controller, actionToAlbum))
        now += 600
        assertTrue(PiterfyNav.go(controller, actionToAlbum))
        verify(controller, times(2)).navigate(actionToAlbum, null, null)
    }

    @Test fun differentActionRightAfterIsNotADuplicate() {
        whenever(current.getAction(55)).thenReturn(mock<NavAction>())
        assertTrue(PiterfyNav.go(controller, actionToAlbum))
        now += 10
        assertTrue(PiterfyNav.go(controller, 55))
    }

    @Test fun sameActionFromAnotherScreenIsNotADuplicate() {
        assertTrue(PiterfyNav.go(controller, actionToAlbum))
        val other = mock<NavDestination> { on { id } doReturn album }
        whenever(other.getAction(actionToAlbum)).thenReturn(mock<NavAction>())
        whenever(controller.currentDestination).thenReturn(other)
        now += 10
        assertTrue(PiterfyNav.go(controller, actionToAlbum))
    }

    @Test fun controllerRejectionIsSwallowedAndDoesNotBlockTheNextTry() {
        whenever(controller.navigate(any<Int>(), anyOrNull(), anyOrNull())).doThrow(IllegalArgumentException("changed meanwhile"))
        assertFalse(PiterfyNav.go(controller, actionToAlbum))
        now += 5
        assertFalse("po odrzuceniu kolejna próba nie jest powtórką", PiterfyNav.go(controller, actionToAlbum))
        verify(controller, times(2)).navigate(actionToAlbum, null, null)
    }

    @Test fun allowRecordsTheRequestSoTransitionsCanShareTheGuard() {
        assertTrue(PiterfyNav.allow(controller, actionToAlbum))
        now += 20
        assertFalse(PiterfyNav.allow(controller, actionToAlbum))
        assertEquals("allow samo nic nie nawiguje", 0, org.mockito.Mockito.mockingDetails(controller).invocations.count { it.method.name == "navigate" })
    }
}
