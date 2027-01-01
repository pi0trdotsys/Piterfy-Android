package com.eddyizm.tempus.util

import android.content.Context
import com.eddyizm.tempus.util.PiterfyCacheModel.DAY
import com.eddyizm.tempus.util.PiterfyCacheModel.HOUR
import com.eddyizm.tempus.util.PiterfyCacheModel.MB
import com.eddyizm.tempus.util.PiterfyCacheModel.MINUTE
import com.eddyizm.tempus.util.PiterfyCacheModel.Policy
import com.eddyizm.tempus.util.PiterfyCacheModel.Target
import java.io.File

/**
 * Piterfy: które katalogi cache należą do której kategorii i jakie mają limity. Pobrania użytkownika celowo nie mają tu żadnego
 * celu: nie są cache, a ich rozmiar tylko pokazujemy (`DownloadUtil.downloadFolderBytes`).
 *
 * Okładki to cache Glide (`cache/cache`), którego rozmiar już ogranicza ustawienie „Rozmiar cache dla okładek”: tu tylko go mierzymy, a czyści
 * go sam Glide ([com.eddyizm.tempus.service.PiterfyCacheJob.clearImages]); kasowanie plików obok biblioteki rozjechałoby jej dziennik.
 */
object PiterfyCacheTargets {
    enum class Category { IMAGES, TRANSCRIPTS, OTHER }

    /** Nazwa katalogu cache Glide ([com.eddyizm.tempus.glide.CustomGlideModule]). */
    const val GLIDE_DIR = "cache"
    const val VOICE_DIR = "piterfy-dj-voice"

    /** Klipy filmowego Canvasu ([PiterfyCanvasClips]). */
    const val CANVAS_DIR = "canvas-clips"

    private const val TRANSCRIPT_MAX_AGE_DAYS = 90L
    private const val TRANSCRIPT_MAX_MB = 30L
    private const val VOICE_MAX_MB = 30L
    private const val WRAPPED_MAX_AGE_DAYS = 7L
    private const val UPDATES_MAX_AGE_DAYS = 7L

    /** Katalog cache Glide: tylko do pomiaru (czyści go Glide). */
    @JvmStatic
    fun glideDir(context: Context): File = File(context.cacheDir, GLIDE_DIR)

    /** Rozmiar okładek w cache Glide. */
    @JvmStatic
    fun imageBytes(context: Context): Long = PiterfyCacheModel.size(listOf(Target(glideDir(context), Policy())))

    /** Transkrypcje, rozdziały i przedziały reklam podcastów: serwer odda je ponownie, więc wygasają po [TRANSCRIPT_MAX_AGE_DAYS] dniach. */
    @JvmStatic
    fun transcripts(context: Context): List<Target> {
        val policy = Policy(maxAgeMs = TRANSCRIPT_MAX_AGE_DAYS * DAY, maxBytes = TRANSCRIPT_MAX_MB * MB, keepNewerMs = MINUTE)
        return listOf(PiterfyTranscriptClient.DIR, PiterfyMarkersClient.DIR).map { Target(File(context.cacheDir, it), policy) }
    }

    /**
     * Pozostałe pliki tymczasowe: głosy DJ (po dobie i tak się nie odtwarzają, [com.eddyizm.tempus.service.PiterfyDJPreload]),
     * osierocone `dj-*.wav` po przerwanym odtwarzaniu, karty do udostępnienia (Wrapped, tekst piosenki) i pobrane APK aktualizacji.
     * Pliki świeże (głosy 2 minuty, tymczasowe wav i karty godzinę, APK dobę) zostają, bo mogą być w użyciu.
     */
    @JvmStatic
    fun other(context: Context): List<Target> {
        val cache = context.cacheDir
        return listOf(
            Target(File(cache, VOICE_DIR), Policy(maxAgeMs = DAY, maxBytes = VOICE_MAX_MB * MB, keepNewerMs = 2 * MINUTE)),
            Target(cache, Policy(maxAgeMs = HOUR, keepNewerMs = HOUR)) { it.name.startsWith("dj-") && it.name.endsWith(".wav") },
            Target(File(cache, "wrapped"), Policy(maxAgeMs = WRAPPED_MAX_AGE_DAYS * DAY, keepNewerMs = HOUR)),
            Target(File(cache, CANVAS_DIR), Policy(maxBytes = PiterfyCanvasStore.LIMIT, keepNewerMs = HOUR)),
            Target(File(cache, "updates"), Policy(maxAgeMs = UPDATES_MAX_AGE_DAYS * DAY, keepNewerMs = DAY)),
        )
    }

    /** Wszystkie cele sprzątane automatycznie (bez Glide). */
    @JvmStatic
    fun all(context: Context): List<Target> = transcripts(context) + other(context)

    /** Rozmiar kategorii [category] w bajtach. */
    @JvmStatic
    fun bytes(context: Context, category: Category): Long = when (category) {
        Category.IMAGES -> imageBytes(context)
        Category.TRANSCRIPTS -> PiterfyCacheModel.size(transcripts(context))
        Category.OTHER -> PiterfyCacheModel.size(other(context))
    }
}
