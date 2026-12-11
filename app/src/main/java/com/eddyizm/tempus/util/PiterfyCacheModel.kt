package com.eddyizm.tempus.util

import java.io.File

/**
 * Piterfy: limity i sprzątanie pamięci podręcznej. Czysta logika bez Androida (tylko java.io), żeby dało się ją sprawdzić testami
 * jednostkowymi: [plan] mówi, które pliki z katalogu skasować, a [sweep] i [clear] robią to na dysku.
 *
 * Zasady: sprzątamy WYŁĄCZNIE dane odtwarzalne (okładki w cache Glide, transkrypcje i rozdziały podcastów, głosy DJ, karty do
 * udostępnienia, pobrane aktualizacje). Pobrań użytkownika (indeks Media3 + wiersze w Room, `isDownloaded()`) nie dotykamy
 * nigdy: ich usuwa tylko `DownloaderManager.remove(...)`. Pliki młodsze niż [Policy.keepNewerMs] są chronione, bo mogą być właśnie
 * zapisywane albo odtwarzane.
 */
object PiterfyCacheModel {
    /** Plik z katalogu: nazwa, rozmiar w bajtach i czas ostatniej modyfikacji (ms; 0 = nieznany, traktowany jak bardzo stary). */
    data class Entry(val name: String, val size: Long, val modified: Long)

    /**
     * Limity jednego katalogu. [maxAgeMs]: pliki starsze od tego znikają; [maxBytes] i [maxFiles]: gdy suma przekracza limit, znikają
     * najstarsze; [keepNewerMs]: plików młodszych od tego nie ruszamy nigdy (nawet gdy limit jest przekroczony).
     */
    data class Policy(
        val maxAgeMs: Long = Long.MAX_VALUE,
        val maxBytes: Long = Long.MAX_VALUE,
        val maxFiles: Int = Int.MAX_VALUE,
        val keepNewerMs: Long = 0L,
    )

    /** Katalog z jego limitami; [accept] zawęża sprzątanie do plików, które aplikacja sama tam kładzie (np. `dj-*.wav` w głównym cache). */
    class Target(val dir: File, val policy: Policy, val accept: (File) -> Boolean = { true })

    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE
    const val DAY = 24 * HOUR
    const val MB = 1024L * 1024L

    /**
     * Które pliki ([entries]) skasować w chwili [now], w kolejności kasowania: najpierw te za stare, potem (od najstarszych) tyle, żeby
     * zmieścić się w [Policy.maxBytes] i [Policy.maxFiles]. Chronione pliki liczą się do sum, ale nie trafiają na listę.
     */
    @JvmStatic
    fun plan(entries: List<Entry>, policy: Policy, now: Long): List<String> {
        fun age(e: Entry) = if (e.modified <= 0L) Long.MAX_VALUE else now - e.modified
        fun isProtected(e: Entry) = policy.keepNewerMs > 0 && e.modified > 0L && age(e) < policy.keepNewerMs
        val result = ArrayList<String>()
        val alive = ArrayList<Entry>()
        for (e in entries.sortedWith(compareBy({ it.modified }, { it.name }))) {
            if (!isProtected(e) && age(e) > policy.maxAgeMs) result.add(e.name) else alive.add(e)
        }
        var bytes = alive.sumOf { it.size.coerceAtLeast(0L) }
        var count = alive.size
        for (e in alive) {                                   // alive jest posortowane od najstarszego
            if (bytes <= policy.maxBytes && count <= policy.maxFiles) break
            if (isProtected(e)) continue
            result.add(e.name)
            bytes -= e.size.coerceAtLeast(0L)
            count--
        }
        return result
    }

    private fun entries(target: Target): List<Pair<File, Entry>> =
        (target.dir.listFiles() ?: emptyArray()).filter { it.isFile && target.accept(it) }
            .map { it to Entry(it.name, it.length(), it.lastModified()) }

    /** Łączny rozmiar plików objętych [targets]. */
    @JvmStatic
    fun size(targets: List<Target>): Long = targets.sumOf { t -> entries(t).sumOf { it.second.size } }

    /** Liczba plików objętych [targets]. */
    @JvmStatic
    fun count(targets: List<Target>): Int = targets.sumOf { entries(it).size }

    /** Sprzątanie według limitów każdego katalogu. Zwraca liczbę skasowanych plików; błędy dysku są ignorowane (spróbujemy następnym razem). */
    @JvmStatic
    fun sweep(targets: List<Target>, now: Long = System.currentTimeMillis()): Int = run(targets, now, clearAll = false)

    /** „Wyczyść”: kasuje wszystko poza chronionymi (świeżymi) plikami. Zwraca liczbę skasowanych plików. */
    @JvmStatic
    fun clear(targets: List<Target>, now: Long = System.currentTimeMillis()): Int = run(targets, now, clearAll = true)

    private fun run(targets: List<Target>, now: Long, clearAll: Boolean): Int {
        var removed = 0
        for (target in targets) {
            val files = entries(target)
            val policy = if (clearAll) Policy(maxAgeMs = Long.MIN_VALUE, keepNewerMs = target.policy.keepNewerMs) else target.policy
            val doomed = plan(files.map { it.second }, policy, now).toSet()
            for ((file, entry) in files) {
                if (entry.name in doomed && runCatching { file.delete() }.getOrDefault(false)) removed++
            }
        }
        return removed
    }
}
