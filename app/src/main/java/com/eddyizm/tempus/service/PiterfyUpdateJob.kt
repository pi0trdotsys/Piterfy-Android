package com.eddyizm.tempus.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.eddyizm.tempus.github.utils.PiterfyUpdateLogic
import com.eddyizm.tempus.github.utils.PiterfyUpdateManager
import java.util.concurrent.Executors

/**
 * Piterfy: sprawdzanie aktualizacji w tle (jak w Kropi i Szpili): co 6 godzin pyta GitHuba i raz na wersję pokazuje
 * powiadomienie z listą zmian ([PiterfyUpdateNotice]). Wyłącza się razem z przełącznikiem sprawdzania w ustawieniach.
 */
class PiterfyUpdateJob : JobService() {
    companion object {
        private const val JOB = 72891  // 72851/72852 zajmuje PiterfyFavoriteDownloads (kolidowało)

        @JvmStatic
        fun schedule(context: Context) {
            if (!PiterfyUpdateManager.supported()) return
            if (PiterfyUpdateManager.hint(context) == null) PiterfyUpdateNotice.clear(context)  // właśnie zainstalowana wersja nie jest już nowością
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB) != null) return  // nie zerujemy okresu przy każdym starcie aplikacji
            scheduler.schedule(
                JobInfo.Builder(JOB, ComponentName(context, PiterfyUpdateJob::class.java))
                    .setPeriodic(PiterfyUpdateLogic.BACKGROUND_EVERY_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build(),
            )
        }
    }

    private val io = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters): Boolean {
        io.execute {
            try {
                PiterfyUpdateManager.backgroundCheck(applicationContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
