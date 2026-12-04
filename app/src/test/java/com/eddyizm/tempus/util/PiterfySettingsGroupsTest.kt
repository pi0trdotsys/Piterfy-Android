package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfySettingsGroups.Group
import com.eddyizm.tempus.util.PiterfySettingsGroups.Node
import com.eddyizm.tempus.util.PiterfySettingsGroups.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfySettingsGroupsTest {
    private fun leaf(id: String, key: String? = null, title: String? = null) = Node(id, key, title)

    @Test fun keysMapToTheirTaskGroup() {
        assertEquals(Group.APPEARANCE, PiterfySettingsGroups.groupOfKey("theme"))
        assertEquals(Group.PLAYBACK, PiterfySettingsGroups.groupOfKey("replay_gain_mode"))
        assertEquals(Group.PODCASTS, PiterfySettingsGroups.groupOfKey("podcast_section_visibility"))
        assertEquals(Group.DOWNLOADS, PiterfySettingsGroups.groupOfKey("download_wifi_only"))
        assertEquals(Group.SERVER, PiterfySettingsGroups.groupOfKey("wifi_only"))
        assertEquals(Group.ACCOUNT, PiterfySettingsGroups.groupOfKey("scrobbling"))
        assertEquals(Group.ADVANCED, PiterfySettingsGroups.groupOfKey("network_ping_timeout_base"))
    }

    @Test fun laterSettingsLandInTheirGroupByPrefix() {
        assertEquals(Group.NOTIFICATIONS, PiterfySettingsGroups.groupOfKey("notify_group_episode"))
        assertEquals(Group.NOTIFICATIONS, PiterfySettingsGroups.groupOfKey("piterfy_notify_quiet_from"))
        assertEquals(Group.LEARNING, PiterfySettingsGroups.groupOfKey("learn_mode"))
        assertEquals(Group.PODCASTS, PiterfySettingsGroups.groupOfKey("podcast_speed_default"))
        assertEquals(Group.APPEARANCE, PiterfySettingsGroups.groupOfKey("piterfy_home_hub"))
    }

    @Test fun unknownAndEmptyKeysAreNotClassified() {
        assertNull(PiterfySettingsGroups.groupOfKey("something_new"))
        assertNull(PiterfySettingsGroups.groupOfKey(""))
        assertNull(PiterfySettingsGroups.groupOfKey(null))
    }

    @Test fun planKeepsSourceOrderInsideAGroupAndLeavesNothingBehind() {
        val plan = PiterfySettingsGroups.plan(listOf(
            Source("general", listOf(leaf("a", "logout"), leaf("b", "scan_library"), leaf("c", "permissions"))),
            Source("ui", listOf(leaf("d", "theme"), leaf("e", "language"))),
        ))
        assertEquals(listOf("d", "e"), plan[Group.APPEARANCE])
        assertEquals(listOf("b"), plan[Group.SERVER])
        assertEquals(listOf("a", "c"), plan[Group.ACCOUNT])
        assertEquals(5, plan.values.sumOf { it.size })
    }

    @Test fun titleTableCoversKeylessPreferencesAddedInCode() {
        val plan = PiterfySettingsGroups.plan(
            listOf(Source("piterfy", listOf(leaf("x", title = "Pomijaj reklamy"), leaf("y", title = "Płynne przejścia")))),
            mapOf("Pomijaj reklamy" to Group.PODCASTS, "Płynne przejścia" to Group.PLAYBACK))
        assertEquals(listOf("x"), plan[Group.PODCASTS])
        assertEquals(listOf("y"), plan[Group.PLAYBACK])
    }

    @Test fun unrecognisedPreferenceFallsBackToItsCategoryDefault() {
        val plan = PiterfySettingsGroups.plan(listOf(
            Source("data", listOf(leaf("z", "brand_new_cache_option"))),
            Source("ui", listOf(leaf("w", "brand_new_look_option"))),
        ))
        assertEquals(listOf("z"), plan[Group.DOWNLOADS])
        assertEquals(listOf("w"), plan[Group.APPEARANCE])
    }

    @Test fun subCategoryMovesAsAWholeToTheGroupOfItsFirstRecognisedChild() {
        val sub = Node("s", title = "Transkodowanie pobrań", isCategory = true, children = listOf(
            leaf("s0"),                                              // wiersz opisu bez klucza i tytułu
            leaf("s1", "audio_transcode_download"),
            leaf("s2", "max_bitrate_download")))
        val plan = PiterfySettingsGroups.plan(listOf(Source("transcoding", listOf(leaf("t", "max_bitrate_wifi"), sub))))
        assertEquals(listOf("t"), plan[Group.SERVER])
        assertEquals(listOf("s"), plan[Group.DOWNLOADS])
    }

    @Test fun descriptionRowFollowsTheNextRecognisedSibling() {
        val plan = PiterfySettingsGroups.plan(listOf(
            Source("misc", listOf(leaf("note"), leaf("queue", "queue_syncing"), leaf("tail")))))
        assertEquals(listOf("note", "queue", "tail"), plan[Group.SERVER])
    }

    @Test fun everyGroupIsPresentInThePlanEvenWhenEmpty() {
        val plan = PiterfySettingsGroups.plan(emptyList())
        assertEquals(PiterfySettingsGroups.ORDER, plan.keys.toList())
        assertTrue(plan.values.all { it.isEmpty() })
    }

    @Test fun orderPutsAdvancedLast() {
        assertEquals(Group.ADVANCED, PiterfySettingsGroups.ORDER.last())
        assertEquals(Group.APPEARANCE, PiterfySettingsGroups.ORDER.first())
        assertEquals("piterfy_group_podcasts", PiterfySettingsGroups.headerKey(Group.PODCASTS))
    }
}
