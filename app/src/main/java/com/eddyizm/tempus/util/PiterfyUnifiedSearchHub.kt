package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.App
import com.eddyizm.tempus.database.AppDatabase
import com.eddyizm.tempus.subsonic.models.Child
import java.util.concurrent.Executors

/**
 * Piterfy: dodatkowe źródła wyszukiwania zunifikowanego obok `search3` (tego pilnuje SearchingRepository): transkrypcje na serwerze,
 * słowniczek trybu nauki i pobrane utwory na urządzeniu. Każde zapytanie dostaje nowy numer; odpowiedzi ze starszych zapytań są
 * odrzucane, a prośby do serwera anulowane, więc szybkie pisanie nie miesza wyników. Wyniki wracają na głównym wątku.
 * Tryb offline: transkrypcje się pomija (serwer niedostępny), słowniczek idzie z pamięci (jeśli go znamy), a „Pobrane” czytamy z bazy.
 */
@UnstableApi
class PiterfyUnifiedSearchHub {
    interface Listener {
        /** Wynik szukania w transkrypcjach; null, gdy się nie udało. */
        fun onTranscripts(query: String, hits: List<PiterfyTranscriptModel.Hit>?)

        /** Dopasowane słówka (pusta lista, gdy nic nie pasuje albo słowniczek jest niedostępny). */
        fun onWords(query: String, hits: List<PiterfyUnifiedSearch.WordHit>)

        /** Pobrane utwory pasujące do zapytania (tylko gdy [start] dostało offline = true). */
        fun onLocal(query: String, songs: List<@JvmSuppressWildcards Child>)
    }

    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var transcripts: PiterfyTranscriptClient.Request? = null
    private var vocab: PiterfyTranscriptClient.Request? = null

    /** Czy to źródło w ogóle zostanie zapytane (żeby ekran od razu wiedział, że nie czeka na nie). */
    fun usesTranscripts(offline: Boolean): Boolean = !offline
    fun usesWords(): Boolean = PiterfyLearnPrefs.enabled() || PiterfyLearnPrefs.used() || PiterfyLangClient.cachedVocab() != null

    fun cancel() {
        generation++
        transcripts?.cancel(); transcripts = null
        vocab?.cancel(); vocab = null
    }

    fun start(query: String, offline: Boolean, listener: Listener) {
        cancel()
        val mine = generation
        val current = { generation == mine }
        if (!offline) {
            transcripts = PiterfyTranscriptClient.search(query, { hits -> if (current()) listener.onTranscripts(query, hits) })
        }
        if (usesWords()) searchWords(query, offline, current, listener)
        if (offline) loadLocal(query, current, listener)
    }

    private fun searchWords(query: String, offline: Boolean, current: () -> Boolean, listener: Listener) {
        val cached = PiterfyLangClient.cachedVocab()
        if (cached != null && (offline || PiterfyLangClient.vocabFresh(FRESH_MS))) {
            listener.onWords(query, PiterfyUnifiedSearch.matchWords(cached.items, query))
            return
        }
        if (offline) { listener.onWords(query, emptyList()); return }
        vocab = PiterfyLangClient.vocab { result ->
            if (!current()) return@vocab
            val items = when (result) {
                is PiterfyLangModel.VocabResult.Ready -> result.vocab.items
                else -> cached?.items.orEmpty()          // słowniczek niedostępny albo błąd: ostatnia znana lista, a bez niej pusto (to nie błąd wyszukiwania)
            }
            listener.onWords(query, PiterfyUnifiedSearch.matchWords(items, query))
        }
    }

    private fun loadLocal(query: String, current: () -> Boolean, listener: Listener) {
        io.execute {
            val matches = try {
                val tracker = DownloadUtil.getDownloadTracker(App.getContext())
                val downloaded = AppDatabase.getInstance().downloadDao().getAllSync().filter { tracker.isDownloaded(it.id) }
                PiterfyUnifiedSearch.matchLocal(downloaded, query)
            } catch (_: Exception) { emptyList() }
            main.post { if (current()) listener.onLocal(query, matches) }
        }
    }

    companion object {
        private const val FRESH_MS = 5 * 60 * 1000L
        private val io = Executors.newSingleThreadExecutor()
    }
}
