package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.Executors

/**
 * Piterfy: klient trybu nauki — tłumaczenie słowa, lista słówek do powtórek i ich zmiany (`/piterfy-api/lang/lookup`,
 * `/piterfy-api/vocab`; protokół: [PiterfyLangModel]). Logowanie, tylko HTTPS i brak przekierowań dzielimy z [PiterfyRadarClient], tak jak
 * [PiterfyTranscriptClient]. Wyniki wracają na głównym wątku, tylko dla konta, które pytało, i tylko jeśli prośba nie została anulowana.
 * Zapamiętujemy w pamięci tłumaczenia słów (żeby ponowne dotknięcie nie pytało serwera) i ostatnią listę słówek (żeby podpowiedź słowa
 * od razu wiedziała, że słówko już jest, a licznik „Do powtórki” nie czekał na sieć).
 */
object PiterfyLangClient {
    private const val LOOKUP_MEMORY = 200

    private val json = "application/json; charset=utf-8".toMediaType()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val lookups = object : LinkedHashMap<String, PiterfyLangModel.LookupResult.Ready>(LOOKUP_MEMORY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PiterfyLangModel.LookupResult.Ready>?) = size > LOOKUP_MEMORY
    }

    @Volatile private var vocabCache: PiterfyLangModel.Vocab? = null
    @Volatile private var vocabAccount: String? = null
    @Volatile private var vocabAt = 0L

    /** Ostatnia znana lista słówek tego konta (z pamięci, bez sieci) albo null. */
    @JvmStatic
    fun cachedVocab(): PiterfyLangModel.Vocab? = vocabCache?.takeIf { vocabAccount == PiterfyLibrary.account() }

    /** Liczba kartek do powtórki z pamięci (0, gdy listy jeszcze nie znamy). */
    @JvmStatic
    fun cachedDue(): Int = cachedVocab()?.let { PiterfyLangModel.dueCount(it, System.currentTimeMillis()) } ?: 0

    /** Czy lista słówek jest świeża (pobrana w ciągu [maxAgeMs]). */
    @JvmStatic
    fun vocabFresh(maxAgeMs: Long): Boolean = cachedVocab() != null && System.currentTimeMillis() - vocabAt < maxAgeMs

    private fun lookupKey(word: String, from: String) = "${PiterfyLibrary.account()}|${from.lowercase()}|${PiterfyLearnWords.key(word)}"

    @JvmStatic
    fun cachedLookup(word: String, from: String): PiterfyLangModel.LookupResult.Ready? = synchronized(lookups) { lookups[lookupKey(word, from)] }

    /** Wołane przy wylogowaniu / zmianie konta, gdyby ktoś chciał wyczyścić pamięć (zapytania i tak sprawdzają konto). */
    @JvmStatic
    fun forget() {
        synchronized(lookups) { lookups.clear() }
        vocabCache = null; vocabAccount = null; vocabAt = 0L
    }

    private fun rememberVocab(vocab: PiterfyLangModel.Vocab, account: String) {
        vocabCache = vocab; vocabAccount = account; vocabAt = System.currentTimeMillis()
    }

    /** Wspólne wołanie serwera: buduje zapytanie, odczytuje odpowiedź na wątku tła, a wynik [parse] oddaje [done] na głównym. */
    private fun <T> run(
        request: PiterfyTranscriptClient.Request,
        unavailable: T,
        failed: (Throwable) -> T,
        build: (okhttp3.Request.Builder, String) -> okhttp3.Request.Builder,
        parse: (Int, String?) -> T,
        done: (T) -> Unit,
        remember: (T, String) -> Unit = { _, _ -> },
    ): PiterfyTranscriptClient.Request {
        val identity = PiterfyLibrary.account()
        val origin = PiterfyRadarClient.origin()
        if (origin == null) { done(unavailable); return request }
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        io.execute {
            if (request.cancelled) return@execute
            val result: T = try {
                val (code, body) = PiterfyRadarClient.call(origin, identity, user, password) { builder -> build(builder, origin) }
                parse(code, body)
            } catch (e: Exception) { failed(e) }
            remember(result, identity)
            main.post { if (!request.cancelled && PiterfyLibrary.account() == identity) done(result) }
        }
        return request
    }

    /** Tłumaczenie słowa [word] (z kontekstem [sentence]) z języka [from] na polski. */
    @JvmStatic
    fun lookup(word: String, sentence: String, from: String, done: (PiterfyLangModel.LookupResult) -> Unit): PiterfyTranscriptClient.Request {
        val request = PiterfyTranscriptClient.Request()
        val clean = PiterfyLearnWords.clean(word)
        if (clean.isEmpty()) { done(PiterfyLangModel.LookupResult.Unavailable); return request }
        cachedLookup(clean, from)?.let { done(it); return request }
        return run(
            request, PiterfyLangModel.LookupResult.Unavailable, { PiterfyLangModel.LookupResult.Failed(null, it) },
            build = { builder, origin ->
                val url = "$origin/piterfy-api/lang/lookup?word=${android.net.Uri.encode(clean)}&sentence=${android.net.Uri.encode(sentence.take(300))}" +
                    "&from=${android.net.Uri.encode(from)}&to=${PiterfyLangModel.TARGET}"
                builder.url(url).get()
            },
            parse = { code, body -> PiterfyLangModel.parseLookup(code, body, clean) },
            done = done,
            remember = { result, _ -> if (result is PiterfyLangModel.LookupResult.Ready) synchronized(lookups) { lookups[lookupKey(clean, from)] = result } },
        )
    }

    /** Lista słówek (z licznikiem „do powtórki”). */
    @JvmStatic
    fun vocab(done: (PiterfyLangModel.VocabResult) -> Unit): PiterfyTranscriptClient.Request =
        run(
            PiterfyTranscriptClient.Request(), PiterfyLangModel.VocabResult.Unavailable, { PiterfyLangModel.VocabResult.Failed(null, it) },
            build = { builder, origin -> builder.url("$origin/piterfy-api/vocab").get() },
            parse = { code, body -> PiterfyLangModel.parseVocab(code, body) },
            done = done,
            remember = { result, account -> if (result is PiterfyLangModel.VocabResult.Ready) rememberVocab(result.vocab, account) },
        )

    private fun post(body: String, done: (PiterfyLangModel.ActionResult) -> Unit): PiterfyTranscriptClient.Request =
        run(
            PiterfyTranscriptClient.Request(), PiterfyLangModel.ActionResult.Unavailable, { PiterfyLangModel.ActionResult.Failed(null, it) },
            build = { builder, origin -> builder.url("$origin/piterfy-api/vocab").post(body.toRequestBody(json)) },
            parse = { code, text -> PiterfyLangModel.parseAction(code, text) },
            done = done,
            // po zmianie lista w pamięci jest nieaktualna: następne pytanie o nią pójdzie do serwera
            remember = { result, _ -> if (result is PiterfyLangModel.ActionResult.Ok) { vocabAt = 0L } },
        )

    @JvmStatic
    fun add(word: String, translation: String, sentence: String, lang: String, episode: String, startMs: Long,
            done: (PiterfyLangModel.ActionResult) -> Unit): PiterfyTranscriptClient.Request =
        post(PiterfyLangModel.addBody(PiterfyLearnWords.clean(word), translation, sentence, lang, episode, startMs), done)

    @JvmStatic
    fun remove(id: String, done: (PiterfyLangModel.ActionResult) -> Unit): PiterfyTranscriptClient.Request =
        post(PiterfyLangModel.removeBody(id), done)

    @JvmStatic
    fun review(id: String, grade: Int, done: (PiterfyLangModel.ActionResult) -> Unit): PiterfyTranscriptClient.Request =
        post(PiterfyLangModel.reviewBody(id, grade), done)
}
