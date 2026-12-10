package com.eddyizm.tempus.service

import android.app.job.JobScheduler
import android.os.Build

/**
 * Piterfy: planowanie okresowych zadań bez zerowania okresu przy każdym starcie aplikacji.
 *
 * `JobScheduler.schedule()` z tym samym id zastępuje zadanie i zaczyna okres od nowa, więc zadanie co 15 minut
 * dla kogoś, kto otwiera aplikację częściej, mogło nigdy nie ruszyć. Każde otwarcie to też zbędne wywołanie IPC.
 */
object PiterfyJobPlan {
    /** Czysta logika porównania, wydzielona od `JobInfo`, żeby dało się ją testować bez Androida. */
    @JvmStatic
    fun sameSchedule(
        periodic: Boolean, intervalMs: Long, networkType: Int, persisted: Boolean, storageNotLow: Boolean,
        wantedIntervalMs: Long, wantedNetworkType: Int, wantedStorageNotLow: Boolean,
    ): Boolean = periodic && persisted && intervalMs == wantedIntervalMs && networkType == wantedNetworkType &&
        storageNotLow == wantedStorageNotLow

    /** Czy w systemie czeka już zadanie [id] o dokładnie takich parametrach. */
    @JvmStatic
    fun alreadyScheduled(scheduler: JobScheduler, id: Int, intervalMs: Long, networkType: Int, storageNotLow: Boolean): Boolean {
        val existing = scheduler.getPendingJob(id) ?: return false
        val existingStorage = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && existing.isRequireStorageNotLow
        return sameSchedule(
            existing.isPeriodic, existing.intervalMillis, existing.networkType, existing.isPersisted, existingStorage,
            intervalMs, networkType, storageNotLow,
        )
    }
}
