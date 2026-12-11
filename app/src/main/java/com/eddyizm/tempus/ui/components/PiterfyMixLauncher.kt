package com.eddyizm.tempus.ui.components

import android.os.Handler
import com.eddyizm.tempus.util.PiterfyFeedback
import com.eddyizm.tempus.util.PiterfyOfflineGate
import com.eddyizm.tempus.util.PiterfyOfflineGatePlan
import android.os.Looper
import androidx.annotation.OptIn
import androidx.lifecycle.LiveData
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.repository.PlaylistRepository
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.util.PiterfyContext
import com.eddyizm.tempus.util.PiterfyContextPlan
import com.eddyizm.tempus.util.PiterfyHomePlan
import java.util.Calendar

/**
 * Piterfy: gra miks „dla mnie” z kafelka szybkich ustawień. Wybiera spośród miksów serwera (playlist oznaczonych jako miks) ten, który
 * pasuje do kontekstu ([PiterfyContextPlan]: samochód → „W drodze”, dzień roboczy ze słuchawkami → „Skupienie”, rano „Poranek”, wieczorem
 * „Wieczór”), a gdy żaden nie pasuje, pierwszy w kolejności dla pory dnia ([PiterfyHomePlan.orderMixes]). Uruchamia go tak samo jak
 * przycisk „Odtwórz” na stronie playlisty. Bez miksu albo po błędzie sieci pokazuje krótki komunikat.
 */
@OptIn(UnstableApi::class)
object PiterfyMixLauncher {
    private const val TIMEOUT_MS = 20_000L

    @JvmStatic
    fun start(activity: MainActivity) {
        // bez serwera nie ma skąd wziąć miksu: powód zamiast 20 s oczekiwania na błąd
        if (!PiterfyOfflineGate.check(activity, PiterfyOfflineGatePlan.Need.MIX)) return
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun finish(messageRes: Int?) {
            if (finished) return
            finished = true
            if (messageRes != null) PiterfyFeedback.info(activity, messageRes)
        }
        // serwer nie odpowiada: bez tego kafelek wyglądałby na zepsuty (pobranie playlist nie zgłasza błędu)
        main.postDelayed({ finish(R.string.tile_mix_failed) }, TIMEOUT_MS)

        val repo = PlaylistRepository()
        observeOnce(activity, repo.getPlaylists(false, 0)) { playlists ->
            if (finished) return@observeOnce
            val mixes = playlists.orEmpty().filter { PiterfyHomePanel.isMix(it) }
            if (mixes.isEmpty()) {
                finish(R.string.tile_mix_none)
                return@observeOnce
            }
            val names = mixes.map { it.name ?: "" }
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val order = PiterfyContextPlan.orderMixes(names, PiterfyHomePlan.part(hour), true, PiterfyContext.current(activity))
            val pick = mixes[order.firstOrNull() ?: 0]
            observeOnce(activity, repo.getPlaylistSongs(pick.id)) { songs ->
                if (finished) return@observeOnce
                if (songs.isNullOrEmpty()) {
                    finish(R.string.tile_mix_none)
                } else {
                    MediaManager.startQueue(activity.mediaBrowserListenableFuture, songs, 0)
                    activity.setBottomSheetInPeek(true)
                    finish(null)
                }
            }
        }
    }

    private fun <T> observeOnce(owner: LifecycleOwner, live: LiveData<T>, block: (T) -> Unit) {
        live.observe(owner, object : Observer<T> {
            override fun onChanged(value: T) {
                live.removeObserver(this)
                block(value)
            }
        })
    }
}
