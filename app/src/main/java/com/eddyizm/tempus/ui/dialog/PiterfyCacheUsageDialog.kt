package com.eddyizm.tempus.ui.dialog

import android.content.Context
import com.eddyizm.tempus.util.PiterfyFeedback
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import com.bumptech.glide.Glide
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.PiterfyCacheJob
import com.eddyizm.tempus.util.DownloadUtil
import com.eddyizm.tempus.util.PiterfyCacheModel
import com.eddyizm.tempus.util.PiterfyCacheTargets
import com.eddyizm.tempus.util.PiterfyCacheTargets.Category
import com.eddyizm.tempus.util.PiterfyDownloadReconcile
import com.eddyizm.tempus.util.PiterfyDownloadReconcileRunner
import com.eddyizm.tempus.util.Preferences
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Executors

/**
 * Piterfy: „Zużycie i pamięć podręczna”. Rozmiary okładek, transkrypcji i rozdziałów podcastów oraz innych plików tymczasowych, każdy
 * z przyciskiem „Wyczyść” (z potwierdzeniem), a poniżej tylko do odczytu pobrania i pamięć strumieniowania. Czyszczenie dotyka
 * wyłącznie danych odtwarzalnych ([PiterfyCacheTargets]); pobrań użytkownika nie kasuje, usuwa się je jak dotąd (Pobrane). Zwykłe
 * widoki o wysokości ≥ 48 dp, więc działa też pilotem na TV.
 */
@UnstableApi
object PiterfyCacheUsageDialog {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @JvmStatic
    fun show(context: Context) {
        fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(24))
        }
        fun text(value: String) = TextView(context).apply {
            text = value
            setPadding(0, dp(8), 0, dp(4))
            body.addView(this)
        }

        text(context.getString(R.string.cacheu_explain))

        class Row(val category: Category, val size: TextView, val button: MaterialButton)

        fun row(category: Category, title: Int, hint: Int): Row {
            val label = TextView(context).apply {
                text = context.getString(title)
                setPadding(0, dp(16), 0, 0)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val size = TextView(context).apply { text = context.getString(R.string.cacheu_measuring) }
            val note = TextView(context).apply { text = context.getString(hint) }
            val button = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.cacheu_clear)
                isAllCaps = false
                minimumHeight = dp(48)
                isEnabled = false
            }
            listOf(label, size, note, button).forEach { body.addView(it) }
            return Row(category, size, button)
        }

        val rows = listOf(
            row(Category.IMAGES, R.string.cacheu_images, R.string.cacheu_images_hint),
            row(Category.TRANSCRIPTS, R.string.cacheu_transcripts, R.string.cacheu_transcripts_hint),
            row(Category.OTHER, R.string.cacheu_other, R.string.cacheu_other_hint),
        )

        val readOnly = text("").apply { setPadding(0, dp(20), 0, dp(4)) }
        text(context.getString(R.string.cacheu_automatic))

        fun fmt(bytes: Long) = Formatter.formatFileSize(context, bytes)

        fun refresh() {
            io.execute {
                val sizes = rows.associate { it.category to PiterfyCacheTargets.bytes(context, it.category) }
                val downloads = runCatching {
                    if (Preferences.getDownloadDirectoryUri() != null) null else DownloadUtil.getOfflineBytes(context)
                }.getOrNull()
                val streaming = runCatching { DownloadUtil.getStreamingCacheSize(context) }.getOrNull()
                main.post {
                    for (r in rows) {
                        val bytes = sizes.getValue(r.category)
                        r.size.text = fmt(bytes)
                        r.button.isEnabled = bytes > 0
                    }
                    readOnly.text = buildString {
                        append(context.getString(R.string.cacheu_readonly_title))
                        append('\n')
                        append(
                            if (downloads != null) context.getString(R.string.cacheu_downloads, fmt(downloads))
                            else context.getString(R.string.cacheu_downloads_external)
                        )
                        if (streaming != null) append('\n').append(context.getString(R.string.cacheu_streaming, fmt(streaming)))
                    }
                }
            }
        }

        fun clear(category: Category, label: Int) {
            MaterialAlertDialogBuilder(context)
                .setMessage(context.getString(R.string.cacheu_confirm, context.getString(label)))
                .setNegativeButton(R.string.cacheu_cancel, null)
                .setPositiveButton(R.string.cacheu_clear) { _, _ ->
                    io.execute {
                        val before = PiterfyCacheTargets.bytes(context, category)
                        when (category) {
                            Category.IMAGES -> {
                                runCatching { PiterfyCacheJob.clearImages(context) }
                                main.post { runCatching { Glide.get(context.applicationContext).clearMemory() } }
                            }
                            Category.TRANSCRIPTS -> PiterfyCacheModel.clear(PiterfyCacheTargets.transcripts(context))
                            Category.OTHER -> PiterfyCacheModel.clear(PiterfyCacheTargets.other(context))
                        }
                        val freed = (before - PiterfyCacheTargets.bytes(context, category)).coerceAtLeast(0)
                        main.post {
                            PiterfyFeedback.success(context, context.getString(R.string.cacheu_cleared, fmt(freed)))
                            refresh()
                        }
                    }
                }.show()
        }
        // Spójność pobrań: osobna sekcja, bo to nie jest czyszczenie pamięci podręcznej (nie kasuje pobranych utworów, tylko wpisy bez plików).
        val reconcileLabel = TextView(context).apply {
            text = context.getString(R.string.cacheu_reconcile_title)
            setPadding(0, dp(16), 0, 0)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val reconcileHint = TextView(context).apply { text = context.getString(R.string.cacheu_reconcile_hint) }
        val reconcileButton = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.cacheu_reconcile_button)
            isAllCaps = false
            minimumHeight = dp(48)
        }
        listOf(reconcileLabel, reconcileHint, reconcileButton).forEach { body.addView(it) }
        reconcileButton.setOnClickListener {
            reconcileButton.isEnabled = false
            reconcileButton.text = context.getString(R.string.cacheu_reconcile_running)
            io.execute {
                val outcome = PiterfyDownloadReconcileRunner.run(context)
                main.post {
                    reconcileButton.isEnabled = true
                    reconcileButton.text = context.getString(R.string.cacheu_reconcile_button)
                    when (outcome) {
                        is PiterfyDownloadReconcileRunner.Outcome.Skipped -> {
                            val message = when (outcome.reason) {
                                PiterfyDownloadReconcileRunner.SkipReason.BUSY -> R.string.cacheu_reconcile_busy
                                PiterfyDownloadReconcileRunner.SkipReason.EXTERNAL_FOLDER -> R.string.cacheu_reconcile_external
                                PiterfyDownloadReconcileRunner.SkipReason.FAILED -> R.string.cacheu_reconcile_failed
                            }
                            if (outcome.reason == PiterfyDownloadReconcileRunner.SkipReason.FAILED) PiterfyFeedback.error(context, message)
                            else PiterfyFeedback.info(context, message)
                        }
                        is PiterfyDownloadReconcileRunner.Outcome.Done -> {
                            val report = outcome.report
                            val fixed = outcome.rowsDeleted + outcome.entriesRemoved
                            val left = report.notes.count {
                                it.kind != PiterfyDownloadReconcile.NoteKind.SKIPPED_IN_FLIGHT &&
                                    it.kind != PiterfyDownloadReconcile.NoteKind.MASS_MISMATCH_SKIPPED
                            }
                            when {
                                report.count(PiterfyDownloadReconcile.NoteKind.MASS_MISMATCH_SKIPPED) > 0 ->
                                    PiterfyFeedback.infoLong(context, R.string.cacheu_reconcile_suspicious)
                                fixed == 0 && left == 0 -> PiterfyFeedback.success(context, R.string.cacheu_reconcile_ok)
                                else -> PiterfyFeedback.successLong(
                                    context,
                                    listOfNotNull(
                                        if (fixed > 0) context.getString(R.string.cacheu_reconcile_fixed, fixed) else null,
                                        if (left > 0) context.getString(R.string.cacheu_reconcile_review, left) else null,
                                    ).joinToString(". "),
                                )
                            }
                        }
                    }
                }
            }
        }
        rows[0].button.setOnClickListener { clear(Category.IMAGES, R.string.cacheu_images) }
        rows[1].button.setOnClickListener { clear(Category.TRANSCRIPTS, R.string.cacheu_transcripts) }
        rows[2].button.setOnClickListener { clear(Category.OTHER, R.string.cacheu_other) }
        refresh()

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.cacheu_title)
            .setView(ScrollView(context).apply { addView(body) })
            .setNegativeButton(R.string.cacheu_close, null)
            .show()
    }
}
