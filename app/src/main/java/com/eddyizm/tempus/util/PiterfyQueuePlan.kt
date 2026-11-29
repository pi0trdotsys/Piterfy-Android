package com.eddyizm.tempus.util

/**
 * Piterfy: czysta logika „Cofnij” dla kolejki (bez Androida, testy: PiterfyQueuePlanTest). Cofnięcie jest bezpieczne tylko
 * wtedy, gdy kolejka wygląda dokładnie tak, jak tuż po akcji — inaczej wstawilibyśmy utwory w złe miejsce albo usunęli cudzy
 * utwór, więc każda decyzja porównuje bieżące identyfikatory z oczekiwanymi.
 */
object PiterfyQueuePlan {
    /** Zakres [from, to) do wyczyszczenia: wszystko po bieżącym utworze; null, gdy nie ma czego czyścić. */
    @JvmStatic
    fun clearRange(current: Int, size: Int): IntArray? {
        val from = (current + 1).coerceAtLeast(0)
        return if (size > from) intArrayOf(from, size) else null
    }

    /** Identyfikatory kolejki po usunięciu zakresu [from, to) — to musi pokazać kolejka, żeby cofnięcie było dozwolone. */
    @JvmStatic
    fun idsAfterRemoving(ids: List<String>, from: Int, to: Int): List<String> {
        if (from < 0 || to > ids.size || from >= to) return ids
        return ids.subList(0, from) + ids.subList(to, ids.size)
    }

    /** Czy wolno przywrócić usunięte utwory w miejsce [at]: kolejka dokładnie taka, jak oczekujemy, i [at] w jej zakresie. */
    @JvmStatic
    fun canRestore(actual: List<String>, expected: List<String>, at: Int): Boolean = actual == expected && at in 0..actual.size

    /** Gdzie na osi czasu wylądował dodany utwór: zaraz po bieżącym ([next]) albo na końcu. */
    @JvmStatic
    fun enqueuedIndex(next: Boolean, current: Int, count: Int): Int = if (next) current + 1 else count - 1

    /**
     * Czy wolno cofnąć dodanie utworu [songId]: na oczekiwanym miejscu faktycznie leży ten utwór (nic się nie przesunęło) i
     * nie jest to aktualnie grany utwór. Zwraca indeks do usunięcia albo -1.
     */
    @JvmStatic
    fun undoEnqueueIndex(ids: List<String>, songId: String, next: Boolean, current: Int): Int {
        val index = enqueuedIndex(next, current, ids.size)
        return if (index in ids.indices && index != current && ids[index] == songId) index else -1
    }

    /**
     * Miejsce w kolejce, na które trafia utwór z pozycji [index] po „Zagraj następny”: zaraz po bieżącym. Utwór sprzed bieżącego
     * po wyjęciu przesuwa bieżący o jedno w dół, więc ląduje na pozycji bieżącego. -1, gdy pozycje są poza kolejką albo to
     * bieżący utwór (jego nie ruszamy).
     */
    @JvmStatic
    fun playNextTarget(index: Int, current: Int, size: Int): Int {
        if (index !in 0 until size || index == current) return -1
        val target = if (index < current) current else current + 1
        return if (target in 0 until size) target else -1
    }

    /** Przesuwa element z [from] na [to] (reszta się przesuwa o jedno); poza zakresem zwraca listę bez zmian. */
    @JvmStatic
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val out = list.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    /** Co robi przeciągnięcie wiersza z listy utworów: w prawo — zagraj następny, w lewo — dodaj na koniec kolejki. */
    enum class Swipe { PLAY_NEXT, ADD_TO_END }

    @JvmStatic
    fun swipeFor(towardsRight: Boolean): Swipe = if (towardsRight) Swipe.PLAY_NEXT else Swipe.ADD_TO_END

    /**
     * Domyślna nazwa playlisty zapisanej z kolejki: „[prefix] rrrr-MM-dd GG:mm” w strefie [zone]. Sama data, bez nazwy
     * utworu: kolejka bywa mieszanką, a data jednoznacznie odróżnia zapisy.
     */
    @JvmStatic
    fun defaultPlaylistName(prefix: String, epochMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
        format.timeZone = zone
        return "${prefix.trim()} ${format.format(java.util.Date(epochMs))}".trim()
    }

    /**
     * Jak ponownie zagrać utwór z historii w kolejce o identyfikatorach [ids] (bieżący: [current]). Jeśli utwór już w niej jest,
     * skaczemy do niego (najpierw najbliższe wystąpienie przed bieżącym — typowo „przed chwilą pominięty” — potem bieżące, na końcu
     * kolejne), nic nie wstawiając ([Replay.insertAt] = -1). Jeśli go nie ma, wstawiamy zaraz po bieżącym i skaczemy tam, więc
     * reszta kolejki zostaje nietknięta.
     */
    data class Replay(val seekIndex: Int, val insertAt: Int)

    @JvmStatic
    fun replayPlan(ids: List<String>, songId: String, current: Int): Replay {
        var before = -1
        var after = -1
        var here = false
        for (i in ids.indices) {
            if (ids[i] != songId) continue
            when {
                i < current -> before = i
                i == current -> here = true
                after < 0 -> after = i
            }
        }
        val existing = when {
            before >= 0 -> before
            here -> current
            else -> after
        }
        if (existing >= 0) return Replay(existing, -1)
        val at = (current + 1).coerceIn(0, ids.size)
        return Replay(at, at)
    }
}
