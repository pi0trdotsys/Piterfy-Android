package com.eddyizm.tempus.util

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.service.PiterfyPodcastPlayback

/**
 * Piterfy: wejście dla interfejsu do pętli A–B w usłudze mediów (tryb nauki). Usługa podcastów używa niestabilnego API Media3, a ekran
 * transkrypcji i arkusze słówek nie powinny przez to ciągnąć za sobą adnotacji; ten most je ukrywa. Jeśli usługa jest nieaktywna
 * (Chromecast, zdalne sterowanie), wywołania nic nie robią.
 */
object PiterfyLoopControl {
    @JvmStatic
    @OptIn(UnstableApi::class)
    fun start(loop: PiterfyLoopPlan.Loop) = PiterfyPodcastPlayback.startLoop(loop)

    @JvmStatic
    @OptIn(UnstableApi::class)
    fun stop() = PiterfyPodcastPlayback.stopLoop()
}
