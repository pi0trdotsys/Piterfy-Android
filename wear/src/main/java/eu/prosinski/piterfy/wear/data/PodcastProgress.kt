package eu.prosinski.piterfy.wear.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Postęp odcinka z serwera Piterfy (wspólny z telefonem i przeglądarką); pozycja i czas w milisekundach. */
data class EpisodeProgress(val positionMs: Long, val durationMs: Long, val completed: Boolean, val revision: Int)

/** Reguły wznawiania i zapisu, jak w aplikacji telefonu (`PiterfyPodcastSync`). Czyste funkcje. */
object ResumePolicy {
    const val MIN_SAVE_MS = 3_000L
    const val MIN_RESUME_MS = 5_000L
    const val SAVE_EVERY_MS = 15_000L

    /** Pozycja, od której wznowić odcinek rozpoczęty od [currentMs], albo null (zacznij od początku / nie ruszaj). */
    fun resumeAt(progress: EpisodeProgress?, currentMs: Long): Long? {
        if (progress == null || progress.completed) return null
        if (currentMs >= MIN_RESUME_MS) return null
        return progress.positionMs.takeIf { it > MIN_RESUME_MS }
    }

    /** Czy zapisywać postęp: za krótki fragment i brak znanej długości nie mają sensu. */
    fun shouldSave(positionMs: Long, durationMs: Long): Boolean = positionMs >= MIN_SAVE_MS && durationMs > 0
}

class PodcastProgressClient(private val server: PiterfyServer) {
    private var cache: Map<String, EpisodeProgress> = emptyMap()

    val cached: Map<String, EpisodeProgress> get() = cache

    suspend fun refresh(): Map<String, EpisodeProgress> {
        val reply = server.post("library", JsonObject(mapOf("action" to JsonPrimitive("get"))))
        cache = parse(reply)
        return cache
    }

    /** Zwraca true, gdy serwer zgłosił konflikt rewizji (inne urządzenie zapisało nowszy postęp); wtedy odświeżamy. */
    suspend fun save(id: String, positionMs: Long, durationMs: Long): Boolean {
        if (!ResumePolicy.shouldSave(positionMs, durationMs)) return false
        val revision = cache[id]?.revision ?: 0
        val body = JsonObject(
            mapOf(
                "action" to JsonPrimitive("progress"), "id" to JsonPrimitive(id),
                "position" to JsonPrimitive(positionMs.coerceIn(0, durationMs)), "duration" to JsonPrimitive(durationMs),
                "revision" to JsonPrimitive(revision),
            ),
        )
        val reply = server.post("library", body)
        val conflict = (reply["conflict"] as? JsonPrimitive)?.booleanOrNull == true
        if (conflict) refresh() else cache = cache + (id to EpisodeProgress(positionMs, durationMs, false, revision + 1))
        return conflict
    }

    companion object {
        fun parse(reply: JsonObject): Map<String, EpisodeProgress> {
            val episodes = reply["episodes"] as? JsonObject ?: return emptyMap()
            return episodes.mapNotNull { (id, value) ->
                val o = value as? JsonObject ?: return@mapNotNull null
                fun long(key: String) = (o[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() } ?: 0L
                id to EpisodeProgress(
                    positionMs = long("position"), durationMs = long("duration"),
                    completed = (o["completed"] as? JsonPrimitive)?.booleanOrNull == true,
                    revision = (o["revision"] as? JsonPrimitive)?.intOrNull ?: 0,
                )
            }.toMap()
        }
    }
}

/** Wybór odcinków „Kontynuuj”: rozpoczęte i niedokończone, bez ukończonych. */
object ContinueList {
    fun pick(episodes: List<Song>, progress: Map<String, EpisodeProgress>): List<Song> =
        episodes.filter { ep ->
            val p = progress[ep.id]
            p != null && !p.completed && p.positionMs > ResumePolicy.MIN_RESUME_MS
        }.distinctBy { it.id }

    /** Opis postępu odcinka: „12:30 z 45:10”, „Przesłuchany” albo null. */
    fun label(progress: EpisodeProgress?, formatMs: (Long) -> String, played: String): String? = when {
        progress == null -> null
        progress.completed -> played
        progress.positionMs > ResumePolicy.MIN_RESUME_MS -> formatMs(progress.positionMs)
        else -> null
    }
}
