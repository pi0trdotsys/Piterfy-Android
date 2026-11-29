package com.eddyizm.tempus.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.eddyizm.tempus.App
import com.eddyizm.tempus.ui.components.PiterfyPlaybackPreferences
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Piterfy: „Wróć do 12:03” po przypadkowym przewinięciu. Trzyma bieżący znacznik (dla chipa w pełnym odtwarzaczu), zdarzenia dla paska
 * „Przewinięto do … [Wróć]” i zapis ostatnich znaczników w SharedPreferences (czysta logika: [PiterfySeekBackPlan]). Usługa mediów
 * ([com.eddyizm.tempus.service.PiterfySeekBackTracker]) wkłada tu dane, interfejs (ten sam proces) je czyta.
 */
object PiterfySeekBackHub {
    private const val STORE = "piterfy_seekback"
    private const val PREF_ENABLED = "seek_back_hint"

    class Event(val mark: PiterfySeekBackPlan.Mark, val createdAtMs: Long) {
        private val claimed = AtomicBoolean(false)

        /** Pasek pokazujemy tylko raz (LiveData oddaje ostatnią wartość po obrocie ekranu i powrocie do aplikacji). */
        fun claim(): Boolean = claimed.compareAndSet(false, true)
    }

    /** Zdarzenie starsze niż to jest nieaktualne (np. przewinięcie, gdy aplikacja była w tle). */
    const val MAX_AGE_MS = 10_000L

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()
    private val mutableEvents = MutableLiveData<Event?>()
    private val lock = Any()

    @JvmStatic val events: LiveData<Event?> get() = mutableEvents

    @Volatile private var currentId: String? = null
    @Volatile private var current: PiterfySeekBackPlan.Mark? = null

    // ── ustawienie ──

    /** „Podpowiedź powrotu po przewinięciu” (Ustawienia). Domyślnie włączona. */
    @JvmStatic @JvmOverloads
    fun enabled(context: Context? = null): Boolean = runCatching {
        (context ?: App.getContext()).getSharedPreferences(PiterfyPlaybackPreferences.FILE, 0).getBoolean(PREF_ENABLED, true)
    }.getOrDefault(true)

    const val ENABLED_KEY = PREF_ENABLED

    // ── bieżący znacznik (chip) ──

    /** Ustawia znacznik odcinka [id] (null: nie ma) i budzi interfejs. */
    @JvmStatic fun set(id: String?, mark: PiterfySeekBackPlan.Mark?) {
        if (currentId == id && current == mark) return
        currentId = id
        current = mark
        main.post { listeners.forEach { runCatching { it.run() } } }
    }

    /** Znacznik odcinka [id] albo null (też gdy podpowiedź jest wyłączona). */
    @JvmStatic fun forEpisode(id: String?): PiterfySeekBackPlan.Mark? =
        if (id != null && id == currentId && enabled()) current else null

    @JvmStatic fun report(mark: PiterfySeekBackPlan.Mark, nowMs: Long) { mutableEvents.postValue(Event(mark, nowMs)) }

    @JvmStatic fun addListener(r: Runnable) { listeners.addIfAbsent(r) }
    @JvmStatic fun removeListener(r: Runnable) { listeners.remove(r) }

    // ── zapis ostatnich znaczników ──

    private fun prefs() = App.getContext().getSharedPreferences(STORE, 0)
    private fun key() = "marks:" + PiterfyLibrary.account()

    private fun load(): List<PiterfySeekBackPlan.Mark> = PiterfySeekBackPlan.decode(prefs().getString(key(), null))

    @JvmStatic fun stored(episodeId: String?): PiterfySeekBackPlan.Mark? =
        runCatching { synchronized(lock) { PiterfySeekBackPlan.find(load(), episodeId) } }.getOrNull()

    @JvmStatic fun store(mark: PiterfySeekBackPlan.Mark?, episodeId: String) {
        runCatching {
            synchronized(lock) {
                val next = if (mark == null) PiterfySeekBackPlan.remove(load(), episodeId) else PiterfySeekBackPlan.put(load(), mark)
                prefs().edit().putString(key(), PiterfySeekBackPlan.encode(next)).apply()
            }
        }
    }
}
