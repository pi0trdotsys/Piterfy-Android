package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Piterfy: jeden wspólny, tani wątek tła dla krótkich operacji na dysku i w systemie (zapis pamięci podręcznej list, planowanie
 * zadania), które nie mogą blokować głównego wątku. Zadania idą po kolei, więc zapis i późniejszy odczyt tego samego pliku nie mijają
 * się. Wątek jest demonem i ma niższy priorytet niż interfejs; błąd zadania jest tylko logowany.
 */
object PiterfyBackground {
    private const val TAG = "PiterfyBackground"
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "PiterfyBackground").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }

    /** Wykonuje [task] w tle (po kolei z innymi). Przy zamykaniu procesu po cichu pomija. */
    @JvmStatic
    fun run(task: Runnable) {
        try {
            executor.execute {
                try { task.run() } catch (e: RuntimeException) { Log.w(TAG, "Background task failed", e) }
            }
        } catch (e: RejectedExecutionException) { /* proces się zamyka */ }
    }

    /** Wykonuje [work] w tle, a jego wynik oddaje na głównym wątku do [done] (także null, gdy praca się nie udała). */
    @JvmStatic
    fun <T> load(work: java.util.concurrent.Callable<T?>, done: java.util.function.Consumer<T?>) {
        run {
            val result = try { work.call() } catch (e: Exception) { null }
            main.post { done.accept(result) }
        }
    }
}
