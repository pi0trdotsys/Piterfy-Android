package com.eddyizm.tempus.util

import okhttp3.HttpUrl

/**
 * Piterfy: pamięć o funkcjach Subsonica, których serwer nie ma.
 *
 * Navidrome nie obsługuje podcastów: każde wejście w zakładkę Podcasty wysyłało 2–3 razy `getNewestPodcasts` (ekran, panel
 * Strony głównej, poranny przegląd) i za każdym razem dostawało HTTP 501. Po pierwszej takiej odpowiedzi zapamiętujemy
 * „ten serwer nie ma tej funkcji” i kolejne wywołania kończą się od razu, bez sieci (patrz `PiterfyEndpointSupportInterceptor`).
 *
 * Zasady (żeby chwilowa awaria nigdy nie wyłączyła działającej funkcji):
 *  - zapamiętujemy wyłącznie 501 oraz 404 dla kilku listowych funkcji opcjonalnych bez parametru `id`;
 *    500/502/503/504, przekroczenia czasu i błędy sieci nic nie zapamiętują,
 *  - pliki binarne (`stream`, `getCoverArt`…) są pominięte: tam 404 znaczy „brak tego pliku”, nie „brak funkcji”,
 *  - klucz to adres serwera (schemat, host, port, ścieżka do `/rest/`), więc inny serwer zaczyna z czystą kartą,
 *  - wpis wygasa po [TTL_MS] (doba): po aktualizacji serwera funkcja wraca sama; [clear] czyści od ręki.
 *
 * Czysta logika: zegar i magazyn podawane z zewnątrz (w aplikacji magazynem są SharedPreferences, żeby pamięć przeżyła restart).
 */
class PiterfyEndpointSupport(
    private val clock: () -> Long = System::currentTimeMillis,
    private val store: Store? = null,
) {
    /** Trwały zapis (jeden tekst); w testach podstawiany przez pamięć. */
    interface Store {
        fun load(): String?
        fun save(text: String)
    }

    private val unsupported = LinkedHashMap<String, Long>()   // „serwer\tfunkcja” -> kiedy wpis wygasa
    private var loaded = false

    @Synchronized
    fun isUnsupported(server: String, endpoint: String): Boolean {
        ensureLoaded()
        val key = key(server, endpoint)
        val until = unsupported[key] ?: return false
        if (clock() >= until) {
            unsupported.remove(key)
            persist()
            return false
        }
        return true
    }

    /**
     * Zapamiętuje funkcję jako niewspieraną, jeśli odpowiedź [httpStatus] na to pozwala ([shouldRemember]).
     * Zwraca, czy coś zapamiętano.
     */
    @Synchronized
    fun record(server: String, endpoint: String, httpStatus: Int, hasIdParam: Boolean): Boolean {
        if (!shouldRemember(endpoint, httpStatus, hasIdParam)) return false
        ensureLoaded()
        val key = key(server, endpoint)
        unsupported.remove(key)   // świeży wpis trafia na koniec: przy limicie wypada najstarszy
        unsupported[key] = clock() + TTL_MS
        while (unsupported.size > MAX_ENTRIES) unsupported.remove(unsupported.keys.first())
        persist()
        return true
    }

    /** Czyści pamięć jednego serwera ([server]) albo wszystkich (null). */
    @Synchronized
    fun clear(server: String? = null) {
        ensureLoaded()
        val changed = if (server == null) unsupported.isNotEmpty().also { unsupported.clear() }
        else unsupported.keys.removeAll { it.substringBefore('\t') == server }
        if (changed) persist()
    }

    private fun key(server: String, endpoint: String) = "$server\t$endpoint"

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val now = clock()
        decode(store?.let { runCatching { it.load() }.getOrNull() }).forEach { (key, until) -> if (until > now) unsupported[key] = until }
    }

    private fun persist() {
        val s = store ?: return
        runCatching { s.save(encode(unsupported)) }   // pamięć to tylko optymalizacja: błąd zapisu nic nie psuje
    }

    companion object {
        const val TTL_MS = 24L * 60 * 60 * 1000
        const val MAX_ENTRIES = 64

        /** Funkcje, które na serwerze bez tej opcji potrafią odpowiedzieć 404 (zamiast 501) i nie biorą `id`. */
        private val OPTIONAL_LIST_ENDPOINTS = setOf(
            "getPodcasts", "getNewestPodcasts", "getInternetRadioStations", "getShares", "getBookmarks",
        )

        /** Pliki binarne: 404 znaczy „nie ma takiego pliku”, nie „serwer nie ma funkcji”. */
        private val BINARY_ENDPOINTS = setOf(
            "stream", "download", "getCoverArt", "getAvatar", "hls", "getCaptions",
        )

        /** Czy odpowiedź o tym statusie pozwala uznać funkcję za niewspieraną. */
        @JvmStatic
        fun shouldRemember(endpoint: String, httpStatus: Int, hasIdParam: Boolean): Boolean {
            if (endpoint in BINARY_ENDPOINTS) return false
            return when (httpStatus) {
                501 -> true
                404 -> !hasIdParam && endpoint in OPTIONAL_LIST_ENDPOINTS
                else -> false   // 500/502/503/504, 4xx z innego powodu i sukcesy: nigdy
            }
        }

        /** Nazwa funkcji z adresu `…/rest/<nazwa>[.view]`; null dla wszystkiego, co nie jest wywołaniem Subsonica. */
        @JvmStatic
        fun endpointName(url: HttpUrl): String? {
            val segments = url.pathSegments
            val rest = segments.lastIndexOf("rest")
            if (rest < 0 || rest != segments.size - 2) return null
            return segments[rest + 1].removeSuffix(".view").takeIf { it.isNotEmpty() }
        }

        /** Klucz serwera: schemat, host, port i ścieżka do `/rest/` (np. `https://host:443/navi/rest`). */
        @JvmStatic
        fun serverKey(url: HttpUrl): String? {
            val segments = url.pathSegments
            val rest = segments.lastIndexOf("rest")
            if (rest < 0 || rest != segments.size - 2) return null
            if (endpointName(url) == null) return null
            return buildString {
                append(url.scheme).append("://").append(url.host).append(':').append(url.port)
                segments.take(rest + 1).forEach { append('/').append(it) }
            }
        }

        @JvmStatic
        fun encode(map: Map<String, Long>): String = map.entries.joinToString("\n") { "${it.value}\t${it.key}" }

        /** Uszkodzone linie są pomijane (to tylko pamięć podręczna, nie może wywrócić ruchu sieciowego). */
        @JvmStatic
        fun decode(text: String?): List<Pair<String, Long>> = text.orEmpty().lineSequence().mapNotNull { line ->
            val at = line.indexOf('\t')
            if (at <= 0) return@mapNotNull null
            val until = line.substring(0, at).toLongOrNull() ?: return@mapNotNull null
            val key = line.substring(at + 1)
            if (key.count { it == '\t' } != 1 || key.endsWith('\t') || key.startsWith('\t')) null else key to until
        }.toList()
    }
}
