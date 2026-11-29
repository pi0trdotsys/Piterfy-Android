package com.eddyizm.tempus.util

import com.google.gson.JsonParser

/**
 * Piterfy: czysta część tłumaczenia transkrypcji podcastów (bez Androida, testy: PiterfyTranscriptReaderTest).
 *
 * Serwer: `GET /piterfy-api/transcript/{id}/translate?lang=pl` → `{"lang":"pl","status":"ready|pending|unavailable",
 * "lines":[{"i":<numer segmentu jak w transcript/{id}>,"text":"…"}]}`. „pending” oznacza, że tłumaczenie dopiero się robi
 * (pytamy ponownie z rosnącym odstępem), „unavailable” — że serwer go nie oferuje (przełącznik znika). Tłumaczenie odwołuje się do
 * numerów segmentów z odpowiedzi serwera, więc nie psują go ani puste segmenty, ani sortowanie po stronie aplikacji
 * ([PiterfyTranscriptModel.Segment.src], [PiterfyTranscriptReader.alignTranslation]).
 */
object PiterfyTranscriptTranslate {
    /** Język docelowy (z poziomu aplikacji tłumaczymy na polski, jak teksty piosenek). */
    const val TARGET = "pl"
    const val MAX_LINES = 20_000
    const val MAX_LINE_CHARS = 4_000

    sealed class Result {
        class Ready(val lang: String, val lines: List<Pair<Int, String>>) : Result()
        /** Tłumaczenie się robi (202 albo status „pending”). */
        object Pending : Result()
        /** Serwer nie oferuje tłumaczenia (stary serwer, brak usługi, status „unavailable”). */
        object Unavailable : Result()
        /** Błąd: [httpStatus] (jeśli był) i [error] (wyjątek sieciowy, jeśli był) idą do [PiterfyErrorExplainer]. */
        class Failed(val httpStatus: Int?, val error: Throwable? = null) : Result()
    }

    /** Odpowiedź serwera → wynik. Zepsuta odpowiedź to [Result.Failed], nigdy wyjątek. */
    @JvmStatic
    fun parse(code: Int, body: String?): Result {
        if (code == 404 || code == 501 || code == 503) return Result.Unavailable
        if (code == 202) return Result.Pending
        if (code !in 200..299) return Result.Failed(code)
        val root = runCatching { JsonParser.parseString(body ?: "") }.getOrNull()
        if (root == null || !root.isJsonObject) return Result.Failed(code)
        val o = root.asJsonObject
        val status = runCatching { o.get("status").takeIf { !it.isJsonNull }?.asString?.trim()?.lowercase() }.getOrNull()
        when (status) {
            "pending" -> return Result.Pending
            "unavailable" -> return Result.Unavailable
        }
        val array = runCatching { o.getAsJsonArray("lines") }.getOrNull()
        if (array == null) return if (status == null) Result.Failed(code) else Result.Pending
        val lines = ArrayList<Pair<Int, String>>()
        for (element in array) {
            if (lines.size >= MAX_LINES) break
            if (!element.isJsonObject) continue
            val line = element.asJsonObject
            val i = runCatching { line.get("i").asInt }.getOrNull()?.takeIf { it >= 0 } ?: continue
            val text = runCatching { line.get("text").takeIf { !it.isJsonNull }?.asString }.getOrNull()?.trim()?.take(MAX_LINE_CHARS) ?: continue
            if (text.isNotEmpty()) lines.add(i to text)
        }
        // „ready” bez ani jednej linii traktujemy jak niedostępne: nie ma czego pokazać i nie ma po co pytać w kółko
        if (lines.isEmpty()) return Result.Unavailable
        val lang = runCatching { o.get("lang").takeIf { !it.isJsonNull }?.asString }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: TARGET
        return Result.Ready(lang.take(12), lines)
    }
}
