package com.eddyizm.tempus.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.bumptech.glide.Glide
import com.eddyizm.tempus.util.PiterfyCacheModel
import com.eddyizm.tempus.util.PiterfyCacheTargets
import java.util.concurrent.Executors

/**
 * Piterfy: okresowe sprzątanie pamięci podręcznej (raz na dobę, tylko gdy telefon się ładuje i bateria nie jest na wyczerpaniu,
 * więc nigdy na ścieżce startu ani podczas słuchania w drodze). Kasuje stare transkrypcje i rozdziały, nieodtworzone głosy DJ,
 * osierocone pliki tymczasowe, karty do udostępnienia i stare APK aktualizacji ([PiterfyCacheTargets.all]); limity okładek pilnuje
 * Glide według ustawienia „Rozmiar cache dla okładek”. Pobrań użytkownika nie dotyka (zob. [PiterfyCacheModel]).
 * Używa JobScheduler jak pozostałe zadania w tle w aplikacji (nie ma tu WorkManagera).
 */
class PiterfyCacheJob : JobService() {
    @Volatile private var stopped = false

    companion object {
        // 72881 jest wolny (identyfikatory 72841..72892 są unikalne: patrz PiterfyJobIdsGuardTest)
        private const val JOB = 72881
        private const val EVERY_MS = 24L * 60 * 60 * 1000
        private const val FLEX_MS = 6L * 60 * 60 * 1000
        private val executor = Executors.newSingleThreadExecutor()

        /** Planuje zadanie, jeśli go nie ma. Bezpieczne przy każdym starcie (nie zeruje okresu). */
        @JvmStatic
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB) != null) return
            val job = JobInfo.Builder(JOB, ComponentName(context, PiterfyCacheJob::class.java))
                .setPeriodic(EVERY_MS, FLEX_MS)
                .setRequiresCharging(true)
                .setPersisted(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) job.setRequiresBatteryNotLow(true)
            scheduler.schedule(job.build())
        }

        /** Sprząta od razu to, co sprzątamy automatycznie. Wywołuj poza głównym wątkiem. Zwraca liczbę skasowanych plików. */
        @JvmStatic
        fun sweepNow(context: Context): Int = PiterfyCacheModel.sweep(PiterfyCacheTargets.all(context.applicationContext))

        /** Czyści okładki przez Glide ([Glide.clearDiskCache] wymaga wątku w tle, [Glide.clearMemory] głównego). */
        @JvmStatic
        fun clearImages(context: Context) {
            Glide.get(context.applicationContext).clearDiskCache()
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        val app = applicationContext
        executor.execute {
            try {
                if (!stopped) sweepNow(app)
            } catch (_: RuntimeException) { /* następnym razem */ }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return false
    }
}
