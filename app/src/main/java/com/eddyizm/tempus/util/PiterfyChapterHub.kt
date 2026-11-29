package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Piterfy: rozdziały bieżącego odcinka podcastu. Usługa mediów odkłada tutaj dwa źródła: rozdziały z pliku (ramki ID3 CHAP,
 * [set]) i rozdziały z serwera ([setServer], dokładniejsze i dostępne także dla odcinków bez ramek). [forEpisode] zwraca serwerowe,
 * gdy są, a w przeciwnym razie z pliku. Odtwarzacz (w tym samym procesie) czyta je do listy „Rozdziały”, znaczników na pasku
 * postępu i podpisu bieżącego rozdziału.
 */
object PiterfyChapterHub {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()

    @Volatile private var episodeId: String? = null
    @Volatile private var chapters: List<PiterfyChapters.Chapter> = emptyList()
    @Volatile private var serverId: String? = null
    @Volatile private var serverChapters: List<PiterfyChapters.Chapter> = emptyList()

    private fun notifyListeners() = main.post { listeners.forEach { runCatching { it.run() } } }

    /** Rozdziały z pliku (ID3 CHAP). */
    @JvmStatic fun set(id: String?, list: List<PiterfyChapters.Chapter>) {
        if (episodeId == id && chapters == list) return
        episodeId = id
        chapters = list
        notifyListeners()
    }

    /** Rozdziały z serwera (`/piterfy-api/podcast/{id}/chapters`). */
    @JvmStatic fun setServer(id: String?, list: List<PiterfyChapters.Chapter>) {
        if (serverId == id && serverChapters == list) return
        serverId = id
        serverChapters = list
        notifyListeners()
    }

    @JvmStatic fun clear() {
        if (episodeId == null && serverId == null && chapters.isEmpty() && serverChapters.isEmpty()) return
        episodeId = null; chapters = emptyList()
        serverId = null; serverChapters = emptyList()
        notifyListeners()
    }

    /** Rozdziały odcinka o danym id; pusta lista, gdy to inny odcinek albo nie ma rozdziałów z żadnego źródła. */
    @JvmStatic fun forEpisode(id: String?): List<PiterfyChapters.Chapter> {
        if (id == null) return emptyList()
        val server = if (id == serverId) serverChapters else emptyList()
        val file = if (id == episodeId) chapters else emptyList()
        return PiterfyMarkersModel.preferred(server, file)
    }

    @JvmStatic fun addListener(r: Runnable) { listeners.addIfAbsent(r) }
    @JvmStatic fun removeListener(r: Runnable) { listeners.remove(r) }
}
