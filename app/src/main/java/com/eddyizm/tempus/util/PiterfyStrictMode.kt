package com.eddyizm.tempus.util

import android.os.StrictMode
import com.eddyizm.tempus.BuildConfig

/**
 * Piterfy: StrictMode tylko w buildach debug. Pokazuje w logu (`adb logcat -s StrictMode`), kiedy główny wątek czyta lub zapisuje
 * dysk, rusza sieć albo wołamy wolną metodę, oraz niezamknięte strumienie, bazy i wycieki aktywności. Wyłącznie logowanie
 * (bez zabijania aplikacji i bez okien): to narzędzie diagnostyczne, nie bramka. Wołane z App.onCreate jak najwcześniej.
 */
object PiterfyStrictMode {
    @JvmStatic
    fun install() {
        if (!BuildConfig.DEBUG) return   // w wydaniu to nic nie robi: żadnych polityk, żadnego narzutu
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .detectCustomSlowCalls()
                .penaltyLog()
                .build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects()
                .detectActivityLeaks()
                .penaltyLog()
                .build()
        )
    }
}
