package com.eddyizm.tempus.util

/**
 * Piterfy: czysta logika widżetu „Teraz gra” i kafelków szybkich ustawień (bez Androida, żeby dało się ją sprawdzić testem JVM).
 *
 * - układ widżetu z rozmiaru, jaki nadaje launcher ([layoutFor]),
 * - wiersz rozdziału podcastu w dużych układach ([chapterLine]),
 * - skracanie tytułów ([shorten]),
 * - kolory widżetu z koloru okładki ([colors]),
 * - oszczędne odświeżanie postępu ([progressDue], [UPDATE_EVERY_MS]),
 * - kafelek sleep timera: kolejność kroków i napisy ([nextSleep], [sleepCaption]).
 */
object PiterfyWidgetPlan {
    /** Rozmiary widżetu: [SMALL] to sama okładka z przyciskiem odtwarzania, reszta jak dotąd (od najmniejszego do największego). */
    enum class Layout { SMALL, COMPACT, MEDIUM, LARGE, EXPANDED }

    /** Progi wysokości (dp) zgodne z `integers.xml`: średni od 100, duży od 160, rozszerzony od 220. */
    const val MEDIUM_MIN_HEIGHT_DP = 100
    const val LARGE_MIN_HEIGHT_DP = 160
    const val EXPANDED_MIN_HEIGHT_DP = 220

    /** Węższy widżet niż to (dp) dostaje układ [Layout.SMALL], bez względu na wysokość: okładka i jeden przycisk. */
    const val SMALL_MAX_WIDTH_DP = 150

    /** Jak często (ms) odświeżamy postęp, gdy gra muzyka: co kilka sekund wystarcza, a co sekundę budzi launcher bez potrzeby. */
    const val UPDATE_EVERY_MS = 5_000L

    @JvmStatic
    @JvmOverloads
    fun layoutFor(
        minWidthDp: Int,
        minHeightDp: Int,
        mediumMin: Int = MEDIUM_MIN_HEIGHT_DP,
        largeMin: Int = LARGE_MIN_HEIGHT_DP,
        expandedMin: Int = EXPANDED_MIN_HEIGHT_DP,
        smallMaxWidth: Int = SMALL_MAX_WIDTH_DP,
    ): Layout {
        // 0 = launcher nie podał rozmiaru: układ jak dotąd (zwarty), a nie najmniejszy
        if (minWidthDp in 1 until smallMaxWidth) return Layout.SMALL
        return when {
            minHeightDp >= expandedMin -> Layout.EXPANDED
            minHeightDp >= largeMin -> Layout.LARGE
            minHeightDp >= mediumMin -> Layout.MEDIUM
            else -> Layout.COMPACT
        }
    }

    /** Czy układ ma przyciski przewijania i wiersz rozdziału (tylko większe układy). */
    @JvmStatic
    fun hasChapterRow(layout: Layout): Boolean = layout == Layout.LARGE || layout == Layout.EXPANDED

    /**
     * Wiersz „Rozdział 3 · Tytuł” dla podcastu w dużym układzie; null, gdy nie pokazujemy (muzyka, wyłączone w ustawieniach,
     * odcinek bez rozdziałów, za mały układ).
     */
    @JvmStatic
    @JvmOverloads
    fun chapterLine(
        layout: Layout,
        podcast: Boolean,
        enabled: Boolean,
        chapters: List<PiterfyChapters.Chapter>,
        positionMs: Long,
        maxChars: Int = 44,
    ): String? {
        if (!podcast || !enabled || !hasChapterRow(layout) || chapters.isEmpty()) return null
        val index = PiterfyChapters.indexAt(chapters, positionMs)
        if (index !in chapters.indices) return null
        val title = shorten(chapters[index].title, maxChars - 4)
        return if (title.isEmpty()) "${index + 1}/${chapters.size}" else "${index + 1}/${chapters.size} · $title"
    }

    /** Skraca tekst do [max] znaków na granicy słowa i dodaje „…”; zbędne odstępy znikają. */
    @JvmStatic
    fun shorten(text: String?, max: Int): String {
        val clean = (text ?: "").replace(Regex("\\s+"), " ").trim()
        if (max <= 1) return if (clean.isEmpty()) "" else "…"
        if (clean.length <= max) return clean
        val cut = clean.substring(0, max - 1)
        val space = cut.lastIndexOf(' ')
        // nie tnij tak, żeby zostało mniej niż pół limitu (jedno długie słowo): wtedy ucinamy w słowie
        val base = if (space >= (max - 1) / 2) cut.substring(0, space) else cut
        return base.trimEnd(' ', ',', ';', ':', '-', '–', '—', '.') + "…"
    }

    /** Czy już czas na odświeżenie postępu: gra, ekran jest włączony i minęło [everyMs] od ostatniego odświeżenia. */
    @JvmStatic
    @JvmOverloads
    fun progressDue(lastAtMs: Long, nowMs: Long, playing: Boolean, screenOn: Boolean, everyMs: Long = UPDATE_EVERY_MS): Boolean {
        if (!playing || !screenOn) return false
        return lastAtMs <= 0L || nowMs - lastAtMs >= everyMs || nowMs < lastAtMs
    }

    // ── kolory ───────────────────────────────────────────────────────────────────────────────────────────────────────

    /** Kolory widżetu zabarwionego okładką: tło, tekst, tekst drugorzędny, ikony i akcent (pasek postępu, aktywny shuffle/repeat). */
    data class Colors(val background: Int, val text: Int, val subtext: Int, val icon: Int, val accent: Int)

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val SUB_ALPHA = 0xB3          // 70% bieli na drugorzędny tekst

    /**
     * Kolory z koloru okładki [ambient] (jak w odtwarzaczu: [PiterfyPlayerPalette]). Zawsze ciemne tło z kontrastem białego tekstu
     * co najmniej 4,5, więc czytelne bez względu na motyw systemu. Null, gdy okładki brak albo jest szara/czarna/biała (kolor domyślny):
     * wtedy widżet zostaje przy kolorach z zasobów, które idą za jasnym/ciemnym motywem systemu.
     */
    @JvmStatic
    fun colors(ambient: Int?): Colors? {
        if (ambient == null || PiterfyPlayerPalette.isDefault(ambient)) return null
        val background = PiterfyPlayerPalette.background(ambient, false)
        return Colors(
            background = background or (0xFF shl 24),
            text = WHITE,
            subtext = (SUB_ALPHA shl 24) or 0x00FFFFFF,
            icon = WHITE,
            accent = PiterfyPlayerPalette.accent(ambient, background),
        )
    }

    // ── sleep timer (kafelek) ───────────────────────────────────────────────────────────────────────────────────────

    /** Kroki kafelka: 0 = wyłączony, potem 15, 30, 60 minut i „do końca utworu”. */
    enum class SleepStep(val minutes: Int, val endOfTrack: Boolean) {
        OFF(0, false), MIN_15(15, false), MIN_30(30, false), MIN_60(60, false), END_OF_TRACK(0, true)
    }

    /**
     * Następny krok po stuknięciu. Gdy timer nie działa (nigdy nie ustawiony albo wygasł), pierwsze stuknięcie włącza 15 minut,
     * bez względu na zapamiętany krok; potem 30, 60, do końca utworu i wyłączenie.
     */
    @JvmStatic
    fun nextSleep(last: SleepStep?, active: Boolean): SleepStep {
        if (!active || last == null) return SleepStep.MIN_15
        val all = SleepStep.values()
        return all[(last.ordinal + 1) % all.size]
    }

    /** Krok zapisany jako liczba (SharedPreferences); nieznana wartość to null. */
    @JvmStatic
    fun sleepStepOf(ordinal: Int): SleepStep? = SleepStep.values().getOrNull(ordinal)

    /** Podpis czasu pozostałego do końca timera: „12:30”, a od godziny „1:05:00”; ujemny czas to „0:00”. */
    @JvmStatic
    fun formatRemaining(ms: Long): String {
        val total = (if (ms < 0) 0 else ms) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(java.util.Locale.ROOT, "%d:%02d", m, s)
    }

    /** Stan kafelka sleep timera do wyświetlenia: [Kind.OFF], [Kind.COUNTDOWN] z czasem albo [Kind.END_OF_TRACK]. */
    enum class Kind { OFF, COUNTDOWN, END_OF_TRACK }

    data class SleepCaption(val kind: Kind, val remaining: String?)

    @JvmStatic
    fun sleepCaption(active: Boolean, endOfTrack: Boolean, remainingMs: Long): SleepCaption = when {
        !active -> SleepCaption(Kind.OFF, null)
        endOfTrack -> SleepCaption(Kind.END_OF_TRACK, null)
        else -> SleepCaption(Kind.COUNTDOWN, formatRemaining(remainingMs))
    }
}
