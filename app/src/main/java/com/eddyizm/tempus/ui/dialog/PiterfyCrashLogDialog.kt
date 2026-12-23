package com.eddyizm.tempus.ui.dialog

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.eddyizm.tempus.BuildConfig
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyBackground
import com.eddyizm.tempus.util.PiterfyCrashLog
import com.eddyizm.tempus.util.PiterfyCrashLog.Entry
import com.eddyizm.tempus.util.PiterfyCrashReporter
import com.eddyizm.tempus.util.PiterfyFeedback
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Callable

/**
 * Piterfy: „Dziennik awarii”. Lista ostatnich nieobsłużonych wyjątków zapisanych lokalnie przez [PiterfyCrashLog] (data, klasa,
 * komunikat), przyciski „Kopiuj” (cały tekst do schowka, z wersją aplikacji i telefonu) i „Wyczyść” (z „Cofnij”). Plik czytamy poza
 * głównym wątkiem; okno pokazuje się dopiero z gotową listą. „Wyślij na mój serwer” działa tylko po stuknięciu. Przyciski mają ≥ 48 dp, odstępy z tokenów.
 */
object PiterfyCrashLogDialog {
    private const val MESSAGE_PREVIEW = 160

    @JvmStatic
    fun show(context: Context) {
        val app = context.applicationContext
        PiterfyBackground.load(
            Callable { PiterfyCrashLog.load(PiterfyCrashLog.file(app)) },
            java.util.function.Consumer { entries ->
                val activity = context as? Activity
                if (activity != null && (activity.isFinishing || activity.isDestroyed)) return@Consumer   // użytkownik już wyszedł
                if (entries == null) PiterfyFeedback.error(context, R.string.crash_read_failed) else display(context, entries)
            },
        )
    }

    /** Nagłówek tekstu do schowka: wersja aplikacji i telefon (bez identyfikatorów urządzenia). */
    @JvmStatic
    fun header(): String =
        "Piterfy ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"

    private fun display(context: Context, entries: List<Entry>) {
        val res = context.resources
        val pad = res.getDimensionPixelSize(R.dimen.piterfy_space_xl)
        val gap = res.getDimensionPixelSize(R.dimen.piterfy_space_s)
        val touch = res.getDimensionPixelSize(R.dimen.piterfy_touch_min)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, pad)
        }
        fun text(value: String, bold: Boolean = false, maxLines: Int = Int.MAX_VALUE) = TextView(context).apply {
            text = value
            setPadding(0, gap, 0, gap / 2)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            if (maxLines != Int.MAX_VALUE) { this.maxLines = maxLines; ellipsize = android.text.TextUtils.TruncateAt.END }
            body.addView(this)
        }
        fun button(label: Int, onClick: () -> Unit) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(label)
            isAllCaps = false
            minimumHeight = touch
            setOnClickListener { onClick() }
            body.addView(this)
        }

        text(context.getString(R.string.crash_explain))
        var dialog: androidx.appcompat.app.AlertDialog? = null
        if (entries.isEmpty()) {
            text(context.getString(R.string.crash_empty), bold = true)
        } else {
            for (e in entries) {
                text(context.getString(R.string.crash_entry, PiterfyCrashLog.formatTime(e.at), PiterfyCrashLog.shortType(e.type)), bold = true)
                if (e.message.isNotBlank()) text(e.message.replace('\n', ' ').take(MESSAGE_PREVIEW), maxLines = 3)
            }
            button(R.string.crash_send) { dialog?.dismiss(); send(context) }
            button(R.string.crash_copy) { copy(context, entries) }
            button(R.string.crash_clear) {
                dialog?.dismiss()
                clear(context, entries)
            }
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.crash_title)
            .setView(ScrollView(context).apply { addView(body) })
            .setNegativeButton(R.string.crash_close, null)
            .show()
    }

    /** Wysyłka na serwer użytkownika: tylko po stuknięciu tego przycisku (automatyczna ma osobne, domyślnie wyłączone ustawienie). */
    private fun send(context: Context) {
        PiterfyFeedback.info(context, R.string.crash_sending)
        PiterfyCrashReporter.send(context, false) { result ->
            when (result) {
                PiterfyCrashReporter.Result.SENT -> PiterfyFeedback.success(context, R.string.crash_sent)
                PiterfyCrashReporter.Result.NOTHING -> PiterfyFeedback.info(context, R.string.crash_send_nothing)
                else -> PiterfyFeedback.error(context, R.string.crash_send_failed)
            }
        }
    }

    private fun copy(context: Context, entries: List<Entry>) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Piterfy crash log", PiterfyCrashLog.formatAll(entries, header())))
            PiterfyFeedback.success(context, R.string.crash_copied)
        } catch (e: RuntimeException) {   // np. zbyt duży wpis dla schowka albo brak usługi
            PiterfyFeedback.error(context, R.string.crash_copy_failed)
        }
    }

    /** Czyści plik w tle i daje „Cofnij”, które zapisuje te same wpisy z powrotem. */
    private fun clear(context: Context, entries: List<Entry>) {
        val file = PiterfyCrashLog.file(context)
        PiterfyBackground.run { PiterfyCrashLog.clear(file) }
        PiterfyFeedback.undo(context, context.getString(R.string.crash_cleared)) {
            PiterfyBackground.run { try { PiterfyCrashLog.write(file, entries) } catch (_: Exception) { /* dziennik to tylko diagnostyka */ } }
        }
    }
}
