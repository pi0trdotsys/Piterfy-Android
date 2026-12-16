package com.eddyizm.tempus.util

import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import com.eddyizm.tempus.database.AppDatabase
import com.eddyizm.tempus.service.DownloaderManager
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.IndexEntry
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.MediaState
import com.eddyizm.tempus.util.PiterfyDownloadReconcile.RoomRow
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Piterfy: zbiera dane (Room, indeks Media3, pamięć pobrań), woła czystą logikę [PiterfyDownloadReconcile] i wykonuje jej poprawki.
 * Wołać poza głównym wątkiem (Room i indeks Media3 czytają z dysku). Wynik jest też w logu (`PiterfyReconcile`).
 *
 * Nie robi nic, gdy: wybrano folder zewnętrzny (tam wiersze Room bez wpisu Media3 są normalne: plik leży w folderze użytkownika),
 * trwają pobierania albo indeks Media3 jeszcze się nie załadował (stan jest wtedy ruchomy), albo już działa inny przebieg.
 */
@UnstableApi
object PiterfyDownloadReconcileRunner {
    private const val TAG = "PiterfyReconcile"
    private const val CHUNK = 500   // limit zmiennych SQLite przy `IN (...)`
    private val running = AtomicBoolean(false)

    enum class SkipReason { EXTERNAL_FOLDER, BUSY, FAILED }

    sealed class Outcome {
        data class Skipped(val reason: SkipReason) : Outcome()
        data class Done(
            val report: PiterfyDownloadReconcile.Report,
            val rowsDeleted: Int,
            val entriesRemoved: Int,
        ) : Outcome()
    }

    @JvmStatic
    fun run(context: Context): Outcome {
        if (!running.compareAndSet(false, true)) return Outcome.Skipped(SkipReason.BUSY)
        try {
            return runLocked(context.applicationContext)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Uzgadnianie pobrań nie powiodło się", e)
            return Outcome.Skipped(SkipReason.FAILED)
        } finally {
            running.set(false)
        }
    }

    private fun runLocked(context: Context): Outcome {
        if (Preferences.getDownloadDirectoryUri() != null) return Outcome.Skipped(SkipReason.EXTERNAL_FOLDER)
        val manager = DownloadUtil.getDownloadManager(context)
        if (!manager.isInitialized || !manager.isIdle) return Outcome.Skipped(SkipReason.BUSY)

        val dao = AppDatabase.getInstance().downloadDao()
        val rows = dao.downloadedIds.map { RoomRow(it, true) } + dao.pendingIds.map { RoomRow(it, false) }

        val index = ArrayList<IndexEntry>()
        val cached = HashMap<String, Long>()
        var readable = true
        try {
            manager.downloadIndex.getDownloads().use { cursor ->
                while (cursor.moveToNext()) {
                    val download = cursor.download
                    val id = download.request.id
                    val state = when (download.state) {
                        Download.STATE_COMPLETED -> MediaState.COMPLETED
                        Download.STATE_FAILED -> MediaState.FAILED
                        Download.STATE_REMOVING -> MediaState.REMOVING
                        else -> MediaState.ACTIVE
                    }
                    index.add(IndexEntry(id, state, download.bytesDownloaded, download.updateTimeMs))
                    if (state == MediaState.COMPLETED) {
                        val bytes = DownloadUtil.getCachedBytesFor(context, download.request)
                        if (bytes >= 0) cached[id] = bytes
                    }
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Nie mogę odczytać indeksu pobrań", e)
            readable = false
        }

        val report = PiterfyDownloadReconcile.reconcile(
            PiterfyDownloadReconcile.Input(rows, index, cached, DownloaderManager.requestedSnapshot(), System.currentTimeMillis(), readable),
        )

        val rowIds = report.rowIdsToDelete
        rowIds.chunked(CHUNK).forEach { dao.deleteByIds(it) }
        val entryIds = report.indexIdsToRemove
        if (entryIds.isNotEmpty()) {
            val tracker = DownloadUtil.getDownloadTracker(context)
            entryIds.forEach { tracker.removeById(it) }   // usuwa wpis Media3 (i jego pliki) razem z wierszem
        }

        Log.i(
            TAG,
            "sprawdzono=${report.checked} wierszeUsuniete=${rowIds.size} wpisyUsuniete=${entryIds.size} " +
                "indeksBezWiersza=${report.count(PiterfyDownloadReconcile.NoteKind.INDEX_WITHOUT_ROW)} " +
                "brakBajtowWPamieci=${report.count(PiterfyDownloadReconcile.NoteKind.DISK_BYTES_MISSING)} " +
                "zbytDuzoPoprawek=${report.count(PiterfyDownloadReconcile.NoteKind.MASS_MISMATCH_SKIPPED) > 0}",
        )
        return Outcome.Done(report, rowIds.size, entryIds.size)
    }
}
