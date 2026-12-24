package com.eddyizm.tempus.service

import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import com.eddyizm.tempus.util.PiterfyAutoLight
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

private typealias Page = LibraryResult<ImmutableList<MediaItem>>

class PiterfyAutoLoaderTest {
    private var time = 0L
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val loader = PiterfyAutoLoader({ time }, timer)

    @After fun stop() { timer.shutdownNow() }

    // LibraryResult.ofItemList sięga po klasy Androida, a pole resultCode jest publiczne i finalne: podstawiamy je przez atrapę
    private fun page(code: Int = LibraryResult.RESULT_SUCCESS): Page = mock<Page>().also {
        LibraryResult::class.java.getField("resultCode").apply { isAccessible = true }.set(it, code)
    }

    private fun done(future: ListenableFuture<Page>): Page = future.get(2, TimeUnit.SECONDS)

    @Test fun freshListIsNotFetchedAgain() {
        val first = page()
        var asked = 0
        repeat(3) { assertSame(first, done(loader.load("k", 100) { asked++; Futures.immediateFuture(first) })) }
        assertEquals(1, asked)
        time = 101
        loader.load("k", 100) { asked++; Futures.immediateFuture(first) }
        assertEquals(2, asked)
    }

    @Test fun changedListIsFetchedAgainAndAnOldAnswerDoesNotComeBack() {
        val slow = SettableFuture.create<Page>()
        loader.load("k", 100) { slow }
        loader.forget("k")
        val fresh = page()
        assertSame(fresh, done(loader.load("k", 100) { Futures.immediateFuture(fresh) }))
        slow.set(page())   // odpowiedź sprzed zmiany
        assertSame(fresh, done(loader.load("k", 100) { throw AssertionError("lista jest świeża") }))
        loader.forget("k")
        val newest = page()
        assertSame(newest, done(loader.load("k", 100) { Futures.immediateFuture(newest) }))
    }

    @Test fun pagesAskedAtOnceShareOneRequest() {
        val pending = SettableFuture.create<Page>()
        var asked = 0
        val a = loader.load("k", 100) { asked++; pending }
        val b = loader.load("k", 100) { asked++; pending }
        val result = page()
        pending.set(result)
        assertSame(result, done(a)); assertSame(result, done(b))
        assertEquals(1, asked)
    }

    @Test fun storedListSavesTheScreenWhenTheNetworkFails() {
        val stored = page()
        done(loader.load("k", 100) { Futures.immediateFuture(stored) })
        time = 1_000
        assertSame(stored, done(loader.load("k", 100) { Futures.immediateFailedFuture(IOException("tunel")) }))
        assertSame(stored, done(loader.load("k", 100) { Futures.immediateFuture(page(-1)) }))
        assertSame(stored, done(loader.load("k", 100) { throw IllegalStateException("brak sesji") }))
    }

    @Test fun tooOldListIsNotShown() {
        done(loader.load("k", 100) { Futures.immediateFuture(page()) })
        time = PiterfyAutoLight.STALE_MS + 1
        val failed = runCatching { done(loader.load("k", 100) { Futures.immediateFailedFuture(IOException("tunel")) }) }.exceptionOrNull()
        assertTrue(failed is ExecutionException && failed.cause is IOException)
    }

    @Test fun errorIsNotRemembered() {
        done(loader.load("k", 100) { Futures.immediateFuture(page(-1)) })
        val good = page()
        assertSame(good, done(loader.load("k", 100) { Futures.immediateFuture(good) }))
    }

    @Test fun waitingDoesNotCancelTheRequest() {
        val pending = SettableFuture.create<Page>()
        loader.load("k", 100) { pending }.cancel(true)
        assertFalse(pending.isCancelled)
        val late = page()
        pending.set(late)
        assertSame(late, done(loader.load("k", 100) { error("powinno wrócić z pamięci") }))
    }
}
