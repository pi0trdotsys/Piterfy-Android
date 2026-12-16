package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyCrashLog.Entry
import java.io.File
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito

class PiterfyCrashLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun entry(at: Long, type: String = "java.lang.IllegalStateException", message: String = "boom", stack: String = "java.lang.IllegalStateException: boom\n\tat A.b(A.kt:1)") =
        Entry(at, "main", type, message, stack, "4.29.0-piterfy.55")

    // ── maskowanie ──

    @Test fun masksSubsonicQueryOfAFullUrl() {
        val out = PiterfyCrashLog.mask("GET https://music.example.com/rest/ping?u=anna&t=0123abcd&s=salt&v=1.16.1&c=Tempus failed")
        assertEquals("GET https://music.example.com/rest/ping?[redacted] failed", out)
    }

    @Test fun masksAnyUrlQueryAndKeepsHostAndPath() {
        assertEquals("http://10.0.0.5:4533/rest/stream?[redacted]", PiterfyCrashLog.mask("http://10.0.0.5:4533/rest/stream?id=1&u=x&t=y"))
        assertEquals("(https://a.b/c?[redacted])", PiterfyCrashLog.mask("(https://a.b/c?k=v)"))
        assertEquals("\"https://a.b/c?[redacted]\"", PiterfyCrashLog.mask("\"https://a.b/c?token=abc&x=1\""))
    }

    @Test fun keepsUrlsWithoutQuery() {
        assertEquals("Unable to resolve https://music.example.com/rest/ping", PiterfyCrashLog.mask("Unable to resolve https://music.example.com/rest/ping"))
    }

    @Test fun masksCredentialsInsideTheUrlAuthority() {
        assertEquals("https://[redacted]@host.example/path", PiterfyCrashLog.mask("https://anna:s3cret@host.example/path"))
    }

    @Test fun masksStandaloneSubsonicAndTokenParameters() {
        val out = PiterfyCrashLog.mask("params u=anna&t=0123abcd&s=salt p=enc:6869 token=abc123 apiKey=KEY1 api_key=KEY2 password=hunter2 secret=zzz")
        for (secret in listOf("anna", "0123abcd", "salt", "enc:6869", "abc123", "KEY1", "KEY2", "hunter2", "zzz")) assertFalse("wyciekło: $secret", out.contains(secret))
        assertTrue(out.contains("u=[redacted]") && out.contains("t=[redacted]") && out.contains("s=[redacted]") && out.contains("p=[redacted]"))
    }

    @Test fun parameterNamesAreMatchedCaseInsensitivelyAndWithSpaces() {
        val out = PiterfyCrashLog.mask("APIKEY=AAA Token = BBB PASSWORD=CCC")
        assertFalse(out.contains("AAA") || out.contains("BBB") || out.contains("CCC"))
    }

    @Test fun doesNotMangleWordsThatMerelyEndWithAParameterLetter() {
        val text = "ids=1 maps=2 path=/x at=3 mist=4"
        assertEquals(text, PiterfyCrashLog.mask(text))
    }

    @Test fun masksAuthorizationHeadersAndCookies() {
        assertEquals("Authorization: [redacted]", PiterfyCrashLog.mask("Authorization: Basic dXNlcjpwYXNz"))
        assertEquals("authorization: [redacted]", PiterfyCrashLog.mask("authorization=Bearer abc.def.ghi"))
        assertEquals("Cookie: [redacted]", PiterfyCrashLog.mask("Cookie: session=abc; theme=dark"))
        assertEquals("Set-Cookie: [redacted]", PiterfyCrashLog.mask("Set-Cookie: id=1; Path=/"))
        assertEquals("X-Api-Key: [redacted]", PiterfyCrashLog.mask("X-Api-Key: 12345"))
        assertEquals("Proxy-Authorization: [redacted]", PiterfyCrashLog.mask("Proxy-Authorization: Basic QQ==="))
    }

    @Test fun headerMaskingStopsAtTheEndOfTheLine() {
        assertEquals("Authorization: [redacted]\nnext line", PiterfyCrashLog.mask("Authorization: Bearer xyz123456\nnext line"))
    }

    @Test fun masksBearerAndBasicTokensAnywhere() {
        val out = PiterfyCrashLog.mask("request failed with Bearer eyJhbGciOi.JIUzI1NiJ9.sig and Basic dXNlcjpwYXNz")
        assertFalse(out.contains("eyJhbGciOi") || out.contains("dXNlcjpwYXNz"))
        assertTrue(out.contains("Bearer [redacted]") && out.contains("Basic [redacted]"))
    }

    @Test fun doesNotEatOrdinaryWordsAfterBasicOrBearer() {
        val text = "Basic authentication failed; Bearer realm missing; basic functionality"
        assertEquals(text, PiterfyCrashLog.mask(text))
    }

    @Test fun masksSecretsInJson() {
        val out = PiterfyCrashLog.mask("""{"user":"anna","password":"hunter2","token":"abc","apiKey":"K","note":"ok"}""")
        assertFalse(out.contains("hunter2") || out.contains("\"abc\"") || out.contains("\"K\""))
        assertTrue(out.contains("\"user\":\"anna\"") && out.contains("\"note\":\"ok\""))
    }

    @Test fun leavesHarmlessTextAndEmptyInputAlone() {
        assertEquals("", PiterfyCrashLog.mask(""))
        val text = "java.lang.NullPointerException: Attempt to invoke virtual method on a null object reference\n\tat com.eddyizm.tempus.A.b(A.kt:12)"
        assertEquals(text, PiterfyCrashLog.mask(text))
    }

    // ── obcinanie ──

    @Test fun trimKeepsShortTextUntouched() {
        assertEquals("abc", PiterfyCrashLog.trim("abc", 10))
        assertEquals("x".repeat(100), PiterfyCrashLog.trim("x".repeat(100), 100))
    }

    @Test fun trimKeepsBothTheStartAndTheCauseAtTheEnd() {
        val text = "START" + "m".repeat(20_000) + "CAUSE_AT_THE_END"
        val out = PiterfyCrashLog.trim(text, 1_000)
        assertTrue("za długi: ${out.length}", out.length <= 1_000)
        assertTrue(out.startsWith("START") && out.endsWith("CAUSE_AT_THE_END") && out.contains("trimmed"))
    }

    @Test fun trimNeverFailsForTinyLimits() {
        for (max in 0..20) assertNotNull(PiterfyCrashLog.trim("y".repeat(500), max))
    }

    // ── wpis z wyjątku ──

    @Test fun entryFromThrowableIsMaskedAndBounded() {
        val t = IllegalStateException("GET https://h.example/rest/ping?u=anna&t=tok&s=salt returned 500", RuntimeException("Authorization: Bearer abcdef123456"))
        val e = PiterfyCrashLog.fromThrowable(1_000L, "OkHttp Dispatcher", t, "4.29.0")
        assertEquals("java.lang.IllegalStateException", e.type)
        assertEquals("OkHttp Dispatcher", e.thread)
        assertEquals("4.29.0", e.version)
        for (part in listOf(e.message, e.stack)) {
            assertFalse("wyciekło: $part", part.contains("anna") || part.contains("tok&") || part.contains("abcdef123456"))
        }
        assertTrue(e.stack.contains("Caused by"))
        assertTrue(e.stack.length <= PiterfyCrashLog.MAX_STACK_CHARS)
        assertTrue(e.message.length <= PiterfyCrashLog.MAX_MESSAGE_CHARS)
    }

    @Test fun deepStackIsCutButTheRootCauseSurvives() {
        var cause: Throwable = IllegalArgumentException("ROOT_CAUSE_MARKER")
        repeat(30) { cause = RuntimeException("wrapper $it", cause) }
        val e = PiterfyCrashLog.fromThrowable(1L, "main", cause)
        assertTrue(e.stack.length <= PiterfyCrashLog.MAX_STACK_CHARS)
        assertTrue(e.stack.contains("ROOT_CAUSE_MARKER"))
    }

    @Test fun veryLongMessageIsTrimmed() {
        val e = PiterfyCrashLog.fromThrowable(1L, "main", RuntimeException("q".repeat(50_000)))
        assertTrue(e.message.length <= PiterfyCrashLog.MAX_MESSAGE_CHARS)
    }

    @Test fun hostileThrowableCannotBreakEntryCreation() {
        val hostile = object : RuntimeException() {
            override val message: String get() = throw IllegalStateException("getMessage exploded")
            override fun printStackTrace(s: java.io.PrintWriter) { throw IllegalStateException("printStackTrace exploded") }
        }
        val e = PiterfyCrashLog.fromThrowable(5L, null, hostile)
        assertEquals("", e.message)
        assertEquals("", e.thread)
        assertEquals("", e.stack)
    }

    @Test fun threadAndTypeAreSingleLineAndMasked() {
        val e = PiterfyCrashLog.fromThrowable(1L, "pool\nthread u=anna", RuntimeException("x"))
        assertFalse(e.thread.contains('\n') || e.thread.contains("anna"))
    }

    // ── kodowanie ──

    @Test fun roundTripKeepsNewlinesPipesBackslashesAndUnicode() {
        val original = listOf(
            Entry(2_000L, "main", "a.B\$C", "msg | with pipe\nand newline \\ backslash", "line1\r\nline2 | x \\n literal\n\tat Zażółć.gęślą(Jaźń.kt:3)", "v1"),
            Entry(1_000L, "", "T", "", "", ""),
        )
        assertEquals(original, PiterfyCrashLog.decode(PiterfyCrashLog.encode(original)))
    }

    @Test fun encodedEntryIsExactlyOneLine() {
        val text = PiterfyCrashLog.encode(listOf(entry(1L, message = "a\nb\rc|d")))
        assertEquals(1, text.lines().size)
    }

    @Test fun decodeSkipsCorruptedAndForeignLines() {
        val good = PiterfyCrashLog.encode(listOf(entry(7L)))
        val text = listOf("", "garbage", "v2|abc|t|T|m|s|v", "v1|5|t|T|m|s|v", "v2|5|t|T|m|s", "v2|5|t|T|m|s|v|extra", good, "   ").joinToString("\n")
        val decoded = PiterfyCrashLog.decode(text)
        assertEquals(1, decoded.size)
        assertEquals(7L, decoded[0].at)
    }

    @Test fun decodeOfNullAndEmptyIsEmpty() {
        assertTrue(PiterfyCrashLog.decode(null).isEmpty())
        assertTrue(PiterfyCrashLog.decode("").isEmpty())
    }

    @Test fun truncatedLastLineDoesNotHideEarlierEntries() {
        val text = PiterfyCrashLog.encode(listOf(entry(3L), entry(2L))) + "\nv2|1|thr"
        assertEquals(listOf(3L, 2L), PiterfyCrashLog.decode(text).map { it.at })
    }

    // ── rotacja ──

    @Test fun addKeepsOnlyTheNewestEntriesNewestFirst() {
        var list = emptyList<Entry>()
        for (i in 1L..40L) list = PiterfyCrashLog.add(list, entry(i * 1000))
        assertEquals(PiterfyCrashLog.MAX_ENTRIES, list.size)
        assertEquals(40_000L, list.first().at)
        assertEquals((40 - PiterfyCrashLog.MAX_ENTRIES + 1) * 1000L, list.last().at)
        assertEquals(list.sortedByDescending { it.at }, list)
    }

    @Test fun addPlacesAnOutOfOrderEntryByTime() {
        val list = PiterfyCrashLog.add(listOf(entry(5_000), entry(1_000)), entry(3_000))
        assertEquals(listOf(5_000L, 3_000L, 1_000L), list.map { it.at })
    }

    @Test fun addWithMaxBelowOneStillKeepsTheNewest() {
        assertEquals(listOf(9L), PiterfyCrashLog.add(listOf(entry(1)), entry(9), 0).map { it.at })
    }

    // ── plik ──

    @Test fun appendAndLoadRoundTripThroughAFile() {
        val file = File(tmp.root, "sub/crash.txt")
        PiterfyCrashLog.append(file, entry(1_000L))
        PiterfyCrashLog.append(file, entry(2_000L, message = "second"))
        val loaded = PiterfyCrashLog.load(file)
        assertEquals(listOf(2_000L, 1_000L), loaded.map { it.at })
        assertEquals("second", loaded.first().message)
        assertFalse(File(file.path + ".tmp").exists())
    }

    @Test fun fileNeverGrowsPastTheEntryLimit() {
        val file = File(tmp.root, "crash.txt")
        for (i in 1L..50L) PiterfyCrashLog.append(file, entry(i, stack = "s".repeat(PiterfyCrashLog.MAX_STACK_CHARS)))
        assertEquals(PiterfyCrashLog.MAX_ENTRIES, PiterfyCrashLog.load(file).size)
        assertTrue("plik za duży: ${file.length()}", file.length() < 200_000)
    }

    @Test fun loadOfMissingOrUnreadableFileIsEmpty() {
        assertTrue(PiterfyCrashLog.load(File(tmp.root, "missing.txt")).isEmpty())
        assertTrue(PiterfyCrashLog.load(tmp.root).isEmpty())   // katalog zamiast pliku
    }

    @Test fun clearRemovesTheFileAndIsSafeTwice() {
        val file = File(tmp.root, "crash.txt")
        PiterfyCrashLog.append(file, entry(1L))
        PiterfyCrashLog.clear(file)
        assertFalse(file.exists())
        PiterfyCrashLog.clear(file)
        assertTrue(PiterfyCrashLog.load(file).isEmpty())
    }

    @Test fun writeRestoresEntriesForUndo() {
        val file = File(tmp.root, "crash.txt")
        val entries = listOf(entry(2L), entry(1L))
        PiterfyCrashLog.write(file, entries)
        PiterfyCrashLog.clear(file)
        PiterfyCrashLog.write(file, entries)
        assertEquals(entries, PiterfyCrashLog.load(file))
    }

    // ── tekst do okna i schowka ──

    @Test fun formatsTimeInTheGivenZone() {
        assertEquals("1970-01-01 01:00:00 +0100", PiterfyCrashLog.formatTime(0L, TimeZone.getTimeZone("GMT+1")))
    }

    @Test fun formatAllHasHeaderAndEveryEntryWithItsStack() {
        val zone = TimeZone.getTimeZone("UTC")
        val text = PiterfyCrashLog.formatAll(listOf(entry(1_000L), entry(0L, stack = "")), "Piterfy test header", zone)
        assertTrue(text.startsWith("Piterfy test header\n\n"))
        assertTrue(text.contains("1970-01-01 00:00:01 +0000 · main · 4.29.0-piterfy.55\njava.lang.IllegalStateException: boom\n\tat A.b(A.kt:1)"))
        assertTrue(text.contains("java.lang.IllegalStateException: boom"))   // wpis bez stosu: klasa i komunikat
        assertFalse(PiterfyCrashLog.formatAll(listOf(entry(1L)), "", zone).startsWith("\n"))
    }

    @Test fun shortTypeDropsPackageAndOuterClass() {
        assertEquals("NullPointerException", PiterfyCrashLog.shortType("java.lang.NullPointerException"))
        assertEquals("Inner", PiterfyCrashLog.shortType("a.b.Outer\$Inner"))
        assertEquals("Plain", PiterfyCrashLog.shortType("Plain"))
    }

    // ── handler ──

    private class Recorder : Thread.UncaughtExceptionHandler {
        var thread: Thread? = null
        var error: Throwable? = null
        var calls = 0
        override fun uncaughtException(t: Thread, e: Throwable) { thread = t; error = e; calls++ }
    }

    @Test fun handlerRecordsTheCrashAndPassesTheSameExceptionOn() {
        val file = File(tmp.root, "crash.txt")
        val previous = Recorder()
        val handler = PiterfyCrashHandler(previous, { file }, clock = { 12_345L }, version = "4.29.0")
        val boom = IllegalStateException("boom u=anna")
        val worker = Thread("worker-1")
        handler.uncaughtException(worker, boom)
        assertEquals(1, previous.calls)
        assertSame(boom, previous.error)
        assertSame(worker, previous.thread)
        val saved = PiterfyCrashLog.load(file).single()
        assertEquals(12_345L, saved.at)
        assertEquals("worker-1", saved.thread)
        assertEquals("java.lang.IllegalStateException", saved.type)
        assertEquals("4.29.0", saved.version)
        assertFalse(saved.message.contains("anna"))
    }

    @Test fun handlerStillPassesOnWhenTheFileProviderThrows() {
        val previous = Recorder()
        val boom = RuntimeException("boom")
        PiterfyCrashHandler(previous, { throw IllegalStateException("filesDir exploded") }).uncaughtException(Thread.currentThread(), boom)
        assertEquals(1, previous.calls)
        assertSame(boom, previous.error)
    }

    @Test fun handlerStillPassesOnWhenTheFileCannotBeWritten() {
        val blocker = tmp.newFile("blocker")           // zwykły plik tam, gdzie powinien być katalog
        val previous = Recorder()
        val boom = RuntimeException("boom")
        PiterfyCrashHandler(previous, { File(blocker, "crash.txt") }).uncaughtException(Thread.currentThread(), boom)
        assertEquals(1, previous.calls)
        assertSame(boom, previous.error)
    }

    @Test fun handlerStillPassesOnWhenTheProviderReturnsNothing() {
        val previous = Recorder()
        PiterfyCrashHandler(previous, { null }).uncaughtException(Thread.currentThread(), RuntimeException("x"))
        assertEquals(1, previous.calls)
    }

    @Test fun handlerSurvivesAnErrorThrownWhileBuildingTheEntry() {
        val file = File(tmp.root, "crash.txt")
        val previous = Recorder()
        val handler = PiterfyCrashHandler(previous, { file }, clock = { throw OutOfMemoryError("no memory for the entry") })
        val boom = RuntimeException("boom")
        handler.uncaughtException(Thread.currentThread(), boom)
        assertSame(boom, previous.error)
        assertFalse(file.exists())
    }

    @Test fun anExceptionInThePreviousHandlerIsNotSwallowedOrReplacedByTheLogger() {
        val failure = IllegalStateException("previous handler failed")
        val previous = Thread.UncaughtExceptionHandler { _, _ -> throw failure }
        val handler = PiterfyCrashHandler(previous, { File(tmp.root, "crash.txt") })
        try {
            handler.uncaughtException(Thread.currentThread(), RuntimeException("original"))
            throw AssertionError("wyjątek poprzedniego handlera miał nie zostać połknięty")
        } catch (e: IllegalStateException) {
            assertSame(failure, e)
        }
    }

    @Test fun twoCrashesOnTwoThreadsAreBothRecorded() {
        val file = File(tmp.root, "crash.txt")
        val previous = Recorder()
        var now = 1L
        val handler = PiterfyCrashHandler(previous, { file }, clock = { now++ })
        handler.uncaughtException(Thread("a"), RuntimeException("one"))
        handler.uncaughtException(Thread("b"), RuntimeException("two"))
        assertEquals(listOf("b", "a"), PiterfyCrashLog.load(file).map { it.thread })
        assertEquals(2, previous.calls)
    }

    @Test fun installWrapsThePreviousHandlerOnceAndRestoresCleanly() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        val previous = Recorder()
        try {
            Thread.setDefaultUncaughtExceptionHandler(previous)
            val context = Mockito.mock(android.content.Context::class.java)
            Mockito.`when`(context.applicationContext).thenReturn(context)
            Mockito.`when`(context.filesDir).thenReturn(tmp.root)
            PiterfyCrashLog.install(context, "4.29.0")
            val first = Thread.getDefaultUncaughtExceptionHandler()
            assertTrue(first is PiterfyCrashHandler)
            PiterfyCrashLog.install(context, "4.29.0")
            assertSame("podwójna instalacja nie może zawijać handlera w siebie", first, Thread.getDefaultUncaughtExceptionHandler())
            val boom = RuntimeException("boom")
            first!!.uncaughtException(Thread.currentThread(), boom)
            assertSame(boom, previous.error)
            val saved = PiterfyCrashLog.load(File(tmp.root, "piterfy_crash_log.txt")).single()   // plik wskazany dopiero w chwili awarii
            assertEquals("4.29.0", saved.version)
            assertEquals("java.lang.RuntimeException", saved.type)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }
}
