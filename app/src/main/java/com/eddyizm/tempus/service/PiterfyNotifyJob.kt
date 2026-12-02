package com.eddyizm.tempus.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.eddyizm.tempus.util.PiterfyNotifyStore
import java.util.concurrent.Executors

/**
 * Piterfy: okresowe sprawdzanie nowości w tle (bez FCM i bez usług Google, więc tak samo w obu wariantach aplikacji). Używa
 * JobScheduler jak pozostałe zadania w aplikacji ([PiterfyOfflinePrep], [PiterfyUpdateJob]): trwałe (przeżywa restart telefonu),
 * planowane przy każdym starcie aplikacji ([schedule] jest bezpieczne), tylko z siecią i przy niezbyt niskiej baterii. Co ile i czy
 * tylko przez sieć bez limitu, rozstrzygają ustawienia ([PiterfyNotifyStore]); sam przebieg robi [PiterfyNotifyRunner].
 */
class PiterfyNotifyJob : JobService() {
    companion object {
        private const val JOB = 72871

        /** Planuje okresowe zadanie zgodnie z ustawieniami albo je usuwa, gdy funkcja jest wyłączona. */
        @JvmStatic
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!PiterfyNotifyStore.enabled(context)) {
                scheduler.cancel(JOB)
                return
            }
            val periodMs = PiterfyNotifyStore.intervalMin(context) * 60_000L
            val network = if (PiterfyNotifyStore.unmeteredOnly(context)) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
            val existing = scheduler.getPendingJob(JOB)
            if (existing != null && existing.isPeriodic && existing.intervalMillis == periodMs && existing.networkType == network &&
                existing.isPersisted) return                          // nie zerujemy okresu przy każdym starcie aplikacji
            val builder = JobInfo.Builder(JOB, ComponentName(context, PiterfyNotifyJob::class.java))
                .setRequiredNetworkType(network)
                .setPersisted(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) builder.setRequiresBatteryNotLow(true)
            try {
                builder.setPeriodic(periodMs, periodMs / 4)
            } catch (_: IllegalArgumentException) {
                builder.setPeriodic(periodMs)
            }
            scheduler.schedule(builder.build())
        }

        @JvmStatic
        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB)
        }
    }

    private val io = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters): Boolean {
        if (!PiterfyNotifyStore.enabled(this)) return false
        io.execute {
            val retry = try {
                PiterfyNotifyRunner.run(applicationContext) is PiterfyNotifyRunner.Outcome.Failed
            } catch (_: Exception) {
                true
            }
            jobFinished(params, retry)                               // porażka sieci: system ponowi z wydłużanym odstępem
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
