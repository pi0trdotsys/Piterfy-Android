package eu.prosinski.piterfy.wear.complication

import eu.prosinski.piterfy.wear.playback.NowPlayingSnapshot

/** Dane komplikacji „teraz gra” wyliczone z migawki (czysta funkcja: testy bez Androida). */
data class ComplicationModel(
    val shortText: String,
    val longTitle: String,
    val longText: String,
    val isPlaying: Boolean,
    /** Pozycja i długość w sekundach dla wariantu z paskiem; max == 0 oznacza brak paska (radio, nic nie gra). */
    val valueSec: Float,
    val maxSec: Float,
    val elapsedText: String,
) {
    val hasProgress get() = maxSec > 0f

    companion object {
        const val SHORT_LIMIT = 7

        fun from(snapshot: NowPlayingSnapshot, nowMs: Long, idleText: String): ComplicationModel {
            if (!snapshot.hasTrack) return ComplicationModel(idleText, idleText, "", false, 0f, 0f, "")
            val position = snapshot.estimatedPositionMs(nowMs)
            val maxSec = snapshot.durationMs / 1000f
            return ComplicationModel(
                shortText = shorten(snapshot.title, SHORT_LIMIT), longTitle = snapshot.title, longText = snapshot.artist,
                isPlaying = snapshot.isPlaying, valueSec = if (maxSec > 0) (position / 1000f).coerceIn(0f, maxSec) else 0f,
                maxSec = maxSec, elapsedText = clock(position),
            )
        }

        /** Skraca do [limit] znaków z wielokropkiem; krótkie komplikacje mają mało miejsca. */
        fun shorten(text: String, limit: Int): String = if (text.length <= limit) text else text.take(limit - 1).trimEnd() + "…"

        fun clock(ms: Long): String {
            val total = (ms / 1000).coerceAtLeast(0)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }
    }
}

/** Dane kafelka „teraz gra”. */
data class TileModel(val title: String, val subtitle: String, val isPlaying: Boolean, val progress: Float?, val hasTrack: Boolean) {
    companion object {
        fun from(snapshot: NowPlayingSnapshot, nowMs: Long, idleTitle: String, idleSubtitle: String): TileModel {
            if (!snapshot.hasTrack) return TileModel(idleTitle, idleSubtitle, false, null, false)
            val position = snapshot.estimatedPositionMs(nowMs)
            val progress = if (snapshot.durationMs > 0) (position.toFloat() / snapshot.durationMs).coerceIn(0f, 1f) else null
            return TileModel(snapshot.title, snapshot.artist, snapshot.isPlaying, progress, true)
        }

        /** Jak często system ma prosić o nowy kafelek: tylko gdy gra (pasek postępu), inaczej na zdarzenia. */
        fun freshnessMs(model: TileModel): Long = if (model.isPlaying && model.progress != null) 30_000L else 0L
    }
}
