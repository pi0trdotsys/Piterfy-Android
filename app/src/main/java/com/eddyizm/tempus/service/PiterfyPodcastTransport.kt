package com.eddyizm.tempus.service

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.PiterfyMedia

/**
 * Piterfy: przewijanie w podcastach. „Następny” i „poprzedni” z powiadomienia, słuchawek, Android Auto, widgetu i ekranu blokady
 * w trakcie odcinka podcastu przewijają o 10 s (do przodu i do tyłu) zamiast przeskakiwać do kolejnego odcinka. Cały odcinek zmienia
 * tylko przeciągnięcie okładki (przejście do wybranego elementu kolejki), automatyczne przejście po końcu odcinka i kolejka.
 * Czysta logika (bez Androida), żeby dało się ją sprawdzić testem jednostkowym.
 */
object PiterfyPodcastTransport {
    /** O ile sekund przewija „następny” / „poprzedni” w podcastach (i przyciski przewijania w odtwarzaczu). */
    const val SEEK_INCREMENT_MS = 10_000L

    /** Dla polecenia „następny/poprzedni” z podcastu zwraca polecenie przewinięcia, które ma je zastąpić; null, gdy nic się nie zmienia. */
    @JvmStatic
    fun remap(command: Int, podcast: Boolean): Int? {
        if (!podcast) return null
        return when (command) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> Player.COMMAND_SEEK_FORWARD
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> Player.COMMAND_SEEK_BACK
            else -> null
        }
    }

    @JvmStatic
    fun isPodcast(item: MediaItem?): Boolean =
        item?.mediaMetadata?.extras?.getString("type") == Constants.MEDIA_TYPE_PODCAST ||
            PiterfyMedia.isPodcast(item?.mediaMetadata?.extras?.getString("genre"))

    /** Wykonuje przewinięcie zastępujące „następny/poprzedni”; true, gdy polecenie zostało przejęte. */
    @JvmStatic
    fun handle(player: Player, command: Int): Boolean {
        val replacement = remap(command, isPodcast(player.currentMediaItem)) ?: return false
        if (replacement == Player.COMMAND_SEEK_FORWARD) player.seekForward() else player.seekBack()
        return true
    }
}
