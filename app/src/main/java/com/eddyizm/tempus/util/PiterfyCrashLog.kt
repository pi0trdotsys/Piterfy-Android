package com.eddyizm.tempus.util

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Piterfy: lokalny dziennik awarii. Ostatnie [MAX_ENTRIES] nieobsłużonych wyjątków (czas, wątek, klasa, komunikat, skrócony stos)
 * w jednym małym pliku w `filesDir`. Ten plik niczego nie wysyła; wysyłka za zgodą na własny serwer: [PiterfyCrashReporter].
 *
 * Cała logika jest czysta (tekst, [File]) i działa w testach JVM: maskowanie sekretów ([mask]), budowa wpisu ([fromThrowable]),
 * kodowanie tekstowe bez JSON (jedna linia na wpis, uszkodzone linie są pomijane), rotacja ([add]) i zapis ([append]).
 * Osobno [PiterfyCrashHandler] podpina się pod `Thread.setDefaultUncaughtExceptionHandler` i ZAWSZE przekazuje wyjątek dalej.
 */
object PiterfyCrashLog {
    const val MAX_ENTRIES = 15
    const val MAX_STACK_CHARS = 5_000
    const val MAX_MESSAGE_CHARS = 500
    private const val FILE_NAME = "piterfy_crash_log.txt"
    private const val VERSION_TAG = "v2"
    const val REDACTED = "[redacted]"
    private const val TRIMMED = "\n… (trimmed) …\n"

    /** Jedna awaria. Wszystkie pola są już zamaskowane i obcięte. [version] to wersja aplikacji w chwili awarii (może być pusta). */
    data class Entry(val at: Long, val thread: String, val type: String, val message: String, val stack: String, val version: String = "")

    // ── maskowanie: dziennik jest kopiowany przez człowieka, więc nie może zawierać haseł ani tokenów ──

    private val HEADER = Regex(
        """(?i)\b(authorization|proxy-authorization|cookie|set-cookie|x-api-key|x-auth-token|x-emby-token)\b\s*[:=]\s*[^\r\n]*""",
    )
    // Token po „Bearer/Basic/Digest”: wymagamy cyfry, znaku base64/JWT albo zmiany wielkości liter w słowie, żeby zwykłe „Basic authentication” zostało
    private val SCHEME_TOKEN = Regex("""\b((?i:Bearer|Basic|Digest))\s+(?=[A-Za-z0-9._~+/=\-]*(?:[0-9+/=_.~]|[a-z][A-Z]))[A-Za-z0-9._~+/=\-]{6,}""")
    private val URL_USERINFO = Regex("""(?i)\b([a-z][a-z0-9+.\-]*://)[^\s/@?#"'<>]+@""")
    private val URL_QUERY = Regex("""(?i)(\b[a-z][a-z0-9+.\-]*://[^\s?#"'<>()\[\]]*)\?[^\s"'<>()\[\]]*""")
    private val PARAM = Regex(
        """(?i)(?<![A-Za-z0-9_])(u|t|s|p|salt|token|access_token|refresh_token|id_token|apikey|api_key|api-key|key|password|passwd|pass|pwd|secret|auth|sig|signature)\s*=\s*[^&\s"'<>,;)]*""",
    )
    private val JSON_SECRET = Regex(
        """(?i)"(password|passwd|pass|token|access_token|refresh_token|apikey|api_key|secret|salt|authorization)"\s*:\s*"[^"]*"""",
    )

    /** Usuwa dane wrażliwe z tekstu: nagłówki autoryzacji, tokeny Bearer/Basic, dane logowania i zapytania w adresach URL, parametry `u=`, `t=`, `s=`, `p=`, `token=`, `apiKey=`. */
    @JvmStatic
    fun mask(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        out = HEADER.replace(out) { "${it.groupValues[1]}: $REDACTED" }
        out = SCHEME_TOKEN.replace(out) { "${it.groupValues[1]} $REDACTED" }
        out = JSON_SECRET.replace(out) { "\"${it.groupValues[1]}\":\"$REDACTED\"" }
        out = URL_USERINFO.replace(out) { "${it.groupValues[1]}$REDACTED@" }
        out = URL_QUERY.replace(out) { "${it.groupValues[1]}?$REDACTED" }
        out = PARAM.replace(out) { "${it.groupValues[1]}=$REDACTED" }
        return out
    }

    // ── budowa wpisu ──

    /** Skraca [text] do [max] znaków, zostawiając początek (miejsce awarii) i koniec (przyczyna „Caused by”). */
    @JvmStatic
    fun trim(text: String, max: Int): String {
        if (text.length <= max) return text
        val room = (max - TRIMMED.length).coerceAtLeast(2)
        val head = room * 3 / 5
        return text.substring(0, head) + TRIMMED + text.substring(text.length - (room - head))
    }

    private fun stackOf(t: Throwable): String = try {
        val w = StringWriter()
        PrintWriter(w).use { t.printStackTrace(it) }
        w.toString()
    } catch (_: Throwable) { "" }

    /** Zamienia wyjątek na wpis: zamaskowany i obcięty. Nigdy nie rzuca (własny wyjątek w `getMessage`/stosie nie psuje zapisu). */
    @JvmStatic
    @JvmOverloads
    fun fromThrowable(at: Long, threadName: String?, t: Throwable, version: String = ""): Entry {
        val type = try { t.javaClass.name } catch (_: Throwable) { "?" }
        val message = try { t.message.orEmpty() } catch (_: Throwable) { "" }
        return Entry(
            at = at,
            thread = clean(threadName.orEmpty(), 80),
            type = clean(type, 200),
            message = trim(mask(message), MAX_MESSAGE_CHARS),
            stack = trim(mask(stackOf(t)), MAX_STACK_CHARS),
            version = clean(version, 40),
        )
    }

    private fun clean(text: String, max: Int): String = mask(text).replace('\n', ' ').replace('\r', ' ').take(max)

    // ── rotacja ──

    /** Dokłada [entry] i trzyma najnowsze [max] wpisów (od najnowszego). */
    @JvmStatic
    @JvmOverloads
    fun add(existing: List<Entry>, entry: Entry, max: Int = MAX_ENTRIES): List<Entry> =
        (listOf(entry) + existing).sortedByDescending { it.at }.take(max.coerceAtLeast(1))

    // ── zapis tekstowy: jedna linia „v2|czas|wątek|klasa|komunikat|stos|wersja”, pola z ucieczkami (\\, \n, \r, \p dla „|”) ──

    private fun esc(s: String): String {
        val b = StringBuilder(s.length + 16)
        for (c in s) when (c) {
            '\\' -> b.append("\\\\")
            '\n' -> b.append("\\n")
            '\r' -> b.append("\\r")
            '|' -> b.append("\\p")
            else -> b.append(c)
        }
        return b.toString()
    }

    private fun unesc(s: String): String {
        if (s.indexOf('\\') < 0) return s
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> b.append('\\')
                    'n' -> b.append('\n')
                    'r' -> b.append('\r')
                    'p' -> b.append('|')
                    else -> b.append(s[i + 1])
                }
                i += 2
            } else { b.append(c); i++ }
        }
        return b.toString()
    }

    @JvmStatic
    fun encode(entries: List<Entry>): String =
        entries.joinToString("\n") { listOf(VERSION_TAG, it.at.toString(), esc(it.thread), esc(it.type), esc(it.message), esc(it.stack), esc(it.version)).joinToString("|") }

    /** Uszkodzone i nieznane linie są pomijane: dziennik to tylko diagnostyka i nie może wywrócić ani okna, ani zapisu. */
    @JvmStatic
    fun decode(text: String?): List<Entry> = text.orEmpty().lineSequence().mapNotNull { line ->
        val p = line.split('|')
        val at = p.getOrNull(1)?.toLongOrNull()
        if (p.size == 7 && p[0] == VERSION_TAG && at != null) Entry(at, unesc(p[2]), unesc(p[3]), unesc(p[4]), unesc(p[5]), unesc(p[6])) else null
    }.toList()

    // ── plik ──

    @JvmStatic
    fun file(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    /** Czyta dziennik; brak pliku albo błąd odczytu to pusta lista. */
    @JvmStatic
    fun load(file: File): List<Entry> = try {
        if (file.isFile) decode(file.readText(Charsets.UTF_8)) else emptyList()
    } catch (_: Exception) { emptyList() }

    /** Dokłada wpis i zapisuje cały dziennik przez plik tymczasowy (rename), żeby przerwany zapis nie zostawił uciętego pliku. */
    @JvmStatic
    @JvmOverloads
    fun append(file: File, entry: Entry, max: Int = MAX_ENTRIES) = write(file, add(load(file), entry, max))

    @JvmStatic
    fun write(file: File, entries: List<Entry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(encode(entries), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {   // niektóre systemy plików nie nadpisują przez rename
            file.writeText(encode(entries), Charsets.UTF_8)
            tmp.delete()
        }
    }

    @JvmStatic
    fun clear(file: File) { try { file.delete(); File(file.path + ".tmp").delete() } catch (_: Exception) { /* nic do zrobienia */ } }

    // ── tekst do okna i schowka ──

    /** „2026-12-16 17:38:12 +0100”. Strefa podana wprost, żeby testy nie zależały od telefonu. */
    @JvmStatic
    @JvmOverloads
    fun formatTime(at: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).apply { timeZone = zone }.format(Date(at))

    /** Pełny tekst jednej awarii (do schowka). */
    @JvmStatic
    @JvmOverloads
    fun format(entry: Entry, zone: TimeZone = TimeZone.getDefault()): String = buildString {
        append(formatTime(entry.at, zone)).append(" · ").append(entry.thread)
        if (entry.version.isNotEmpty()) append(" · ").append(entry.version)
        append('\n').append(entry.stack.ifBlank { entry.type + if (entry.message.isEmpty()) "" else ": " + entry.message }.trimEnd())
    }

    /** Cały dziennik jako jeden tekst do schowka; [header] (np. wersja aplikacji i telefonu) idzie na górę. */
    @JvmStatic
    @JvmOverloads
    fun formatAll(entries: List<Entry>, header: String = "", zone: TimeZone = TimeZone.getDefault()): String =
        (listOfNotNull(header.takeIf { it.isNotBlank() }) + entries.map { format(it, zone) }).joinToString("\n\n")

    /** Krótka nazwa klasy do listy w oknie: `NullPointerException` zamiast `java.lang.NullPointerException`. */
    @JvmStatic
    fun shortType(type: String): String = type.substringAfterLast('.').substringAfterLast('$').ifEmpty { type }

    /** Zapisuje awarię; błąd zapisu jest połykany (wołane z handlera, który nie może ukryć oryginalnego wyjątku). */
    internal fun record(file: File, at: Long, threadName: String?, t: Throwable, version: String) {
        append(file, fromThrowable(at, threadName, t, version))
    }

    /** Podpina dziennik pod nieobsłużone wyjątki. Wołać RAZ po konfiguracji CustomActivityOnCrash, żeby zawinąć jego handler. Bez I/O. */
    @JvmStatic
    @JvmOverloads
    fun install(context: Context, version: String = "") {
        val app = context.applicationContext
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current is PiterfyCrashHandler) return   // podwójna instalacja nie zawija handlera w siebie samego
        Thread.setDefaultUncaughtExceptionHandler(PiterfyCrashHandler(current, { file(app) }, version = version))
    }
}

/**
 * Handler nieobsłużonych wyjątków: zapisuje wpis SYNCHRONICZNIE (proces zaraz umrze) i zawsze oddaje wyjątek poprzedniemu handlerowi
 * (u nas: CustomActivityOnCrash, a za nim domyślny handler Androida), więc ekran awarii, logcat i zachowanie systemu zostają bez zmian.
 * Własny błąd zapisu jest połykany i nie zastępuje oryginalnego wyjątku; zapis ma limit czasu na zajęcie blokady, żeby zawieszony dysk
 * w jednym wątku nie zatrzymał umierania procesu w drugim.
 */
class PiterfyCrashHandler(
    private val previous: Thread.UncaughtExceptionHandler?,
    private val fileProvider: () -> File?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val version: String = "",
    private val lockWaitMs: Long = 800,
) : Thread.UncaughtExceptionHandler {
    private val lock = ReentrantLock()
    private val inside = ThreadLocal<Boolean>()

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        if (inside.get() != true) {   // wyjątek w samym handlerze (ten sam wątek) nie wchodzi w rekurencję
            inside.set(true)
            try {
                if (lock.tryLock(lockWaitMs, TimeUnit.MILLISECONDS)) {
                    try {
                        val file = fileProvider()
                        if (file != null) PiterfyCrashLog.record(file, clock(), thread.name, throwable, version)
                    } finally { lock.unlock() }
                }
            } catch (_: Throwable) {
                // dziennik nigdy nie maskuje prawdziwej awarii (także OutOfMemoryError przy budowie wpisu)
            } finally {
                inside.set(false)
            }
        }
        val next = previous
        if (next != null) next.uncaughtException(thread, throwable)
        else thread.threadGroup?.uncaughtException(thread, throwable)
    }
}
