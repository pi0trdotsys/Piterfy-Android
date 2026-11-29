package com.eddyizm.tempus.util

import kotlin.math.max
import kotlin.math.min

/**
 * Piterfy: czysta logika (bez Androida, testowana na JVM) kolorów odtwarzacza wyliczanych z okładki:
 *  - [dominant]: żywy, dominujący kolor z pikseli okładki (koszyki odcieni ważone nasyceniem i jasnością);
 *  - [background]: tło karty/gradientu, na którym biały tekst ma kontrast co najmniej WCAG AA (4,5);
 *  - [surface]: kolor, w który gradient przechodzi u dołu (prawdziwa czerń przy ustawieniu OLED);
 *  - [accent]: akcent fali i przycisku odtwarzania, widoczny na tle [background] (kontrast ≥ 3);
 *  - [playTint]: bardzo jasne zabarwienie białego przycisku odtwarzania, tak by czarna ikona nadal była czytelna.
 */
object PiterfyPlayerPalette {
    const val DEFAULT = 0xFF2A2A2A.toInt()
    const val SURFACE = 0xFF121212.toInt()
    const val SURFACE_OLED = 0xFF000000.toInt()

    private const val BUCKETS = 12
    private const val SIDE = 24                    // okładka jest skalowana do 24 × 24 przed analizą
    private const val MIN_VALUE_PIXEL = 0.15       // poniżej: czerń, nie liczy się
    private const val MIN_SATURATION_PIXEL = 0.12  // poniżej: szarość, nie liczy się
    private const val MIN_TOTAL_WEIGHT = 8.0       // mniej: okładka prawie czarno-biała
    private const val BACKGROUND_VALUE = 0.32      // jasność tła karty (HSV)
    private const val OLED_VALUE = 0.24            // na OLED nieco ciemniej: mniej świecących pikseli
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()

    /**
     * Dominujący kolor z [pixels] (ARGB, dowolna liczba; zwykle [SIDE]² próbek). Zwraca w pełni nieprzezroczysty kolor
     * o nasyceniu 0,30–0,65 i jasności tła karty albo [DEFAULT], gdy okładka jest szara, czarna lub biała.
     */
    @JvmStatic
    fun dominant(pixels: IntArray): Int {
        val weight = DoubleArray(BUCKETS)
        val hue = DoubleArray(BUCKETS)
        val saturation = DoubleArray(BUCKETS)
        var total = 0.0
        for (pixel in pixels) {
            if ((pixel ushr 24) < 0x40) continue  // prawie przezroczysty piksel nic nie mówi o kolorze
            val hsv = PiterfyCoverTheme.toHsv(pixel)
            if (hsv[2] < MIN_VALUE_PIXEL || hsv[1] < MIN_SATURATION_PIXEL) continue
            val w = hsv[1] * hsv[2]
            val bucket = min(BUCKETS - 1, (hsv[0] / (360.0 / BUCKETS)).toInt())
            weight[bucket] += w
            hue[bucket] += hsv[0] * w
            saturation[bucket] += hsv[1] * w
            total += w
        }
        if (total < MIN_TOTAL_WEIGHT) return DEFAULT
        var best = 0
        for (i in 1 until BUCKETS) if (weight[i] > weight[best]) best = i
        val h = hue[best] / weight[best]
        val s = max(0.3, min(0.65, saturation[best] / weight[best]))
        return PiterfyCoverTheme.fromHsv(h, s, BACKGROUND_VALUE)
    }

    /** Dolny kolor gradientu: [SURFACE], a przy prawdziwej czerni OLED — czerń. */
    @JvmStatic
    fun surface(oled: Boolean): Int = if (oled) SURFACE_OLED else SURFACE

    /**
     * Tło karty z koloru okładki. Zawsze nieprzezroczyste i z kontrastem białego tekstu ≥ [PiterfyCoverTheme.MIN_CONTRAST]
     * (zbyt jasne kolory są przyciemniane, prawie czarne barwne — lekko rozjaśniane). Na OLED dodatkowo ciemniejsze.
     */
    @JvmStatic
    @JvmOverloads
    fun background(color: Int, oled: Boolean = false): Int {
        val readable = PiterfyCoverTheme.readableHeader(color)
        if (!oled) return readable
        val hsv = PiterfyCoverTheme.toHsv(readable)
        if (hsv[1] < 0.05) return readable  // szarość zostaje szarością
        val dimmed = PiterfyCoverTheme.fromHsv(hsv[0], hsv[1], min(hsv[2], OLED_VALUE))
        return PiterfyCoverTheme.readableHeader(dimmed)
    }

    /**
     * Akcent (fala postępu, wskaźniki): kolor okładki rozjaśniony ku bieli tak długo, aż jest widoczny na [background]
     * (kontrast co najmniej 3, jak dla elementów graficznych w WCAG), ale nie aż do białego, żeby zachować barwę.
     */
    @JvmStatic
    fun accent(color: Int, background: Int): Int {
        val bg = background or (0xFF shl 24)
        val base = PiterfyCoverTheme.mix(color or (0xFF shl 24), WHITE, 0.45f)
        return PiterfyCoverTheme.visibleOnDark(base, bg, 3.0)
    }

    /**
     * Kolor białego przycisku odtwarzania z lekkim odcieniem okładki. Czarna ikona na nim ma kontrast co najmniej 7 :1
     * (nawet dla żywych kolorów), a gdy [color] jest domyślny (brak okładki), przycisk zostaje czysto biały.
     */
    @JvmStatic
    fun playTint(color: Int): Int {
        if (color == DEFAULT) return WHITE
        var amount = 0.82f
        var result = PiterfyCoverTheme.mix(PiterfyCoverTheme.readableAccent(color), WHITE, amount)
        var guard = 0
        while (PiterfyCoverTheme.contrast(BLACK, result) < 7.0 && guard++ < 10) {
            amount = min(1f, amount + 0.03f)
            result = PiterfyCoverTheme.mix(PiterfyCoverTheme.readableAccent(color), WHITE, amount)
        }
        return result
    }

    /** Czy kolor jest tym samym odcieniem co domyślny (używane, by nie zabarwiać przycisku bez okładki). */
    @JvmStatic
    fun isDefault(color: Int): Boolean = color == DEFAULT

    /** Bok próbki, do którego okładka jest skalowana przed analizą (kod Androida skaluje bitmapę do SIDE × SIDE). */
    const val SAMPLE_SIDE = SIDE
}
