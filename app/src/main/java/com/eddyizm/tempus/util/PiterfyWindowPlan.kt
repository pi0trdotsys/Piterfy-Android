package com.eddyizm.tempus.util

import kotlin.math.roundToInt

/**
 * Piterfy: układ pełnego odtwarzacza zależny od rozmiaru okna. Czysta logika (bez Androida), żeby dało się ją sprawdzić testem
 * jednostkowym: wybór układu (jednopanelowy jak na telefonie albo dwupanelowy na tablecie, składanym urządzeniu i dużym oknie),
 * podział szerokości na lewy panel (okładka i sterowanie) i prawy (zakładki Kolejka / Tekst) oraz wybór zakładki.
 *
 * Układ dwupanelowy włącza się, gdy okno jest szerokie (co najmniej [SPLIT_MIN_WIDTH_DP]) ORAZ dość wysokie
 * ([SPLIT_MIN_HEIGHT_DP]): lewy panel to klasyczny układ „okładka nad sterowaniem”, który potrzebuje wysokości. Telefon w poziomie ma
 * szerokość powyżej 600 dp, ale tylko około 360 dp wysokości, więc zostaje przy dotychczasowym układzie poziomym (okładka z lewej,
 * sterowanie z prawej, strony przesuwane palcem): tam dwa panele byłyby ciasne. Telewizor ma własny odtwarzacz i nigdy nie dzieli.
 */
object PiterfyWindowPlan {
    /** Od tej szerokości okna (dp) odtwarzacz może się podzielić na dwa panele (klasa „medium” Material). */
    const val SPLIT_MIN_WIDTH_DP = 600

    /** Od tej wysokości okna (dp) lewy panel (okładka nad sterowaniem) mieści się bez ściskania. */
    const val SPLIT_MIN_HEIGHT_DP = 480

    /** Od tej szerokości (dp) lewy panel dostaje mniej miejsca, a panel boczny więcej (szerokie okna 12" i składane po rozłożeniu). */
    const val WIDE_WIDTH_DP = 1000

    const val LEFT_FRACTION = 0.5f
    const val LEFT_FRACTION_WIDE = 0.42f

    /** Zakładki panelu bocznego. [Tab.TEXT] to teksty piosenek, a dla podcastów transkrypcja (ten sam ekran). */
    enum class Tab { QUEUE, TEXT }

    /** Klasy szerokości okna (jak „window size classes” Material). */
    enum class WidthClass { COMPACT, MEDIUM, EXPANDED }

    data class Layout(val split: Boolean, val leftFraction: Float, val widthClass: WidthClass)

    @JvmStatic
    fun widthClass(widthDp: Int): WidthClass = when {
        widthDp < SPLIT_MIN_WIDTH_DP -> WidthClass.COMPACT
        widthDp < 840 -> WidthClass.MEDIUM
        else -> WidthClass.EXPANDED
    }

    /**
     * Układ dla okna o rozmiarze [widthDp] × [heightDp]. [television]: telewizor (zawsze jeden panel). [enabled]: ustawienie
     * użytkownika (domyślnie włączone); wyłączone daje zawsze układ jednopanelowy.
     */
    @JvmStatic
    @JvmOverloads
    fun layoutFor(widthDp: Int, heightDp: Int, television: Boolean = false, enabled: Boolean = true): Layout {
        val cls = widthClass(widthDp)
        val split = enabled && !television && widthDp >= SPLIT_MIN_WIDTH_DP && heightDp >= SPLIT_MIN_HEIGHT_DP
        return Layout(split, if (widthDp >= WIDE_WIDTH_DP) LEFT_FRACTION_WIDE else LEFT_FRACTION, cls)
    }

    /** Szerokość lewego panelu w pikselach dla okna o szerokości [windowPx]; prawy panel dostaje resztę. */
    @JvmStatic
    fun leftWidthPx(windowPx: Int, layout: Layout): Int =
        if (!layout.split) windowPx else Math.round(windowPx * layout.leftFraction).coerceIn(1, (windowPx - 1).coerceAtLeast(1))

    /**
     * Zakładka do pokazania: zapamiętana ([previous], np. po obrocie ekranu), a gdy jej nie ma, to dla podcastu z transkrypcją tekst,
     * w pozostałych przypadkach kolejka.
     */
    @JvmStatic
    fun initialTab(previous: Tab?, podcast: Boolean, hasText: Boolean): Tab = previous ?: if (podcast && hasText) Tab.TEXT else Tab.QUEUE

    /** Numer zakładki do zapisu w pamięci (ViewModel); -1 oznacza „brak wyboru”. */
    @JvmStatic fun encode(tab: Tab?): Int = tab?.ordinal ?: -1

    @JvmStatic fun decode(value: Int): Tab? = Tab.values().getOrNull(value)

    /** Zakładka, na którą przełącza przycisk „tekst” w sterowaniu: z tekstu na kolejkę i odwrotnie (przycisk działa jak przełącznik). */
    @JvmStatic fun toggled(current: Tab?): Tab = if (current == Tab.TEXT) Tab.QUEUE else Tab.TEXT

    /** Czy przy zmianie z [from] na [to] trzeba w ogóle wymieniać zawartość (to samo wybranie nie odświeża ekranu). */
    @JvmStatic fun needsSwitch(from: Tab?, to: Tab): Boolean = from != to
}

/**
 * Piterfy: dotykowe potwierdzenia panelu odtwarzacza przy przeciąganiu. Czysta logika; wywołuje ją MainActivity z wywołań zwrotnych
 * panelu (BottomSheetBehavior). Dwa wrażenia: „próg” (lekkie tyknięcie, gdy palec przeciągnie panel przez połowę drogi, więc wiadomo,
 * że puszczenie rozwinie albo zwinie panel) oraz „zatrzaśnięcie” (potwierdzenie, gdy panel w pełni się rozwinie albo zwinie po
 * ruchu użytkownika, a nie przy odtwarzaniu stanu po starcie).
 */
object PiterfySheetPlan {
    /** Połowa drogi: po jej przekroczeniu puszczenie palca kończy ruch w drugim stanie. */
    const val THRESHOLD = 0.5f

    /** Czy przesunięcie z [previous] na [now] przecięło próg (w którąkolwiek stronę). Pierwszy pomiar (ujemny [previous]) nie liczy się. */
    @JvmStatic
    @JvmOverloads
    fun crossedThreshold(previous: Float, now: Float, threshold: Float = THRESHOLD): Boolean {
        if (previous < 0f || now < 0f) return false
        return (previous < threshold && now >= threshold) || (previous >= threshold && now < threshold)
    }

    /**
     * Czy ustalenie się panelu w stanie końcowym zasługuje na potwierdzenie: tylko po ruchu użytkownika albo animacji ustalania
     * ([wasMoving]: poprzedni stan to przeciąganie lub ustalanie), nie przy pierwszym ustawieniu po uruchomieniu aplikacji.
     */
    @JvmStatic
    fun settledByUser(wasMoving: Boolean, expanded: Boolean, collapsed: Boolean): Boolean = wasMoving && (expanded || collapsed)

    /**
     * Dokąd (w pikselach od góry zawartości panelu) rysować wnętrze pełnego odtwarzacza. Zwinięty panel ma [headerPx] nagłówka,
     * ale sięga jeszcze pod dolną nawigację; przy szklanej (półprzezroczystej) nawigacji przebijały przez nią napisy i przyciski
     * pełnego odtwarzacza. Wnętrze kończy się więc tam, gdzie zaczyna się nawigacja ([navTopInContent], w układzie zawartości),
     * lecz nigdy wyżej niż nagłówek. Bez widocznej nawigacji ([navTopInContent] == null) nic się nie przycina.
     */
    @JvmStatic
    fun contentClipBottom(contentHeight: Int, headerPx: Int, navTopInContent: Float?): Int {
        if (navTopInContent == null) return contentHeight
        return navTopInContent.roundToInt().coerceIn(headerPx.coerceIn(0, contentHeight), contentHeight)
    }
}
