package com.eddyizm.tempus.util

/**
 * Piterfy: „Poranny przegląd podcastów” (czysta logika, bez Androida). Jeden przycisk składa kolejkę z nowych, nieodsłuchanych odcinków
 * ulubionych audycji, od NAJKRÓTSZYCH, w limicie łącznego czasu. Pomijanie reklam działa potem tak jak w każdym odcinku podcastu
 * (`PiterfyAdSkipper` liczy się z odcinkiem, nie z kolejką), więc plan nie musi o nim nic wiedzieć.
 *
 * Reguły (wszystkie deterministyczne, równe wejście daje równy wynik):
 *  - kandydat: odcinek gotowy do odtworzenia, nieukończony, nieodsłuchany albo zaczęty, ale jeszcze poniżej [UNFINISHED_BELOW] długości,
 *    z jawną długością i opublikowany w ciągu ostatnich [Settings.days] dni;
 *  - ulubione audycje: gdy włączone „tylko ulubione”, ale aplikacja nie zna jeszcze żadnej ulubionej, bierzemy wszystkie ([Brief.usedAllShows]);
 *  - „jeden odcinek na audycję”: z każdej audycji najnowszy kandydat, a gdy ten nie mieści się w limicie, następny najnowszy, który się mieści;
 *  - zaczęty odcinek wznawia się od pozycji i liczy się tylko pozostałym czasem;
 *  - kolejność: od najkrótszego pozostałego czasu, remis rozstrzyga nowszy, potem id;
 *  - limit: odcinek, który nie mieści się w sumie, jest pomijany, a próbuje się następnych (przy sortowaniu rosnącym kolejne są dłuższe, więc
 *    zwykle nic się już nie zmieści, ale plan nie zakłada tej kolejności).
 */
object PiterfyMorningBriefPlan {
    /** Domyślne okno „nowych” odcinków w dniach. */
    const val DEFAULT_DAYS = 3

    /** Domyślny limit łącznego czasu w minutach (0 = bez limitu). */
    const val DEFAULT_LIMIT_MIN = 45

    /** Wybieralne limity w minutach; 0 = bez limitu. */
    val LIMITS_MIN: List<Int> = listOf(20, 30, 45, 60, 0)

    /** Zaczęty odcinek odsłuchany w tylu procentach długości traktujemy jak skończony (nie wchodzi do przeglądu). */
    const val UNFINISHED_BELOW = 0.9f

    private const val DAY_MS = 24L * 3600L * 1000L

    /** Odcinek z danych aplikacji: [show] to klucz audycji (`PiterfyPodcastPlan.showKey`), null gdy nieznana. */
    data class Candidate(
        val id: String,
        val show: String?,
        val title: String,
        val publishedMs: Long,
        val durationSec: Int,
        val ready: Boolean,
        val progress: PiterfyPodcastLibrary.Progress = PiterfyPodcastLibrary.Progress.NONE,
    )

    data class Settings(
        val days: Int = DEFAULT_DAYS,
        val limitMin: Int = DEFAULT_LIMIT_MIN,
        val onePerShow: Boolean = true,
        val favoritesOnly: Boolean = true,
    )

    /** Pozycja przeglądu: [resumeMs] > 0 oznacza wznowienie od tej pozycji, [remainingSec] to czas, który zostało do odsłuchania. */
    data class Item(val id: String, val show: String?, val title: String, val durationSec: Int, val resumeMs: Long, val remainingSec: Int)

    data class Brief(val items: List<Item>, val totalSec: Int, val usedAllShows: Boolean) {
        val count: Int get() = items.size

        /** Łączny czas w minutach, zaokrąglony w górę (co najmniej 1, gdy coś jest). */
        val minutes: Int get() = if (items.isEmpty()) 0 else ((totalSec + 59) / 60).coerceAtLeast(1)
        val isEmpty: Boolean get() = items.isEmpty()

        companion object { val EMPTY = Brief(emptyList(), 0, false) }
    }

    /** Limit z ustawień: jedna z [LIMITS_MIN]; wartość spoza listy (np. stary zapis) wraca do domyślnej. */
    @JvmStatic
    fun normalizeLimit(minutes: Int): Int = if (minutes in LIMITS_MIN) minutes else DEFAULT_LIMIT_MIN

    @JvmStatic
    fun durationSec(c: Candidate): Int = when {
        c.durationSec > 0 -> c.durationSec
        c.progress.durationMs > 0L -> (c.progress.durationMs / 1000L).toInt()
        else -> 0
    }

    /** Od jakiej pozycji (ms) wznowić: tylko gdy odcinek jest naprawdę zaczęty (nie przypadkowe dotknięcie). */
    @JvmStatic
    fun resumeMs(c: Candidate): Long = if (c.progress.positionMs >= PiterfyPodcastLibrary.MIN_SHOWN_MS) c.progress.positionMs else 0L

    @JvmStatic
    fun remainingSec(c: Candidate): Int {
        val duration = durationSec(c)
        if (duration <= 0) return 0
        return (duration - (resumeMs(c) / 1000L).toInt()).coerceAtLeast(0)
    }

    /** Czy odcinek w ogóle może trafić do przeglądu (bez ulubionych i limitu). */
    @JvmStatic
    fun eligible(c: Candidate, nowMs: Long, days: Int): Boolean {
        if (!c.ready || c.progress.completed) return false
        val duration = durationSec(c)
        if (duration <= 0) return false
        if (PiterfyPodcastLibrary.fraction(c.progress, duration) >= UNFINISHED_BELOW) return false
        if (c.publishedMs <= 0L || c.publishedMs > nowMs + DAY_MS) return false
        return nowMs - c.publishedMs <= days.coerceAtLeast(1) * DAY_MS
    }

    @JvmStatic
    fun plan(candidates: List<Candidate>, favoriteShows: Set<String>, settings: Settings, nowMs: Long): Brief {
        val limitSec = normalizeLimit(settings.limitMin) * 60
        val pool = candidates.distinctBy { it.id }.filter { eligible(it, nowMs, settings.days) }
        val useAll = !settings.favoritesOnly || favoriteShows.isEmpty()
        val scoped = if (useAll) pool else pool.filter { it.show != null && it.show in favoriteShows }
        val newestFirst = compareByDescending<Candidate> { it.publishedMs }.thenBy { it.id }
        val fits = { c: Candidate -> limitSec <= 0 || remainingSec(c) <= limitSec }

        val chosen: List<Candidate> = if (settings.onePerShow) {
            // audycje bez znanego klucza liczą się pojedynczo (każdy odcinek jest „swoją audycją”)
            scoped.groupBy { it.show ?: "\u0000" + it.id }.values.mapNotNull { group ->
                group.sortedWith(newestFirst).firstOrNull(fits)
            }
        } else {
            scoped.filter(fits)
        }

        val shortestFirst = compareBy<Candidate> { remainingSec(it) }.then(newestFirst)
        val items = ArrayList<Item>()
        var total = 0
        for (c in chosen.sortedWith(shortestFirst)) {
            val remaining = remainingSec(c)
            if (limitSec > 0 && total + remaining > limitSec) continue
            items.add(Item(c.id, c.show, c.title, durationSec(c), resumeMs(c), remaining))
            total += remaining
        }
        return Brief(items, total, usedAllShows = settings.favoritesOnly && favoriteShows.isEmpty() && items.isNotEmpty())
    }
}
