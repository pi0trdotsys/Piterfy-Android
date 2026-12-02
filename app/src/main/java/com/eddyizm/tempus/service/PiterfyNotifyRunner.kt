package com.eddyizm.tempus.service

import android.content.Context
import android.net.ConnectivityManager
import com.eddyizm.tempus.util.PiterfyNotifyClient
import com.eddyizm.tempus.util.PiterfyNotifyModel
import com.eddyizm.tempus.util.PiterfyNotifyPlan
import com.eddyizm.tempus.util.PiterfyNotifyStore
import com.eddyizm.tempus.util.Preferences
import java.util.TimeZone

/**
 * Piterfy: jeden przebieg sprawdzania nowości (wołany z zadania okresowego [PiterfyNotifyJob] i z „Sprawdź teraz” w ustawieniach).
 * Pyta serwer o zdarzenia od ostatniej udanej odpowiedzi, oddaje je do [PiterfyNotifyPlan] (deduplikacja, grupowanie, cisza nocna,
 * limit dzienny), pokazuje wynik przez [PiterfyNotifier] i zapisuje stan. Działa na wątku wołającego (sieć), nigdy na głównym.
 */
object PiterfyNotifyRunner {
    sealed class Outcome {
        /** Funkcja wyłączona albo brak serwera/konta. */
        object Disabled : Outcome()

        /** Przebieg zaplanowany pominięty: Oszczędzanie danych na sieci z limitem. */
        object Skipped : Outcome()

        /** System blokuje powiadomienia (na Androidzie 13+ brak zgody): stan zostaje nietknięty, więc nic nie ginie. */
        object Blocked : Outcome()

        /** Serwer nie zna tej funkcji (starsze wdrożenie). */
        object Unavailable : Outcome()

        class Failed(val httpStatus: Int?, val error: Throwable?) : Outcome()

        /** [fetched]: zdarzeń z serwera, [shown]: pokazanych powiadomień, [waiting]: zdarzeń czekających (cisza nocna albo limit dzienny). */
        class Done(val fetched: Int, val shown: Int, val waiting: Int) : Outcome()
    }

    private fun dataSaverBlocks(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return manager.isActiveNetworkMetered && manager.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }

    /** [manual]: „Sprawdź teraz” z ustawień: nie pomija przebiegu przy Oszczędzaniu danych (użytkownik prosi wprost). */
    @Synchronized
    @JvmStatic
    fun run(context: Context, manual: Boolean = false, nowMs: Long = System.currentTimeMillis()): Outcome {
        val app = context.applicationContext
        if (!PiterfyNotifyStore.enabled(app) || Preferences.getServerId() == null || Preferences.getUser() == null) return Outcome.Disabled
        if (!manual && dataSaverBlocks(app)) return Outcome.Skipped
        if (!PiterfyNotifier.allowed(app)) {
            PiterfyNotifyStore.setLastRun(app, nowMs, 0, "blocked")
            return Outcome.Blocked
        }
        val since = PiterfyNotifyPlan.sinceFor(PiterfyNotifyStore.lastNowSec(app), nowMs / 1000)
        return when (val result = PiterfyNotifyClient.feedSync(since)) {
            PiterfyNotifyModel.FeedResult.Unavailable -> {
                PiterfyNotifyStore.setLastRun(app, nowMs, 0, "unavailable")
                Outcome.Unavailable
            }
            is PiterfyNotifyModel.FeedResult.Failed -> {
                PiterfyNotifyStore.setLastRun(app, nowMs, 0, "server")
                Outcome.Failed(result.httpStatus, result.error)
            }
            is PiterfyNotifyModel.FeedResult.Ready -> {
                val planned = PiterfyNotifyPlan.plan(
                    result.feed.items, PiterfyNotifyStore.state(app), nowMs,
                    TimeZone.getDefault().getOffset(nowMs).toLong(), PiterfyNotifyStore.config(app),
                )
                val shown = PiterfyNotifier.show(app, planned.notices)
                if (shown < 0) {                                  // zgodę cofnięto między sprawdzeniem a pokazaniem: nic nie zapisujemy
                    PiterfyNotifyStore.setLastRun(app, nowMs, 0, "blocked")
                    return Outcome.Blocked
                }
                PiterfyNotifyStore.saveState(app, planned.state)
                PiterfyNotifyStore.setLastNowSec(app, result.feed.nowSec)
                PiterfyNotifyStore.setLastRun(app, nowMs, shown, if (result.feed.items.isEmpty() && planned.state.pending.isEmpty()) "none" else "")
                Outcome.Done(result.feed.items.size, shown, planned.state.pending.size)
            }
        }
    }
}
