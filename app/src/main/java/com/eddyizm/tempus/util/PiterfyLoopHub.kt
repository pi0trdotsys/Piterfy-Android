package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Piterfy: bieżąca pętla A–B odtwarzacza podcastów dla interfejsu (wskaźnik „Pętla: zdanie 3 ×2”, stan przycisków). Ustawia ją
 * wykonawca w usłudze mediów ([com.eddyizm.tempus.service.PiterfyLoopRunner]); ekran transkrypcji tylko nasłuchuje.
 */
object PiterfyLoopHub {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Runnable>()

    @Volatile private var loop: PiterfyLoopPlan.Loop? = null

    @JvmStatic fun current(): PiterfyLoopPlan.Loop? = loop

    /** Pętla odcinka [episodeId] albo null (inny odcinek, brak pętli). */
    @JvmStatic fun forEpisode(episodeId: String?): PiterfyLoopPlan.Loop? = loop?.takeIf { it.episodeId == episodeId }

    @JvmStatic fun set(value: PiterfyLoopPlan.Loop?) {
        loop = value
        main.post { listeners.forEach { runCatching { it.run() } } }
    }

    @JvmStatic fun addListener(r: Runnable) { listeners.add(r) }
    @JvmStatic fun removeListener(r: Runnable) { listeners.remove(r) }
}
