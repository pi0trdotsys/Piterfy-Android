package com.eddyizm.tempus.subsonic

import android.content.Context
import com.eddyizm.tempus.App
import com.eddyizm.tempus.util.PiterfyEndpointSupport
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Piterfy: pierwsza odpowiedź 501 na funkcję Subsonica (np. podcasty na Navidrome) jest zapamiętywana
 * ([PiterfyEndpointSupport]), a kolejne takie wywołania dostają od razu tę samą odpowiedź 501 z pustym ciałem, bez sieci.
 * Dla wywołujących nic się nie zmienia: odpowiedź nie jest „udana”, więc ekrany pokazują pustą sekcję jak dotąd.
 * Błędy sieci (wyjątki) i statusy inne niż 501/404 nie zapamiętują niczego.
 */
class PiterfyEndpointSupportInterceptor(
    private val support: () -> PiterfyEndpointSupport = { shared },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val endpoint = PiterfyEndpointSupport.endpointName(request.url)
        val server = PiterfyEndpointSupport.serverKey(request.url)
        if (endpoint == null || server == null) return chain.proceed(request)

        val memory = runCatching { support() }.getOrNull() ?: return chain.proceed(request)
        if (memory.isUnsupported(server, endpoint)) return notImplemented(request)

        val response = chain.proceed(request)
        memory.record(server, endpoint, response.code, request.url.queryParameter("id") != null)
        return response
    }

    private fun notImplemented(request: Request): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(501)
        .message("Not Implemented (remembered)")
        .header("X-Piterfy-Endpoint-Memory", "hit")
        .body("".toResponseBody("application/json".toMediaType()))
        .build()

    companion object {
        private const val PREFS = "piterfy_endpoint_support"
        private const val KEY = "unsupported"

        /** Wspólna pamięć procesu; trwały zapis w SharedPreferences, żeby po restarcie nie powtarzać zapytań. */
        @JvmStatic
        val shared: PiterfyEndpointSupport by lazy {
            PiterfyEndpointSupport(store = object : PiterfyEndpointSupport.Store {
                private fun prefs() = App.getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                override fun load(): String? = prefs().getString(KEY, null)
                override fun save(text: String) { prefs().edit().putString(KEY, text).apply() }
            })
        }
    }
}
