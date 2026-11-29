package com.eddyizm.tempus.util

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.math.abs

/**
 * Piterfy: powrót do miejsca sprzed przypadkowego przewinięcia w długim odcinku, utworze albo miksie. Czysta logika bez Androida
 * (testy: PiterfySeekBackPlanTest).
 *
 * Gdy użytkownik SAM przewinie o co najmniej [MIN_JUMP_MS] w czymś dłuższym niż [MIN_DURATION_MS] (pasek, skok o rozdział, stuknięcie
 * w rozdział albo transkrypcję, słuchawki, powiadomienie), zapamiętujemy pozycję sprzed skoku ([Mark.fromMs]). Seria szybkich
 * przewinięć (każde w ciągu [SERIES_WINDOW_MS] od poprzedniego, np. przeciąganie suwaka) zachowuje ORYGINALNĄ pozycję sprzed serii,
 * a nie pośrednią. Skoki z pomijania reklam i zwykłe odtwarzanie nigdy nie tworzą znacznika (to rozstrzyga wywołujący: tu trafiają
 * tylko przewinięcia użytkownika). Znacznik znika, gdy nowa pozycja zagra [CLEAR_AFTER_PLAYED_MS] albo zmieni się odcinek.
 */
object PiterfySeekBackPlan {
    /** Krótsze odcinki i utwory nie dostają podpowiedzi. */
    const val MIN_DURATION_MS = 10 * 60_000L

    /** Najmniejszy skok, który uznajemy za „przypadkowe przewinięcie”. */
    const val MIN_JUMP_MS = 30_000L

    /** Przewinięcie z pozycji wcześniejszej niż to (np. wznowienie zapisanej pozycji z 0:00) nie tworzy znacznika. */
    const val MIN_FROM_MS = 10_000L

    /** Kolejne przewinięcie w tym czasie od poprzedniego należy do tej samej serii. */
    const val SERIES_WINDOW_MS = 15_000L

    /** Po tylu ms odtwarzania od nowej pozycji podpowiedź znika. */
    const val CLEAR_AFTER_PLAYED_MS = 60_000L

    /** Pasek „Przewinięto do …” widać tyle ms. */
    const val SNACK_MS = 10_000L

    /** Ile ostatnich odcinków pamiętamy (w SharedPreferences, więc przeżywa zablokowanie ekranu i restart). */
    const val MAX_EPISODES = 5

    /**
     * [fromMs]: dokąd wraca „Wróć”; [toMs]: gdzie ląduje odtwarzanie po przewinięciu; [atMs]: zegar (ms) ostatniego przewinięcia serii;
     * [swapped]: po „Wróć” znacznik jest odwrócony, a chip pisze „Do 45:10” zamiast „Wróć do 12:03”.
     */
    data class Mark(val episodeId: String, val fromMs: Long, val toMs: Long, val atMs: Long, val swapped: Boolean = false)

    /**
     * Przewinięcie użytkownika z [oldMs] do [newMs] w odcinku o długości [durationMs] o zegarze [nowMs]. [prev] to znacznik tego odcinka
     * (albo null). Zwraca nowy znacznik, null (znacznika nie ma) albo [prev] bez zmian.
     */
    @JvmStatic
    fun onUserSeek(prev: Mark?, episodeId: String, oldMs: Long, newMs: Long, durationMs: Long, nowMs: Long): Mark? {
        if (durationMs < MIN_DURATION_MS) return prev
        val series = prev != null && prev.episodeId == episodeId && !prev.swapped && nowMs - prev.atMs in 0..SERIES_WINDOW_MS
        if (series && prev != null) {
            // seria: liczy się odległość od pozycji sprzed CAŁEJ serii; wróciliśmy blisko niej, to nie ma po co wracać
            return if (abs(newMs - prev.fromMs) >= MIN_JUMP_MS) prev.copy(toMs = newMs, atMs = nowMs) else null
        }
        // skok z samego początku (0:00) to zwykle wznowienie zapisanej pozycji po otwarciu odcinka, nie przypadkowe przewinięcie
        if (oldMs < MIN_FROM_MS) return prev
        return if (abs(newMs - oldMs) >= MIN_JUMP_MS) Mark(episodeId, oldMs, newMs, nowMs) else prev
    }

    /** Po „Wróć”: odwraca znacznik, żeby dało się wrócić w drugą stronę („Do 45:10”). */
    @JvmStatic
    fun swap(mark: Mark, nowMs: Long): Mark = Mark(mark.episodeId, mark.toMs, mark.fromMs, nowMs, !mark.swapped)

    @JvmStatic
    fun shouldClear(playedMs: Long): Boolean = playedMs >= CLEAR_AFTER_PLAYED_MS

    // ── pamięć: najwyżej kilka ostatnich odcinków ──

    @JvmStatic
    fun find(list: List<Mark>, episodeId: String?): Mark? = if (episodeId == null) null else list.firstOrNull { it.episodeId == episodeId }

    @JvmStatic
    fun put(list: List<Mark>, mark: Mark, max: Int = MAX_EPISODES): List<Mark> =
        (listOf(mark) + list.filter { it.episodeId != mark.episodeId }).take(max)

    @JvmStatic
    fun remove(list: List<Mark>, episodeId: String): List<Mark> = list.filter { it.episodeId != episodeId }

    @JvmStatic
    fun encode(list: List<Mark>): String {
        val array = JsonArray()
        for (m in list) array.add(JsonObject().apply {
            addProperty("id", m.episodeId); addProperty("from", m.fromMs); addProperty("to", m.toMs)
            addProperty("at", m.atMs); addProperty("swapped", m.swapped)
        })
        return array.toString()
    }

    /** Uszkodzony zapis to pusta lista, nigdy wyjątek. */
    @JvmStatic
    fun decode(text: String?): List<Mark> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching {
            JsonParser.parseString(text).asJsonArray.mapNotNull { element ->
                runCatching {
                    val o = element.asJsonObject
                    Mark(o.get("id").asString, o.get("from").asLong, o.get("to").asLong, o.get("at").asLong, o.get("swapped").asBoolean)
                }.getOrNull()?.takeIf { it.episodeId.isNotEmpty() && it.fromMs >= 0 && it.toMs >= 0 }
            }.take(MAX_EPISODES)
        }.getOrDefault(emptyList())
    }

    /** Podpis czasu na chipie i pasku: „12:03”, „1:02:03”. */
    @JvmStatic
    fun clock(ms: Long): String = PiterfyChapters.formatTime(ms)
}
