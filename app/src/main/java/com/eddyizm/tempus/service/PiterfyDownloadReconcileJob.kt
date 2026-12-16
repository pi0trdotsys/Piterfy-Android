package com.eddyizm.tempus.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.util.PiterfyDownloadReconcileRunner
import java.util.concurrent.Executors

/**
 * Piterfy: raz na dobę (tylko podczas ładowania, gdy bateria nie jest na wyczerpaniu) uzgadnia wiersze Room z indeksem Media3 i pamięcią pobrań
 * ([PiterfyDownloadReconcileRunner]). Naprawia tylko jednoznaczne rozjazdy i niczego nie kasuje, jeśli nie jest pewne (zasady w
 * [com.eddyizm.tempus.util.PiterfyDownloadReconcile]). Gdy trwają pobierania, próbuje ponownie później (backoff systemu).
 * Używa JobScheduler jak pozostałe zadania w tle w aplikacji.
 */
class PiterfyDownloadReconcileJob : JobService() {
    @Volatile private var stopped = false

    companion object {
        // 72893 jest wolny (72891/72892: PiterfyUpdateJob/PiterfyAppearanceJob; unikalność pilnuje PiterfyJobIdsGuardTest)
        private const val JOB = 72893
        private const val EVERY_MS = 24L * 60 * 60 * 1000
        private const val FLEX_MS = 6L * 60 * 60 * 1000
        private val executor = Executors.newSingleThreadExecutor()

        /** Planuje zadanie, jeśli go nie ma. Bezpieczne przy każdym starcie (nie zeruje okresu). */
        @JvmStatic
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB) != null) return
            val job = JobInfo.Builder(JOB, ComponentName(context, PiterfyDownloadReconcileJob::class.java))
                .setPeriodic(EVERY_MS, FLEX_MS)
                .setRequiresCharging(true)
                .setPersisted(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) job.setRequiresBatteryNotLow(true)
            scheduler.schedule(job.build())
        }
    }

    @OptIn(UnstableApi::class)
    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        val app = applicationContext
        executor.execute {
            var again = false
            try {
                if (!stopped) {
                    again = PiterfyDownloadReconcileRunner.run(app) ==
                        PiterfyDownloadReconcileRunner.Outcome.Skipped(PiterfyDownloadReconcileRunner.SkipReason.BUSY)
                }
            } catch (e: RuntimeException) {
                Log.w("PiterfyReconcile", "zadanie nie powiodło się", e)
            }
            jobFinished(params, again)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return false
    }
}
