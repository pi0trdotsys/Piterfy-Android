package com.eddyizm.tempus.util

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.eddyizm.tempus.R
import com.eddyizm.tempus.github.utils.PiterfyUpdateLogic
import com.eddyizm.tempus.github.utils.PiterfyUpdateManager
import com.eddyizm.tempus.util.PiterfyWatchUpdateState.Kind
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Piterfy: aktualizacja aplikacji na zegarku przez Data Layer (wariant `tempus`; `degoogled` ma pustą wersję).
 * Kolejno: zegarek z możliwością [PiterfyWatchContract.CAPABILITY], pytanie o jego wersję, APK zegarka z ostatniego
 * wydania GitHuba (sprawdzony tak samo jak aktualizacja telefonu) i przesłanie kanałem. Instalację potwierdza użytkownik na zegarku.
 * Stan przeżywa obrót ekranu; słuchacze są wołani na wątku głównym.
 */
object PiterfyWatchUpdate {
    @JvmStatic fun isAvailable(): Boolean = true

    @Volatile var state = PiterfyWatchUpdateState()
        private set
    private val listeners = CopyOnWriteArraySet<(PiterfyWatchUpdateState) -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    fun addListener(l: (PiterfyWatchUpdateState) -> Unit) { listeners.add(l) }
    fun removeListener(l: (PiterfyWatchUpdateState) -> Unit) { listeners.remove(l) }

    private fun set(next: PiterfyWatchUpdateState) {
        state = next
        main.post { listeners.forEach { it(next) } }
    }

    fun start(context: Context) {
        if (state.busy) return
        val app = context.applicationContext
        set(PiterfyWatchUpdateState(Kind.SEARCHING))
        io.execute {
            try {
                run(app)
            } catch (e: Exception) {
                set(PiterfyWatchUpdateState(Kind.ERROR, message = e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun run(app: Context) {
        // błąd zapytania (np. telefon bez usługi Wear OS) to dla użytkownika to samo co brak zegarka
        val nodes = runCatching {
            Tasks.await(
                Wearable.getCapabilityClient(app).getCapability(PiterfyWatchContract.CAPABILITY, CapabilityClient.FILTER_REACHABLE),
                TIMEOUT_S, TimeUnit.SECONDS,
            ).nodes
        }.getOrDefault(emptySet())
        val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull() ?: return set(PiterfyWatchUpdateState(Kind.NO_WATCH))

        // starsza aplikacja na zegarku nie odpowiada na pytanie o wersję
        val watch = runCatching {
            PiterfyWatchContract.decodeStatus(
                Tasks.await(
                    Wearable.getMessageClient(app).sendRequest(node.id, PiterfyWatchContract.PATH_STATUS, ByteArray(0)),
                    TIMEOUT_S, TimeUnit.SECONDS,
                ),
            )
        }.getOrNull() ?: return set(PiterfyWatchUpdateState(Kind.WATCH_TOO_OLD))

        val update = PiterfyUpdateManager.fetchLatestWatch()
            ?: return set(PiterfyWatchUpdateState(Kind.ERROR, message = app.getString(R.string.watch_app_no_file)))
        if (!PiterfyUpdateLogic.isNewer(watch.versionName, update.version)) {
            return set(PiterfyWatchUpdateState(Kind.UP_TO_DATE, version = watch.versionName))
        }

        set(PiterfyWatchUpdateState(Kind.DOWNLOADING, update.version))
        val apk = PiterfyUpdateManager.downloadWatchApk(app, update, watch.versionCode) { received, total ->
            val percent = if (total > 0) ((received * 100) / total).toInt().coerceIn(0, 100) else 0
            set(PiterfyWatchUpdateState(Kind.DOWNLOADING, update.version, percent))
        }

        set(PiterfyWatchUpdateState(Kind.SENDING, update.version))
        send(app, node.id, apk)
        apk.delete()
        set(PiterfyWatchUpdateState(Kind.SENT, update.version))
    }

    private fun send(app: Context, nodeId: String, apk: File) {
        val client = Wearable.getChannelClient(app)
        val channel = Tasks.await(client.openChannel(nodeId, PiterfyWatchContract.PATH_APK), TIMEOUT_S, TimeUnit.SECONDS)
        val closed = CountDownLatch(1)
        var disconnected = false
        val callback = object : ChannelClient.ChannelCallback() {
            override fun onOutputClosed(channel: ChannelClient.Channel, closeReason: Int, appSpecificErrorCode: Int) {
                disconnected = closeReason == CLOSE_REASON_DISCONNECTED
                closed.countDown()
            }
        }
        // po udanym przesłaniu kanał zamyka zegarek, gdy wszystko przeczyta; telefon zamyka go tylko po błędzie
        var sent = false
        try {
            Tasks.await(client.registerChannelCallback(channel, callback), TIMEOUT_S, TimeUnit.SECONDS)
            Tasks.await(client.sendFile(channel, Uri.fromFile(apk)), TIMEOUT_S, TimeUnit.SECONDS)
            val finished = closed.await(SEND_TIMEOUT_S, TimeUnit.SECONDS)
            check(finished && !disconnected) { app.getString(R.string.watch_app_send_failed) }
            sent = true
        } finally {
            client.unregisterChannelCallback(channel, callback)
            if (!sent) client.close(channel)
        }
    }

    private const val TIMEOUT_S = 20L
    private const val SEND_TIMEOUT_S = 5 * 60L
}
