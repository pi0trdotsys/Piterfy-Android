package com.eddyizm.tempus.ui.components

import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.lan.LanRemoteSession
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.util.PiterfyEnergyQueue

/**
 * Piterfy: „Zagraj następny” i „Dodaj na koniec” z potwierdzeniem i „Cofnij” w jednym miejscu — korzystają z tego arkusz utworu
 * (menu „⋮”) i gest przeciągnięcia wiersza na listach utworów ([PiterfySongSwipe]). Snackbar żyje w oknie aktywności (arkusz
 * zaraz się zamknie), a cofnięcie używa przeglądarki aktywności; przy sterowaniu cudzym telefonem pokazujemy samą informację,
 * bo nie ma jak sprawdzić, że kolejka nadal wygląda tak jak po dodaniu.
 */
@OptIn(markerClass = [UnstableApi::class])
object PiterfyEnqueue {
    /** Dodaje [song] do kolejki (jako następny albo na koniec) i pokazuje „Cofnij”. */
    @JvmStatic
    fun enqueue(activity: MainActivity, song: Child, next: Boolean) {
        MediaManager.enqueue(activity.mediaBrowserListenableFuture, song, next)
        confirm(activity, song, next)
    }

    /** Samo potwierdzenie z „Cofnij” po tym, jak [song] został już dodany (następny: [next], inaczej na koniec). */
    @JvmStatic
    fun confirm(activity: MainActivity, song: Child, next: Boolean) {
        val browser = activity.mediaBrowserListenableFuture
        if (next) PiterfyEnergyQueue.pin(song.id)   // „Po energii” nie ruszy tego, co przypiąłeś
        val title = song.title ?: ""
        val message = activity.getString(if (next) R.string.piterfy_queue_play_next_done else R.string.piterfy_queue_add_done, title)
        if (LanRemoteSession.isActive() || browser == null) {
            PiterfyUndo.info(activity.bind.root, message)
            return
        }
        PiterfyUndo.show(activity.bind.root, message) {
            MediaManager.undoEnqueue(browser, song.id, next) {
                Toast.makeText(activity, R.string.piterfy_queue_undo_stale, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
