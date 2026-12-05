package com.eddyizm.tempus.util

import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import com.eddyizm.tempus.R
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Błąd API z kodami, żeby [PiterfyErrorExplainer] nie musiał zgadywać z tekstu (tekst zostaje jak był, np. „40 - Wrong username or password”). */
class PiterfyApiException(
    message: String?,
    val httpStatus: Int? = null,
    val subsonicCode: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Piterfy: błędy po ludzku. Zamiast „HTTP 503” albo „java.net.SocketTimeoutException” użytkownik dostaje trzy rzeczy:
 * co się stało (tytuł), co działa mimo to albo co sprawdzić (wskazówka) i jedną akcję (spróbuj ponownie, ustawienia serwera,
 * zaloguj ponownie, zwolnij miejsce). Czysta logika bez Androida (testy jednostkowe na tabeli przypadków); teksty to zasoby
 * `piterfy_err_*` (angielskie domyślne, polskie w `values-pl`).
 *
 * Inne części aplikacji (np. pasek offline) mogą wołać [explain] z własnym [Failure] i pokazać wynik po swojemu.
 */
@OptIn(markerClass = [UnstableApi::class])
object PiterfyErrorExplainer {
    /** Skąd błąd: od tego zależy wskazówka i akcja (np. „Ustawienia serwera” ma sens tylko przy logowaniu). */
    enum class Source { CONNECT, PLAYBACK, LIST, DOWNLOAD }

    enum class Kind {
        OFFLINE, UNREACHABLE, CERTIFICATE, CLEARTEXT, AUTH, NO_PERMISSION, SERVER_PROBLEM,
        NOT_FOUND, NOT_SUBSONIC, SERVER_TOO_OLD, APP_TOO_OLD, DISK_FULL, DECODE, OTHER,
    }

    enum class Action(@StringRes val labelRes: Int) {
        RETRY(R.string.piterfy_err_action_retry),
        SERVER_SETTINGS(R.string.piterfy_err_action_server_settings),
        SIGN_IN(R.string.piterfy_err_action_sign_in),
        FREE_SPACE(R.string.piterfy_err_action_free_space),
        NONE(0),
    }

    /**
     * Wszystko, co wiemy o błędzie; każde pole jest opcjonalne.
     * @param online czy telefon ma sieć (bez niej „serwer nie odpowiada” to naprawdę „brak internetu”)
     */
    data class Failure(
        val source: Source,
        val throwable: Throwable? = null,
        val httpStatus: Int? = null,
        val subsonicCode: Int? = null,
        val playbackErrorCode: Int? = null,
        val online: Boolean = true,
    )

    data class Explanation(
        val kind: Kind,
        val source: Source,
        val action: Action,
        @StringRes val titleRes: Int,
        @StringRes val hintRes: Int,
        /** Krótki kod techniczny dla zaawansowanych („HTTP 503”, „Subsonic 40”), albo null. */
        val code: String?,
        /** Czy odtwarzacz ma pominąć ten utwór i grać dalej (patrz [shouldSkipTrack]). */
        val skipped: Boolean,
    )

    /** Składa [Failure] z wyjątku: kody z [PiterfyApiException] (gdziekolwiek w łańcuchu przyczyn) i sam wyjątek do rozpoznania sieci/certyfikatu. */
    @JvmStatic
    @JvmOverloads
    fun failureOf(source: Source, t: Throwable?, online: Boolean = true): Failure {
        val chain = causeChain(t)
        val api = chain.firstNotNullOfOrNull { it as? PiterfyApiException }
        // pobieranie i strumień zgłaszają zły status HTTP wyjątkiem Media3, a nie naszym
        val http = api?.httpStatus
            ?: chain.firstNotNullOfOrNull { (it as? HttpDataSource.InvalidResponseCodeException)?.responseCode }
        return Failure(source, t, http, api?.subsonicCode, null, online)
    }

    // ── klasyfikacja ──

    @JvmStatic
    fun classify(f: Failure): Kind {
        var kind = classifyCodes(f) ?: classifyThrowable(f) ?: Kind.OTHER
        // Przy logowaniu „404” to prawie zawsze zły adres (nie ma tam Subsonica), a nie „brak utworu”.
        if (f.source == Source.CONNECT && kind == Kind.NOT_FOUND) kind = Kind.NOT_SUBSONIC
        return kind
    }

    private fun classifyCodes(f: Failure): Kind? {
        f.subsonicCode?.let { code ->
            return when (code) {
                20 -> Kind.APP_TOO_OLD
                30 -> Kind.SERVER_TOO_OLD
                40, 41, 42, 43, 44 -> Kind.AUTH
                50, 60 -> Kind.NO_PERMISSION
                70 -> Kind.NOT_FOUND
                else -> Kind.OTHER
            }
        }
        f.httpStatus?.let { status ->
            return when {
                status == 401 || status == 403 -> Kind.AUTH
                status == 404 || status == 410 -> Kind.NOT_FOUND
                status == 408 -> Kind.UNREACHABLE
                // pamięć podręczna bez sieci odpowiada własnym 504 (zob. CacheUtil), co nie mówi nic o serwerze
                status == 504 && !f.online -> Kind.OFFLINE
                status == 429 || status >= 500 -> Kind.SERVER_PROBLEM
                else -> Kind.OTHER
            }
        }
        f.playbackErrorCode?.let { return classifyPlayback(it, f.online) }
        return null
    }

    private fun classifyPlayback(code: Int, online: Boolean): Kind? = when (code) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            if (online) Kind.UNREACHABLE else Kind.OFFLINE
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> Kind.NOT_FOUND
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> Kind.AUTH
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> Kind.CLEARTEXT
        // serwer odpowiedział stroną/JSON-em zamiast dźwiękiem (np. błąd Subsonica przy streamie)
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> Kind.SERVER_PROBLEM
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> Kind.DECODE
        else -> null   // reszta (np. ERROR_CODE_IO_UNSPECIFIED) niech rozstrzygnie wyjątek, a w ostateczności „coś poszło nie tak”
    }

    private fun classifyThrowable(f: Failure): Kind? {
        val chain = causeChain(f.throwable)
        if (chain.isEmpty()) return null
        val messages = chain.mapNotNull { it.message?.lowercase() }

        if (messages.any { "enospc" in it || "no space left" in it }) return Kind.DISK_FULL
        if (messages.any { "cleartext http traffic" in it }) return Kind.CLEARTEXT
        if (chain.any { isJsonProblem(it) } || messages.any { "expected begin_object" in it || "jsonreader.setlenient" in it }) {
            return Kind.NOT_SUBSONIC
        }
        if (chain.any { it is SSLException }) {
            // SSLHandshakeException i SSLPeerUnverifiedException to w praktyce odrzucony certyfikat (nieznany urząd, zły host, wygasły)
            val trust = chain.any { it is SSLHandshakeException || it is SSLPeerUnverifiedException ||
                it.javaClass.name.contains("Certificate", ignoreCase = true) } ||
                messages.any { "certificate" in it || "pkix" in it || "trust anchor" in it || "hostname" in it }
            return if (trust) Kind.CERTIFICATE else netKind(f)
        }
        if (chain.any { it is UnknownHostException || it is ConnectException || it is SocketTimeoutException ||
                it is NoRouteToHostException || it is IOException }) {
            return netKind(f)
        }
        return null
    }

    private fun netKind(f: Failure) = if (f.online) Kind.UNREACHABLE else Kind.OFFLINE

    // Gson/Moshi rzucają własne wyjątki; po nazwie klasy, żeby nie wiązać się z biblioteką.
    private fun isJsonProblem(t: Throwable): Boolean {
        val name = t.javaClass.name
        return name.startsWith("com.google.gson.") || name.contains("MalformedJson") || name.contains("JsonSyntax") ||
            name.contains("JsonParse")
    }

    private fun causeChain(t: Throwable?): List<Throwable> {
        val out = ArrayList<Throwable>(4)
        var cur = t
        while (cur != null && out.size < 8 && out.none { it === cur }) {
            out.add(cur)
            cur = cur.cause
        }
        return out
    }

    // ── tłumaczenie na tytuł, wskazówkę i akcję ──

    /** [skipped]: odtwarzacz właśnie pominął utwór, więc wskazówka mówi „gramy dalej”, a akcja znika. */
    @JvmStatic
    @JvmOverloads
    fun explain(f: Failure, skipped: Boolean = false): Explanation {
        val kind = classify(f)
        val skip = skipped && f.source == Source.PLAYBACK
        val action = if (skip) Action.NONE else actionFor(kind, f.source)
        return Explanation(kind, f.source, action, titleFor(kind), hintFor(kind, f.source, skip), codeFor(f), skip)
    }

    @JvmStatic
    fun actionFor(kind: Kind, source: Source): Action = when (kind) {
        Kind.OFFLINE -> Action.RETRY
        Kind.UNREACHABLE -> if (source == Source.CONNECT) Action.SERVER_SETTINGS else Action.RETRY
        Kind.CERTIFICATE, Kind.CLEARTEXT, Kind.NOT_SUBSONIC -> Action.SERVER_SETTINGS
        Kind.AUTH -> Action.SIGN_IN
        Kind.NO_PERMISSION, Kind.SERVER_TOO_OLD, Kind.APP_TOO_OLD, Kind.DECODE -> Action.NONE
        Kind.SERVER_PROBLEM, Kind.OTHER -> Action.RETRY
        Kind.NOT_FOUND -> if (source == Source.PLAYBACK) Action.NONE else Action.RETRY
        Kind.DISK_FULL -> Action.FREE_SPACE
    }

    @StringRes
    private fun titleFor(kind: Kind): Int = when (kind) {
        Kind.OFFLINE -> R.string.piterfy_err_offline_title
        Kind.UNREACHABLE -> R.string.piterfy_err_unreachable_title
        Kind.CERTIFICATE -> R.string.piterfy_err_certificate_title
        Kind.CLEARTEXT -> R.string.piterfy_err_cleartext_title
        Kind.AUTH -> R.string.piterfy_err_auth_title
        Kind.NO_PERMISSION -> R.string.piterfy_err_no_permission_title
        Kind.SERVER_PROBLEM -> R.string.piterfy_err_server_problem_title
        Kind.NOT_FOUND -> R.string.piterfy_err_not_found_title
        Kind.NOT_SUBSONIC -> R.string.piterfy_err_not_subsonic_title
        Kind.SERVER_TOO_OLD -> R.string.piterfy_err_server_old_title
        Kind.APP_TOO_OLD -> R.string.piterfy_err_app_old_title
        Kind.DISK_FULL -> R.string.piterfy_err_disk_full_title
        Kind.DECODE -> R.string.piterfy_err_decode_title
        Kind.OTHER -> R.string.piterfy_err_other_title
    }

    @StringRes
    private fun hintFor(kind: Kind, source: Source, skipped: Boolean): Int {
        if (skipped) return R.string.piterfy_err_hint_skipped
        return when (kind) {
            Kind.OFFLINE -> when (source) {
                Source.CONNECT -> R.string.piterfy_err_hint_offline_connect
                Source.DOWNLOAD -> R.string.piterfy_err_hint_offline_download
                else -> R.string.piterfy_err_hint_offline_works
            }
            Kind.UNREACHABLE ->
                if (source == Source.CONNECT) R.string.piterfy_err_hint_unreachable_connect
                else R.string.piterfy_err_hint_unreachable_works
            Kind.CERTIFICATE -> R.string.piterfy_err_hint_certificate
            Kind.CLEARTEXT -> R.string.piterfy_err_hint_cleartext
            Kind.AUTH ->
                if (source == Source.CONNECT) R.string.piterfy_err_hint_auth_connect
                else R.string.piterfy_err_hint_auth_session
            Kind.NO_PERMISSION -> R.string.piterfy_err_hint_no_permission
            Kind.SERVER_PROBLEM -> R.string.piterfy_err_hint_server_problem
            Kind.NOT_FOUND ->
                if (source == Source.PLAYBACK) R.string.piterfy_err_hint_queue_kept
                else R.string.piterfy_err_hint_not_found
            Kind.NOT_SUBSONIC -> R.string.piterfy_err_hint_not_subsonic
            Kind.SERVER_TOO_OLD -> R.string.piterfy_err_hint_server_old
            Kind.APP_TOO_OLD -> R.string.piterfy_err_hint_app_old
            Kind.DISK_FULL -> R.string.piterfy_err_hint_disk_full
            Kind.DECODE -> R.string.piterfy_err_hint_decode
            Kind.OTHER -> R.string.piterfy_err_hint_other
        }
    }

    private fun codeFor(f: Failure): String? = when {
        f.subsonicCode != null -> "Subsonic ${f.subsonicCode}"
        f.httpStatus != null -> "HTTP ${f.httpStatus}"
        else -> null
    }

    // ── pomijanie zepsutego utworu ──

    const val MAX_CONSECUTIVE_SKIPS = 3

    /**
     * Czy po błędzie odtwarzacz ma przeskoczyć do następnego utworu, zamiast stanąć. Tak, gdy winny jest sam utwór
     * (brak pliku, nieczytelny format, serwer odrzuca ten strumień) i jest dokąd iść. Nie, gdy winna jest sieć albo
     * logowanie (następny utwór padnie tak samo, a kolejka przeleciałaby w sekundę) oraz po [MAX_CONSECUTIVE_SKIPS]
     * pominięciach z rzędu bez ani jednego udanego odtworzenia.
     */
    @JvmStatic
    fun shouldSkipTrack(kind: Kind, consecutiveSkips: Int, hasNext: Boolean): Boolean {
        if (!hasNext || consecutiveSkips >= MAX_CONSECUTIVE_SKIPS) return false
        return when (kind) {
            Kind.NOT_FOUND, Kind.DECODE, Kind.SERVER_PROBLEM, Kind.OTHER -> true
            else -> false
        }
    }

    // ── ile komunikatów naraz ──

    private const val WINDOW_PLAYBACK_MS = 15_000L
    private const val WINDOW_LIST_MS = 45_000L
    private const val WINDOW_DOWNLOAD_MS = 30_000L
    private const val BURST_GAP_MS = 6_000L

    /**
     * Czy pokazać komunikat. Ten sam błąd z tego samego źródła nie wraca przez [WINDOW_PLAYBACK_MS]…[WINDOW_LIST_MS]
     * (serwer, który leży, wywala naraz kilkanaście zapytań ekranu głównego, a użytkownik potrzebuje jednego paska),
     * a dwa różne błędy nie mogą pojawić się szybciej niż co [BURST_GAP_MS]. Logowanie zawsze pokazuje wynik.
     * @param lastKey klucz poprzedniego komunikatu ([keyOf]) albo null
     */
    @JvmStatic
    fun shouldNotify(lastKey: String?, lastAtMs: Long, nowMs: Long, kind: Kind, source: Source): Boolean {
        if (source == Source.CONNECT) return true
        if (lastKey == null || lastAtMs < 0) return true
        val elapsed = nowMs - lastAtMs
        if (elapsed < 0) return true   // zegar się cofnął (restart procesu)
        val window = when (source) {
            Source.PLAYBACK -> WINDOW_PLAYBACK_MS
            Source.LIST -> WINDOW_LIST_MS
            else -> WINDOW_DOWNLOAD_MS
        }
        if (lastKey == keyOf(kind, source)) return elapsed >= window
        return elapsed >= BURST_GAP_MS
    }

    @JvmStatic
    fun keyOf(kind: Kind, source: Source): String = "$source/$kind"

    // ── odpowiedzi API ──

    /**
     * Kod błędu Subsonica z początku odpowiedzi JSON (`"status":"failed", ... "error":{"code":40,...}`), albo null, gdy
     * odpowiedź nie jest porażką. Interceptor podgląda tylko pierwszy kilobajt, bez parsowania całej listy.
     */
    @JvmStatic
    fun subsonicCodeFrom(snippet: String?): Int? {
        if (snippet.isNullOrEmpty() || !FAILED.containsMatchIn(snippet)) return null
        return CODE.find(snippet)?.groupValues?.get(1)?.toIntOrNull()
    }

    private val FAILED = Regex("\"status\"\\s*:\\s*\"failed\"")
    private val CODE = Regex("\"code\"\\s*:\\s*(\\d+)")

    /** Zapytania ładujące listy i strony (ekran główny, biblioteka, playlisty, szukanie). Reszta (okładki, scrobble, ping) nie zgłasza błędów. */
    @JvmStatic
    fun isListEndpoint(path: String?): Boolean {
        val name = path?.substringAfterLast('/')?.removeSuffix(".view") ?: return false
        return name in LIST_ENDPOINTS
    }

    /**
     * 501 = serwer nie implementuje tego wywołania (np. Navidrome nie ma podcastów), więc to nie awaria.
     * Ekran główny pyta o podcasty zaraz po starcie, więc bez tego każde uruchomienie kończyło się paskiem „HTTP 501”.
     */
    @JvmStatic
    fun isNotImplemented(httpStatus: Int): Boolean = httpStatus == 501

    private val LIST_ENDPOINTS = setOf(
        "getAlbumList", "getAlbumList2", "getArtists", "getIndexes", "getArtist", "getAlbum", "getMusicDirectory",
        "getPlaylists", "getPlaylist", "getRandomSongs", "getStarred", "getStarred2", "search2", "search3",
        "getGenres", "getSongsByGenre", "getTopSongs", "getSimilarSongs", "getSimilarSongs2", "getPodcasts",
        "getNewestPodcasts", "getInternetRadioStations", "getBookmarks", "getPlayQueue",
    )
}
