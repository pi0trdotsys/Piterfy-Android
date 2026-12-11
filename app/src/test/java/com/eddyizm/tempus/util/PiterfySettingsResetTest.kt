package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfySettingsGroups.Group
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfySettingsResetTest {
    @Test fun serverAndAccountGroupsHaveNoReset() {
        assertFalse(PiterfySettingsReset.canReset(Group.SERVER))
        assertFalse(PiterfySettingsReset.canReset(Group.ACCOUNT))
        assertTrue(PiterfySettingsReset.keysToReset(Group.SERVER, listOf("wifi_only", "max_bitrate_wifi")).isEmpty())
        assertTrue(PiterfySettingsReset.keysToReset(Group.ACCOUNT, listOf("scrobbling")).isEmpty())
    }

    @Test fun plainOptionsAreRestorable() {
        assertEquals(listOf("theme", "rounded_corner"), PiterfySettingsReset.keysToReset(Group.APPEARANCE, listOf("theme", "rounded_corner")))
    }

    @Test fun nullsEmptiesAndDuplicatesAreDropped() {
        assertEquals(listOf("theme"), PiterfySettingsReset.keysToReset(Group.APPEARANCE, listOf(null, "", "theme", "theme")))
    }

    @Test fun downloadsKeepTheirFoldersAndStorage() {
        val keys = listOf(
            "download_wifi_only", "set_download_directory", "delete_download_storage", "download_storage", "streaming_cache_storage",
            "piterfy_cache_usage", "piterfy_offline_prep", "precache_wifi_only",
        )
        assertEquals(listOf("download_wifi_only", "precache_wifi_only"), PiterfySettingsReset.keysToReset(Group.DOWNLOADS, keys))
    }

    @Test fun anythingThatLooksLikeConnectionDataIsProtected() {
        for (key in listOf("server_url", "username", "password_hash", "auth_token", "salt", "client_certificate", "host", "music_folder", "lastfm_key")) {
            assertTrue("$key powinien być chroniony", PiterfySettingsReset.isProtected(key))
        }
    }

    @Test fun headerAndResetRowKeysAreNeverReset() {
        assertTrue(PiterfySettingsReset.isProtected("piterfy_group_playback"))
        assertTrue(PiterfySettingsReset.isProtected("piterfy_reset_playback"))
    }

    @Test fun everyOptionOfEveryResettableGroupIsEitherSafeOrExplicitlyProtected() {
        // siatka bezpieczeństwa: nic, co wygląda na dane połączenia lub miejsce zapisu, nie przechodzi przez reset
        val danger = Regex("server|user|login|password|token|url|uri|address|host|cert|folder|directory|storage", RegexOption.IGNORE_CASE)
        for (group in Group.values()) {
            val keys = PiterfySettingsGroups.assignedKeys().filter { PiterfySettingsGroups.groupOfKey(it) == group }
            for (key in PiterfySettingsReset.keysToReset(group, keys)) {
                assertFalse("$key (${group.id}) wygląda na dane połączenia lub pobrań, a reset by go zgubił", danger.containsMatchIn(key))
            }
        }
    }
}
