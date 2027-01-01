package com.eddyizm.tempus.ui.components

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import com.eddyizm.tempus.subsonic.models.LyricsList
import com.eddyizm.tempus.util.LyricsTiming
import com.eddyizm.tempus.util.PiterfyCanvasClips
import com.eddyizm.tempus.util.PiterfyCanvasPlan
import com.eddyizm.tempus.util.PiterfyMotion
import com.eddyizm.tempus.util.PiterfyStrings

/**
 * Piterfy: prowadzi filmowy Canvas w pełnym odtwarzaczu: czeka na tekst utworu, układa ujęcia ([PiterfyCanvasPlan]) i w ich
 * miejscach zmienia klip. Gdy serwer nie ma filmów albo klipu nie da się pobrać, [onVisible] nie przychodzi i gra zwykła animacja.
 * Tylko wątek główny.
 */
class PiterfyCanvasFilm(private val view: PiterfyCanvasVideoView, private val onVisible: (Boolean) -> Unit,
                        private val onCaption: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val later = Runnable { update() }
    private val captionLater = Runnable { caption() }
    private var captions = false
    private var captionShown = ""
    private val context: Context = view.context
    private var library: PiterfyCanvasPlan.Library? = null
    private var enabled = false
    private var open = false
    private var running = false
    private var song: String? = null
    private var durationMs = 0L
    private var songAt = 0L
    private var lines: List<PiterfyCanvasPlan.Line>? = null   // null = tekst jeszcze się szuka
    private var offset = 0
    private var shots: List<PiterfyCanvasPlan.Shot> = emptyList()
    private var clip: String? = null          // klip na ekranie
    private var loading: String? = null
    private var token = 0
    private var retryAt = 0L
    private var positionMs = 0L
    private var positionAt = 0L
    var visible = false
        private set

    /** Filmy wybrane w ustawieniach i możliwe na tym ekranie; wyłączenie od razu oddaje miejsce animacji. */
    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (value) begin() else hide()
    }

    /** Linijka tekstu na filmie (osobny przełącznik w ustawieniach). */
    fun setCaptions(value: Boolean) {
        captions = value
        caption()
    }

    private fun caption() {
        main.removeCallbacks(captionLater)
        val line = if (captions && visible && open) PiterfyCanvasPlan.caption(lines.orEmpty(), now()) else null
        val text = line?.text.orEmpty()
        if (text != captionShown) { captionShown = text; onCaption(text) }
        val until = line?.until ?: return
        if (running) main.postDelayed(captionLater, (until - now()).coerceIn(16, TICK_MS))
    }

    fun setSong(id: String?, duration: Long) {
        if (song == id) return
        song = id
        durationMs = duration
        songAt = SystemClock.elapsedRealtime()
        lines = null
        offset = 0
        shots = emptyList()
        positionMs = 0
        positionAt = 0
        retryAt = 0
        loading = null
        token++
        caption()
        if (id == null) hide() else begin()
    }

    /** Tekst utworu (także „nie znaleziono”: null). [correction] to poprawka synchronizacji z ekranu tekstu. */
    fun setLyrics(id: String, list: LyricsList?, text: String?, correction: Int) {
        if (id != song) return
        val chosen = LyricsTiming.preferred(list)
        lines = when {
            chosen != null -> chosen.line.orEmpty().filterNotNull().map {
                PiterfyCanvasPlan.Line(if (chosen.synced) it.start?.toLong() else null, runCatching { it.value }.getOrDefault(""))
            }
            else -> text.orEmpty().lines().map { PiterfyCanvasPlan.Line(null, it) }
        }
        offset = (chosen?.offset ?: 0) + correction
        replan()
    }

    /** Zmiana poprawki synchronizacji albo powrót na ekran. */
    fun setState(open: Boolean, running: Boolean) {
        this.open = open
        this.running = running
        view.setAwake(open && enabled && clip != null && moving())
        view.setRunning(running && moving())
        update()
    }

    /** Pozycja muzyki (co sekundę i po przewinięciu); między wywołaniami liczymy sami, żeby trafić w chwilę zmiany. */
    fun tick(position: Long) {
        positionMs = position
        positionAt = SystemClock.elapsedRealtime()
        if (visible) view.setRunning(running && moving())   // oszczędzanie energii mogło się włączyć w trakcie
        if (enabled && lines == null && shots.isEmpty() && positionAt - songAt > LYRICS_WAIT_MS) { lines = emptyList(); replan() } else update()
    }

    private fun now(): Long = positionMs + offset + if (running && positionAt > 0) SystemClock.elapsedRealtime() - positionAt else 0

    private fun begin() {
        if (!enabled || song == null) return
        PiterfyCanvasClips.library { found ->
            library = found
            if (found == null && visible) hide()
            replan()
        }
    }

    private fun replan() {
        val id = song ?: return
        val known = lines ?: return
        val lib = library ?: return
        if (!enabled) return
        shots = lib.plan(known, durationMs, id, PiterfyCanvasClips.metered(context), PiterfyCanvasClips.picks(id))
        update()
    }

    private fun update() {
        main.removeCallbacks(later)
        caption()
        val lib = library
        if (!enabled || !open || lib == null || shots.isEmpty()) return
        val at = PiterfyCanvasPlan.shotAt(shots, now())
        show(lib, shots[at])
        val next = shots.getOrNull(at + 1) ?: return
        if (!running) return
        val wait = next.start - now()
        if (wait < TICK_MS) main.postDelayed(later, wait.coerceAtLeast(16))
        else if (wait < PRELOAD_MS && moving() && clip == shots[at].clip && loading == null) prepare(lib, next.clip)
    }

    /** Następny klip czeka gotowy na dysku. */
    private fun prepare(lib: PiterfyCanvasPlan.Library, id: String) {
        val item = lib.clips[id] ?: return
        if (!PiterfyCanvasClips.cached(item, true) && SystemClock.elapsedRealtime() >= retryAt) {
            retryAt = SystemClock.elapsedRealtime() + RETRY_MS
            PiterfyCanvasClips.load(item, true) { if (it != null) retryAt = 0 }
        }
    }

    private fun show(lib: PiterfyCanvasPlan.Library, shot: PiterfyCanvasPlan.Shot) {
        if (clip == shot.clip || loading == shot.clip || SystemClock.elapsedRealtime() < retryAt && !PiterfyCanvasClips.cached(lib.clips.getValue(shot.clip), moving())) return
        load(lib, shot.clip) {
            // bez sieci: pierwszy klip, który już mamy, najpierw z tego samego motywu; gdy coś już gra, zostaje
            retryAt = SystemClock.elapsedRealtime() + RETRY_MS
            if (!visible) (lib.clipsOf(shot.theme) + lib.calm).firstOrNull { it != shot.clip && PiterfyCanvasClips.cached(lib.clips.getValue(it), moving()) }?.let { load(lib, it) {} }
        }
    }

    private fun load(lib: PiterfyCanvasPlan.Library, id: String, failed: () -> Unit) {
        val request = ++token
        loading = id
        PiterfyCanvasClips.load(lib.clips.getValue(id), moving()) { media ->
            if (request != token || !enabled) return@load
            loading = null
            if (media == null) { failed(); return@load }
            clip = id
            view.setRunning(running && moving())
            view.visibility = View.VISIBLE
            view.setAwake(open && moving())
            view.show(media)
            if (!visible) {
                visible = true
                view.alpha = 0f
                view.animate().alpha(1f).setDuration(if (PiterfyMotion.enabled()) 500L else 0L).start()
                onVisible(true)
                caption()
            }
            PiterfyGlassPlayer.backdropChanged()
        }
    }

    private fun hide() {
        token++
        main.removeCallbacks(later)
        loading = null
        clip = null
        view.setAwake(false)
        view.clear()
        view.animate().cancel()
        view.visibility = View.GONE
        if (visible) { visible = false; onVisible(false); PiterfyGlassPlayer.backdropChanged() }
        caption()
    }

    /** „Zmień ujęcie”: następny klip tego samego motywu, zapamiętany dla utworu. Zwraca nazwę nowego ujęcia. */
    fun nextClip(): String? {
        val lib = library ?: return null
        val id = song ?: return null
        val shot = shots.getOrNull(PiterfyCanvasPlan.shotAt(shots, now())) ?: return null
        val next = lib.nextClip(shot)
        PiterfyCanvasClips.pick(id, shot.id, next)
        retryAt = 0
        replan()
        return lib.clips[next]?.let { if (PiterfyStrings.get(com.eddyizm.tempus.R.string.canvas_clip_language) == "pl") it.pl else it.en }
    }

    /** Oszczędzanie energii i wyłączone animacje: nieruchomy plakat zamiast filmu. */
    private fun moving(): Boolean =
        PiterfyMotion.enabled() && (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode != true

    fun release() {
        enabled = false
        token++
        main.removeCallbacks(later)
        main.removeCallbacks(captionLater)
        view.clear()
    }

    private companion object {
        const val LYRICS_WAIT_MS = 15000L
        const val PRELOAD_MS = 15000L
        const val TICK_MS = 1200L
        const val RETRY_MS = 20000L
    }
}
