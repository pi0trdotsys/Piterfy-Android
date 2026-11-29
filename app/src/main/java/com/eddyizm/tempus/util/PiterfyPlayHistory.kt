package com.eddyizm.tempus.util

/**
 * Piterfy: historia odtwarzania (ostatnie ~50 utworów i odcinków) oraz „cofnij pominięcie”. Czysty model bez Androida (testy:
 * PiterfyPlayHistoryTest); wpisy są niemutowalne, najnowszy jest pierwszy, a każda operacja zwraca nową listę. Zapis i
 * powiadomienia robi [PiterfyPlayHistoryStore], a samo odtworzenie wpisu — MediaManager.replay (plan: PiterfyQueuePlan.replayPlan).
 *
 * Utwór trafia do historii, gdy jego odsłuch się skończy (naturalnie albo przez pominięcie) i trwał dość długo, żeby coś znaczyć.
 * Ten sam utwór nigdy nie występuje dwa razy: ponowne zagranie przesuwa go na początek.
 */
object PiterfyPlayHistory {
    const val CAP = 50

    /** Krótszych odsłuchów nie zapisujemy: to przeklikiwanie, nie słuchanie. */
    const val MIN_PLAYED_MS = 3_000L

    /** Pominięcie liczy się, gdy do końca utworu zostało więcej niż tyle (inaczej to zwykłe skończenie). */
    const val SKIP_REMAINING_MS = 10_000L

    /** Tak długo po pominięciu utworu historia proponuje „wróć do niego” u góry listy. */
    const val SKIP_WINDOW_MS = 10 * 60_000L

    /** „Cofnij” przy samym pominięciu pokazujemy tylko wtedy, gdy słuchałeś dość długo (to nie była próbka)… */
    const val OFFER_MIN_PLAYED_MS = 45_000L

    /** …zostało dość dużo do końca… */
    const val OFFER_MIN_REMAINING_MS = 60_000L

    /** …i najwyżej raz na tyle, żeby przy częstym pomijaniu pasek nie wyskakiwał za każdym razem. */
    const val OFFER_COOLDOWN_MS = 120_000L

    /** [payload] to nieprzezroczysty opis utworu (JSON obiektu Child), z którego aplikacja buduje element kolejki odtwarzacza. */
    data class Entry(
        val id: String,
        val title: String,
        val artist: String,
        val durationSec: Int,
        val playedAt: Long,
        /** Gdzie skończyłeś (ms); przy pominięciu tu wracamy, przy skończonym utworze gramy od początku. */
        val positionMs: Long,
        val skipped: Boolean,
        val payload: String,
    )

    /** Czy odsłuch o długości [playedMs] trafia do historii (bardzo krótki utwór liczy się, gdy przesłuchałeś jego większość). */
    @JvmStatic
    fun shouldRecord(playedMs: Long, durationMs: Long): Boolean {
        if (playedMs >= MIN_PLAYED_MS) return true
        return durationMs in 1 until MIN_PLAYED_MS * 2 && playedMs >= durationMs / 2
    }

    /** Pominięcie to ręczne przejście dalej, gdy do końca zostało sporo; przy nieznanej długości liczy się każde ręczne. */
    @JvmStatic
    fun isSkip(manual: Boolean, playedMs: Long, durationMs: Long): Boolean {
        if (!manual) return false
        return durationMs <= 0L || durationMs - playedMs > SKIP_REMAINING_MS
    }

    /** Czy przy tym pominięciu pokazać pasek „Cofnij”: słuchałeś długo, jest co dosłuchać i pasek nie pokazywał się przed chwilą. */
    @JvmStatic
    fun offerUndo(playedMs: Long, durationMs: Long, lastOfferAt: Long, now: Long): Boolean {
        if (playedMs < OFFER_MIN_PLAYED_MS) return false
        if (durationMs > 0L && durationMs - playedMs < OFFER_MIN_REMAINING_MS) return false
        return lastOfferAt <= 0L || now - lastOfferAt >= OFFER_COOLDOWN_MS
    }

    /** Dopisuje [entry] na początek, usuwając wcześniejszy wpis tego samego utworu i obcinając do [CAP]. */
    @JvmStatic
    fun record(list: List<Entry>, entry: Entry): List<Entry> {
        if (entry.id.isEmpty()) return list
        val out = ArrayList<Entry>(minOf(list.size + 1, CAP))
        out.add(entry)
        for (e in list) {
            if (e.id != entry.id) out.add(e)
            if (out.size >= CAP) break
        }
        return out
    }

    @JvmStatic fun remove(list: List<Entry>, id: String): List<Entry> = list.filter { it.id != id }

    /** Wraca wpis na swoje miejsce (cofnięcie usunięcia); nic nie robi, gdy utwór już jest na liście. */
    @JvmStatic
    fun restore(list: List<Entry>, entry: Entry, at: Int): List<Entry> {
        if (list.any { it.id == entry.id } || list.size >= CAP) return list
        val out = list.toMutableList()
        out.add(at.coerceIn(0, out.size), entry)
        return out
    }

    /** Ostatnio pominięty utwór, o ile to najnowszy wpis i pominięcie było nie dawniej niż [windowMs] temu; inaczej null. */
    @JvmStatic
    fun latestSkip(list: List<Entry>, now: Long, windowMs: Long = SKIP_WINDOW_MS): Entry? {
        val newest = list.firstOrNull() ?: return null
        return newest.takeIf { it.skipped && now - it.playedAt in 0..windowMs }
    }

    enum class Bucket { TODAY, YESTERDAY, EARLIER }

    /** Do którego dnia należy [at]: dziś, wczoraj albo wcześniej ([offsetMs] to przesunięcie strefy czasowej względem UTC). */
    @JvmStatic
    fun bucket(at: Long, now: Long, offsetMs: Long = 0L): Bucket {
        val day = Math.floorDiv(at + offsetMs, DAY_MS)
        val today = Math.floorDiv(now + offsetMs, DAY_MS)
        return when (today - day) {
            0L -> Bucket.TODAY
            1L -> Bucket.YESTERDAY
            else -> Bucket.EARLIER
        }
    }

    enum class AgeUnit { NOW, MINUTES, HOURS, DAYS }

    data class Age(val unit: AgeUnit, val value: Int)

    /** Jak dawno temu: „teraz” (do minuty), minuty, godziny (do doby) albo dni. */
    @JvmStatic
    fun age(at: Long, now: Long): Age {
        val minutes = ((now - at).coerceAtLeast(0L) / 60_000L).toInt()
        return when {
            minutes < 1 -> Age(AgeUnit.NOW, 0)
            minutes < 60 -> Age(AgeUnit.MINUTES, minutes)
            minutes < 24 * 60 -> Age(AgeUnit.HOURS, minutes / 60)
            else -> Age(AgeUnit.DAYS, minutes / (24 * 60))
        }
    }

    private const val DAY_MS = 24L * 3600_000L

    // ── zapis: jedna linia na wpis, pola rozdzielone tabulatorem, znaki specjalne z odwrotnym ukośnikiem ──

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

    @JvmStatic
    fun encode(list: List<Entry>): String =
        list.joinToString("\n") { e ->
            listOf(
                escape(e.id), escape(e.title), escape(e.artist), e.durationSec.toString(), e.playedAt.toString(),
                e.positionMs.toString(), if (e.skipped) "1" else "0", escape(e.payload),
            ).joinToString("\t")
        }

    /** Odczyt odporny na uszkodzone linie (są pomijane), duplikaty id i nadmiar ponad [CAP]. */
    @JvmStatic
    fun decode(text: String?): List<Entry> {
        if (text.isNullOrEmpty()) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<Entry>()
        for (line in text.split('\n')) {
            val p = line.split('\t')
            if (p.size < 8) continue
            val id = unescape(p[0])
            if (id.isEmpty() || !seen.add(id)) continue
            out.add(
                Entry(
                    id, unescape(p[1]), unescape(p[2]), p[3].toIntOrNull() ?: 0, p[4].toLongOrNull() ?: 0L,
                    (p[5].toLongOrNull() ?: 0L).coerceAtLeast(0L), p[6] == "1", unescape(p[7]),
                ),
            )
            if (out.size >= CAP) break
        }
        return out
    }
}
