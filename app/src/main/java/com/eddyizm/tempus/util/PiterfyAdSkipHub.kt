package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Piterfy: przedziały do pominięcia w bieżącym odcinku podcastu (z serwera) i zdarzenia „pominięto”. Usługa mediów ([PiterfyAdSkipper])
 * wkłada tu dane i zdarzenia, a interfejs (w tym samym procesie) rysuje je na pasku postępu i pokazuje pasek „Cofnij”.
 */
object PiterfyAdSkipHub {
    enum class Status { UNKNOWN, PENDING, READY, NONE }

    /** Pominięty fragment: [segmentStartMs] identyfikuje przedział (do „Cofnij”), [skippedMs] to długość pominiętego kawałka. */
    class Event(
        val episodeId: String,
        val segmentStartMs: Long,
        val skippedMs: Long,
        val kind: PiterfyAdSkipPlan.Kind,
        val createdAtMs: Long,
        val token: Long,
    ) {
        private val claimed = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Zdarzenie pokazujemy tylko raz (LiveData oddaje ostatnią wartość po obrocie ekranu i powrocie do aplikacji). */
        fun claim(): Boolean = claimed.compareAndSet(false, true)
    }

    /** Zdarzenie starsze niż to jest nieaktualne (np. pominięcie, gdy aplikacja była w tle). */
    const val MAX_AGE_MS = 10_000L

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()
    private val tokens = AtomicLong()
    private val mutableEvents = MutableLiveData<Event?>()

    @JvmStatic val events: LiveData<Event?> get() = mutableEvents

    @Volatile private var episodeId: String? = null
    @Volatile private var status: Status = Status.UNKNOWN
    @Volatile private var segments: List<PiterfyAdSkipPlan.Segment> = emptyList()

    @JvmStatic fun set(id: String?, newStatus: Status, list: List<PiterfyAdSkipPlan.Segment>) {
        if (episodeId == id && status == newStatus && segments == list) return
        episodeId = id
        status = newStatus
        segments = list
        main.post { listeners.forEach { runCatching { it.run() } } }
    }

    @JvmStatic fun clear() = set(null, Status.UNKNOWN, emptyList())

    /** Surowe przedziały odcinka (przed filtrem ustawień); pusta lista, gdy to inny odcinek. */
    @JvmStatic fun segmentsFor(id: String?): List<PiterfyAdSkipPlan.Segment> = if (id != null && id == episodeId) segments else emptyList()

    @JvmStatic fun statusFor(id: String?): Status = if (id != null && id == episodeId) status else Status.UNKNOWN

    /** Pomijanie zadziałało: pokazujemy „Pominięto reklamę (0:45) [Cofnij]”. */
    @JvmStatic fun report(id: String, segmentStartMs: Long, skippedMs: Long, kind: PiterfyAdSkipPlan.Kind, nowMs: Long) {
        mutableEvents.postValue(Event(id, segmentStartMs, skippedMs, kind, nowMs, tokens.incrementAndGet()))
    }

    @JvmStatic fun addListener(r: Runnable) { listeners.addIfAbsent(r) }
    @JvmStatic fun removeListener(r: Runnable) { listeners.remove(r) }
}
