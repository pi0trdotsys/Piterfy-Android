package com.eddyizm.tempus.util

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Piterfy: czysty model cech DJ utworu (bez Androida, testy: PiterfyDjModelTest). Serwer (POST /piterfy-api/features) zwraca
 * {"v":1,"features":{"<id>":{"bpm":128.0|null,"bpm_conf":0..1,"key":"8A"|null,"key_conf":0..1,"energy":0..1,"intro_s":x,"outro_s":y}},
 * "pending":["<id>",…]}; id jeszcze nieprzeanalizowane są w „pending” (serwer je kolejkuje), nieznane po prostu brakują.
 * Tu: parsowanie z walidacją (zepsuta odpowiedź to brak cech, nigdy wyjątek), tonacje w kole Camelota (kompatybilność
 * harmoniczna), zgodność tempa (±6 % albo połowa/podwojenie) i opóźnienia ponowień dla „pending”.
 */
object PiterfyDjModel {
    const val VERSION = 1
    const val MAX_IDS = 200
    const val MAX_ATTEMPTS = 4
    const val BPM_TOLERANCE = 0.06
    /** Poniżej tej pewności tempo albo tonacja nie biorą udziału w decyzjach (brak dopasowania do uderzeń). */
    const val MIN_BPM_CONF = 0.6
    const val MIN_KEY_CONF = 0.6

    data class Features(
        val bpm: Double?,
        val bpmConf: Double,
        val key: String?,
        val keyConf: Double,
        val energy: Double?,
        val introS: Double,
        val outroS: Double,
    ) {
        fun bpmKnown(): Boolean = bpm != null && bpmConf >= MIN_BPM_CONF
        fun keyKnown(): Boolean = key != null && keyConf >= MIN_KEY_CONF && Camelot.parse(key) != null

        /** „128 BPM · 8A” do podpisu w odtwarzaczu; null, gdy nic pewnego nie wiemy. */
        fun badge(): String? {
            val parts = ArrayList<String>(2)
            if (bpmKnown()) parts.add("${Math.round(bpm!!)} BPM")
            if (keyKnown()) parts.add(Camelot.parse(key)!!.label())
            return if (parts.isEmpty()) null else parts.joinToString(" · ")
        }
    }

    class Batch(val features: Map<String, Features>, val pending: Set<String>)

    /** Treść prośby POST: {"ids":[…]} (najwyżej [MAX_IDS], bez pustych i powtórzeń). */
    @JvmStatic
    fun requestBody(ids: Collection<String>): String {
        val array = JsonArray()
        ids.filter { it.isNotEmpty() }.distinct().take(MAX_IDS).forEach { array.add(it) }
        return JsonObject().apply { add("ids", array) }.toString()
    }

    private fun number(o: JsonObject, name: String): Double? {
        val e = o.get(name) ?: return null
        if (e.isJsonNull || !e.isJsonPrimitive) return null
        return runCatching { e.asDouble }.getOrNull()?.takeIf { it.isFinite() }
    }

    private fun parseOne(o: JsonObject): Features? {
        val bpm = number(o, "bpm")?.takeIf { it in 30.0..300.0 }
        val key = o.get("key")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.uppercase()?.takeIf { Camelot.parse(it) != null }
        val energy = number(o, "energy")?.coerceIn(0.0, 1.0)
        if (bpm == null && key == null && energy == null) return null
        return Features(
            bpm, (number(o, "bpm_conf") ?: if (bpm != null) 1.0 else 0.0).coerceIn(0.0, 1.0),
            key, (number(o, "key_conf") ?: if (key != null) 1.0 else 0.0).coerceIn(0.0, 1.0),
            energy, (number(o, "intro_s") ?: 0.0).coerceIn(0.0, 120.0), (number(o, "outro_s") ?: 0.0).coerceIn(0.0, 120.0),
        )
    }

    /** Odpowiedź serwera → [Batch]; null, gdy to nie jest poprawna odpowiedź (kod ≠ 2xx, zła wersja, zepsuty JSON). */
    @JvmStatic
    fun parseBatch(code: Int, body: String?): Batch? {
        if (code !in 200..299) return null
        val root = runCatching { JsonParser.parseString(body ?: "") }.getOrNull() ?: return null
        if (!root.isJsonObject) return null
        val o = root.asJsonObject
        if (runCatching { o.get("v").asInt }.getOrDefault(0) != VERSION) return null
        val found = LinkedHashMap<String, Features>()
        o.get("features")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (id, value) ->
            if (id.isNotEmpty() && value.isJsonObject) parseOne(value.asJsonObject)?.let { found[id] = it }
        }
        val pending = LinkedHashSet<String>()
        o.get("pending")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { e ->
            if (e.isJsonPrimitive) runCatching { e.asString }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { pending.add(it) }
        }
        return Batch(found, pending)
    }

    /** Opóźnienie przed ponowieniem po „pending” (próba 0 → 15 s, 1 → 60 s, 2 → 5 min); null = poddajemy się. */
    @JvmStatic
    fun retryDelayMs(attempt: Int): Long? = when (attempt) {
        0 -> 15_000L
        1 -> 60_000L
        2 -> 300_000L
        else -> null
    }

    /** Tonacja w kole Camelota: numer 1–12 i litera (A = moll, B = dur). */
    data class Camelot(val number: Int, val minor: Boolean) {
        fun label() = "$number${if (minor) "A" else "B"}"

        companion object {
            private val pattern = Regex("^(1[0-2]|[1-9])([AB])$")

            @JvmStatic
            fun parse(text: String?): Camelot? {
                val m = pattern.matchEntire((text ?: "").trim().uppercase()) ?: return null
                return Camelot(m.groupValues[1].toInt(), m.groupValues[2] == "A")
            }
        }
    }

    /**
     * Odległość dwóch tonacji w kole Camelota: ta sama = 0, sąsiad o jeden numer w tej samej literze albo ta sama liczba
     * w drugiej literze (tonacje równoległe/względne) = 1, sąsiad po przekątnej = 2, dalej rośnie (max 7). Null, gdy któraś jest nieznana.
     */
    @JvmStatic
    fun keyDistance(a: String?, b: String?): Int? {
        val x = Camelot.parse(a) ?: return null
        val y = Camelot.parse(b) ?: return null
        val diff = abs(x.number - y.number)
        val circular = min(diff, 12 - diff)
        return circular + if (x.minor != y.minor) 1 else 0
    }

    /** Tempa pasują do siebie (ta sama prędkość w granicach [tolerance] albo połowa/podwojenie). */
    @JvmStatic
    @JvmOverloads
    fun bpmCompatible(a: Double, b: Double, tolerance: Double = BPM_TOLERANCE): Boolean {
        if (a <= 0 || b <= 0) return false
        val ratio = max(a, b) / min(a, b)
        return abs(ratio - 1.0) <= tolerance || abs(ratio - 2.0) <= 2 * tolerance
    }

    /**
     * Odległość tempa 0–1 (tempo „złożone” do jednej oktawy: 64 i 128 to to samo): 0 = to samo, 1 = najdalej (ułamek pół oktawy).
     */
    @JvmStatic
    fun bpmDistance(a: Double, b: Double): Double {
        if (a <= 0 || b <= 0) return 1.0
        val octaves = abs(Math.log(a / b) / Math.log(2.0))
        val folded = octaves % 1.0
        return min(folded, 1.0 - folded) * 2.0
    }
}
