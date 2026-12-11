package com.eddyizm.tempus.util

/**
 * Piterfy: jedyne źródło listy „Kontynuuj” dla ekranu głównego, sektorów muzyki i podcastów, Androida Auto i przygotowania
 * offline. Czyta zapisane punkty wznowienia (`Preferences.getContinueListening`), dokłada wiedzę z biblioteki podcastów (odcinek
 * oznaczony jako odsłuchany nie wraca; długość z biblioteki, gdy punkt jej nie ma) i stosuje zasadę z [PiterfyContinue].
 */
object PiterfyContinueSource {
    /**
     * Punkty wznowienia do pokazania, od najświeższego. [podcast]: true = tylko podcasty, false = tylko muzyka, null = oba.
     * Wynik to ten sam typ, który zapisano w `Preferences`, więc karty i adaptery nie zmieniają się.
     */
    @JvmStatic
    @JvmOverloads
    fun points(podcast: Boolean? = null, limit: Int = PiterfyContinue.DEFAULT_LIMIT): List<Preferences.ResumePoint> {
        val all = Preferences.getContinueListening()
        val byId = all.associateBy { it.id }
        return PiterfyContinue.select(all.map { toPoint(it) }, podcast, limit).mapNotNull { byId[it.id] }
    }

    private fun toPoint(point: Preferences.ResumePoint): PiterfyContinue.Point {
        val podcast = Constants.MEDIA_TYPE_PODCAST == point.type
        val library = if (podcast) PiterfyPodcastData.progressOf(point.id) else PiterfyPodcastLibrary.Progress.NONE
        val duration = if (point.durationMs > 0L) point.durationMs else library.durationMs
        return PiterfyContinue.Point(point.id, point.position, duration, podcast, point.timestamp, completed = library.completed)
    }
}
