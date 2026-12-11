package com.eddyizm.tempus.util

import android.os.SystemClock
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Piterfy: jedno miejsce, do którego trafiają błędy z usługi odtwarzania, zapytań o listy i pobrań. Ekran główny
 * ([com.eddyizm.tempus.ui.activity.MainActivity]) słucha [events] i pokazuje pasek z jedną akcją. Dzięki temu
 * `onFailure` w kilkudziesięciu repozytoriach nie musi nic wiedzieć o interfejsie.
 *
 * Powtórki i lawiny błędów odcina [PiterfyErrorExplainer.shouldNotify].
 */
object PiterfyErrorBus {
    /** Zdarzenie do pokazania; [handled] ustawia odbiorca (LiveData trzyma ostatnią wartość i oddałaby ją przy każdym nowym obserwatorze). */
    class Event(
        val explanation: PiterfyErrorExplainer.Explanation,
        /** Co zrobić po „Spróbuj ponownie” (np. wznowić odtwarzanie); null = odbiorca zdecyduje wg [PiterfyErrorExplainer.Source]. */
        val retry: Runnable?,
        val createdAtMs: Long,
    ) {
        private val done = AtomicBoolean(false)

        /** True dla pierwszego wołającego; kolejni dostają false. */
        fun claim(): Boolean = done.compareAndSet(false, true)
    }

    /** Zdarzenie starsze niż to jest nieaktualne (np. błąd z tła, zanim użytkownik wrócił do aplikacji). */
    const val MAX_AGE_MS = 10_000L

    private val mutableEvents = MutableLiveData<Event?>()
    @JvmStatic val events: LiveData<Event?> get() = mutableEvents

    /**
     * Ustaw na true, gdy ten sam stan „brak internetu” jest już pokazany gdzie indziej (np. stała belka offline), żeby
     * pasek błędu nie dublował komunikatu. Dotyczy tylko błędów ładowania list i odtwarzania bez sieci.
     */
    @Volatile @JvmStatic var offlineHandledElsewhere: Boolean = false

    private var lastKey: String? = null
    private var lastAtMs: Long = -1L
    private val lock = Any()

    /** Zgłasza błąd; zwraca wyjaśnienie, które trafiło (albo mogło trafić) do użytkownika. */
    @JvmStatic
    @JvmOverloads
    fun report(failure: PiterfyErrorExplainer.Failure, skipped: Boolean = false, retry: Runnable? = null): PiterfyErrorExplainer.Explanation {
        val explanation = PiterfyErrorExplainer.explain(failure, skipped)
        // jeden komunikat o połączeniu: gdy mówi o nim już belka stanu, pasek błędu go nie powtarza (zob. PiterfyConnectionPlan.coveredByBanner)
        if (PiterfyConnectionPlan.coveredByBanner(explanation.kind, failure.source, PiterfyConnectionMonitor.current(), offlineHandledElsewhere)) {
            return explanation
        }
        val now = SystemClock.elapsedRealtime()
        val pass = synchronized(lock) {
            val ok = PiterfyErrorExplainer.shouldNotify(lastKey, lastAtMs, now, explanation.kind, explanation.source)
            if (ok) {
                lastKey = PiterfyErrorExplainer.keyOf(explanation.kind, explanation.source)
                lastAtMs = now
            }
            ok
        }
        if (pass) mutableEvents.postValue(Event(explanation, retry, now))
        return explanation
    }

    // ── pobrania: powód ostatniej porażki, żeby Centrum pobrań napisało coś konkretniejszego niż „błąd” ──

    private val downloadFailures = ConcurrentHashMap<String, PiterfyErrorExplainer.Explanation>()

    @JvmStatic
    fun rememberDownloadFailure(id: String, explanation: PiterfyErrorExplainer.Explanation) {
        downloadFailures[id] = explanation
    }

    @JvmStatic
    fun downloadFailure(id: String): PiterfyErrorExplainer.Explanation? = downloadFailures[id]

    @JvmStatic
    fun forgetDownloadFailure(id: String) {
        downloadFailures.remove(id)
    }
}
