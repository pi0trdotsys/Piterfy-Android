package com.eddyizm.tempus.util

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Piterfy: umowa między telefonem a aplikacją na zegarek (Wear OS) przy przekazywaniu konta. Czysta logika bez Androida i bez usług
 * Google, więc działa i testuje się w obu wariantach; samo wysyłanie (Data Layer) jest tylko w wariancie `tempus` ([PiterfyWatchSetup]).
 *
 * Kanał: jednorazowa wiadomość (MessageClient) do zegarków z możliwością [CAPABILITY], wyłącznie po kliknięciu użytkownika. Wiadomość
 * nie jest zapisywana w Data Layer, a system dostarcza ją tylko aplikacji o tej samej nazwie pakietu i podpisie po drugiej stronie.
 * Zegarek niczego nie loguje sam: pokazuje propozycję i czeka na potwierdzenie. Te same stałe są po stronie zegarka (`wear/…/PhoneSetup.kt`),
 * a test `WearPhoneSetupGuardTest` pilnuje, żeby się nie rozjechały.
 */
object PiterfyWatchContract {
    /** Ścieżka wiadomości z kontem. Zmiana formatu = nowa wersja w ścieżce, żeby stary zegarek nie czytał nowego formatu. */
    const val PATH = "/piterfy/account/v1"

    /** Możliwość deklarowana przez aplikację na zegarku (`wear/…/res/values/wear.xml`). */
    const val CAPABILITY = "piterfy_watch"

    const val VERSION = 1

    /** Pytanie (`MessageClient.sendRequest`) o wersję aplikacji na zegarku; zegarek odpowiada [encodeStatus]. */
    const val PATH_STATUS = "/piterfy/watch/status/v1"

    /** Kanał (`ChannelClient`), którym telefon przesyła APK zegarka. */
    const val PATH_APK = "/piterfy/watch/apk/v1"

    data class WatchStatus(val versionCode: Long, val versionName: String)

    @JvmStatic
    fun encodeStatus(versionCode: Long, versionName: String): ByteArray {
        val json = JsonObject()
        json.addProperty("v", VERSION)
        json.addProperty("versionCode", versionCode)
        json.addProperty("versionName", versionName)
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    @JvmStatic
    fun decodeStatus(bytes: ByteArray?): WatchStatus? = runCatching {
        val json = JsonParser.parseString(String(bytes ?: return null, Charsets.UTF_8)).asJsonObject
        if (json.get("v")?.asInt != VERSION) return null
        val code = json.get("versionCode")?.asLong ?: return null
        val name = json.get("versionName")?.asString.orEmpty()
        if (code <= 0 || name.isEmpty()) return null
        WatchStatus(code, name)
    }.getOrNull()

    enum class Outcome { SENT, NO_WATCH, NOT_CONFIGURED, FAILED, UNAVAILABLE }

    data class Setup(val server: String, val user: String, val password: String?)

    /** Konto da się przekazać, gdy znamy adres serwera (http lub https) i użytkownika. */
    @JvmStatic
    fun canSend(server: String?, user: String?): Boolean {
        val s = server?.trim().orEmpty()
        return user?.isNotBlank() == true && (s.startsWith("http://", true) || s.startsWith("https://", true)) && s.length > 8
    }

    /** Treść wiadomości (UTF-8, JSON). Puste hasło nie jest wysyłane wcale: zegarek dopyta o nie. */
    @JvmStatic
    fun encode(server: String, user: String, password: String?): ByteArray {
        val json = JsonObject()
        json.addProperty("v", VERSION)
        json.addProperty("server", server.trim())
        json.addProperty("user", user.trim())
        if (!password.isNullOrEmpty()) json.addProperty("password", password)
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    /** Odczyt wiadomości; null dla obcej wersji albo uszkodzonej treści (nigdy wyjątek). */
    @JvmStatic
    fun decode(bytes: ByteArray?): Setup? = runCatching {
        val json = JsonParser.parseString(String(bytes ?: return null, Charsets.UTF_8)).asJsonObject
        if (json.get("v")?.asInt != VERSION) return null
        val server = json.get("server")?.asString.orEmpty()
        val user = json.get("user")?.asString.orEmpty()
        if (!canSend(server, user)) return null
        Setup(server, user, json.get("password")?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotEmpty() })
    }.getOrNull()
}
