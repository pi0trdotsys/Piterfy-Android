package eu.prosinski.piterfy.wear.data

import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Konto przekazane z telefonu (Ustawienia → „Wyślij konto na zegarek”). Telefon wysyła jedną wiadomość Data Layer; zegarek niczego nie
 * robi sam: zapisuje propozycję (zaszyfrowaną, na [PhoneSetup.TTL_MS]) i pokazuje ją na ekranie logowania. Zalogowanie wymaga dotknięcia.
 * Stałe i format muszą zgadzać się z `PiterfyWatchContract` w aplikacji telefonu (pilnuje tego `WearPhoneSetupGuardTest`).
 */
object PhoneSetup {
    const val PATH = "/piterfy/account/v1"
    const val CAPABILITY = "piterfy_watch"
    const val VERSION = 1

    /** Jak długo propozycja czeka na zegarku, zanim zostanie skasowana. */
    const val TTL_MS = 15 * 60_000L
    private const val MAX_FIELD = 512

    data class Offer(val server: String, val user: String, val password: String?, val receivedAt: Long) {
        /** Gdy telefon nie przekazał hasła, zegarek dopyta o nie sam. */
        val needsPassword: Boolean get() = password.isNullOrEmpty()
        fun expired(now: Long) = now - receivedAt > TTL_MS || receivedAt > now + TTL_MS
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Wiadomość z telefonu na propozycję; null dla obcej wersji, uszkodzonej treści, złego adresu lub pustego użytkownika. */
    fun parse(bytes: ByteArray?, now: Long): Offer? = try {
        val o = json.parseToJsonElement(String(bytes ?: return null, Charsets.UTF_8)).jsonObject
        if ((o["v"] as? JsonPrimitive)?.intOrNull != VERSION) null else fromObject(o, now)
    } catch (e: Exception) { null }

    internal fun fromObject(o: JsonObject, now: Long): Offer? {
        fun field(name: String) = (o[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val server = Account.normalizeServer(field("server")) ?: return null
        val user = field("user").trim()
        val password = field("password").ifEmpty { null }
        if (user.isEmpty() || listOf(server, user, password.orEmpty()).any { it.length > MAX_FIELD }) return null
        return Offer(server, user, password, now)
    }
}

/** Jedna oczekująca propozycja, zaszyfrowana tym samym mechanizmem co konto. Wygasła albo uszkodzona = brak. */
class PendingOfferStore(
    private val prefs: SharedPreferences,
    private val box: SecretBox,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun save(offer: PhoneSetup.Offer) {
        val o = JsonObject(buildMap {
            put("server", JsonPrimitive(offer.server)); put("user", JsonPrimitive(offer.user))
            offer.password?.let { put("password", JsonPrimitive(it)) }
            put("at", JsonPrimitive(offer.receivedAt))
        })
        val sealed = box.encrypt(o.toString().toByteArray(Charsets.UTF_8))
        prefs.edit().putString(KEY, java.util.Base64.getEncoder().encodeToString(sealed)).apply()
    }

    fun load(): PhoneSetup.Offer? {
        val stored = prefs.getString(KEY, null) ?: return null
        val offer = try {
            val o = json.parseToJsonElement(box.decrypt(java.util.Base64.getDecoder().decode(stored)).toString(Charsets.UTF_8)).jsonObject
            val base = PhoneSetup.fromObject(o, (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L)
            base
        } catch (e: Exception) { null }
        if (offer == null || offer.expired(now())) { clear(); return null }
        return offer
    }

    fun clear() { prefs.edit().remove(KEY).apply() }

    private companion object { const val KEY = "offer" }
}
