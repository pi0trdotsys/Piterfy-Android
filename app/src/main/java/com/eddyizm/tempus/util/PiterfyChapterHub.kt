package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Piterfy: rozdziały bieżącego odcinka podcastu. Usługa mediów wczytuje je z pliku (ramki ID3 CHAP) i odkłada tutaj, a odtwarzacz
 * (w tym samym procesie) czyta je do listy „Rozdziały” i podpisu bieżącego rozdziału.
 */
object PiterfyChapterHub {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()

    @Volatile private var episodeId: String? = null
    @Volatile private var chapters: List<PiterfyChapters.Chapter> = emptyList()

    @JvmStatic fun set(id: String?, list: List<PiterfyChapters.Chapter>) {
        if (episodeId == id && chapters == list) return
        episodeId = id
        chapters = list
        main.post { listeners.forEach { runCatching { it.run() } } }
    }

    @JvmStatic fun clear() = set(null, emptyList())

    /** Rozdziały odcinka o danym id; pusta lista, gdy to inny odcinek albo plik nie ma rozdziałów. */
    @JvmStatic fun forEpisode(id: String?): List<PiterfyChapters.Chapter> =
        if (id != null && id == episodeId) chapters else emptyList()

    @JvmStatic fun addListener(r: Runnable) { listeners.addIfAbsent(r) }
    @JvmStatic fun removeListener(r: Runnable) { listeners.remove(r) }
}
