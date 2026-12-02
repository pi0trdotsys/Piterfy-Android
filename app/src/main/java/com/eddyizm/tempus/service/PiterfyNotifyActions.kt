package com.eddyizm.tempus.service

import android.content.Intent
import android.widget.Toast
import androidx.lifecycle.LiveData
import androidx.annotation.OptIn
import androidx.lifecycle.Observer
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.repository.AlbumRepository
import com.eddyizm.tempus.repository.PlaylistRepository
import com.eddyizm.tempus.repository.SongRepository
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.ui.activity.MainActivity

/**
 * Piterfy: akcja „Odtwórz” z powiadomienia o nowości. Powiadomienie wysyła do [MainActivity] intencję z rodzajem (`song` dla odcinka,
 * `album`, `playlist`) i id w Navidrome; aktywność pobiera utwory i uruchamia kolejkę przez [MediaManager.startQueue], tak jak dotknięcie
 * na liście. Gdy odtwarzacz jeszcze nie wstał (zimny start), aktywność odkłada intencję do chwili, w której przeglądarka mediów jest gotowa.
 */
@OptIn(markerClass = [UnstableApi::class])        // MainActivity i MediaManager są oznaczone UnstableApi; nie przenosimy tego na wołających
object PiterfyNotifyActions {
    const val ACTION_PLAY = "com.eddyizm.tempus.action.NOTIFY_PLAY"
    const val EXTRA_TYPE = "pf_notify_type"
    const val EXTRA_ID = "pf_notify_id"

    @JvmStatic
    fun isPlay(intent: Intent?): Boolean = intent != null && ACTION_PLAY == intent.action

    @JvmStatic
    fun play(activity: MainActivity, intent: Intent) {
        val type = intent.getStringExtra(EXTRA_TYPE)
        val id = intent.getStringExtra(EXTRA_ID)
        if (type.isNullOrEmpty() || id.isNullOrEmpty()) return
        val future = activity.mediaBrowserListenableFuture
        fun failed() = Toast.makeText(activity, R.string.notify_play_failed, Toast.LENGTH_SHORT).show()
        fun start(children: List<Child>?) {
            if (children.isNullOrEmpty()) failed() else MediaManager.startQueue(future, children, 0)
        }
        when (type) {
            "song" -> observeOnce(activity, SongRepository().getSong(id)) { child -> start(child?.let { listOf(it) }) }
            "album" -> AlbumRepository().getAlbumTracks(id) { tracks -> activity.runOnUiThread { start(tracks) } }
            "playlist" -> observeOnce(activity, PlaylistRepository().getPlaylistSongs(id)) { start(it) }
        }
    }

    /** Czeka na pierwszą odpowiedź (null też jest odpowiedzią: błąd) i od razu odpina obserwatora. */
    private fun <T> observeOnce(activity: MainActivity, data: LiveData<T>, onValue: (T?) -> Unit) {
        val observer = object : Observer<T> {
            override fun onChanged(value: T) {
                data.removeObserver(this)
                onValue(value)
            }
        }
        data.observe(activity, observer)
    }
}
