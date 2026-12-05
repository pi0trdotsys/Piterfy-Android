package com.eddyizm.tempus.subsonic

import com.eddyizm.tempus.subsonic.utils.CacheUtil
import com.eddyizm.tempus.util.PiterfyErrorBus
import com.eddyizm.tempus.util.PiterfyErrorExplainer
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Piterfy: zgłasza do [PiterfyErrorBus] porażki zapytań ładujących listy (ekran główny, biblioteka, playlisty, szukanie),
 * żeby użytkownik dostał jeden czytelny pasek zamiast pustego ekranu. Nic nie zmienia w samych odpowiedziach ani wyjątkach.
 * Zapytania anulowane (użytkownik wyszedł z ekranu) i wszystko poza listami (okładki, scrobble, ping) są pomijane.
 */
class PiterfyErrorInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!PiterfyErrorExplainer.isListEndpoint(request.url.encodedPath)) return chain.proceed(request)

        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            if (!chain.call().isCanceled()) report(throwable = e)
            throw e
        }

        runCatching {
            if (PiterfyErrorExplainer.isNotImplemented(response.code)) {
                // serwer po prostu nie oferuje tej funkcji (ekrany same pokazują „niedostępne”), to nie błąd do zgłoszenia
            } else if (response.code >= 400) {
                report(httpStatus = response.code)
            } else {
                val code = PiterfyErrorExplainer.subsonicCodeFrom(response.peekBody(PEEK_BYTES).string())
                // 70 = „nie znaleziono” (np. usunięta playlista); ekrany mają na to własną obsługę
                if (code != null && code != 70) report(subsonicCode = code)
            }
        }
        return response
    }

    private fun report(throwable: Throwable? = null, httpStatus: Int? = null, subsonicCode: Int? = null) {
        PiterfyErrorBus.report(
            PiterfyErrorExplainer.Failure(
                source = PiterfyErrorExplainer.Source.LIST,
                throwable = throwable,
                httpStatus = httpStatus,
                subsonicCode = subsonicCode,
                online = CacheUtil.isConnected(),
            )
        )
    }

    private companion object {
        const val PEEK_BYTES = 1024L
    }
}
