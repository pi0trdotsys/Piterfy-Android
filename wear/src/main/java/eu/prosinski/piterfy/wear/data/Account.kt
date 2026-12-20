package eu.prosinski.piterfy.wear.data

import java.security.MessageDigest

/**
 * Konto serwera Subsonic/Navidrome zapisane na zegarku. Token Subsonic (md5(hasło+sól)) liczymy raz z solą zapisaną
 * razem z kontem, więc adresy strumieni są stabilne (klucz pamięci podręcznej) i hasło nie leci w adresie.
 * Samo hasło zostaje potrzebne do logowania do Navidrome (`/auth/login`) dla podcastów i pilota Connect.
 */
data class Account(
    val serverUrl: String,
    val user: String,
    val password: String,
    val salt: String,
) {
    val token: String get() = md5Hex(password + salt)

    /** Adres bazowy bez ścieżki, do `/auth/login` i `/piterfy-api/...`. */
    val origin: String get() = serverUrl.trim().trimEnd('/').substringBefore("/rest")

    val isHttps: Boolean get() = origin.startsWith("https://", ignoreCase = true)

    companion object {
        const val CLIENT = "PiterfyWear"
        const val API_VERSION = "1.16.1"

        fun md5Hex(text: String): String =
            MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        /** Poprawia adres wpisany na małej klawiaturze: przycina, dodaje schemat. Zwraca null dla śmieci. */
        fun normalizeServer(input: String): String? {
            var text = input.trim()
            if (text.isEmpty() || text.any { it.isWhitespace() }) return null
            if (!text.contains("://")) text = "https://$text"
            val scheme = text.substringBefore("://").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val rest = text.substringAfter("://").trimEnd('/')
            if (rest.isEmpty() || rest.startsWith("/") || rest.startsWith(":")) return null
            return "$scheme://$rest"
        }
    }
}
