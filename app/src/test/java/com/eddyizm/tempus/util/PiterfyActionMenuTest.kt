package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyActionMenu.Action
import com.eddyizm.tempus.util.PiterfyActionMenu.Kind
import com.eddyizm.tempus.util.PiterfyActionMenu.State
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PiterfyActionMenuTest {
    /** Wszystkie sensowne kombinacje stanu (flagi logiczne), żeby kolejność sprawdzić dla każdej. */
    private fun allStates(): List<State> {
        val out = ArrayList<State>()
        for (mask in 0 until (1 shl 11)) {
            fun bit(i: Int) = mask and (1 shl i) != 0
            out.add(State(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6), bit(7), bit(8), bit(9), bit(10)))
        }
        return out
    }

    @Test fun everyKindHasActionsInCanonicalOrderWithoutDuplicates() {
        for (kind in Kind.values()) for (state in allStates()) {
            val actions = PiterfyActionMenu.actions(kind, state)
            assertEquals("duplikaty w $kind/$state", actions.distinct(), actions)
            assertEquals("zła kolejność w $kind/$state", PiterfyActionMenu.canonical(actions), actions)
        }
    }

    @Test fun destructiveActionsAreAlwaysLast() {
        for (kind in Kind.values()) for (state in allStates()) {
            val actions = PiterfyActionMenu.actions(kind, state)
            val firstDestructive = actions.indexOfFirst { it.destructive }
            if (firstDestructive >= 0) assertTrue("po akcji usuwającej jest bezpieczna w $kind/$state: $actions", actions.drop(firstDestructive).all { it.destructive })
        }
    }

    @Test fun sharedActionsKeepTheSameRelativeOrderInEveryKind() {
        val kinds = Kind.values().map { PiterfyActionMenu.actions(it, State(downloaded = true, played = true, inPlaylist = true, canMoveFirst = true, deletable = true)) }
        for (a in kinds) for (b in kinds) {
            val shared = a.filter { it in b }
            assertEquals(shared, b.filter { it in a })
        }
    }

    @Test fun downloadActionsExcludeEachOther() {
        for (kind in listOf(Kind.SONG, Kind.EPISODE)) {
            val fresh = PiterfyActionMenu.actions(kind, State(downloaded = false))
            val saved = PiterfyActionMenu.actions(kind, State(downloaded = true))
            assertTrue(Action.DOWNLOAD in fresh && Action.REMOVE_DOWNLOAD !in fresh)
            assertTrue(Action.REMOVE_DOWNLOAD in saved && Action.DOWNLOAD !in saved)
        }
        val album = PiterfyActionMenu.actions(Kind.ALBUM, State(downloaded = true))
        assertTrue(Action.REMOVE_ALL_DOWNLOADS in album && Action.DOWNLOAD_ALL !in album)
        assertTrue(Action.DOWNLOAD_ALL in PiterfyActionMenu.actions(Kind.ALBUM))
    }

    @Test fun songMenuHasTheExpectedOrder() {
        assertEquals(
            listOf(Action.INSTANT_MIX, Action.PITERFY_RADIO, Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.DOWNLOAD, Action.ADD_TO_PLAYLIST,
                Action.RATE, Action.SHARE, Action.GO_TO_ALBUM, Action.GO_TO_ARTIST),
            PiterfyActionMenu.actions(Kind.SONG),
        )
        // utwór w playliście dostaje „Usuń z playlisty” jako ostatnią pozycję, bez albumu nie ma „Przejdź do albumu”
        val inPlaylist = PiterfyActionMenu.actions(Kind.SONG, State(inPlaylist = true, hasAlbum = false))
        assertEquals(Action.REMOVE_FROM_PLAYLIST, inPlaylist.last())
        assertFalse(Action.GO_TO_ALBUM in inPlaylist)
    }

    @Test fun albumAndArtistMenus() {
        assertEquals(
            listOf(Action.PLAY_SHUFFLE, Action.INSTANT_MIX, Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.DOWNLOAD_ALL, Action.ADD_TO_PLAYLIST, Action.SHARE, Action.GO_TO_ARTIST),
            PiterfyActionMenu.actions(Kind.ALBUM),
        )
        assertEquals(
            listOf(Action.PLAY_SHUFFLE, Action.INSTANT_MIX, Action.PITERFY_RADIO, Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.ADD_TO_PLAYLIST),
            PiterfyActionMenu.actions(Kind.ARTIST),
        )
    }

    @Test fun episodeMenuFollowsPlayedStateAndPage() {
        val fresh = PiterfyActionMenu.actions(Kind.EPISODE)
        assertEquals(listOf(Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.DOWNLOAD, Action.MARK_PLAYED, Action.GO_TO_SHOW, Action.DETAILS), fresh)
        val played = PiterfyActionMenu.actions(Kind.EPISODE, State(played = true, hasShow = false, deletable = true))
        assertEquals(listOf(Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.DOWNLOAD, Action.MARK_UNPLAYED, Action.DETAILS, Action.DELETE), played)
    }

    @Test fun playlistRowDependsOnPinAndOwnership() {
        val mine = PiterfyActionMenu.actions(Kind.PLAYLIST_ROW)
        assertEquals(listOf(Action.PLAY, Action.PLAY_SHUFFLE, Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.DOWNLOAD_ALL, Action.PIN, Action.EDIT_PLAYLIST, Action.EDIT_DETAILS, Action.DELETE), mine)
        assertTrue(Action.UNPIN in PiterfyActionMenu.actions(Kind.PLAYLIST_ROW, State(pinned = true)))
        val foreign = PiterfyActionMenu.actions(Kind.PLAYLIST_ROW, State(canEdit = false))
        assertTrue(foreign.none { it in setOf(Action.EDIT_PLAYLIST, Action.EDIT_DETAILS, Action.DELETE) })
    }

    @Test fun queueHistoryAndListenLaterMenus() {
        assertEquals(listOf(Action.PLAY_NEXT, Action.KEEP_ON_MOOD_CHANGE, Action.REMOVE_FROM_QUEUE), PiterfyActionMenu.queueItem(false))
        assertEquals(listOf(Action.PLAY_NEXT, Action.RELEASE_MOOD_KEEP, Action.REMOVE_FROM_QUEUE), PiterfyActionMenu.queueItem(true))
        assertEquals(listOf(Action.PLAY, Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.REMOVE_FROM_HISTORY), PiterfyActionMenu.historyItem())
        assertEquals(listOf(Action.PLAY, Action.REMOVE_FROM_LIST), PiterfyActionMenu.listenLaterItem(false))
        assertEquals(listOf(Action.PLAY, Action.MOVE_FIRST, Action.REMOVE_FROM_LIST), PiterfyActionMenu.listenLaterItem(true))
    }

    @Test fun downloadedGroupAndPlaylistAndShowMenus() {
        assertEquals(listOf(Action.PLAY_SHUFFLE, Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.REMOVE_ALL_DOWNLOADS), PiterfyActionMenu.actions(Kind.DOWNLOAD_GROUP))
        assertEquals(listOf(Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.SHARE), PiterfyActionMenu.actions(Kind.PLAYLIST))
        assertEquals(listOf(Action.DELETE), PiterfyActionMenu.actions(Kind.SHOW))
    }

    @Test fun arrangementSortsViewsIntoTheCanonicalOrderAndIsStable() {
        // obecna kolejność wierszy w układzie → które z nich mają trafić na kolejne miejsca
        assertEquals(listOf(2, 1, 0), PiterfyActionMenu.arrangement(listOf(Action.SHARE, Action.PLAY_NEXT, Action.PLAY_SHUFFLE)))
        assertEquals(listOf(0, 1, 2), PiterfyActionMenu.arrangement(listOf(Action.PLAY_SHUFFLE, Action.PLAY_NEXT, Action.SHARE)))
        // album w dotychczasowym układzie XML: „Instant mix” był przed „Shuffle”
        val xmlOrder = listOf(Action.INSTANT_MIX, Action.PLAY_SHUFFLE, Action.PLAY_NEXT, Action.ADD_TO_QUEUE, Action.DOWNLOAD_ALL, Action.ADD_TO_PLAYLIST, Action.REMOVE_ALL_DOWNLOADS, Action.GO_TO_ARTIST, Action.SHARE)
        val sorted = PiterfyActionMenu.arrangement(xmlOrder).map { xmlOrder[it] }
        assertEquals(PiterfyActionMenu.canonical(xmlOrder), sorted)
        assertEquals(Action.GO_TO_ARTIST, sorted.last())
        assertTrue(sorted.indexOf(Action.REMOVE_ALL_DOWNLOADS) < sorted.indexOf(Action.ADD_TO_PLAYLIST))   // pobrania przed porządkowaniem
    }

    @Test fun everyActionHasAnEnglishAndPolishLabel() {
        fun names(dir: String): Set<String> {
            val base = listOf("src/main/res/$dir", "app/src/main/res/$dir").map { File(it) }.first { it.isDirectory }
            val out = HashSet<String>()
            for (file in base.listFiles { f -> f.extension == "xml" }!!) {
                val doc = runCatching { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file) }.getOrNull() ?: continue
                val nodes = doc.getElementsByTagName("string")
                for (i in 0 until nodes.length) out.add((nodes.item(i) as Element).getAttribute("name"))
            }
            return out
        }
        val en = names("values")
        val pl = names("values-pl")
        for (action in Action.values()) {
            assertTrue("brak napisu action_${action.key} po angielsku", "action_${action.key}" in en)
            assertTrue("brak napisu action_${action.key} po polsku", "action_${action.key}" in pl)
        }
        assertTrue("action_more_options" in en && "action_more_options" in pl)
    }

    @Test fun actionKeysAreUnique() {
        assertEquals(Action.values().size, Action.values().map { it.key }.toSet().size)
    }
}
