package eu.prosinski.piterfy.wear.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Rozszerzenia serwera Piterfy (podcasty, Connect) za logowaniem Navidrome: `POST /auth/login` daje token sesji,
 * który wysyłamy w `X-ND-Authorization`. Token ważny ok. 30 minut; na 401 logujemy się raz jeszcze.
 * Wymaga HTTPS (tak jak aplikacja telefonu), bo hasło leci w treści logowania.
 */
class PiterfyServer(
    private val account: () -> Account?,
    private val client: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
    /** Tylko dla testów z lokalnym serwerem HTTP; aplikacja zawsze wymaga HTTPS. */
    private val allowInsecure: Boolean = false,
) {
    private val mutex = Mutex()
    private var token = ""
    private var tokenAccount = ""
    private var tokenAt = 0L
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun post(endpoint: String, body: JsonObject): JsonObject {
        val acc = account() ?: throw SubsonicException(401, "Brak konta")
        if (!acc.isHttps && !allowInsecure) throw SubsonicException(0, "Potrzebny jest adres HTTPS serwera Piterfy.")
        return try {
            send(acc, endpoint, body)
        } catch (e: SubsonicException) {
            if (e.code != 401) throw e
            forget()
            send(acc, endpoint, body)
        }
    }

    suspend fun forget() = mutex.withLock { token = "" }

    private suspend fun bearer(acc: Account): String = mutex.withLock {
        val identity = "${acc.origin}|${acc.user}"
        if (tokenAccount != identity || now() - tokenAt > TOKEN_TTL_MS) token = ""
        if (token.isEmpty()) {
            val login = JsonObject(mapOf("username" to JsonPrimitive(acc.user), "password" to JsonPrimitive(acc.password)))
            val reply = execute(Request.Builder().url(url(acc, "/auth/login")).post(login.toString().toRequestBody(jsonType)).build())
            token = (reply["token"] as? JsonPrimitive)?.contentOrNull ?: throw SubsonicException(401, "Logowanie odrzucone")
            tokenAccount = identity
            tokenAt = now()
        }
        token
    }

    private suspend fun send(acc: Account, endpoint: String, body: JsonObject): JsonObject {
        val request = Request.Builder().url(url(acc, "/piterfy-api/connect/$endpoint"))
            .header("X-ND-Authorization", "Bearer ${bearer(acc)}")
            .post(body.toString().toRequestBody(jsonType)).build()
        return execute(request)
    }

    private fun url(acc: Account, path: String) =
        "${acc.origin}$path".toHttpUrlOrNull() ?: throw SubsonicException(0, "Zły adres serwera")

    private suspend fun execute(request: Request): JsonObject = withContext(Dispatchers.IO) {
        client.newCall(request).await().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val reason = runCatching { (json.parseToJsonElement(text).jsonObject["error"] as? JsonPrimitive)?.contentOrNull }.getOrNull()
                throw SubsonicException(response.code, reason ?: "HTTP ${response.code}")
            }
            if (text.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(text).jsonObject
        }
    }

    companion object { const val TOKEN_TTL_MS = 30 * 60 * 1000L }
}
