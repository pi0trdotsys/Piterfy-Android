package eu.prosinski.piterfy.wear.phone

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import eu.prosinski.piterfy.wear.data.PhoneSetup
import eu.prosinski.piterfy.wear.graph

/**
 * Odbiera konto wysłane z telefonu (wariant `tempus`). System budzi usługę po wiadomości, nawet gdy aplikacja nie jest uruchomiona.
 * Zapisuje tylko propozycję; logowanie następuje po dotknięciu „Użyj konta z telefonu” na ekranie logowania.
 */
class PhoneSetupService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != PhoneSetup.PATH) return
        applicationContext.graph.receiveOffer(event.data)
    }
}
