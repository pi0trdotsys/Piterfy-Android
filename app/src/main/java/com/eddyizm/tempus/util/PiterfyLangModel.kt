package com.eddyizm.tempus.util

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Piterfy: tryb nauki języków — czysty model protokołu z serwerem (bez Androida, testy: PiterfyLangModelTest).
 *
 *  - `GET /piterfy-api/lang/lookup?word=&sentence=&from=&to=pl` → `{"word","from","to","translation","alternatives":[…],
 *    "status":"ready|unavailable"}`: tłumaczenie słowa z kontekstu zdania;
 *  - `GET /piterfy-api/vocab` → `{"items":[{"id","word","translation","sentence","lang","episode","startMs","added","due","interval",
 *    "ease","reps"}],"due":N}`: lista słówek do powtórek (`due` na górze to liczba kartek z minionym terminem);
 *  - `POST /piterfy-api/vocab` `{"action":"add",…}` | `{"action":"remove","id"}` | `{"action":"review","id","grade":0-5}`.
 * Terminy (`due`, `added`) przyjmujemy jako sekundy albo milisekundy epoki, albo tekst ISO (data lub data z godziną). Każda odpowiedź
 * zepsuta albo z nieznanym kształtem to błąd (nigdy wyjątek), a 404/501/503 i status „unavailable” to „serwer tego nie oferuje”.
 */
object PiterfyLangModel {
    const val TARGET = "pl"
    const val MAX_ITEMS = 5_000
    const val MAX_ALTERNATIVES = 8
    const val MAX_TEXT_CHARS = 1_000

    // ── tłumaczenie słowa ────────────────────────────────────────────────────────────────────────────────────────────────

    data class Lookup(val word: String, val from: String, val to: String, val translation: String, val alternatives: List<String>)

    sealed class LookupResult {
        class Ready(val lookup: Lookup) : LookupResult()
        object Unavailable : LookupResult()
        class Failed(val httpStatus: Int?, val error: Throwable? = null) : LookupResult()
    }

    private fun obj(body: String?): JsonObject? =
        runCatching { JsonParser.parseString(body ?: "") }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject

    private fun str(o: JsonObject, name: String): String? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asString }.getOrNull()?.trim()

    private fun unavailableCode(code: Int) = code == 404 || code == 501 || code == 503

    @JvmStatic
    fun parseLookup(code: Int, body: String?, word: String): LookupResult {
        if (unavailableCode(code)) return LookupResult.Unavailable
        if (code !in 200..299) return LookupResult.Failed(code)
        val o = obj(body) ?: return LookupResult.Failed(code)
        if (str(o, "status")?.lowercase() == "unavailable") return LookupResult.Unavailable
        val alternatives = ArrayList<String>()
        runCatching { o.getAsJsonArray("alternatives") }.getOrNull()?.forEach { element ->
            val text = runCatching { element.takeIf { !it.isJsonNull }?.asString }.getOrNull()?.trim()?.take(MAX_TEXT_CHARS)
            if (!text.isNullOrEmpty() && alternatives.size < MAX_ALTERNATIVES) alternatives.add(text)
        }
        val main = str(o, "translation")?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT_CHARS) ?: alternatives.firstOrNull() ?: return LookupResult.Unavailable
        val others = alternatives.filter { !it.equals(main, ignoreCase = true) }
        return LookupResult.Ready(Lookup(str(o, "word")?.takeIf { it.isNotEmpty() } ?: word, str(o, "from").orEmpty(),
            str(o, "to")?.takeIf { it.isNotEmpty() } ?: TARGET, main, others))
    }

    // ── słówka ───────────────────────────────────────────────────────────────────────────────────────────────────────────

    /** [dueMs] i [addedMs]: terminy w ms epoki (null = brak: kartka jest od razu do powtórki). */
    data class Item(
        val id: String,
        val word: String,
        val translation: String,
        val sentence: String,
        val lang: String,
        val episode: String,
        val startMs: Long,
        val addedMs: Long?,
        val dueMs: Long?,
        val interval: Double,
        val ease: Double,
        val reps: Int,
    )

    class Vocab(val items: List<Item>, val due: Int)

    sealed class VocabResult {
        class Ready(val vocab: Vocab) : VocabResult()
        object Unavailable : VocabResult()
        class Failed(val httpStatus: Int?, val error: Throwable? = null) : VocabResult()
    }

    /** Termin albo czas dodania → ms epoki; liczby poniżej 1e11 to sekundy, tekst ISO to data (północ UTC) lub data z godziną. */
    @JvmStatic
    fun epochMs(element: JsonElement?): Long? {
        if (element == null || element.isJsonNull) return null
        val prim = runCatching { element.asJsonPrimitive }.getOrNull() ?: return null
        if (prim.isNumber) {
            val value = runCatching { prim.asDouble }.getOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
            return if (value < 1e11) (value * 1000.0).toLong() else value.toLong()
        }
        val text = runCatching { prim.asString }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toDoubleOrNull()?.let { return epochMs(com.google.gson.JsonPrimitive(it)) }
        return isoMs(text)
    }

    private val ISO = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{2}):(\\d{2})(?::(\\d{2}))?(?:\\.\\d+)?)?\\s*(Z|[+-]\\d{2}:?\\d{2})?$")

    /** „2026-12-03”, „2026-12-03T10:00:00Z”, „2026-12-03 10:00:00+01:00” → ms epoki (bez java.time: minSdk 24). Null przy złym zapisie. */
    @JvmStatic
    fun isoMs(text: String): Long? {
        val m = ISO.matchEntire(text.trim()) ?: return null
        val (y, mo, d) = Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        if (mo !in 1..12 || d !in 1..31) return null
        val h = m.groupValues[4].ifEmpty { "0" }.toInt()
        val mi = m.groupValues[5].ifEmpty { "0" }.toInt()
        val sec = m.groupValues[6].ifEmpty { "0" }.toInt()
        if (h > 23 || mi > 59 || sec > 60) return null
        var offsetMin = 0
        val zone = m.groupValues[7]
        if (zone.isNotEmpty() && zone != "Z") {
            val digits = zone.substring(1).replace(":", "")
            offsetMin = (digits.substring(0, 2).toInt() * 60 + digits.substring(2).toInt()) * (if (zone[0] == '-') -1 else 1)
        }
        val days = daysFromCivil(y, mo, d)
        return ((days * 24 + h) * 60 + mi - offsetMin) * 60_000L + sec * 1000L
    }

    /** Liczba dni od 1970-01-01 dla daty kalendarzowej (algorytm Howarda Hinnanta). */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era.toLong() * 146097L + doe - 719468L
    }

    private fun item(o: JsonObject): Item? {
        val id = str(o, "id")?.takeIf { it.isNotEmpty() } ?: return null
        val word = str(o, "word")?.takeIf { it.isNotEmpty() } ?: return null
        fun number(name: String) = runCatching { o.get(name).takeIf { !it.isJsonNull }?.asDouble }.getOrNull()?.takeIf { it.isFinite() }
        return Item(
            id = id, word = word.take(MAX_TEXT_CHARS), translation = str(o, "translation").orEmpty().take(MAX_TEXT_CHARS),
            sentence = str(o, "sentence").orEmpty().take(MAX_TEXT_CHARS), lang = str(o, "lang").orEmpty().take(12),
            episode = str(o, "episode").orEmpty(), startMs = (number("startMs") ?: 0.0).toLong().coerceAtLeast(0L),
            addedMs = epochMs(o.get("added")), dueMs = epochMs(o.get("due")),
            interval = number("interval") ?: 0.0, ease = number("ease") ?: 2.5, reps = (number("reps") ?: 0.0).toInt().coerceAtLeast(0),
        )
    }

    @JvmStatic
    fun parseVocab(code: Int, body: String?): VocabResult {
        if (unavailableCode(code)) return VocabResult.Unavailable
        if (code !in 200..299) return VocabResult.Failed(code)
        val o = obj(body) ?: return VocabResult.Failed(code)
        val array = runCatching { o.getAsJsonArray("items") }.getOrNull() ?: return VocabResult.Failed(code)
        val items = ArrayList<Item>()
        for (element in array) {
            if (items.size >= MAX_ITEMS) break
            val parsed = runCatching { element.asJsonObject }.getOrNull()?.let { item(it) } ?: continue
            items.add(parsed)
        }
        val due = runCatching { o.get("due").takeIf { !it.isJsonNull }?.asInt }.getOrNull()?.coerceAtLeast(0) ?: 0
        return VocabResult.Ready(Vocab(items, due))
    }

    /** Wynik `POST /vocab`: [item] jest, gdy serwer odesłał dodaną albo zmienioną kartkę (nie musi). */
    sealed class ActionResult {
        class Ok(val item: Item?) : ActionResult()
        object Unavailable : ActionResult()
        class Failed(val httpStatus: Int?, val error: Throwable? = null) : ActionResult()
    }

    @JvmStatic
    fun parseAction(code: Int, body: String?): ActionResult {
        if (unavailableCode(code)) return ActionResult.Unavailable
        if (code !in 200..299) return ActionResult.Failed(code)
        val o = obj(body)
        val inner = o?.let { runCatching { it.getAsJsonObject("item") }.getOrNull() ?: it }
        return ActionResult.Ok(inner?.let { item(it) })
    }

    // ── treści zapytań ───────────────────────────────────────────────────────────────────────────────────────────────────

    @JvmStatic
    fun addBody(word: String, translation: String, sentence: String, lang: String, episode: String, startMs: Long): String =
        JsonObject().apply {
            addProperty("action", "add"); addProperty("word", word); addProperty("translation", translation)
            addProperty("sentence", sentence); addProperty("lang", lang); addProperty("episode", episode); addProperty("startMs", startMs)
        }.toString()

    @JvmStatic
    fun removeBody(id: String): String = JsonObject().apply { addProperty("action", "remove"); addProperty("id", id) }.toString()

    @JvmStatic
    fun reviewBody(id: String, grade: Int): String =
        JsonObject().apply { addProperty("action", "review"); addProperty("id", id); addProperty("grade", grade.coerceIn(0, 5)) }.toString()

    /** Czy to słówko jest już na liście (to samo słowo bez względu na wielkość liter i język). */
    @JvmStatic
    fun find(items: List<Item>, word: String, lang: String): Item? {
        val key = PiterfyLearnWords.key(word)
        val base = lang.substringBefore('-').substringBefore('_').lowercase()
        return items.firstOrNull { PiterfyLearnWords.key(it.word) == key && it.lang.substringBefore('-').substringBefore('_').lowercase() == base }
    }

    /** Liczba kartek do powtórki: licznik serwera, a bez niego liczymy z terminów. */
    @JvmStatic
    fun dueCount(vocab: Vocab, nowMs: Long): Int =
        if (vocab.due > 0) vocab.due else PiterfyReviewPlan.due(vocab.items, nowMs).size
}
