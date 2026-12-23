package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyAutoLightTest {
    // ── zakładki ──

    @Test fun fourTabsByDefaultWithStartFirst() {
        for (limit in listOf(0, 4, 9, -1)) {
            val tabs = PiterfyAutoLight.tabs(limit)
            assertEquals(listOf(ConstantsAA.HOME_ID, ConstantsAA.MUSIC_ID, ConstantsAA.PODCAST_ID, ConstantsAA.RADIO_ID), tabs.root)
            assertTrue(tabs.moved.isEmpty())
        }
    }

    @Test fun tabsThatDoNotFitAreNotLost() {
        for (limit in 1..4) {
            val tabs = PiterfyAutoLight.tabs(limit)
            assertEquals(limit, tabs.root.size)
            assertEquals(PiterfyAutoLight.TABS, tabs.root + tabs.moved)
        }
    }

    @Test fun musicHasNoRepeatedEntries() {
        assertEquals(PiterfyAutoLight.MUSIC.size, PiterfyAutoLight.MUSIC.toSet().size)
    }

    // ── świeżość list ──

    @Test fun listsThatChangeWhileListeningExpireQuickly() {
        assertTrue(PiterfyAutoLight.freshMs(ConstantsAA.HOME_ID) < PiterfyAutoLight.freshMs(ConstantsAA.PLAYLIST_ID))
        assertTrue(PiterfyAutoLight.freshMs(ConstantsAA.RANDOM_ID) < PiterfyAutoLight.freshMs(ConstantsAA.ALBUM_ID + "7"))
        assertTrue(PiterfyAutoLight.WAIT_WITH_STALE_MS < PiterfyAutoLight.WAIT_MS)
    }

    @Test fun anotherAccountOrOtherSettingsIsAnotherList() {
        val keys = listOf(PiterfyAutoLight.cacheKey("a", "1", "x"), PiterfyAutoLight.cacheKey("b", "1", "x"), PiterfyAutoLight.cacheKey("a", "0", "x"))
        assertEquals(3, keys.toSet().size)
    }

    @Test fun cacheReturnsOnlyWhatIsYoungEnough() {
        var time = 1_000L
        val cache = PiterfyAutoCache<String>(max = 2) { time }
        cache.put("a", "A")
        time += 500
        assertEquals("A", cache.get("a", 500))
        assertNull(cache.get("a", 499))
        time = 0   // zegar cofnięty (restart telefonu): nie udajemy świeżości
        assertNull(cache.get("a", Long.MAX_VALUE))
    }

    @Test fun cacheDropsTheLeastUsedList() {
        val cache = PiterfyAutoCache<String>(max = 2) { 0L }
        cache.put("a", "A"); cache.put("b", "B")
        cache.get("a", 1)
        cache.put("c", "C")
        assertEquals("A", cache.get("a", 1))
        assertNull(cache.get("b", 1))
    }

    // ── kolejka z klikniętej listy ──

    @Test fun clickedTrackPlaysItsOwnListEvenWhenAnotherOneLoadedLater() {
        val lists = PiterfyAutoLists<String> { it }
        lists.put("album", listOf("a", "b", "c"))
        lists.put("radio", listOf("r1"))        // Auto dociągnęło inną zakładkę
        assertEquals(PiterfyAutoLists.Found("album", listOf("a", "b", "c"), 1), lists.find("b"))
        assertNull(lists.find("nieznany"))
    }

    @Test fun trackOnManyListsBelongsToTheOneOpenedLast() {
        val lists = PiterfyAutoLists<String> { it }
        lists.put("album", listOf("a", "b"))
        lists.put("mix", listOf("b", "z"))
        assertEquals("mix", lists.find("b")!!.parentId)
        lists.put("album", listOf("a", "b"))
        assertEquals("album", lists.find("b")!!.parentId)
    }

    @Test fun oldListsAndEmptiedListsAreForgotten() {
        val lists = PiterfyAutoLists<String>(max = 2) { it }
        lists.put("1", listOf("a")); lists.put("2", listOf("b")); lists.put("3", listOf("c"))
        assertNull(lists.find("a"))
        lists.put("3", emptyList())
        assertNull(lists.find("c"))
    }

    // ── podcasty ──

    @Test fun showsWithTheNewestEpisodesComeFirst() {
        val latest = mapOf("Stara" to 10L, "Nowa" to 99L)
        assertEquals(listOf("Nowa", "Stara", "alfa", "Beta"), PiterfyAutoLight.orderShows(listOf("Beta", "Stara", "alfa", "Nowa"), { it }, { latest[it] ?: 0L }))
    }

    @Test fun newestSkipsFinishedAndRepeatedEpisodes() {
        val result = PiterfyAutoLight.newest(listOf(listOf(3, 1), listOf(5, 3, 4)), { it.toString() }, { it.toLong() }, { it == 4 })
        assertEquals(listOf(5, 3, 1), result)
        assertEquals(PiterfyAutoLight.NEWEST_EPISODES, PiterfyAutoLight.newest(listOf((1..500).toList()), { "$it" }, { it.toLong() }, { false }).size)
    }

    // ── dane wysyłane do samochodu ──

    @Test fun rowKeepsWhatAutoReadsAndDropsTheStreamAddress() {
        listOf("id", "parent_id", "type", "duration", "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT", "androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE")
            .forEach { assertTrue(it, PiterfyAutoLight.keepsExtra(it)) }
        listOf("uri", "path", "assetLinkSong", "coverArtId", "pf_resume_ms", "albumId").forEach { assertFalse(it, PiterfyAutoLight.keepsExtra(it)) }
    }

    // ── strażnicy źródeł ──

    private fun source(path: String) = File("src/$path").readText()

    @Test fun phoneQueuesAreNeverReplacedByCarLists() {
        val code = source("tempus/java/com/eddyizm/tempus/service/MediaLibraryServiceCallback.kt")
        assertTrue(code.contains("if (item.localConfiguration == null) recentLists.find(item.mediaId) else null"))
        // poza tym jednym miejscem szuka tylko radio (jedna stacja, nie kolejka)
        assertEquals(2, Regex("recentLists\\.find\\(").findAll(code).count())
    }

    @Test fun everyBrowseAnswerGoesThroughTheLightRow() {
        val code = source("tempus/java/com/eddyizm/tempus/service/MediaLibraryServiceCallback.kt")
        assertEquals(Regex("PiterfyAutoPaging\\.slice\\(").findAll(code).count(), Regex("PiterfyAutoItems\\.row\\(").findAll(code).count())
    }

    @Test fun everyNetworkFailureEndsTheRequest() {
        // zapytanie bez zakończenia to wieczne kółko na ekranie samochodu
        val code = source("tempus/java/com/eddyizm/tempus/repository/AutomotiveRepository.java")
        assertFalse(Regex("onFailure\\([^)]*\\)\\s*\\{\\s*\\}").containsMatchIn(code))
    }
}
