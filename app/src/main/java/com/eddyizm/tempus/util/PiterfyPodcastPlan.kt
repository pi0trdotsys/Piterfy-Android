package com.eddyizm.tempus.util

/**
 * Piterfy: ustawienia odtwarzacza podcastów zapamiętywane osobno dla każdej audycji (prędkość i pomijanie ciszy). Czysta logika bez
 * Androida (testy jednostkowe); zapis w preferencjach robi [PiterfyPodcastStore].
 *
 * Prędkość ma zakres 0,8×–3,0× z krokiem 0,05, żeby mieściły się też 1,25× i 1,75×; przyciski „+” i „−” zmieniają ją o 0,1×.
 */
object PiterfyPodcastPlan {
    const val MIN_SPEED = 0.8f
    const val MAX_SPEED = 3.0f
    const val DEFAULT_SPEED = 1.0f
    const val SHOWS_CAP = 300

    /** Najczęstsze prędkości (szybki wybór). */
    @JvmField val PRESETS = floatArrayOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    /** Ustawienia jednej audycji; `speed == null` oznacza „bez własnej prędkości” (wtedy działa prędkość globalna). */
    data class Settings(val speed: Float? = null, val skipSilence: Boolean = false)

    /** Setne części prędkości (1,25× → 125), zaokrąglone do 0,05 i ograniczone do zakresu. */
    private fun hundredths(speed: Float): Int {
        if (speed.isNaN()) return (DEFAULT_SPEED * 100).toInt()
        val raw = Math.round(speed * 100f)
        val stepped = ((raw + 2) / 5) * 5           // do najbliższych 0,05 (połowy w górę)
        return stepped.coerceIn(Math.round(MIN_SPEED * 100f), Math.round(MAX_SPEED * 100f))
    }

    @JvmStatic fun clamp(speed: Float): Float = hundredths(speed) / 100f

    /** Krok „+” / „−” o 0,1× do najbliższej wielokrotności 0,1 (z 1,25× „+” daje 1,3×, „−” daje 1,2×). */
    @JvmStatic fun step(speed: Float, direction: Int): Float {
        val v = hundredths(speed)
        val next = when {
            direction > 0 -> (v / 10 + 1) * 10
            direction < 0 -> if (v % 10 == 0) v - 10 else (v / 10) * 10
            else -> v
        }
        return clamp(next / 100f)
    }

    /** Następna prędkość z listy szybkiego wyboru (po ostatniej wraca do pierwszej). */
    @JvmStatic fun nextPreset(speed: Float): Float {
        val v = hundredths(speed)
        return PRESETS.firstOrNull { Math.round(it * 100f) > v } ?: PRESETS.first()
    }

    /** Podpis prędkości: 1× / 1,5× / 1,25× (z kropką, bez końcowych zer). */
    @JvmStatic fun label(speed: Float): String {
        val v = hundredths(speed)
        return when {
            v % 100 == 0 -> "${v / 100}×"
            v % 10 == 0 -> "${v / 100}.${(v % 100) / 10}×"
            else -> "${v / 100}.${(v % 100).toString().padStart(2, '0')}×"
        }
    }

    /**
     * Klucz audycji: id albumu (w Navidrome audycja to album w folderze podcastów), a gdy go brak, znormalizowane „wykonawca|album”.
     * Zwraca null, gdy nie da się rozpoznać audycji (wtedy nic nie zapamiętujemy).
     */
    @JvmStatic fun showKey(albumId: String?, album: String?, artist: String?): String? {
        if (!albumId.isNullOrBlank()) return "a:" + albumId.trim()
        val name = foldName(album)
        if (name.isEmpty()) return null
        return "n:" + foldName(artist) + "|" + name
    }

    private val marks = Regex("\\p{Mn}+")
    private val notAlnum = Regex("[^a-z0-9]+")
    private val letters = mapOf('ł' to 'l', 'đ' to 'd', 'ø' to 'o')      // nie rozkładają się w NFKD

    /** Nazwa bez wielkości liter, znaków diakrytycznych i interpunkcji (ł też), do porównań kluczy audycji. */
    private fun foldName(text: String?): String {
        val decomposed = java.text.Normalizer.normalize(text ?: "", java.text.Normalizer.Form.NFKD)
            .replace(marks, "").lowercase(java.util.Locale.ROOT)
        return decomposed.map { letters[it] ?: it }.joinToString("").replace(notAlnum, " ").trim()
    }

    // ── zapis: jedna linia na audycję „klucz TAB prędkość TAB cisza”; najnowsze na końcu, najstarsze wypadają po SHOWS_CAP ──

    private fun escape(text: String) = text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unescape(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                out.append(when (text[i + 1]) { 't' -> '\t'; 'n' -> '\n'; 'r' -> '\r'; else -> text[i + 1] })
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    @JvmStatic fun decode(text: String?): LinkedHashMap<String, Settings> {
        val out = LinkedHashMap<String, Settings>()
        if (text.isNullOrEmpty()) return out
        for (line in text.split('\n')) {
            val parts = line.split('\t')
            if (parts.size < 3 || parts[0].isEmpty()) continue
            val speed = parts[1].toFloatOrNull()?.takeIf { !it.isNaN() }?.let { clamp(it) }
            out[unescape(parts[0])] = Settings(speed, parts[2] == "1")
        }
        return out
    }

    @JvmStatic fun encode(map: Map<String, Settings>): String =
        map.entries.joinToString("\n") { (key, s) -> "${escape(key)}\t${s.speed?.let { clamp(it).toString() } ?: ""}\t${if (s.skipSilence) 1 else 0}" }

    /** Nowa mapa z ustawieniem audycji (przesuniętym na koniec) i obciętą do [cap] najnowszych. Domyślne ustawienia usuwają wpis. */
    @JvmStatic @JvmOverloads fun put(map: Map<String, Settings>, key: String, settings: Settings, cap: Int = SHOWS_CAP): LinkedHashMap<String, Settings> {
        val next = LinkedHashMap(map)
        next.remove(key)
        if (settings.speed != null || settings.skipSilence) next[key] = Settings(settings.speed?.let { clamp(it) }, settings.skipSilence)
        while (next.size > cap) next.remove(next.keys.first())
        return next
    }

    /** Prędkość dla audycji: własna, a bez niej [fallback] (prędkość globalna z ustawień odtwarzacza). */
    @JvmStatic fun speedFor(map: Map<String, Settings>, key: String?, fallback: Float): Float =
        (key?.let { map[it]?.speed } ?: fallback)
}
