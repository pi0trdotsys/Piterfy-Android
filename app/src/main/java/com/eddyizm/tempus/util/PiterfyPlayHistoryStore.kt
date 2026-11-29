package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import com.eddyizm.tempus.App
import com.eddyizm.tempus.lan.LanRemoteSession
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.PiterfyPlayHistory.Entry
import com.google.gson.Gson
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Piterfy: zapis historii odtwarzania (osobno dla każdego konta: serwer i użytkownik) i powiadomienia o zmianach. Sama logika
 * siedzi w [PiterfyPlayHistory]; tu jest tylko SharedPreferences, mapowanie utworu na opis i dyżurny „ktoś pominął utwór, który
 * lubił” ([setSkipListener]), z którego aplikacja pokazuje pasek „Cofnij”. Wywołania z usługi mediów nigdy nie rzucają wyjątku.
 */
object PiterfyPlayHistoryStore {
    private const val FILE = "piterfy_history"
    private val gson = Gson()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()
    private val lock = Any()

    /** Odbiorca pominięć „na serio” (patrz [setSkipListener]); fun interface, żeby dało się go podać z Javy lambdą. */
    fun interface SkipListener { fun onSkip(entry: Entry) }

    @Volatile private var skipListener: SkipListener? = null
    private var lastOfferAt = 0L

    private fun prefs() = App.getContext().getSharedPreferences(FILE, 0)
    private fun key() = "list:" + PiterfyLibrary.account()

    @JvmStatic
    fun list(): List<Entry> = synchronized(lock) { PiterfyPlayHistory.decode(prefs().getString(key(), null)) }

    private fun save(list: List<Entry>) {
        synchronized(lock) { prefs().edit().putString(key(), PiterfyPlayHistory.encode(list)).apply() }
        main.post { listeners.forEach { runCatching { it.run() } } }
    }

    /** Utwór odtworzony z zapisanego opisu; null, gdy opis jest uszkodzony. */
    @JvmStatic
    fun childOf(entry: Entry): Child? =
        runCatching { gson.fromJson(entry.payload, Child::class.java) }.getOrNull()?.takeIf { it.id == entry.id }

    /**
     * Koniec odsłuchu (woła nasłuch odtwarzacza w usłudze): zapisuje utwór lub odcinek, jeśli trwał dość długo, i — przy pominięciu
     * czegoś, czego słuchałeś — powiadamia nasłuchującego [setSkipListener]. Radio, zdalne sterowanie i elementy bez opisu pomijamy.
     */
    @JvmStatic
    fun onListenEnded(item: MediaItem, playedMs: Long, manual: Boolean) {
        runCatching {
            val extras = item.mediaMetadata.extras ?: return
            val type = extras.getString("type")
            if (type != Constants.MEDIA_TYPE_MUSIC && type != Constants.MEDIA_TYPE_PODCAST) return
            if (LanRemoteSession.isActive()) return
            val durationMs = extras.getInt("duration").toLong() * 1000L
            if (!PiterfyPlayHistory.shouldRecord(playedMs, durationMs)) return
            val child = MappingUtil.mapToChild(item) ?: return
            val skipped = PiterfyPlayHistory.isSkip(manual, playedMs, durationMs)
            val now = System.currentTimeMillis()
            val entry = Entry(
                id = child.id,
                title = child.title ?: "",
                artist = child.artist ?: "",
                durationSec = child.duration ?: 0,
                playedAt = now,
                positionMs = if (skipped) playedMs.coerceAtLeast(0L) else 0L,
                skipped = skipped,
                payload = gson.toJson(child),
            )
            synchronized(lock) { save(PiterfyPlayHistory.record(list(), entry)) }
            if (skipped && PiterfyPlayHistory.offerUndo(playedMs, durationMs, lastOfferAt, now)) {
                val listener = skipListener ?: return
                lastOfferAt = now
                main.post { runCatching { listener.onSkip(entry) } }
            }
        }
    }

    @JvmStatic
    fun remove(id: String) {
        synchronized(lock) {
            val current = list()
            if (current.any { it.id == id }) save(PiterfyPlayHistory.remove(current, id))
        }
    }

    /** Przywraca wpis w danym miejscu (cofnięcie usunięcia). */
    @JvmStatic
    fun restore(entry: Entry, at: Int) {
        synchronized(lock) {
            val current = list()
            val next = PiterfyPlayHistory.restore(current, entry, at)
            if (next !== current) save(next)
        }
    }

    @JvmStatic fun replaceAll(list: List<Entry>) = save(list.take(PiterfyPlayHistory.CAP))

    @JvmStatic fun clear() = save(emptyList())

    /** Ostatnio pominięty utwór (do „Wróć do pominiętego” w arkuszu historii) albo null. */
    @JvmStatic
    fun latestSkip(): Entry? = PiterfyPlayHistory.latestSkip(list(), System.currentTimeMillis())

    @JvmStatic fun addListener(r: Runnable) { listeners.addIfAbsent(r) }
    @JvmStatic fun removeListener(r: Runnable) { listeners.remove(r) }

    /** Nasłuch pominięcia „na serio” (długo słuchany utwór, rzadko); aktywność ustawia go w onStart i zeruje w onStop. */
    @JvmStatic fun setSkipListener(listener: SkipListener?) { skipListener = listener }
}
