package com.eddyizm.tempus.util

import com.google.gson.JsonParser

/**
 * Piterfy: „Dlaczego to polecone?” — czysty model (bez Androida, testy: PiterfyWhyModelTest).
 *
 * Powód ma dwa źródła:
 * - serwer: `GET /piterfy-api/why/{songId}` → 200 {"v":1,"id","source":"discovery|chart|game|podcast|mix","reason":"…","via","tags":[…],
 *   "pool","date","actions":{"less":"rate1","more":"star"}}; 404 (i każdy inny kod) = to nie jest odkrycie serwera, nic nie pokazujemy;
 * - lokalnie: inteligentne odtwarzanie zna wzory (ostatnio grani wykonawcy) i gatunek, więc samo składa zdanie i zapamiętuje je
 *   dla identyfikatora utworu (żeby przeżyło wyjście i powrót do odtwarzacza).
 *
 * „Mniej takich” ma dwa znaczenia: dla odkrycia z serwera to ocena 1★ (serwer wyrzuca je do kosza i rzadziej pokazuje wykonawcę —
 * `actions.less == "rate1"`), a dla utworu z biblioteki polecanego lokalnie silny sygnał w [PiterfyListenPolicy.recordDislike]
 * (bez oceniania utworu, który mógł się podobać). „Więcej takich” to gwiazdka.
 */
object PiterfyWhyModel {
    const val VERSION = 1
    const val MAX_REASON_CHARS = 140
    const val MAX_REASONS = 60
    const val MAX_SEED_ARTISTS = 2

    /** Co robi „Mniej takich”: ocena 1★ (odkrycie serwera) albo sygnał lokalny (polecenie z biblioteki). */
    enum class Less { RATE_ONE, LOCAL }

    data class Why(val reason: String, val source: String, val less: Less, val tags: List<String> = emptyList())

    sealed class Outcome {
        class Ready(val why: Why) : Outcome()
        /** To nie jest odkrycie serwera (404), stary serwer albo błąd: nic nie pokazujemy. */
        object Missing : Outcome()
    }

    private fun clip(text: String) = text.replace('\n', ' ').replace('\t', ' ').trim().let {
        if (it.length <= MAX_REASON_CHARS) it else it.take(MAX_REASON_CHARS - 1).trimEnd() + "…"
    }

    /** Odpowiedź serwera → powód. Zepsuta odpowiedź to [Outcome.Missing], nigdy wyjątek. */
    @JvmStatic
    fun parse(code: Int, body: String?): Outcome {
        if (code !in 200..299) return Outcome.Missing
        val root = runCatching { JsonParser.parseString(body ?: "") }.getOrNull() ?: return Outcome.Missing
        if (!root.isJsonObject) return Outcome.Missing
        val o = root.asJsonObject
        if (runCatching { o.get("v").asInt }.getOrDefault(0) != VERSION) return Outcome.Missing
        val reason = runCatching { o.get("reason").asString }.getOrNull()?.let { clip(it) }?.takeIf { it.isNotEmpty() } ?: return Outcome.Missing
        val source = runCatching { o.get("source").asString }.getOrNull().orEmpty().ifEmpty { "discovery" }
        val tags = runCatching { o.getAsJsonArray("tags").mapNotNull { runCatching { it.asString }.getOrNull() } }
            .getOrDefault(emptyList()).filter { it.isNotBlank() }.take(4)
        val less = if (runCatching { o.getAsJsonObject("actions").get("less").asString }.getOrNull() == "rate1") Less.RATE_ONE else Less.LOCAL
        return Outcome.Ready(Why(reason, source, less, tags))
    }

    /** Wykonawcy-wzory do zdania: bez pustych i powtórzeń (bez względu na wielkość liter), najwyżej [MAX_SEED_ARTISTS]. */
    @JvmStatic
    fun seedArtists(artists: Collection<String?>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (raw in artists) {
            val name = raw?.trim().orEmpty()
            if (name.isEmpty() || !seen.add(PiterfySmartPolicy.fold(name))) continue
            out.add(name)
            if (out.size >= MAX_SEED_ARTISTS) break
        }
        return out
    }

    /**
     * Zdanie dla utworu polecanego z biblioteki: „Podobne do: A, B · pop rap”. [similarTo] to szablon z jednym `%s` (np. „Podobne do: %s”),
     * żeby zdanie było w języku aplikacji; null, gdy nie wiadomo, do czego utwór jest podobny.
     */
    @JvmStatic
    fun smartReason(similarTo: String, seeds: Collection<String?>, genre: String?): String? {
        val names = seedArtists(seeds)
        if (names.isEmpty()) return null
        val head = similarTo.replace("%s", names.joinToString(", "))
        val tag = genre?.trim()?.lowercase().orEmpty()
        return clip(if (tag.isEmpty()) head else "$head · $tag")
    }

    /** Zdanie dla nowości dołożonej z serwera (tryb „radio”): szablon z jednym `%s` na wykonawców. */
    @JvmStatic
    fun radioReason(template: String, seeds: Collection<String?>): String? {
        val names = seedArtists(seeds)
        if (names.isEmpty()) return null
        return clip(template.replace("%s", names.joinToString(", ")))
    }

    /** Powód do pokazania: serwer ma pierwszeństwo (zna wzór i gatunek odkrycia), inaczej lokalne zdanie; null, gdy nic nie wiadomo. */
    @JvmStatic
    fun merge(server: Why?, local: String?): Why? = server
        ?: local?.takeIf { it.isNotBlank() }?.let { Why(clip(it), "smart", Less.LOCAL) }

    // ── pamięć powodów lokalnych: id → zdanie, najstarsze odpadają pierwsze ──

    @JvmStatic
    fun remember(map: Map<String, String>, ids: Collection<String>, reasonFor: (String) -> String?): Map<String, String> {
        val next = LinkedHashMap(map)
        for (id in ids) {
            if (id.isEmpty()) continue
            val reason = reasonFor(id)?.let { clip(it) }?.takeIf { it.isNotEmpty() } ?: continue
            next.remove(id)       // odświeżony wpis staje się najnowszym
            next[id] = reason
        }
        while (next.size > MAX_REASONS) next.remove(next.keys.first())
        return next
    }

    private fun clean(text: String) = text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    @JvmStatic
    fun encode(map: Map<String, String>): String =
        map.entries.joinToString("") { (id, reason) -> clean(id) + "\t" + clean(reason) + "\n" }

    /** Odporny na śmieci: linie bez tabulatora albo z pustym id/zdaniem są pomijane. */
    @JvmStatic
    fun decode(text: String?): Map<String, String> {
        if (text.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (line in text.split('\n')) {
            val i = line.indexOf('\t')
            if (i <= 0) continue
            val id = line.substring(0, i)
            val reason = line.substring(i + 1)
            if (id.isNotEmpty() && reason.isNotBlank()) out[id] = reason
        }
        while (out.size > MAX_REASONS) out.remove(out.keys.first())
        return out
    }
}
