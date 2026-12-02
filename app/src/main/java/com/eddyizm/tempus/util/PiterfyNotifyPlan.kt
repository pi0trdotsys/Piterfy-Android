package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyNotifyModel.Group
import com.eddyizm.tempus.util.PiterfyNotifyModel.Item

/**
 * Piterfy: plan powiadomień o nowościach. Czysta logika bez Androida (testy JVM). Zadanie w tle co jakiś czas pyta serwer o zdarzenia
 * od ostatniej udanej odpowiedzi ([sinceFor]); [plan] rozstrzyga, co z tego pokazać:
 *  - **deduplikacja:** to samo id nie powiadamia dwa razy (pamiętamy ostatnie [SEEN_MAX] id);
 *  - **grupowanie:** więcej niż [GROUP_THRESHOLD] zdarzeń jednej grupy to jedno powiadomienie zbiorcze („Nowe odcinki (5)”);
 *  - **cisza nocna:** w ciszy zdarzenia czekają, a po jej końcu wychodzą jednym zbiorczym powiadomieniem ([Notice.Digest]);
 *  - **limit dzienny:** najwyżej [DAILY_LIMIT] powiadomień na dzień; nadmiar zbiera się w jedno ostatnie, a gdy limit się wyczerpał,
 *    zdarzenia czekają do następnego dnia.
 * Stan ([State]) zapisuje się tekstem ([encode]/[decode]) w SharedPreferences, osobno dla każdego konta.
 */
object PiterfyNotifyPlan {
    /** Pierwsze uruchomienie nie zalewa starymi: pytamy tylko o ostatnie 6 godzin. */
    const val FIRST_RUN_WINDOW_S = 6 * 3600L

    /** Po długiej przerwie (telefon wyłączony, brak sieci) też nie cofamy się dalej niż to. */
    const val MAX_LOOKBACK_S = 72 * 3600L

    const val SEEN_MAX = 300
    const val GROUP_THRESHOLD = 3
    const val DAILY_LIMIT = 12
    const val PENDING_MAX = 100

    const val DEFAULT_QUIET_FROM = 22 * 60
    const val DEFAULT_QUIET_TO = 7 * 60

    /** Wybieralne częstotliwości sprawdzania, w minutach. */
    val INTERVALS_MIN = listOf(30, 60, 180, 720)
    const val DEFAULT_INTERVAL_MIN = 60

    @JvmStatic
    fun normalizeInterval(minutes: Int): Int = if (minutes in INTERVALS_MIN) minutes else DEFAULT_INTERVAL_MIN

    /** `since` dla serwera: ostatni zegar serwera z udanej odpowiedzi albo „teraz − 6 h”; nigdy dalej niż [MAX_LOOKBACK_S] wstecz. */
    @JvmStatic
    fun sinceFor(lastNowSec: Long?, nowSec: Long): Long {
        val floor = (nowSec - MAX_LOOKBACK_S).coerceAtLeast(0)
        val first = (nowSec - FIRST_RUN_WINDOW_S).coerceAtLeast(0)
        return if (lastNowSec == null || lastNowSec <= 0) first else lastNowSec.coerceIn(floor, nowSec.coerceAtLeast(floor))
    }

    /** Czy minuta doby [minuteOfDay] (0–1439) leży w ciszy od [fromMin] do [toMin]; przedział może przechodzić przez północ. */
    @JvmStatic
    fun isQuiet(minuteOfDay: Int, fromMin: Int, toMin: Int): Boolean {
        val from = fromMin.coerceIn(0, 1439)
        val to = toMin.coerceIn(0, 1439)
        if (from == to) return false                         // pusty przedział: brak ciszy
        return if (from < to) minuteOfDay in from until to else minuteOfDay >= from || minuteOfDay < to
    }

    @JvmStatic
    fun dayKey(nowMs: Long, utcOffsetMs: Long): Long = Math.floorDiv(nowMs + utcOffsetMs, 86_400_000L)

    @JvmStatic
    fun minuteOfDay(nowMs: Long, utcOffsetMs: Long): Int = (Math.floorMod(nowMs + utcOffsetMs, 86_400_000L) / 60_000L).toInt()

    data class Config(
        val quietEnabled: Boolean = true,
        val quietFromMin: Int = DEFAULT_QUIET_FROM,
        val quietToMin: Int = DEFAULT_QUIET_TO,
        val dailyLimit: Int = DAILY_LIMIT,
        val groupThreshold: Int = GROUP_THRESHOLD,
    )

    /** [seen]: ostatnie id (najnowsze na końcu); [pending]: zdarzenia czekające na koniec ciszy albo nowy dzień; [shown]: ile powiadomień pokazano w dniu [dayKey]. */
    data class State(val seen: List<String> = emptyList(), val pending: List<Item> = emptyList(), val dayKey: Long = 0L, val shown: Int = 0)

    sealed class Notice {
        abstract val items: List<Item>

        /** Jedno zdarzenie: tytuł i tekst z serwera, dotknięcie otwiera cel. */
        class Single(val item: Item) : Notice() { override val items: List<Item> get() = listOf(item) }

        /** Więcej niż [GROUP_THRESHOLD] zdarzeń jednej grupy: „Nowe odcinki (5)”. */
        class Bundle(val group: Group, override val items: List<Item>) : Notice()

        /** Zbiorcze po ciszy nocnej, po przekroczeniu limitu dziennego albo po zaległościach: grupy mogą być różne. */
        class Digest(override val items: List<Item>) : Notice()
    }

    class Result(val notices: List<Notice>, val state: State)

    /**
     * [fresh]: zdarzenia z serwera (od najstarszego); [nowMs] i [utcOffsetMs]: zegar telefonu i jego strefa (cisza i dzień liczą się
     * lokalnie). Zwraca powiadomienia do pokazania teraz i nowy stan; zdarzenia widziane wcześniej są pomijane.
     */
    @JvmStatic
    fun plan(fresh: List<Item>, state: State, nowMs: Long, utcOffsetMs: Long, config: Config = Config()): Result {
        val today = dayKey(nowMs, utcOffsetMs)
        val shownToday = if (state.dayKey == today) state.shown else 0

        val known = HashSet<String>(state.seen)
        val waiting = state.pending.map { it.id }.toHashSet()
        val added = ArrayList<Item>()
        for (item in fresh) {
            if (item.id in known || item.id in waiting) continue    // też zdarzenia, które już czekają
            known.add(item.id)
            added.add(item)
        }
        val seen = (state.seen + added.map { it.id }).takeLast(SEEN_MAX)
        val candidates = (state.pending + added).sortedBy { it.atSec }

        fun result(notices: List<Notice>, pending: List<Item>, shown: Int) =
            Result(notices, State(seen, pending.takeLast(PENDING_MAX), today, shown))

        if (candidates.isEmpty()) return result(emptyList(), emptyList(), shownToday)
        if (config.quietEnabled && isQuiet(minuteOfDay(nowMs, utcOffsetMs), config.quietFromMin, config.quietToMin)) {
            return result(emptyList(), candidates, shownToday)
        }
        val room = (config.dailyLimit - shownToday).coerceAtLeast(0)
        if (room == 0) return result(emptyList(), candidates, shownToday)

        // po ciszy albo po limicie czekały zdarzenia: jedno zbiorcze zamiast serii powiadomień naraz
        if (state.pending.isNotEmpty()) {
            val digest = Notice.Digest(candidates)
            return result(listOf<Notice>(digest), emptyList(), shownToday + 1)
        }

        val notices = ArrayList<Notice>()
        for (group in Group.values()) {
            val items = candidates.filter { it.group == group }
            when {
                items.isEmpty() -> {}
                items.size > config.groupThreshold -> notices.add(Notice.Bundle(group, items))
                else -> items.forEach { notices.add(Notice.Single(it)) }
            }
        }
        if (notices.size <= room) return result(notices, emptyList(), shownToday + notices.size)

        // za dużo na limit: pierwsze (room − 1) zostają, reszta zbiera się w jedno ostatnie powiadomienie
        val keep = notices.take(room - 1)
        val rest = notices.drop(room - 1).flatMap { it.items }.sortedBy { it.atSec }
        return result(keep + Notice.Digest(rest), emptyList(), shownToday + room)
    }

    // ── zapis stanu ─────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun clean(text: String?) = (text ?: "").replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    @JvmStatic
    fun encode(state: State): String {
        val lines = ArrayList<String>()
        lines.add("v1\t${state.dayKey}\t${state.shown}")
        state.seen.takeLast(SEEN_MAX).forEach { lines.add("S\t${clean(it)}") }
        state.pending.takeLast(PENDING_MAX).forEach { item ->
            val t = item.target
            lines.add(listOf("P", clean(item.id), item.group.key, clean(item.title), clean(item.text), item.atSec.toString(),
                clean(t?.type), clean(t?.id), clean(t?.show), clean(t?.artist)).joinToString("\t"))
        }
        return lines.joinToString("\n")
    }

    @JvmStatic
    fun decode(text: String?): State {
        if (text.isNullOrBlank()) return State()
        val lines = text.split('\n')
        val head = lines.first().split('\t')
        if (head.firstOrNull() != "v1") return State()
        val seen = ArrayList<String>()
        val pending = ArrayList<Item>()
        for (line in lines.drop(1)) {
            val p = line.split('\t')
            when (p.firstOrNull()) {
                "S" -> p.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { seen.add(it) }
                "P" -> {
                    val id = p.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: continue
                    val group = Group.of(p.getOrNull(2)) ?: continue
                    val title = p.getOrNull(3)?.takeIf { it.isNotEmpty() } ?: continue
                    val type = p.getOrNull(6)?.takeIf { it.isNotEmpty() }
                    val targetId = p.getOrNull(7)?.takeIf { it.isNotEmpty() }
                    val target = if (type != null && targetId != null) {
                        PiterfyNotifyModel.Target(type, targetId, p.getOrNull(8)?.takeIf { it.isNotEmpty() }, p.getOrNull(9)?.takeIf { it.isNotEmpty() })
                    } else null
                    pending.add(Item(id, group, title, p.getOrNull(4).orEmpty(), p.getOrNull(5)?.toLongOrNull() ?: 0L, target))
                }
            }
        }
        return State(seen.takeLast(SEEN_MAX), pending.takeLast(PENDING_MAX), head.getOrNull(1)?.toLongOrNull() ?: 0L, head.getOrNull(2)?.toIntOrNull() ?: 0)
    }
}
