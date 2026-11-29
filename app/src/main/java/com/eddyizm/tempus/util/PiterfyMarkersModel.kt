package com.eddyizm.tempus.util

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.math.roundToLong

/**
 * Piterfy: znaczniki odcinka podcastu z serwera — rozdziały i przedziały do pominięcia (reklamy, intro, outro). Czysty model bez
 * Androida (testy: PiterfyMarkersModelTest).
 *
 * `GET /piterfy-api/podcast/{id}/chapters` → 200 `{"chapters":[{"start":sekundy,"title":"…","end":sekundy|null,"source":"id3|rss|notes|transcript"}]}`
 * (`source` opcjonalne; `notes` i `transcript` to rozdziały wyznaczone automatycznie, w interfejsie z etykietą „automatyczny”); wszystko inne
 * (404, 5xx, zepsuty JSON) to „brak rozdziałów z serwera”: zostają rozdziały z pliku (ramki ID3 CHAP), jeśli odcinek je ma.
 *
 * `GET /piterfy-api/podcast/{id}/skips` → 200 `{"status":"ready|pending|none","segments":[{"start":s,"end":s,"kind":"sponsor|promo|
 * intro|outro","confidence":0–1,"source":"chapter|transcript"}]}`; 202 albo `status: pending` = serwer jeszcze analizuje (spróbuj za
 * chwilę), 404 albo `status: none` = odcinek nie ma danych. Nieznane rodzaje, przedziały odwrócone i pewność poza 0–1 są odrzucane.
 */
object PiterfyMarkersModel {
    const val MAX_CHAPTERS = 500
    const val MAX_SEGMENTS = 200

    sealed class ChaptersOutcome {
        class Ready(val chapters: List<PiterfyChapters.Raw>) : ChaptersOutcome()
        object Missing : ChaptersOutcome()
    }

    sealed class SkipsOutcome {
        /** Analiza skończona; lista może być pusta (nic nie znaleziono). */
        class Ready(val segments: List<PiterfyAdSkipPlan.Segment>) : SkipsOutcome()
        object Pending : SkipsOutcome()
        object None : SkipsOutcome()
    }

    private fun seconds(o: JsonObject, name: String): Double? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asDouble }.getOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

    private fun string(o: JsonObject, name: String): String? =
        runCatching { o.get(name).takeIf { !it.isJsonNull }?.asString }.getOrNull()

    private fun ms(seconds: Double): Long = (seconds * 1000.0).roundToLong()

    @JvmStatic
    fun parseChapters(code: Int, body: String?): ChaptersOutcome {
        if (code != 200 || body.isNullOrBlank()) return ChaptersOutcome.Missing
        return runCatching {
            val array = JsonParser.parseString(body).asJsonObject.getAsJsonArray("chapters") ?: return ChaptersOutcome.Missing
            val list = ArrayList<PiterfyChapters.Raw>()
            for (element in array) {
                if (list.size >= MAX_CHAPTERS) break
                val o = runCatching { element.asJsonObject }.getOrNull() ?: continue
                val start = seconds(o, "start") ?: continue
                val end = seconds(o, "end")
                list.add(PiterfyChapters.Raw(ms(start), end?.let { ms(it) } ?: -1L, string(o, "title"), string(o, "source")?.trim()?.lowercase()))
            }
            if (list.size < PiterfyChapters.MIN_CHAPTERS) ChaptersOutcome.Missing else ChaptersOutcome.Ready(list)
        }.getOrDefault(ChaptersOutcome.Missing)
    }

    @JvmStatic
    fun parseSkips(code: Int, body: String?): SkipsOutcome {
        if (code == 202) return SkipsOutcome.Pending
        if (code != 200 || body.isNullOrBlank()) return SkipsOutcome.None
        return runCatching {
            val root = JsonParser.parseString(body).asJsonObject
            when (string(root, "status")?.lowercase()) {
                "pending" -> SkipsOutcome.Pending
                "ready" -> SkipsOutcome.Ready(segmentsOf(root))
                else -> SkipsOutcome.None
            }
        }.getOrDefault(SkipsOutcome.None)
    }

    private fun segmentsOf(root: JsonObject): List<PiterfyAdSkipPlan.Segment> {
        val array = runCatching { root.getAsJsonArray("segments") }.getOrNull() ?: return emptyList()
        val list = ArrayList<PiterfyAdSkipPlan.Segment>()
        for (element in array) {
            if (list.size >= MAX_SEGMENTS) break
            val o = runCatching { element.asJsonObject }.getOrNull() ?: continue
            val start = seconds(o, "start") ?: continue
            val end = seconds(o, "end") ?: continue
            val kind = PiterfyAdSkipPlan.parseKind(string(o, "kind")) ?: continue
            val confidence = runCatching { o.get("confidence").asDouble }.getOrNull()?.takeIf { it.isFinite() && it in 0.0..1.0 } ?: continue
            if (end <= start) continue
            list.add(PiterfyAdSkipPlan.Segment(ms(start), ms(end), kind, confidence, string(o, "source")?.lowercase() == "chapter"))
        }
        return list.sortedBy { it.startMs }
    }

    /** Serwerowe rozdziały i ID3 w jednym: serwer wygrywa, gdy ma co najmniej [PiterfyChapters.MIN_CHAPTERS]. */
    @JvmStatic
    fun preferred(server: List<PiterfyChapters.Chapter>, file: List<PiterfyChapters.Chapter>): List<PiterfyChapters.Chapter> =
        if (server.size >= PiterfyChapters.MIN_CHAPTERS) server else file

    /** Nazwa pliku w pamięci podręcznej: [suffix] „c” (rozdziały) albo „s” (przedziały do pominięcia). */
    @JvmStatic
    fun cacheName(account: String, episodeId: String, suffix: String): String =
        PiterfyTranscriptModel.cacheName(account, episodeId).removeSuffix(".json") + "-" + suffix + ".json"
}
