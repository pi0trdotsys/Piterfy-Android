package com.eddyizm.tempus.service

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PiterfyPodcastTransportTest {
    @Test fun nextCommandsBecomeSeekForwardInPodcasts() {
        assertEquals(Player.COMMAND_SEEK_FORWARD, PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_TO_NEXT, true))
        assertEquals(Player.COMMAND_SEEK_FORWARD, PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, true))
    }

    @Test fun previousCommandsBecomeSeekBackInPodcasts() {
        assertEquals(Player.COMMAND_SEEK_BACK, PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_TO_PREVIOUS, true))
        assertEquals(Player.COMMAND_SEEK_BACK, PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, true))
    }

    @Test fun musicKeepsNormalNextAndPrevious() {
        assertNull(PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_TO_NEXT, false))
        assertNull(PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, false))
    }

    @Test fun otherCommandsAreNeverRemapped() {
        // przeciągnięcie okładki idzie przez przejście do elementu kolejki, więc zostaje cały odcinek
        assertNull(PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_TO_MEDIA_ITEM, true))
        assertNull(PiterfyPodcastTransport.remap(Player.COMMAND_PLAY_PAUSE, true))
        assertNull(PiterfyPodcastTransport.remap(Player.COMMAND_SEEK_FORWARD, true))
    }

    @Test fun incrementIsTenSeconds() {
        assertEquals(10_000L, PiterfyPodcastTransport.SEEK_INCREMENT_MS)
    }
}
