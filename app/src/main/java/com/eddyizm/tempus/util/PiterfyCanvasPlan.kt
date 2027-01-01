package com.eddyizm.tempus.util

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Piterfy: filmowy Canvas — dobór ujęć do tekstu utworu. Port connect/web/canvas-clips-core.js: ten sam słownik (canvas-clips.json
 * z serwera), utwór, tekst i wybory dają te same ujęcia co na stronie (wzorce: piterfy_canvas_clips_vectors.json).
 * Czysta logika, bez Androida. Czasy w milisekundach.
 */
object PiterfyCanvasPlan {
    const val CALM = "spokoj"           // wstęp, przerwy i utwory bez rozpoznanych obrazów
    private const val HOLD_MS = 8000L         // najkrótsze ujęcie
    private const val INTRO_HOLD_MS = 4000L   // spokojne ujęcie może ustąpić wcześniej
    private const val LEAD_MS = 350L          // obraz wchodzi odrobinę przed wersem
    private const val GAP_MS = 8000L          // dłuższa przerwa bez słów wraca do spokojnego ujęcia
    private const val TAIL_MS = 4000L         // pod sam koniec już nie zmieniamy
    private const val CAPTION_MS = 10000L     // tyle najdłużej stoi jedna linijka tekstu na filmie
    private const val MAX_PICKS = 300
    private val WORD = Regex("[\\p{L}']+")
    private val FILE = Regex("[a-z0-9-]{1,60}\\.[0-9a-f]{8}")   // nazwa pliku trafia do ścieżki i adresu, więc tylko taka

    /** Wers tekstu; [start] null = tekst bez czasów. */
    class Line(val start: Long?, val value: String)
    data class Shot(val start: Long, val end: Long, val clip: String, val id: String, val theme: String, val word: String)
    class Clip(val pl: String, val en: String, val file: String)
    class Theme(val stems: List<String>, val words: List<String>, val not: List<String>, val notWords: List<String>, val clips: List<String>,
                val more: Map<String, Words> = emptyMap())
    /** Słowa motywu w jednym z dodatkowych języków. */
    class Words(val stems: List<String>, val words: List<String>)
    /** Jak rozpoznać język: zakres pisma ([chars]) albo częste słowa ([detect]); [skip] = słowa mylące się z polskimi i angielskimi. */
    class Lang(val chars: CharRange?, val detect: Set<String>, val skip: Set<String>, val anywhere: Boolean)
    private class Found(val theme: String, val word: String)
    private class Choice(val clip: String, val id: String, val picked: Boolean)

    private fun words(text: String): List<String> = WORD.findAll(text.lowercase(java.util.Locale.ROOT)).map { it.value }.toList()

    class Library(val calm: List<String>, val themes: Map<String, Theme>, val clips: Map<String, Clip>, val langs: Map<String, Lang> = emptyMap()) {
        fun clipsOf(theme: String): List<String> = if (theme == CALM) calm else themes[theme]?.clips ?: calm

        /** Język tekstu inny niż polski i angielski: po piśmie (co piąta litera), potem po częstych słowach (co dziesiąte); null = zwykły słownik. */
        fun langOf(lines: List<Line>): String? {
            val all = words(lines.joinToString("\n") { it.value })
            val letters = all.sumOf { it.length }
            for ((id, l) in langs) if (l.chars != null && letters > 0 && all.sumOf { w -> w.count { it in l.chars } } * 5 >= letters) return id
            var best: String? = null
            var most = 0
            for ((id, l) in langs) {
                val n = all.count { it in l.detect }
                if (n * 10 >= all.size && n > most) { best = id; most = n }
            }
            return best
        }

        /** „l'amour” liczy się jak „amour”, a w japońskim (bez odstępów) rdzeń może być w środku. */
        private fun foreign(theme: Theme, lang: String, word: String): Boolean {
            val d = theme.more[lang] ?: return false
            val w = word.substringAfterLast('\'')
            return w in d.words || d.stems.any { if (langs[lang]?.anywhere == true) it in w else w.startsWith(it) }
        }

        private fun themesOf(text: String, lang: String?): List<Found> {
            val found = ArrayList<Found>()
            val skip = langs[lang]?.skip ?: emptySet()
            for (word in words(text)) for ((name, d) in themes) {
                val usual = word !in skip && d.not.none { word.startsWith(it) } && word !in d.notWords && (word in d.words || d.stems.any { word.startsWith(it) })
                if ((usual || (lang != null && foreign(d, lang, word))) && found.none { it.theme == name }) found.add(Found(name, word))
            }
            return found
        }

        /** Najczęstszy motyw tekstu (remis: ten, który pada wcześniej). */
        private fun dominant(lines: List<Line>): String {
            val count = LinkedHashMap<String, Int>()
            val lang = langOf(lines)
            for (l in lines) for (f in themesOf(l.value, lang)) count[f.theme] = (count[f.theme] ?: 0) + 1
            return count.entries.maxByOrNull { it.value }?.key ?: CALM   // maxByOrNull bierze pierwszy z równych
        }

        /** Ujęcia ciągłe od 0 do końca utworu; [single] = jedna pętla, [picks] = ręczne wybory {"motyw#n": klip}. */
        fun plan(lines: List<Line>, duration: Long, seed: String, single: Boolean = false, picks: Map<String, String> = emptyMap()): List<Shot> {
            val hash = PiterfyCanvasScene.hash32(seed)
            val timed = lines.filter { it.start != null }
            val lang = langOf(lines)
            val total = if (duration > 0) duration else timed.lastOrNull()?.let { it.start!! + 15000 } ?: 180000L
            val times = HashMap<String, Int>()
            val shown = HashMap<String, Int>()
            fun choose(theme: String, avoid: String?): Choice {
                val list = clipsOf(theme)
                val id = theme + "#" + (times[theme] ?: 0)
                picks[id]?.let { if (it in clips) return Choice(it, id, true) }
                var clip: String? = null
                for (i in list.indices) {
                    val c = list[((i + hash) % list.size).toInt()]
                    if (c == avoid && list.size > 1) continue
                    if (clip == null || (shown[c] ?: 0) < (shown[clip] ?: 0)) clip = c
                }
                return Choice(clip!!, id, false)
            }
            val shots = ArrayList<Shot>()
            fun add(start: Long, theme: String, word: String, c: Choice) {
                times[theme] = (times[theme] ?: 0) + 1
                shown[c.clip] = (shown[c.clip] ?: 0) + 1
                shots.add(Shot(start, total, c.clip, c.id, theme, word))
            }
            if (single || timed.isEmpty()) {
                val theme = dominant(lines)
                add(0, theme, "", choose(theme, null))
                return shots
            }
            add(0, CALM, "", choose(CALM, null))
            fun change(at: Long, theme: String, word: String) {
                val last = shots.last()
                if (last.theme == theme || at - last.start < (if (last.theme == CALM) INTRO_HOLD_MS else HOLD_MS) || total - at < TAIL_MS) return
                val c = choose(theme, last.clip)
                if (c.clip == last.clip && !c.picked) return
                shots[shots.size - 1] = last.copy(end = at)
                add(at, theme, word, c)
            }
            timed.forEachIndexed { i, l ->
                val start = l.start!!
                if (start >= total) return@forEachIndexed
                if (words(l.value).isEmpty()) {
                    if ((timed.getOrNull(i + 1)?.start ?: total) - start > GAP_MS) change(maxOf(0, start), CALM, "")
                    return@forEachIndexed
                }
                val now = shots.last().theme
                themesOf(l.value, lang).firstOrNull { it.theme != now }?.let { change(maxOf(0, start - LEAD_MS), it.theme, it.word) }
            }
            return shots
        }

        /** Następne ujęcie tego samego motywu („Zmień ujęcie”). */
        fun nextClip(shot: Shot): String = clipsOf(shot.theme).let { it[(it.indexOf(shot.clip) + 1) % it.size] }
    }

    /** Linijka tekstu na filmie i chwila, w której trzeba sprawdzić ponownie (null = już się nie zmieni). */
    data class Caption(val text: String, val until: Long?)

    /** Bieżący wers; znika w przerwie instrumentalnej (pusty wers, same nutki albo [CAPTION_MS] bez następnego). Tekst bez czasów nie daje linijki. */
    fun caption(lines: List<Line>, ms: Long): Caption {
        val timed = lines.filter { it.start != null }
        val at = timed.indexOfLast { it.start!! <= ms }
        val next = timed.getOrNull(at + 1)?.start
        val line = timed.getOrNull(at) ?: return Caption("", next)
        val end = line.start!! + CAPTION_MS
        if (words(line.value).isEmpty() || ms >= end) return Caption("", next)
        return Caption(line.value.trim(), if (next == null) end else minOf(next, end))
    }

    fun shotAt(shots: List<Shot>, ms: Long): Int = shots.indexOfLast { it.start <= ms }.coerceAtLeast(0)

    /** Słownik z serwera albo null, gdy to nie jest nasz plik (np. serwer bez Piterfy odpowiada stroną HTML). Odrzuca niebezpieczne nazwy plików. */
    fun parse(json: String?): Library? = try {
        val root = JsonParser.parseString(json ?: "").asJsonObject
        fun list(o: JsonObject, key: String) = o.getAsJsonArray(key)?.map { it.asString } ?: emptyList()
        val clips = LinkedHashMap<String, Clip>()
        for ((id, e) in root.getAsJsonObject("clips").entrySet()) {
            val o = e.asJsonObject
            val file = o.get("f").asString
            if (!FILE.matches(file)) continue
            val name = o.get("n").asString
            clips[id] = Clip(name, o.get("en")?.asString ?: name, file)
        }
        fun known(o: JsonObject) = list(o, "clips").filter { it in clips }
        val langs = LinkedHashMap<String, Lang>()
        root.getAsJsonObject("langs")?.entrySet()?.forEach { (id, e) ->
            val o = e.asJsonObject
            val chars = list(o, "chars").takeIf { it.size == 2 }?.let { it[0][0]..it[1][0] }
            langs[id] = Lang(chars, list(o, "detect").toSet(), list(o, "skip").toSet(), o.get("anywhere")?.asBoolean == true)
        }
        val themes = LinkedHashMap<String, Theme>()
        for ((id, e) in root.getAsJsonObject("themes").entrySet()) {
            val o = e.asJsonObject
            val own = known(o)
            val more = o.getAsJsonObject("more")?.entrySet()?.associate { (lang, w) -> lang to w.asJsonObject.let { Words(list(it, "stems"), list(it, "words")) } } ?: emptyMap()
            if (own.isNotEmpty()) themes[id] = Theme(list(o, "stems"), list(o, "words"), list(o, "not"), list(o, "notWords"), own, more)
        }
        val calm = known(root.getAsJsonObject("calm"))
        if (calm.isEmpty()) null else Library(calm, themes, clips, langs)
    } catch (_: RuntimeException) { null }

    /** Ręczne wybory {utwór: {"motyw#n": klip}}; najdawniej zmieniane utwory odpadają. */
    fun withPick(saved: Map<String, Map<String, String>>, song: String, id: String, clip: String): Map<String, Map<String, String>> {
        val out = LinkedHashMap(saved)
        val mine = LinkedHashMap(out.remove(song) ?: emptyMap())
        mine[id] = clip
        out[song] = mine
        while (out.size > MAX_PICKS) out.remove(out.keys.first())
        return out
    }
}
