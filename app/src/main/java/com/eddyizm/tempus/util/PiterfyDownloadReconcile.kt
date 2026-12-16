package com.eddyizm.tempus.util

/**
 * Piterfy: uzgadnianie trzech źródeł prawdy o pobraniach (wiersze Room `download`, indeks Media3 i pamięć na dysku). Czysta logika bez
 * Androida; wykonuje ją [PiterfyDownloadReconcileRunner].
 *
 * Reguła z AGENTS.md: `isDownloaded()` jest autorytatywne dla pary „indeks Media3 + wiersz Room”. Rozjazd robi się, gdy plik zniknie bez
 * `DownloaderManager.remove(...)` (czyszczenie danych, zewnętrzny menedżer plików, awaria zapisu): wiersz mówi „pobrane”, a indeks o niczym nie wie.
 *
 * Zasada ostrożności: naprawiamy tylko to, co jest jednoznaczne i niczego nie kosztuje użytkownika. Wszystko inne trafia do raportu.
 *  - wiersz „pobrane” bez wpisu w indeksie → kasujemy sam wiersz (metadane); pliku i tak nie ma, a wiersz kłamał w „Pobranych”;
 *  - wpis „ukończony” bez ani jednego bajtu (i bez bajtów w pamięci) → usuwamy wpis razem z wierszem przez `removeById`;
 *  - wpis w indeksie bez wiersza → TYLKO raport: to dobry plik, którego wiersz odtwarza `DownloadRepair` (nie kasujemy muzyki użytkownika);
 *  - zła zgodność bajtów w pamięci, wiersz „pobrane” przy wpisie nieudanym/aktywnym, wiersz „w toku” bez wpisu → TYLKO raport;
 *  - nic nie ruszamy przy pobraniach w toku ([Input.inFlight]), przy świeżych wpisach ([GRACE_MS]), przy nieczytelnym indeksie
 *    i gdy poprawek byłoby podejrzanie dużo ([MASS_RATIO]): to zwykle zły odczyt, nie realna utrata plików.
 * Złożoność O(n): jedna mapa na indeks i jedna na wiersze.
 */
object PiterfyDownloadReconcile {
    /** Świeży wpis (ostatnia zmiana w indeksie) zostaje w spokoju: usługa pobierania mogła go dopiero co zapisać. */
    const val GRACE_MS = 10L * 60 * 1000

    /** Przy co najmniej [MASS_MIN] wierszach poprawki dotykające więcej niż tej części wierszy nie są wykonywane. */
    const val MASS_RATIO = 0.5
    const val MASS_MIN = 10

    enum class MediaState { COMPLETED, ACTIVE, FAILED, REMOVING }

    /** [downloaded] = `download_state == 1` w tabeli `download`. */
    data class RoomRow(val id: String, val downloaded: Boolean)

    /** Wpis indeksu Media3: [bytes] = `getBytesDownloaded()`, [updatedAtMs] = `updateTimeMs`. */
    data class IndexEntry(val id: String, val state: MediaState, val bytes: Long, val updatedAtMs: Long)

    /**
     * [cachedBytes]: bajty faktycznie trzymane w pamięci pobrań dla danego id; brak klucza = nie wiadomo (nie liczymy tego jako zero).
     * [inFlight]: id przekazane usłudze pobierania i jeszcze niezakończone (`DownloaderManager.requested`).
     */
    class Input(
        val rows: List<RoomRow>,
        val index: List<IndexEntry>,
        val cachedBytes: Map<String, Long> = emptyMap(),
        val inFlight: Set<String> = emptySet(),
        val nowMs: Long = 0L,
        val indexReadable: Boolean = true,
    )

    enum class Why { ROW_WITHOUT_INDEX, EMPTY_COMPLETED }

    /** Poprawka do wykonania. */
    sealed class Fix {
        abstract val id: String
        abstract val why: Why

        /** Kasuje wyłącznie wiersz Room. */
        data class DeleteRow(override val id: String, override val why: Why) : Fix()

        /** Usuwa wpis z indeksu Media3 razem z wierszem (`DownloaderManager.removeById`). */
        data class RemoveIndexEntry(override val id: String, override val why: Why) : Fix()
    }

    enum class NoteKind {
        INDEX_UNREADABLE,
        INDEX_WITHOUT_ROW,
        PENDING_ROW_WITHOUT_INDEX,
        ROW_DONE_INDEX_FAILED,
        ROW_DONE_INDEX_ACTIVE,
        DISK_BYTES_MISSING,
        SKIPPED_IN_FLIGHT,
        SKIPPED_RECENT,
        MASS_MISMATCH_SKIPPED,
    }

    /** [id] jest puste dla uwag dotyczących całego przebiegu. */
    data class Note(val kind: NoteKind, val id: String = "")

    class Report(val fixes: List<Fix>, val notes: List<Note>, val checked: Int) {
        fun count(kind: NoteKind) = notes.count { it.kind == kind }
        val consistent: Boolean get() = fixes.isEmpty() && notes.none { it.kind != NoteKind.SKIPPED_IN_FLIGHT }
        val rowIdsToDelete: List<String> get() = fixes.filterIsInstance<Fix.DeleteRow>().map { it.id }
        val indexIdsToRemove: List<String> get() = fixes.filterIsInstance<Fix.RemoveIndexEntry>().map { it.id }
    }

    @JvmStatic
    fun reconcile(input: Input): Report {
        val checked = input.rows.size + input.index.size
        if (!input.indexReadable) return Report(emptyList(), listOf(Note(NoteKind.INDEX_UNREADABLE)), checked)

        val byId = HashMap<String, IndexEntry>(input.index.size * 2)
        for (entry in input.index) byId[entry.id] = entry
        val rowIds = HashSet<String>(input.rows.size * 2)

        val fixes = ArrayList<Fix>()
        val notes = ArrayList<Note>()

        for (row in input.rows) {
            rowIds.add(row.id)
            if (row.id in input.inFlight) { notes.add(Note(NoteKind.SKIPPED_IN_FLIGHT, row.id)); continue }
            val entry = byId[row.id]
            if (!row.downloaded) {
                // Wiersz „w toku” bez wpisu: zwykle zaraz po zleceniu albo po przerwanym zleceniu; bez znacznika czasu nie rozstrzygniemy.
                if (entry == null) notes.add(Note(NoteKind.PENDING_ROW_WITHOUT_INDEX, row.id))
                continue
            }
            if (entry == null) { fixes.add(Fix.DeleteRow(row.id, Why.ROW_WITHOUT_INDEX)); continue }
            when (entry.state) {
                MediaState.FAILED -> notes.add(Note(NoteKind.ROW_DONE_INDEX_FAILED, row.id))
                MediaState.ACTIVE, MediaState.REMOVING -> notes.add(Note(NoteKind.ROW_DONE_INDEX_ACTIVE, row.id))
                MediaState.COMPLETED -> {
                    val cached = input.cachedBytes[row.id]
                    if (entry.bytes <= 0L) {
                        when {
                            cached != null && cached > 0L -> notes.add(Note(NoteKind.DISK_BYTES_MISSING, row.id))   // sprzeczne dane: nic nie ruszamy
                            input.nowMs - entry.updatedAtMs < GRACE_MS -> notes.add(Note(NoteKind.SKIPPED_RECENT, row.id))
                            else -> fixes.add(Fix.RemoveIndexEntry(row.id, Why.EMPTY_COMPLETED))
                        }
                    } else if (cached != null && cached <= 0L) {
                        notes.add(Note(NoteKind.DISK_BYTES_MISSING, row.id))   // indeks twierdzi, że są bajty, pamięć mówi, że nie: tylko raport (klucz pamięci mógł się nie zgadzać)
                    }
                }
            }
        }

        for (entry in input.index) {
            if (entry.id in rowIds || entry.id in input.inFlight) continue
            if (entry.state == MediaState.COMPLETED) notes.add(Note(NoteKind.INDEX_WITHOUT_ROW, entry.id))
        }

        // Podejrzanie dużo poprawek naraz to prawie zawsze zły odczyt (np. nowa baza indeksu), nie masowa utrata plików.
        if (input.rows.size >= MASS_MIN && fixes.size > input.rows.size * MASS_RATIO) {
            notes.add(Note(NoteKind.MASS_MISMATCH_SKIPPED))
            return Report(emptyList(), notes, checked)
        }
        return Report(fixes, notes, checked)
    }
}
