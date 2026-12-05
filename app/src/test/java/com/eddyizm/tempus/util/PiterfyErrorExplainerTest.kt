package com.eddyizm.tempus.util

import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyErrorExplainer.Action
import com.eddyizm.tempus.util.PiterfyErrorExplainer.Failure
import com.eddyizm.tempus.util.PiterfyErrorExplainer.Kind
import com.eddyizm.tempus.util.PiterfyErrorExplainer.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class PiterfyErrorExplainerTest {
    private fun kind(f: Failure) = PiterfyErrorExplainer.classify(f)

    // ── tabela: kody Subsonica ──

    @Test fun subsonicCodesMapToKinds() {
        val table = mapOf(
            20 to Kind.APP_TOO_OLD, 30 to Kind.SERVER_TOO_OLD,
            40 to Kind.AUTH, 41 to Kind.AUTH, 42 to Kind.AUTH, 43 to Kind.AUTH, 44 to Kind.AUTH,
            50 to Kind.NO_PERMISSION, 60 to Kind.NO_PERMISSION, 70 to Kind.NOT_FOUND,
            0 to Kind.OTHER, 10 to Kind.OTHER, 999 to Kind.OTHER,
        )
        for ((code, expected) in table) {
            assertEquals("kod $code", expected, kind(Failure(Source.LIST, subsonicCode = code)))
        }
    }

    // ── tabela: statusy HTTP ──

    @Test fun httpStatusesMapToKinds() {
        val table = mapOf(
            401 to Kind.AUTH, 403 to Kind.AUTH, 404 to Kind.NOT_FOUND, 410 to Kind.NOT_FOUND,
            408 to Kind.UNREACHABLE, 429 to Kind.SERVER_PROBLEM, 500 to Kind.SERVER_PROBLEM,
            502 to Kind.SERVER_PROBLEM, 503 to Kind.SERVER_PROBLEM, 400 to Kind.OTHER, 418 to Kind.OTHER,
        )
        for ((status, expected) in table) {
            assertEquals("HTTP $status", expected, kind(Failure(Source.LIST, httpStatus = status)))
        }
    }

    @Test fun cacheGatewayTimeoutWithoutNetworkIsOfflineNotServerFault() {
        assertEquals(Kind.OFFLINE, kind(Failure(Source.LIST, httpStatus = 504, online = false)))
        assertEquals(Kind.SERVER_PROBLEM, kind(Failure(Source.LIST, httpStatus = 504, online = true)))
    }

    @Test fun notFoundWhileConnectingMeansWrongAddress() {
        assertEquals(Kind.NOT_SUBSONIC, kind(Failure(Source.CONNECT, httpStatus = 404)))
        assertEquals(Kind.NOT_FOUND, kind(Failure(Source.LIST, httpStatus = 404)))
    }

    // ── tabela: wyjątki ──

    @Test fun throwablesMapToKinds() {
        data class Case(val name: String, val t: Throwable, val online: Boolean, val expected: Kind)
        val cases = listOf(
            Case("DNS", UnknownHostException("navi.example"), true, Kind.UNREACHABLE),
            Case("odmowa", ConnectException("Connection refused"), true, Kind.UNREACHABLE),
            Case("timeout", SocketTimeoutException("timeout"), true, Kind.UNREACHABLE),
            Case("bez sieci", UnknownHostException("navi.example"), false, Kind.OFFLINE),
            Case("timeout bez sieci", SocketTimeoutException(), false, Kind.OFFLINE),
            Case("certyfikat", SSLHandshakeException("PKIX path building failed"), true, Kind.CERTIFICATE),
            Case("certyfikat w przyczynie", IOException("x", CertificateException("expired")), true, Kind.UNREACHABLE),
            Case("brak miejsca", IOException("write failed: ENOSPC (No space left on device)"), true, Kind.DISK_FULL),
            Case("brak miejsca (przyczyna)", RuntimeException("x", IOException("No space left on device")), true, Kind.DISK_FULL),
            Case("http jawny", IOException("Cleartext HTTP traffic to navi.example not permitted"), true, Kind.CLEARTEXT),
            Case("nie JSON", IOException("Expected BEGIN_OBJECT but was STRING at line 1"), true, Kind.NOT_SUBSONIC),
            Case("gson", com.google.gson.JsonSyntaxException("bad"), true, Kind.NOT_SUBSONIC),
            Case("goły IOException", IOException("unexpected end of stream"), true, Kind.UNREACHABLE),
            Case("nieznany", IllegalStateException("boom"), true, Kind.OTHER),
        )
        for (c in cases) {
            assertEquals(c.name, c.expected, kind(Failure(Source.LIST, throwable = c.t, online = c.online)))
        }
    }

    @Test fun causeChainIsWalkedAndCycleSafe() {
        val inner = UnknownHostException("h")
        val outer = RuntimeException("wrap", RuntimeException("wrap2", inner))
        assertEquals(Kind.UNREACHABLE, kind(Failure(Source.CONNECT, throwable = outer)))
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)   // pętla przyczyn nie może zawiesić klasyfikacji
        assertEquals(Kind.OTHER, kind(Failure(Source.LIST, throwable = a)))
    }

    @Test fun nothingKnownIsOther() {
        assertEquals(Kind.OTHER, kind(Failure(Source.LIST)))
    }

    // ── tabela: błędy Media3 ──

    @Test fun playbackErrorCodesMapToKinds() {
        val table = listOf(
            Triple(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, true, Kind.UNREACHABLE),
            Triple(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, false, Kind.OFFLINE),
            Triple(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, true, Kind.UNREACHABLE),
            Triple(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, false, Kind.OFFLINE),
            Triple(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, true, Kind.NOT_FOUND),
            Triple(PlaybackException.ERROR_CODE_IO_NO_PERMISSION, true, Kind.AUTH),
            Triple(PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED, true, Kind.CLEARTEXT),
            Triple(PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE, true, Kind.SERVER_PROBLEM),
            Triple(PlaybackException.ERROR_CODE_DECODING_FAILED, true, Kind.DECODE),
            Triple(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, true, Kind.DECODE),
            Triple(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, true, Kind.DECODE),
            Triple(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, true, Kind.DECODE),
            Triple(PlaybackException.ERROR_CODE_UNSPECIFIED, true, Kind.OTHER),
            Triple(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, true, Kind.OTHER),
        )
        for ((code, online, expected) in table) {
            val f = Failure(Source.PLAYBACK, playbackErrorCode = code, online = online)
            assertEquals("kod $code online=$online", expected, kind(f))
        }
    }

    @Test fun badHttpStatusInPlaybackUsesTheStatus() {
        val f = Failure(Source.PLAYBACK, httpStatus = 401, playbackErrorCode = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        assertEquals(Kind.AUTH, kind(f))
        val g = Failure(Source.PLAYBACK, httpStatus = 404, playbackErrorCode = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        assertEquals(Kind.NOT_FOUND, kind(g))
    }

    // ── akcje i teksty ──

    @Test fun actionsByKindAndSource() {
        assertEquals(Action.SERVER_SETTINGS, PiterfyErrorExplainer.actionFor(Kind.UNREACHABLE, Source.CONNECT))
        assertEquals(Action.RETRY, PiterfyErrorExplainer.actionFor(Kind.UNREACHABLE, Source.LIST))
        assertEquals(Action.RETRY, PiterfyErrorExplainer.actionFor(Kind.OFFLINE, Source.PLAYBACK))
        assertEquals(Action.SIGN_IN, PiterfyErrorExplainer.actionFor(Kind.AUTH, Source.PLAYBACK))
        assertEquals(Action.SIGN_IN, PiterfyErrorExplainer.actionFor(Kind.AUTH, Source.CONNECT))
        assertEquals(Action.FREE_SPACE, PiterfyErrorExplainer.actionFor(Kind.DISK_FULL, Source.DOWNLOAD))
        assertEquals(Action.SERVER_SETTINGS, PiterfyErrorExplainer.actionFor(Kind.CERTIFICATE, Source.CONNECT))
        assertEquals(Action.SERVER_SETTINGS, PiterfyErrorExplainer.actionFor(Kind.NOT_SUBSONIC, Source.CONNECT))
        assertEquals(Action.NONE, PiterfyErrorExplainer.actionFor(Kind.NOT_FOUND, Source.PLAYBACK))
        assertEquals(Action.RETRY, PiterfyErrorExplainer.actionFor(Kind.NOT_FOUND, Source.LIST))
        assertEquals(Action.NONE, PiterfyErrorExplainer.actionFor(Kind.DECODE, Source.PLAYBACK))
        assertEquals(Action.RETRY, PiterfyErrorExplainer.actionFor(Kind.SERVER_PROBLEM, Source.LIST))
        assertEquals(Action.RETRY, PiterfyErrorExplainer.actionFor(Kind.OTHER, Source.DOWNLOAD))
    }

    @Test fun everyKindAndSourceHasTitleHintAndLabeledAction() {
        for (kind in Kind.values()) for (source in Source.values()) {
            val action = PiterfyErrorExplainer.actionFor(kind, source)
            if (action == Action.NONE) assertEquals(0, action.labelRes) else assertNotEquals(0, action.labelRes)
        }
        // wszystkie rodzaje dają niezerowy tytuł i wskazówkę (w testach JVM R to stałe, więc 0 znaczyłoby brak mapowania)
        val failures = listOf(
            Failure(Source.LIST, subsonicCode = 20), Failure(Source.LIST, subsonicCode = 30), Failure(Source.LIST, subsonicCode = 40),
            Failure(Source.LIST, subsonicCode = 50), Failure(Source.LIST, subsonicCode = 70), Failure(Source.LIST, httpStatus = 500),
            Failure(Source.LIST, throwable = UnknownHostException()), Failure(Source.LIST, throwable = UnknownHostException(), online = false),
            Failure(Source.LIST, throwable = SSLHandshakeException("certificate")), Failure(Source.LIST, throwable = IOException("ENOSPC")),
            Failure(Source.LIST, throwable = IOException("Cleartext HTTP traffic")), Failure(Source.LIST, throwable = IOException("Expected BEGIN_OBJECT")),
            Failure(Source.PLAYBACK, playbackErrorCode = PlaybackException.ERROR_CODE_DECODING_FAILED), Failure(Source.LIST),
        )
        val seen = mutableSetOf<Kind>()
        for (f in failures) for (source in Source.values()) {
            val e = PiterfyErrorExplainer.explain(f.copy(source = source))
            seen += e.kind
            assertNotEquals("${e.kind}/$source tytuł", 0, e.titleRes)
            assertNotEquals("${e.kind}/$source wskazówka", 0, e.hintRes)
        }
        assertEquals("tabela musi obejmować wszystkie rodzaje", Kind.values().toSet(), seen)
    }

    @Test fun hintsTellWhatStillWorks() {
        // przy braku sieci w trakcie słuchania i ładowania list: „pobrane nadal grają”
        assertEquals(R.string.piterfy_err_hint_offline_works, PiterfyErrorExplainer.explain(Failure(Source.LIST, throwable = UnknownHostException(), online = false)).hintRes)
        assertEquals(R.string.piterfy_err_hint_offline_works, PiterfyErrorExplainer.explain(Failure(Source.PLAYBACK, playbackErrorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, online = false)).hintRes)
        // przy logowaniu: co sprawdzić
        assertEquals(R.string.piterfy_err_hint_offline_connect, PiterfyErrorExplainer.explain(Failure(Source.CONNECT, throwable = UnknownHostException(), online = false)).hintRes)
        assertEquals(R.string.piterfy_err_hint_auth_connect, PiterfyErrorExplainer.explain(Failure(Source.CONNECT, subsonicCode = 40)).hintRes)
        assertEquals(R.string.piterfy_err_hint_auth_session, PiterfyErrorExplainer.explain(Failure(Source.PLAYBACK, httpStatus = 401)).hintRes)
        // pobieranie wznawia się samo po powrocie sieci
        assertEquals(R.string.piterfy_err_hint_offline_download, PiterfyErrorExplainer.explain(Failure(Source.DOWNLOAD, throwable = UnknownHostException(), online = false)).hintRes)
    }

    @Test fun skippedTrackSaysQueuePlaysOnAndDropsTheAction() {
        val f = Failure(Source.PLAYBACK, playbackErrorCode = PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        val e = PiterfyErrorExplainer.explain(f, skipped = true)
        assertEquals(R.string.piterfy_err_hint_skipped, e.hintRes)
        assertEquals(Action.NONE, e.action)
        assertTrue(e.skipped)
        // „skipped” poza odtwarzaniem nic nie znaczy
        assertFalse(PiterfyErrorExplainer.explain(Failure(Source.LIST, httpStatus = 500), skipped = true).skipped)
    }

    @Test fun technicalCodeIsKeptForTheCuriousButOnlyWhenKnown() {
        assertEquals("Subsonic 40", PiterfyErrorExplainer.explain(Failure(Source.CONNECT, subsonicCode = 40)).code)
        assertEquals("HTTP 503", PiterfyErrorExplainer.explain(Failure(Source.LIST, httpStatus = 503)).code)
        assertNull(PiterfyErrorExplainer.explain(Failure(Source.LIST, throwable = UnknownHostException())).code)
    }

    // ── failureOf ──

    @Test fun failureOfReadsCodesFromApiExceptionAnywhereInTheChain() {
        val wrapped = RuntimeException("w", PiterfyApiException("40 - Wrong username or password", null, 40, null))
        val f = PiterfyErrorExplainer.failureOf(Source.CONNECT, wrapped)
        assertEquals(40, f.subsonicCode)
        assertEquals(Kind.AUTH, kind(f))
        val http = PiterfyErrorExplainer.failureOf(Source.CONNECT, PiterfyApiException("404", 404, null, null))
        assertEquals(Kind.NOT_SUBSONIC, kind(http))
    }

    @Test fun failureOfReadsMedia3HttpStatus() {
        val spec = DataSpec(org.mockito.Mockito.mock(android.net.Uri::class.java))   // Uri.parse nie działa w testach JVM
        val e = HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), spec, ByteArray(0))
        val f = PiterfyErrorExplainer.failureOf(Source.DOWNLOAD, IOException("dl", e))
        assertEquals(403, f.httpStatus)
        assertEquals(Kind.AUTH, kind(f))
    }

    @Test fun failureOfWithoutThrowableIsEmpty() {
        val f = PiterfyErrorExplainer.failureOf(Source.LIST, null, online = false)
        assertNull(f.httpStatus)
        assertNull(f.subsonicCode)
        assertFalse(f.online)
    }

    // ── pominięcie zepsutego utworu ──

    @Test fun skipsOnlyWhenTheTrackIsAtFaultAndThereIsANext() {
        for (k in listOf(Kind.NOT_FOUND, Kind.DECODE, Kind.SERVER_PROBLEM, Kind.OTHER)) {
            assertTrue("$k", PiterfyErrorExplainer.shouldSkipTrack(k, 0, true))
            assertFalse("$k bez następnego", PiterfyErrorExplainer.shouldSkipTrack(k, 0, false))
        }
        // winna sieć albo logowanie: następny utwór padnie tak samo
        for (k in listOf(Kind.OFFLINE, Kind.UNREACHABLE, Kind.AUTH, Kind.CERTIFICATE, Kind.CLEARTEXT, Kind.DISK_FULL, Kind.NO_PERMISSION)) {
            assertFalse("$k", PiterfyErrorExplainer.shouldSkipTrack(k, 0, true))
        }
    }

    @Test fun stopsSkippingAfterThreeInARow() {
        assertTrue(PiterfyErrorExplainer.shouldSkipTrack(Kind.NOT_FOUND, 2, true))
        assertFalse(PiterfyErrorExplainer.shouldSkipTrack(Kind.NOT_FOUND, PiterfyErrorExplainer.MAX_CONSECUTIVE_SKIPS, true))
        assertFalse(PiterfyErrorExplainer.shouldSkipTrack(Kind.NOT_FOUND, 50, true))
    }

    // ── ile komunikatów naraz ──

    private fun notify(lastKey: String?, last: Long, now: Long, kind: Kind, source: Source) =
        PiterfyErrorExplainer.shouldNotify(lastKey, last, now, kind, source)

    @Test fun firstErrorAlwaysShows() {
        assertTrue(notify(null, -1, 1_000, Kind.UNREACHABLE, Source.LIST))
        assertTrue(notify(null, 0, 0, Kind.OFFLINE, Source.PLAYBACK))
    }

    @Test fun sameListErrorIsMutedForFortyFiveSeconds() {
        val key = PiterfyErrorExplainer.keyOf(Kind.UNREACHABLE, Source.LIST)
        assertFalse(notify(key, 1_000, 1_000 + 44_999, Kind.UNREACHABLE, Source.LIST))
        assertTrue(notify(key, 1_000, 1_000 + 45_000, Kind.UNREACHABLE, Source.LIST))
    }

    @Test fun samePlaybackErrorIsMutedForFifteenSeconds() {
        val key = PiterfyErrorExplainer.keyOf(Kind.NOT_FOUND, Source.PLAYBACK)
        assertFalse(notify(key, 0, 14_999, Kind.NOT_FOUND, Source.PLAYBACK))
        assertTrue(notify(key, 0, 15_000, Kind.NOT_FOUND, Source.PLAYBACK))
    }

    @Test fun differentErrorsNeedASixSecondGap() {
        val key = PiterfyErrorExplainer.keyOf(Kind.UNREACHABLE, Source.LIST)
        assertFalse(notify(key, 0, 5_999, Kind.SERVER_PROBLEM, Source.LIST))
        assertTrue(notify(key, 0, 6_000, Kind.SERVER_PROBLEM, Source.LIST))
        // ten sam rodzaj z innego źródła to inny komunikat
        assertTrue(notify(key, 0, 6_000, Kind.UNREACHABLE, Source.PLAYBACK))
    }

    @Test fun connectResultAlwaysShowsAndClockGoingBackDoesNotMute() {
        val key = PiterfyErrorExplainer.keyOf(Kind.AUTH, Source.CONNECT)
        assertTrue(notify(key, 1_000, 1_001, Kind.AUTH, Source.CONNECT))
        val listKey = PiterfyErrorExplainer.keyOf(Kind.UNREACHABLE, Source.LIST)
        assertTrue(notify(listKey, 90_000, 10, Kind.UNREACHABLE, Source.LIST))
    }

    // ── odpowiedzi API ──

    @Test fun subsonicCodeFromFailedResponses() {
        val failed = """{"subsonic-response":{"status":"failed","version":"1.16.1","error":{"code":40,"message":"Wrong username or password"}}}"""
        assertEquals(40, PiterfyErrorExplainer.subsonicCodeFrom(failed))
        assertEquals(70, PiterfyErrorExplainer.subsonicCodeFrom("""{"subsonic-response": {"status" : "failed", "error": {"code" : 70}}}"""))
        assertNull(PiterfyErrorExplainer.subsonicCodeFrom("""{"subsonic-response":{"status":"ok","version":"1.16.1","albumList2":{"album":[]}}}"""))
        assertNull(PiterfyErrorExplainer.subsonicCodeFrom("<html>502 Bad Gateway</html>"))
        assertNull(PiterfyErrorExplainer.subsonicCodeFrom(""))
        assertNull(PiterfyErrorExplainer.subsonicCodeFrom(null))
        // porażka bez kodu nie jest rozpoznawalna
        assertNull(PiterfyErrorExplainer.subsonicCodeFrom("""{"subsonic-response":{"status":"failed"}}"""))
    }

    @Test fun listEndpointsAreTheOnesLoadingScreens() {
        for (name in listOf("getAlbumList2", "getArtists", "getPlaylists", "getPlaylist", "getRandomSongs", "search3", "getStarred2", "getGenres")) {
            assertTrue(name, PiterfyErrorExplainer.isListEndpoint("/rest/$name"))
            assertTrue(name, PiterfyErrorExplainer.isListEndpoint("/navidrome/rest/$name.view"))
        }
        for (name in listOf("ping", "stream", "getCoverArt", "scrobble", "star", "getLyrics", "download", "getOpenSubsonicExtensions", "createPlaylist")) {
            assertFalse(name, PiterfyErrorExplainer.isListEndpoint("/rest/$name"))
        }
        assertFalse(PiterfyErrorExplainer.isListEndpoint(null))
        assertFalse(PiterfyErrorExplainer.isListEndpoint("/"))
    }

    @Test fun http501MeansTheServerLacksTheFeatureNotAFailure() {
        assertTrue(PiterfyErrorExplainer.isNotImplemented(501))
        for (code in listOf(404, 500, 502, 503)) assertFalse("$code", PiterfyErrorExplainer.isNotImplemented(code))
    }
}
