package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyNotifyModel.FeedResult
import com.eddyizm.tempus.util.PiterfyNotifyModel.Group
import com.eddyizm.tempus.util.PiterfyNotifyModel.SettingsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyNotifyModelTest {
    private fun ready(code: Int, body: String?) = PiterfyNotifyModel.parseFeed(code, body) as FeedResult.Ready

    @Test fun feedIsParsedAndSortedByTime() {
        val body = """{"now":1800000000,"items":[
            {"id":"b","group":"album","title":"Nowy album","text":"Artysta","at":1799999000,"target":{"type":"album","id":"al-1","artist":"Artysta"}},
            {"id":"a","group":"episode","title":"Nowy odcinek","text":"Raport","at":1799990000,"target":{"type":"episode","id":"ep-9","show":"Raport o stanie świata"}},
            {"id":"c","group":"discovery","title":"Odkrycie gotowe","text":"","at":1799999500,"target":{"type":"playlist","id":"pl-3"}}]}"""
        val feed = ready(200, body).feed
        assertEquals(1800000000L, feed.nowSec)
        assertEquals(listOf("a", "b", "c"), feed.items.map { it.id })
        assertEquals(Group.EPISODE, feed.items[0].group)
        assertEquals("Raport o stanie świata", feed.items[0].target?.show)
        assertEquals("playlist", feed.items[2].target?.type)
    }

    @Test fun unreadableItemsAreSkippedNotFatal() {
        val body = """{"now":10,"items":[{"id":"","group":"album","title":"x"},{"id":"2","group":"mystery","title":"x"},
            {"id":"3","group":"album"},"tekst",{"id":"4","group":"album","title":"Dobry","at":5}]}"""
        assertEquals(listOf("4"), ready(200, body).feed.items.map { it.id })
    }

    @Test fun badTargetBecomesNullButItemStays() {
        val body = """{"now":10,"items":[{"id":"1","group":"episode","title":"T","target":{"type":"podcast","id":"x"}},
            {"id":"2","group":"album","title":"T","target":{"type":"album"}}]}"""
        val items = ready(200, body).feed.items
        assertEquals(2, items.size)
        assertNull(items[0].target)
        assertNull(items[1].target)
    }

    @Test fun feedIsCappedAtFiftyItems() {
        val items = (1..80).joinToString(",") { """{"id":"i$it","group":"album","title":"T","at":$it}""" }
        assertEquals(PiterfyNotifyModel.MAX_ITEMS, ready(200, """{"now":100,"items":[$items]}""").feed.items.size)
    }

    @Test fun missingNowOrItemsIsAFailure() {
        assertTrue(PiterfyNotifyModel.parseFeed(200, """{"items":[]}""") is FeedResult.Failed)
        assertTrue(PiterfyNotifyModel.parseFeed(200, """{"now":1}""") is FeedResult.Failed)
        assertTrue(PiterfyNotifyModel.parseFeed(200, "nie json") is FeedResult.Failed)
        assertTrue(PiterfyNotifyModel.parseFeed(200, null) is FeedResult.Failed)
    }

    @Test fun oldServerIsUnavailableAndOtherCodesFail() {
        for (code in listOf(404, 501, 503)) assertTrue(PiterfyNotifyModel.parseFeed(code, null) is FeedResult.Unavailable)
        val failed = PiterfyNotifyModel.parseFeed(500, "{}") as FeedResult.Failed
        assertEquals(500, failed.httpStatus)
        assertEquals(401, (PiterfyNotifyModel.parseFeed(401, "") as FeedResult.Failed).httpStatus)
    }

    @Test fun emptyFeedIsReadyWithNoItems() {
        assertEquals(0, ready(200, """{"now":5,"items":[]}""").feed.items.size)
    }

    @Test fun settingsAreParsedWithMutedLists() {
        val body = """{"groups":{"episode":true,"album":false,"discovery":true},"muted":{"shows":["A"," B ","A",""],"artists":["X"]}}"""
        val s = (PiterfyNotifyModel.parseSettings(200, body) as SettingsResult.Ready).settings
        assertTrue(s.enabled(Group.EPISODE))
        assertTrue(!s.enabled(Group.ALBUM))
        assertEquals(listOf("A", "B"), s.mutedShows)
        assertEquals(listOf("X"), s.mutedArtists)
    }

    @Test fun missingSettingsFieldsDefaultToOnAndEmpty() {
        val s = (PiterfyNotifyModel.parseSettings(200, "{}") as SettingsResult.Ready).settings
        assertTrue(s.episode && s.album && s.discovery)
        assertEquals(emptyList<String>(), s.mutedShows)
    }

    @Test fun settingsErrorsMapLikeTheFeed() {
        assertTrue(PiterfyNotifyModel.parseSettings(404, null) is SettingsResult.Unavailable)
        assertTrue(PiterfyNotifyModel.parseSettings(500, "{}") is SettingsResult.Failed)
        assertTrue(PiterfyNotifyModel.parseSettings(200, "[]") is SettingsResult.Failed)
    }

    @Test fun actionCodes() {
        assertTrue(PiterfyNotifyModel.parseAction(200) is PiterfyNotifyModel.ActionResult.Ok)
        assertTrue(PiterfyNotifyModel.parseAction(204) is PiterfyNotifyModel.ActionResult.Ok)
        assertTrue(PiterfyNotifyModel.parseAction(404) is PiterfyNotifyModel.ActionResult.Unavailable)
        assertTrue(PiterfyNotifyModel.parseAction(400) is PiterfyNotifyModel.ActionResult.Failed)
    }

    @Test fun requestBodiesFollowTheContract() {
        assertEquals("""{"groups":{"album":false}}""", PiterfyNotifyModel.groupBody(Group.ALBUM, false))
        assertEquals("""{"mute":{"type":"show","name":"Raport","on":true}}""", PiterfyNotifyModel.muteBody("show", "Raport", true))
        assertEquals("/piterfy-api/notify/feed?since=100&limit=50", PiterfyNotifyModel.feedPath(100))
        assertEquals("/piterfy-api/notify/feed?since=0&limit=50", PiterfyNotifyModel.feedPath(-5, 500))
    }

    @Test fun targetsMapToLinksAndMuteSubjects() {
        val episode = PiterfyNotifyModel.Target("episode", "e1", show = "Raport")
        assertEquals("song", episode.linkType())
        assertEquals("show" to "Raport", episode.muteSubject())
        val album = PiterfyNotifyModel.Target("album", "a1", artist = "Artysta")
        assertEquals("album", album.linkType())
        assertEquals("artist" to "Artysta", album.muteSubject())
        assertNull(PiterfyNotifyModel.Target("playlist", "p1").muteSubject())
        assertNull(PiterfyNotifyModel.Target("episode", "e2").muteSubject())      // bez nazwy audycji nie ma czego wyciszyć
    }

    @Test fun groupKeysAreCaseInsensitive() {
        assertEquals(Group.DISCOVERY, Group.of(" Discovery "))
        assertNull(Group.of("inne"))
        assertNull(Group.of(null))
    }
}
