package com.eddyizm.tempus.subsonic

import com.eddyizm.tempus.util.PiterfyEndpointSupport
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.IOException

class PiterfyEndpointSupportInterceptorTest {
    private val memory = PiterfyEndpointSupport({ 1_000L })
    private val interceptor = PiterfyEndpointSupportInterceptor { memory }

    /** Łańcuch, który liczy, ile razy „poszło w sieć”, i odpowiada kolejnymi kodami z [codes] (albo rzuca wyjątek). */
    private class Network(private vararg val codes: Int, private val fail: IOException? = null) {
        var calls = 0
        fun chain(url: String): Interceptor.Chain {
            val request = Request.Builder().url(url).build()
            val chain = mock<Interceptor.Chain>()
            whenever(chain.request()).thenReturn(request)
            whenever(chain.proceed(any())).thenAnswer {
                val code = codes[minOf(calls, codes.size - 1)]
                calls++
                if (fail != null) throw fail
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("m")
                    .body("{}".toResponseBody("application/json".toMediaType())).build()
            }
            return chain
        }
    }

    private val podcasts = "https://piterfy.example/rest/getNewestPodcasts?c=Tempus&count=20"

    @Test
    fun secondCallAfterA501DoesNotTouchTheNetwork() {
        val net = Network(501)
        val first = interceptor.intercept(net.chain(podcasts))
        assertEquals(501, first.code)
        assertEquals(1, net.calls)

        val second = interceptor.intercept(net.chain("https://piterfy.example/rest/getNewestPodcasts?c=Tempus&count=60"))
        assertEquals("nadal 501, więc ekrany zachowują się jak dotąd", 501, second.code)
        assertFalse(second.isSuccessful)
        assertEquals("remembered", 1, net.calls)
        assertEquals("hit", second.header("X-Piterfy-Endpoint-Memory"))
        assertEquals("", second.body!!.string())
    }

    @Test
    fun otherEndpointsAndServersStillGoToTheNetwork() {
        val net = Network(501, 200, 200)
        interceptor.intercept(net.chain(podcasts))
        assertEquals(200, interceptor.intercept(net.chain("https://piterfy.example/rest/getAlbumList2?type=newest")).code)
        assertEquals(200, interceptor.intercept(net.chain("https://another.example/rest/getNewestPodcasts?count=20")).code)
        assertEquals(3, net.calls)
    }

    @Test
    fun serverErrorsDoNotMakeTheEndpointUnsupported() {
        val net = Network(500, 502, 503, 504, 200)
        repeat(5) { interceptor.intercept(net.chain(podcasts)) }
        assertEquals("każde wywołanie poszło w sieć", 5, net.calls)
    }

    @Test
    fun networkExceptionsPropagateAndRememberNothing() {
        val failing = Network(200, fail = IOException("timeout"))
        try {
            interceptor.intercept(failing.chain(podcasts))
            fail("wyjątek sieci ma dojść do wywołującego")
        } catch (e: IOException) {
            assertEquals("timeout", e.message)
        }
        val ok = Network(200)
        assertEquals(200, interceptor.intercept(ok.chain(podcasts)).code)
        assertEquals(1, ok.calls)
    }

    @Test
    fun aRemembered404OnAListEndpointIsAlsoShortCircuited() {
        val net = Network(404)
        interceptor.intercept(net.chain("https://piterfy.example/rest/getPodcasts?includeEpisodes=false"))
        val second = interceptor.intercept(net.chain("https://piterfy.example/rest/getPodcasts?includeEpisodes=false"))
        assertEquals(501, second.code)
        assertEquals(1, net.calls)
    }

    @Test
    fun a404ForAnObjectLookupIsNotRemembered() {
        val net = Network(404)
        repeat(2) { interceptor.intercept(net.chain("https://piterfy.example/rest/getAlbum?id=gone")) }
        assertEquals(2, net.calls)
    }

    @Test
    fun nonSubsonicRequestsPassStraightThrough() {
        val net = Network(501)
        repeat(2) { interceptor.intercept(net.chain("https://piterfy.example/piterfy-api/radar")) }
        assertEquals(2, net.calls)
        assertTrue(memory.isUnsupported("https://piterfy.example:443/rest", "radar").not())
    }

    @Test
    fun aFailingMemoryNeverBreaksARequest() {
        val net = Network(200)
        val broken = PiterfyEndpointSupportInterceptor { throw IllegalStateException("prefs") }
        assertEquals(200, broken.intercept(net.chain(podcasts)).code)
        assertEquals(1, net.calls)
    }
}
