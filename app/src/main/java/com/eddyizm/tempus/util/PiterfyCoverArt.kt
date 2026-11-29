package com.eddyizm.tempus.util

/**
 * Piterfy: czysta logika zastępczej okładki (JVM, bez Androida). Gdy utwór, album, podcast, wykonawca albo playlista nie mają
 * okładki, zamiast szarej ikony powstaje deterministyczny, gustowny kafel: gradient z wyselekcjonowanej palety, delikatny
 * geometryczny wzór i monogram z tytułu (albo ikona nuty/mikrofonu). Ten sam tytuł/identyfikator zawsze daje ten sam wygląd,
 * a muzyka i podcasty mają osobne palety i wzory, więc na liście od razu widać, co jest czym.
 *
 * Rysuje to `ui/components/PiterfyCoverArtDrawable` (Canvas, bez zasobów rastrowych, skaluje się do dowolnego rozmiaru).
 */
object PiterfyCoverArt {
    enum class Kind { SONG, ALBUM, PODCAST, ARTIST, PLAYLIST, RADIO, OTHER }
    enum class Pattern { RINGS, DIAGONALS, BARS, DOTS }
    enum class Glyph { NOTE, MIC, LIST, RADIO, NONE }
    enum class Mode { LIGHT, DARK, OLED }

    /** Prymitywy wzoru we współrzędnych jednostkowych (0..1), rysowane kolorem akcentu z przezroczystością [alpha]. */
    sealed class Shape {
        abstract val alpha: Float
        data class Ring(val cx: Float, val cy: Float, val r: Float, val width: Float, override val alpha: Float) : Shape()
        data class Disc(val cx: Float, val cy: Float, val r: Float, override val alpha: Float) : Shape()
        /** Odcinek o grubości [width] (końce zaokrąglone). */
        data class Band(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val width: Float, override val alpha: Float) : Shape()
    }

    class Spec(
        val kind: Kind,
        val top: Int,
        val bottom: Int,
        val accent: Int,
        val ink: Int,
        val pattern: Pattern,
        val patternSeed: Int,
        val monogram: String,
        val glyph: Glyph,
        /** Kąt gradientu w stopniach (0 = od lewej do prawej, 90 = z góry na dół). */
        val angle: Int,
        val circle: Boolean,
    ) {
        /** Barwa „średnia” kafla, np. dla tła odtwarzacza, które ma pasować do okładki. */
        val average: Int get() = PiterfyCoverTheme.mix(top, bottom, 0.5f)
    }

    /** Które elementy mieszczą się w kaflu o danym boku (px): małe miniatury dostają tylko monogram albo ikonę. */
    class Elements(val pattern: Boolean, val monogram: Boolean, val glyph: Boolean)

    // ── palety: pary odcieni (HSL), z nasyceniem dobranym do rodzaju ──

    private class Palette(val hueA: Int, val hueB: Int)

    /** Muzyka: żywsze, cieplejsze, bardziej nasycone. */
    private val MUSIC = listOf(
        Palette(345, 18), Palette(268, 322), Palette(206, 252), Palette(162, 202),
        Palette(24, 350), Palette(286, 226), Palette(48, 14), Palette(188, 150),
        Palette(330, 280), Palette(10, 330), Palette(232, 190), Palette(130, 172),
    )

    /** Podcasty: spokojniejsze, głębsze, „redakcyjne” (niższe nasycenie i jasność). */
    private val PODCAST = listOf(
        Palette(182, 216), Palette(226, 262), Palette(152, 186), Palette(34, 12),
        Palette(276, 304), Palette(196, 236), Palette(92, 150), Palette(2, 332),
        Palette(212, 168), Palette(258, 220), Palette(44, 28), Palette(170, 140),
    )

    val musicPaletteSize: Int get() = MUSIC.size
    val podcastPaletteSize: Int get() = PODCAST.size

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val MIN_INK_CONTRAST = 3.5

    /** Stabilny skrót (FNV-1a), taki sam na każdym urządzeniu i w każdym uruchomieniu (w przeciwieństwie do `String.hashCode` na innych JVM). */
    @JvmStatic
    fun hash(seed: String): Int {
        var h = 0x811C9DC5.toInt()
        for (ch in seed) {
            h = h xor ch.code
            h *= 16777619
        }
        return h and 0x7FFFFFFF
    }

    @JvmStatic
    fun isPodcast(kind: Kind) = kind == Kind.PODCAST

    /** Ziarno wyglądu: identyfikator okładki, a gdy go nie ma — tytuł z podtytułem, a na końcu rodzaj. */
    @JvmStatic
    fun seedOf(kind: Kind, id: String?, title: String?, subtitle: String?): String {
        if (!id.isNullOrBlank()) return "${kind.name}:$id"
        val text = listOfNotNull(title?.trim()?.takeIf { it.isNotEmpty() }, subtitle?.trim()?.takeIf { it.isNotEmpty() }).joinToString("|")
        return if (text.isNotEmpty()) "${kind.name}:$text" else kind.name
    }

    @JvmStatic
    @JvmOverloads
    fun spec(kind: Kind, id: String?, title: String?, subtitle: String? = null, mode: Mode = Mode.DARK, circle: Boolean = false): Spec {
        val seed = seedOf(kind, id, title, subtitle)
        val h = hash(seed)
        val palettes = if (isPodcast(kind)) PODCAST else MUSIC
        val palette = palettes[h % palettes.size]
        // Kolejność odcieni też zależy od ziarna, więc ta sama para daje dwa różne kierunki gradientu.
        val flip = (h ushr 5) and 1 == 1
        val hueTop = if (flip) palette.hueB else palette.hueA
        val hueBottom = if (flip) palette.hueA else palette.hueB
        val angle = intArrayOf(120, 135, 150, 60, 45, 100)[(h ushr 9) % 6]

        val saturation = if (isPodcast(kind)) 0.50 else 0.66
        var lightTop: Double
        var lightBottom: Double
        when (mode) {
            Mode.LIGHT -> { lightTop = if (isPodcast(kind)) 0.46 else 0.52; lightBottom = if (isPodcast(kind)) 0.34 else 0.40 }
            else -> { lightTop = if (isPodcast(kind)) 0.36 else 0.44; lightBottom = if (isPodcast(kind)) 0.20 else 0.28 }
        }
        var top = hsl(hueTop, saturation, lightTop)
        var bottom = hsl(hueBottom, saturation, lightBottom)
        // Biały napis musi być czytelny na obu końcach gradientu.
        var guard = 0
        while ((PiterfyCoverTheme.contrast(WHITE, top) < MIN_INK_CONTRAST || PiterfyCoverTheme.contrast(WHITE, bottom) < MIN_INK_CONTRAST) && guard++ < 12) {
            lightTop = (lightTop - 0.03).coerceAtLeast(0.08)
            lightBottom = (lightBottom - 0.03).coerceAtLeast(0.06)
            top = hsl(hueTop, saturation, lightTop)
            bottom = hsl(hueBottom, saturation, lightBottom)
        }
        if (mode == Mode.OLED) {
            top = PiterfyCoverTheme.mix(top, BLACK, 0.35f)
            bottom = PiterfyCoverTheme.mix(bottom, BLACK, 0.68f)
        }
        // Akcent wzoru: jasny odcień górnego koloru, wyraźny, ale tylko jako delikatna półprzezroczysta kreska.
        val accent = PiterfyCoverTheme.mix(top, WHITE, 0.55f)
        val ink = PiterfyCoverTheme.mix(WHITE, top, 0.06f)

        val patterns = when (kind) {
            Kind.SONG -> listOf(Pattern.RINGS, Pattern.DOTS, Pattern.DIAGONALS)
            Kind.ALBUM -> listOf(Pattern.RINGS, Pattern.DIAGONALS)
            Kind.PODCAST -> listOf(Pattern.BARS, Pattern.RINGS)
            Kind.ARTIST -> listOf(Pattern.RINGS)
            Kind.PLAYLIST -> listOf(Pattern.DIAGONALS, Pattern.BARS)
            Kind.RADIO -> listOf(Pattern.RINGS)
            Kind.OTHER -> listOf(Pattern.DOTS)
        }
        val pattern = patterns[(h ushr 13) % patterns.size]
        val glyph = when (kind) {
            Kind.SONG, Kind.ALBUM -> Glyph.NOTE
            Kind.PODCAST -> Glyph.MIC
            Kind.PLAYLIST -> Glyph.LIST
            Kind.RADIO -> Glyph.RADIO
            Kind.ARTIST, Kind.OTHER -> Glyph.NONE
        }
        return Spec(
            kind = kind, top = top, bottom = bottom, accent = accent, ink = ink,
            pattern = pattern, patternSeed = h, monogram = monogram(title),
            glyph = glyph, angle = angle, circle = circle,
        )
    }

    /** Pierwsze litery tytułu: dwie z pierwszych dwóch słów albo jedna, gdy słowo jest jedno. Pomija przedimki („The”, „A”). */
    @JvmStatic
    fun monogram(title: String?): String {
        if (title.isNullOrBlank()) return ""
        val words = ArrayList<String>()
        val current = StringBuilder()
        var i = 0
        while (i < title.length) {
            val cp = title.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isLetterOrDigit(cp)) current.appendCodePoint(cp)
            else if (current.isNotEmpty()) { words.add(current.toString()); current.setLength(0) }
        }
        if (current.isNotEmpty()) words.add(current.toString())
        if (words.isEmpty()) return ""
        val articles = setOf("the", "a", "an")
        val real = if (words.size > 1 && words[0].lowercase() in articles) words.drop(1) else words
        fun first(word: String) = String(Character.toChars(word.codePointAt(0))).uppercase()
        // Znaki CJK niosą dużo treści: jeden wystarczy, dwa pierwsze słowa dają dwa.
        return if (real.size == 1) first(real[0]) else first(real[0]) + first(real[1])
    }

    /** Elementy, które mieszczą się w kaflu o boku [sizePx]. */
    @JvmStatic
    fun elements(sizePx: Int, hasMonogram: Boolean, hasGlyph: Boolean): Elements = when {
        sizePx < 28 -> Elements(pattern = false, monogram = false, glyph = false)
        sizePx < 96 -> Elements(pattern = sizePx >= 48, monogram = hasMonogram, glyph = !hasMonogram && hasGlyph)
        else -> Elements(pattern = true, monogram = hasMonogram, glyph = hasGlyph)
    }

    /** Rozmiar monogramu jako ułamek boku kafla. */
    @JvmStatic
    fun monogramScale(text: String): Float = if (text.codePointCount(0, text.length) >= 2) 0.30f else 0.38f

    /** Wzór dla specyfikacji: deterministyczny (ten sam [Spec.patternSeed] → te same kształty), we współrzędnych 0..1. */
    @JvmStatic
    fun shapes(spec: Spec): List<Shape> {
        val rnd = Rng(spec.patternSeed)
        val out = ArrayList<Shape>()
        when (spec.pattern) {
            Pattern.RINGS -> {
                // Środek w jednym z rogów albo tuż poza kafelkiem, żeby widać było tylko łuki.
                val corner = rnd.next(4)
                val cx = if (corner % 2 == 0) 0.04f + rnd.unit() * 0.18f else 0.78f + rnd.unit() * 0.18f
                val cy = if (corner < 2) 0.04f + rnd.unit() * 0.18f else 0.78f + rnd.unit() * 0.18f
                val count = 4 + rnd.next(2)
                for (i in 1..count) {
                    out.add(Shape.Ring(cx, cy, 0.16f * i + 0.04f, 0.014f + 0.004f * (count - i) / count, 0.10f + 0.16f * (count - i) / count))
                }
            }
            Pattern.DIAGONALS -> {
                val count = 5 + rnd.next(3)
                val slope = 0.25f + rnd.unit() * 0.35f
                for (i in 0 until count) {
                    val offset = -0.3f + 1.6f * i / (count - 1)
                    out.add(Shape.Band(offset, -0.1f, offset + slope + 0.4f, 1.1f, 0.03f + 0.025f * rnd.unit(), 0.10f + 0.16f * rnd.unit()))
                }
            }
            Pattern.BARS -> {
                // Fala dźwiękowa: pionowe kreski o różnej wysokości, wyśrodkowane w dolnej połowie.
                val count = 11 + rnd.next(4)
                val baseline = 0.78f
                for (i in 0 until count) {
                    val x = 0.10f + 0.80f * i / (count - 1)
                    val envelope = 1f - Math.abs(i - (count - 1) / 2f) / (count / 2f)
                    val h = 0.08f + 0.30f * (0.35f + 0.65f * rnd.unit()) * (0.45f + 0.55f * envelope)
                    out.add(Shape.Band(x, baseline - h, x, baseline, 0.03f, 0.14f + 0.14f * envelope))
                }
            }
            Pattern.DOTS -> {
                val n = 5
                val gap = 1f / (n + 1)
                for (row in 1..n) for (col in 1..n) {
                    val dist = Math.hypot((col - (n + 1) / 2f).toDouble(), (row - (n + 1) / 2f).toDouble()).toFloat()
                    val r = 0.018f + 0.020f * (1f - dist / 4.2f).coerceIn(0f, 1f) * (0.6f + 0.4f * rnd.unit())
                    out.add(Shape.Disc(col * gap, row * gap, r, 0.10f + 0.16f * (1f - dist / 4.2f).coerceIn(0f, 1f)))
                }
            }
        }
        return out
    }

    /** Kolor tła odtwarzacza dla utworu bez okładki: ten sam odcień co kafel, żeby wszystko komponowało się razem. */
    @JvmStatic
    fun ambientColor(kind: Kind, id: String?, title: String?, subtitle: String?, mode: Mode): Int =
        spec(kind, id, title, subtitle, mode).average

    // ── HSL → ARGB (bez android.graphics.Color, żeby działało w testach JVM) ──

    @JvmStatic
    fun hsl(hue: Int, saturation: Double, lightness: Double): Int {
        val h = ((hue % 360) + 360) % 360 / 60.0
        val c = (1 - Math.abs(2 * lightness - 1)) * saturation
        val x = c * (1 - Math.abs(h % 2 - 1))
        val (r1, g1, b1) = when {
            h < 1 -> Triple(c, x, 0.0)
            h < 2 -> Triple(x, c, 0.0)
            h < 3 -> Triple(0.0, c, x)
            h < 4 -> Triple(0.0, x, c)
            h < 5 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        val m = lightness - c / 2
        fun channel(v: Double) = ((v + m) * 255.0 + 0.5).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (channel(r1) shl 16) or (channel(g1) shl 8) or channel(b1)
    }

    /** Mały deterministyczny generator (xorshift32), żeby wzór nie zależał od `java.util.Random`. */
    private class Rng(seed: Int) {
        private var state = if (seed == 0) 0x9E3779B9.toInt() else seed
        private fun step(): Int {
            var x = state
            x = x xor (x shl 13)
            x = x xor (x ushr 17)
            x = x xor (x shl 5)
            state = x
            return x
        }
        fun next(bound: Int): Int = (step() and 0x7FFFFFFF) % bound
        fun unit(): Float = (step() and 0xFFFFFF) / 16777216f
    }
}
