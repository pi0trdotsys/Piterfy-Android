package com.eddyizm.tempus.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.eddyizm.tempus.App
import com.eddyizm.tempus.subsonic.base.ApiResponse
import com.eddyizm.tempus.subsonic.utils.CacheUtil
import com.eddyizm.tempus.util.PiterfyConnectionPlan.Banner
import com.eddyizm.tempus.util.PiterfyConnectionPlan.Snapshot
import com.eddyizm.tempus.util.PiterfyConnectionPlan.State
import okhttp3.Interceptor
import okhttp3.Response
import retrofit2.Call
import retrofit2.Callback
import java.io.IOException

/**
 * Piterfy: jeden, wspólny obraz tego, czy aplikacja ma teraz serwer: ONLINE, OFFLINE (brak sieci) albo SERVER_DOWN (sieć jest,
 * serwer nie odpowiada). Zasila belkę stanu w MainActivity i decyzje odtwarzacza (przeskok na pobrane utwory).
 *
 * Źródła: wyniki żądań do używanego serwera (przechwytywacz OkHttp, [Tracker]) oraz zmiany sieci zgłaszane przez system.
 * Logika stanów jest w [PiterfyConnectionPlan] (testowana na JVM); tu tylko klej z Androidem. Gdy nie jest dobrze, monitor
 * sam ponawia lekki ping z rosnącym odstępem ([PiterfyConnectionPlan.backoffMs]), a powrót zgasi belkę bez udziału użytkownika.
 */
object PiterfyConnectionMonitor {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var snapshot = Snapshot()
    private var attempt = 0
    private var probeScheduled = false
    private var recoveredAt = 0L
    private var installed = false

    private val stateData = MutableLiveData(State.ONLINE)
    private val bannerData = MutableLiveData(Banner.HIDDEN)
    private val recoveredData = MutableLiveData<Long>()

    /** Bieżący stan (do obserwowania z interfejsu). */
    @JvmStatic val state: LiveData<State> get() = stateData

    /** Co ma pokazywać belka (z uwzględnieniem przełącznika w ustawieniach). */
    @JvmStatic val banner: LiveData<Banner> get() = bannerData

    /** Zdarzenie: połączenie wróciło po awarii (wartość to chwila powrotu). */
    @JvmStatic val recovered: LiveData<Long> get() = recoveredData

    @JvmStatic fun current(): State = synchronized(lock) { snapshot.state }

    /** Czy teraz nie ma co liczyć na serwer: system zgłasza brak sieci albo serwer ostatnio nie odpowiadał. */
    @JvmStatic fun isUnavailable(): Boolean = current() != State.ONLINE || !CacheUtil.isConnected()

    @JvmStatic
    fun install(context: Context) {
        synchronized(lock) { if (installed) return; installed = true }
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        try {
            manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = evaluateNetwork()
                override fun onLost(network: Network) = evaluateNetwork()
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = evaluateNetwork()
            })
        } catch (e: RuntimeException) {
            // brak uprawnień albo zbyt wiele callbacków: bez nasłuchu zostają wyniki żądań
        }
        evaluateNetwork()
    }

    /** System mógł zmienić sieć (np. odbiornik CONNECTIVITY_ACTION w MainActivity). */
    @JvmStatic
    fun recheckNetwork() = evaluateNetwork()

    private fun evaluateNetwork() {
        val available = CacheUtil.isConnected()
        val next = synchronized(lock) {
            if (snapshot.networkAvailable == available) return
            PiterfyConnectionPlan.onNetwork(snapshot, available)
        }
        commit(next)
        if (available) probeSoon(0)
    }

    /** Wynik żądania do używanego serwera (wołane z przechwytywacza OkHttp). */
    @JvmStatic
    fun report(ok: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val next = synchronized(lock) { PiterfyConnectionPlan.onRequest(snapshot, ok, now) }
        commit(next)
    }

    private fun commit(next: Snapshot) {
        val previous: State
        synchronized(lock) { previous = snapshot.state; snapshot = next }
        if (previous == next.state) return

        if (previous != State.ONLINE && next.state == State.ONLINE) {
            recoveredAt = SystemClock.elapsedRealtime()
            attempt = 0
        }
        main.post {
            stateData.value = next.state
            refreshBanner()
            if (previous != State.ONLINE && next.state == State.ONLINE) {
                recoveredData.value = recoveredAt
                main.postDelayed({ refreshBanner() }, PiterfyConnectionPlan.RECOVERED_SHOW_MS + 50)
            }
        }
        if (next.state != State.ONLINE) scheduleProbe()
    }

    /** Przelicza belkę (też po zmianie przełącznika w ustawieniach). */
    @JvmStatic
    fun refreshBanner() {
        val shown = PiterfyConnectionPlan.banner(
            current(), PiterfyConnectionPrefs.bannerEnabled(), recoveredAt, SystemClock.elapsedRealtime(),
        )
        if (Looper.myLooper() == Looper.getMainLooper()) bannerData.value = shown else bannerData.postValue(shown)
    }

    /** „Spróbuj ponownie”: ping od razu, a kolejne odstępy zaczynają od początku. */
    @JvmStatic
    fun retryNow() {
        synchronized(lock) { attempt = 0 }
        main.removeCallbacks(probe)
        synchronized(lock) { probeScheduled = false }
        main.post(probe)
    }

    private fun scheduleProbe() {
        val delay: Long
        synchronized(lock) {
            if (probeScheduled) return
            probeScheduled = true
            delay = PiterfyConnectionPlan.backoffMs(attempt++)
        }
        main.postDelayed(probe, delay)
    }

    private fun probeSoon(delayMs: Long) {
        synchronized(lock) { if (probeScheduled) return; probeScheduled = true }
        main.postDelayed(probe, delayMs)
    }

    private val probe = Runnable {
        synchronized(lock) { probeScheduled = false }
        if (!canPing()) return@Runnable
        try {
            App.getSubsonicClientInstance(false).systemClient.ping().enqueue(object : Callback<ApiResponse> {
                override fun onResponse(call: Call<ApiResponse>, response: retrofit2.Response<ApiResponse>) = afterProbe()
                override fun onFailure(call: Call<ApiResponse>, t: Throwable) = afterProbe()
            })
        } catch (e: RuntimeException) {
            afterProbe()
        }
    }

    // Wynik pinga trafił już do report() przez przechwytywacz; jeśli dalej nie jest dobrze, planujemy kolejną próbę.
    private fun afterProbe() {
        if (current() != State.ONLINE) scheduleProbe()
    }

    private fun canPing(): Boolean {
        if (!CacheUtil.isConnected()) return false                     // bez sieci ping nie ma sensu; wróci callback sieci
        if (Preferences.getToken() == null && Preferences.getPassword() == null) return false
        return !Preferences.getInUseServerAddress().isNullOrBlank()
    }

    /** Przechwytywacz OkHttp: zgłasza monitorowi wyniki żądań do używanego serwera. */
    class Tracker : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val tracked = try {
                PiterfyConnectionPlan.tracks(request.url.toString(), Preferences.getInUseServerAddress())
            } catch (e: RuntimeException) {
                false   // przed inicjalizacją aplikacji (np. w testach) nie ma ustawień
            }
            try {
                val response = chain.proceed(request)
                // odpowiedź z pamięci podręcznej (bez sieci) nic nie mówi o serwerze
                if (tracked && response.networkResponse != null) {
                    report(!PiterfyConnectionPlan.isFailureCode(response.code))
                }
                return response
            } catch (e: IOException) {
                if (tracked && !PiterfyConnectionPlan.isCancellation(e, chain.call().isCanceled())) report(false)
                throw e
            }
        }
    }
}
