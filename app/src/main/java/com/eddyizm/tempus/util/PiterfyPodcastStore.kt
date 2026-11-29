package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import com.eddyizm.tempus.App
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.PiterfyListenLater.Entry
import com.eddyizm.tempus.util.PiterfyListenLater.Status
import com.google.gson.Gson
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Piterfy: zapis ustawień odtwarzacza podcastów (prędkość i cisza osobno dla audycji) oraz kolejki „Do posłuchania”.
 * Wszystko jest przypisane do konta (serwer i użytkownik), tak jak reszta danych Piterfy; sama logika siedzi w
 * [PiterfyPodcastPlan] i [PiterfyListenLater].
 */
object PiterfyPodcastStore {
    private const val FILE = "piterfy_podcast"
    private val gson = Gson()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()
    private val lock = Any()

    private fun prefs() = App.getContext().getSharedPreferences(FILE, 0)
    private fun account() = PiterfyLibrary.account()

    // ── ustawienia audycji ──

    @JvmStatic fun keyFor(item: MediaItem?): String? {
        item ?: return null
        val extras = item.mediaMetadata.extras
        return PiterfyPodcastPlan.showKey(
            extras?.getString("albumId"),
            item.mediaMetadata.albumTitle?.toString() ?: extras?.getString("album"),
            item.mediaMetadata.artist?.toString() ?: extras?.getString("artist"),
        )
    }

    @JvmStatic fun keyFor(child: Child?): String? = child?.let { PiterfyPodcastPlan.showKey(it.albumId, it.album, it.artist) }

    private fun loadShows(): LinkedHashMap<String, PiterfyPodcastPlan.Settings> =
        PiterfyPodcastPlan.decode(prefs().getString("shows:" + account(), null))

    @JvmStatic fun settings(key: String?): PiterfyPodcastPlan.Settings =
        key?.let { synchronized(lock) { loadShows()[it] } } ?: PiterfyPodcastPlan.Settings()

    /** Prędkość dla audycji albo null, gdy nie ma własnej (wtedy działa prędkość globalna). */
    @JvmStatic fun speed(key: String?): Float? = settings(key).speed

    @JvmStatic fun setSpeed(key: String?, speed: Float?) {
        if (key == null) return
        synchronized(lock) {
            val map = loadShows()
            val current = map[key] ?: PiterfyPodcastPlan.Settings()
            save("shows:" + account(), PiterfyPodcastPlan.encode(PiterfyPodcastPlan.put(map, key, current.copy(speed = speed))))
        }
    }

    @JvmStatic fun setSkipSilence(key: String?, on: Boolean) {
        if (key == null) return
        synchronized(lock) {
            val map = loadShows()
            val current = map[key] ?: PiterfyPodcastPlan.Settings()
            save("shows:" + account(), PiterfyPodcastPlan.encode(PiterfyPodcastPlan.put(map, key, current.copy(skipSilence = on))))
        }
    }

    // ── pomijanie reklam: wyjątki per audycja ──

    private fun noAds(): Set<String> = prefs().getStringSet("noads:" + account(), emptySet()) ?: emptySet()

    /** Czy reklamy w audycji [key] mają być pomijane (domyślnie tak; „Nie pomijaj reklam w tym podcaście” to wyłącza). Bez klucza: tak. */
    @JvmStatic fun adSkipEnabled(key: String?): Boolean = key == null || key !in synchronized(lock) { noAds() }

    @JvmStatic fun setAdSkipEnabled(key: String?, on: Boolean) {
        if (key == null) return
        synchronized(lock) {
            val next = noAds().toMutableSet()
            if (on) next.remove(key) else next.add(key)
            prefs().edit().putStringSet("noads:" + account(), next).apply()
        }
        notifyChanged()
    }

    // ── Do posłuchania ──

    @JvmStatic fun listenLater(): List<Entry> =
        synchronized(lock) { PiterfyListenLater.decode(prefs().getString("later:" + account(), null)) }

    private fun saveListenLater(list: List<Entry>) {
        synchronized(lock) { prefs().edit().putString("later:" + account(), PiterfyListenLater.encode(list)).apply() }
        notifyChanged()
    }

    @JvmStatic fun entryOf(child: Child): Entry = Entry(
        id = child.id,
        title = child.title ?: "",
        show = child.album ?: child.artist ?: "",
        durationSec = child.duration ?: 0,
        addedAt = System.currentTimeMillis(),
        payload = gson.toJson(child),
    )

    /** Odcinek odtworzony z zapisanego opisu; null, gdy opis jest uszkodzony. */
    @JvmStatic fun childOf(entry: Entry): Child? =
        runCatching { gson.fromJson(entry.payload, Child::class.java) }.getOrNull()?.takeIf { it.id == entry.id }

    @JvmStatic fun add(child: Child, next: Boolean): Status {
        val result = synchronized(lock) {
            val list = listenLater()
            val entry = entryOf(child)
            (if (next) PiterfyListenLater.addNext(list, entry) else PiterfyListenLater.add(list, entry)).also {
                if (it.status == Status.ADDED || it.status == Status.MOVED) saveListenLater(it.list)
            }
        }
        return result.status
    }

    @JvmStatic fun contains(id: String?): Boolean = PiterfyListenLater.contains(listenLater(), id)

    @JvmStatic fun remove(id: String) {
        synchronized(lock) {
            val list = listenLater()
            if (PiterfyListenLater.contains(list, id)) saveListenLater(PiterfyListenLater.remove(list, id))
        }
    }

    @JvmStatic fun move(from: Int, to: Int) {
        synchronized(lock) {
            val list = listenLater()
            val moved = PiterfyListenLater.move(list, from, to)
            if (moved !== list) saveListenLater(moved)
        }
    }

    /** Przywraca wpis w danym miejscu (cofnięcie usunięcia); nic nie robi, gdy odcinek już jest na liście. */
    @JvmStatic fun restore(entry: Entry, at: Int) {
        synchronized(lock) {
            val list = listenLater()
            if (PiterfyListenLater.contains(list, entry.id) || list.size >= PiterfyListenLater.CAP) return
            val mutable = list.toMutableList()
            mutable.add(at.coerceIn(0, mutable.size), entry)
            saveListenLater(mutable)
        }
    }

    @JvmStatic fun replaceAll(list: List<Entry>) = saveListenLater(list.take(PiterfyListenLater.CAP))

    @JvmStatic fun clearListenLater() = saveListenLater(emptyList())

    // ── powiadomienia o zmianach (ekran listy i znaczek w odtwarzaczu) ──

    @JvmStatic fun addListener(r: Runnable) { listeners.addIfAbsent(r) }
    @JvmStatic fun removeListener(r: Runnable) { listeners.remove(r) }
    private fun notifyChanged() { main.post { listeners.forEach { runCatching { it.run() } } } }

    private fun save(key: String, value: String) {
        prefs().edit().putString(key, value).apply()
    }
}
