package com.eddyizm.tempus.util

import android.view.View
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.subsonic.base.ApiResponse
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.ui.activity.MainActivity
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response

/**
 * Piterfy: otwiera odcinek znaleziony w transkrypcji i zaczyna go od trafionego momentu (tak jak „Kontynuuj”: [MediaManager.startQueue]
 * z pozycją startową). Wspólne dla arkusza „Szukaj w transkrypcjach” i wyszukiwania zunifikowanego. Bez sieci pokazuje komunikat;
 * [isActive] mówi, czy ekran, który zapytał, jeszcze żyje (po odpowiedzi serwera nic już nie robimy na zamkniętym ekranie).
 */
@UnstableApi
object PiterfyEpisodeOpener {
    /** [done] dostaje true, gdy odtwarzanie ruszyło; false przy błędzie (komunikat pokazany) albo martwym ekranie. */
    @JvmStatic
    fun open(activity: MainActivity, hit: PiterfyTranscriptModel.Hit, anchor: View, isActive: () -> Boolean, done: (Boolean) -> Unit) {
        if (NetworkUtil.isOffline()) {
            Toast.makeText(activity, R.string.transcript_open_failed, Toast.LENGTH_SHORT).show()
            done(false)
            return
        }
        PiterfyHaptics.tick(anchor)
        fun failed() {
            if (isActive()) Toast.makeText(activity, R.string.transcript_open_failed, Toast.LENGTH_SHORT).show()
            done(false)
        }
        App.getSubsonicClientInstance(false).getBrowsingClient().getSong(hit.id).enqueue(object : Callback<ApiResponse> {
            override fun onResponse(call: Call<ApiResponse>, response: Response<ApiResponse>) {
                val song: Child? = response.body()?.subsonicResponse?.song
                if (song == null || !isActive()) { failed(); return }
                if (song.type == null && PiterfyMedia.isPodcast(song)) song.type = Constants.MEDIA_TYPE_PODCAST
                val start = hit.startMs ?: 0L
                MediaManager.startQueue(activity.mediaBrowserListenableFuture, listOf(song), 0, start)
                PiterfyHaptics.confirm(anchor)
                if (hit.startMs != null) {
                    Toast.makeText(activity, activity.getString(R.string.transcript_playing_from, PiterfyTranscriptModel.formatTime(start)), Toast.LENGTH_SHORT).show()
                }
                done(true)
            }

            override fun onFailure(call: Call<ApiResponse>, t: Throwable) = failed()
        })
    }
}
