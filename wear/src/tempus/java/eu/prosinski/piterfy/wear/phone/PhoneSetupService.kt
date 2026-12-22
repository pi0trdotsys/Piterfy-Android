package eu.prosinski.piterfy.wear.phone

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import eu.prosinski.piterfy.wear.BuildConfig
import eu.prosinski.piterfy.wear.data.PhoneSetup
import eu.prosinski.piterfy.wear.graph
import eu.prosinski.piterfy.wear.update.PhoneUpdate
import java.util.concurrent.TimeUnit

/**
 * Wiadomości z telefonu (wariant `tempus`): konto, pytanie o wersję i APK aktualizacji. System budzi usługę, nawet gdy aplikacja
 * nie jest uruchomiona. Niczego nie wykonuje sama: konto i aktualizacja czekają na dotknięcie użytkownika.
 */
class PhoneSetupService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != PhoneSetup.PATH) return
        applicationContext.graph.receiveOffer(event.data)
    }

    override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? {
        if (path != PhoneUpdate.PATH_STATUS) return null
        return Tasks.forResult(PhoneUpdate.status(BuildConfig.VERSION_CODE.toLong(), BuildConfig.VERSION_NAME))
    }

    /** Wołane w wątku w tle: czytamy tu cały plik, więc usługa żyje do końca odbioru. */
    override fun onChannelOpened(channel: ChannelClient.Channel) {
        if (channel.path != PhoneUpdate.PATH_APK) return
        val client = Wearable.getChannelClient(this)
        val updater = applicationContext.graph.updater
        runCatching {
            Tasks.await(client.getInputStream(channel), 30, TimeUnit.SECONDS).use { PhoneUpdate.copy(it, updater.incoming) }
            updater.accept()
        }.onFailure { updater.incoming.delete() }
        client.close(channel)
    }
}
