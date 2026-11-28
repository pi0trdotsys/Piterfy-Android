package com.eddyizm.tempus.ui.dialog

import android.content.Context
import android.text.format.Formatter
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.PiterfyOfflinePrep
import com.eddyizm.tempus.util.PiterfyOfflinePrepPlan
import com.eddyizm.tempus.util.PiterfyOfflinePrepStore
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial

/**
 * Piterfy: ustawienia „Przygotuj offline” — włącznik, tylko przy ładowarce, limit miejsca, „Przygotuj teraz”, ostatni przebieg
 * i „Wyczyść przygotowane”. Zwykłe widoki o wysokości ≥ 48 dp, więc działa też pilotem na TV.
 */
@UnstableApi
object PiterfyOfflinePrepDialog {
    @JvmStatic
    fun show(context: Context) {
        fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(24))
        }
        fun label(text: String) = TextView(context).apply {
            this.text = text
            setPadding(0, dp(8), 0, dp(8))
            body.addView(this)
        }
        fun switch(title: String, checked: Boolean) = SwitchMaterial(context).apply {
            text = title
            isChecked = checked
            minimumHeight = dp(48)
            body.addView(this)
        }
        fun button(title: String) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = title
            isAllCaps = false
            minimumHeight = dp(48)
            body.addView(this)
        }

        val external = PiterfyOfflinePrepStore.externalFolder()
        label(context.getString(R.string.offprep_explain))
        val enable = switch(context.getString(R.string.offprep_enable), PiterfyOfflinePrepStore.enabled(context) && !external)
        val charging = switch(context.getString(R.string.offprep_charging), PiterfyOfflinePrepStore.chargingOnly(context))
        label(context.getString(R.string.offprep_charging_hint))
        val budget = button("")
        val runNow = button(context.getString(R.string.offprep_run_now))
        val usage = label("")
        val status = label("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val clear = button(context.getString(R.string.offprep_clear))
        if (external) {
            label(context.getString(R.string.offprep_external))
            listOf(enable, charging, budget, runNow, clear).forEach { it.isEnabled = false }
        }

        fun refresh() {
            val limit = PiterfyOfflinePrepPlan.budgetBytes(PiterfyOfflinePrepStore.budgetMb(context))
            budget.text = context.getString(R.string.offprep_budget, Formatter.formatFileSize(context, limit))
            val (count, bytes) = PiterfyOfflinePrepStore.usage(context)
            usage.text = context.getString(R.string.offprep_usage, count, Formatter.formatFileSize(context, bytes), Formatter.formatFileSize(context, limit))
            val last = PiterfyOfflinePrepStore.lastRun(context)
            val note = when (last?.note) {
                "budget" -> R.string.offprep_note_budget
                "limit" -> R.string.offprep_note_limit
                "paused" -> R.string.offprep_note_paused
                "server" -> R.string.offprep_note_server
                "interrupted" -> R.string.offprep_note_interrupted
                "cleared" -> R.string.offprep_note_cleared
                else -> 0
            }
            status.text = when {
                last == null -> context.getString(R.string.offprep_status_never)
                last.note == "cleared" || last.note == "server" -> context.getString(note)
                else -> context.getString(R.string.offprep_status_last, last.count, Formatter.formatFileSize(context, last.bytes)) +
                    if (note != 0) "\n" + context.getString(note) else ""
            }
        }
        refresh()

        enable.setOnCheckedChangeListener { _, on ->
            PiterfyOfflinePrepStore.setEnabled(context, on)
            if (on) PiterfyOfflinePrep.schedule(context) else PiterfyOfflinePrep.cancel(context)
        }
        charging.setOnCheckedChangeListener { _, on ->
            PiterfyOfflinePrepStore.setChargingOnly(context, on)
            PiterfyOfflinePrep.schedule(context)   // zmienia wymóg ładowania istniejącego zadania
        }
        budget.setOnClickListener {
            val values = PiterfyOfflinePrepPlan.BUDGET_MB
            val labels = values.map { Formatter.formatFileSize(context, PiterfyOfflinePrepPlan.budgetBytes(it)) }.toTypedArray()
            MaterialAlertDialogBuilder(context).setTitle(R.string.offprep_budget_title)
                .setSingleChoiceItems(labels, values.indexOf(PiterfyOfflinePrepStore.budgetMb(context))) { dialog, index ->
                    PiterfyOfflinePrepStore.setBudgetMb(context, values[index])
                    refresh()
                    dialog.dismiss()
                }.show()
        }
        runNow.setOnClickListener {
            if (!PiterfyOfflinePrepStore.enabled(context)) {
                Toast.makeText(context, R.string.offprep_enable_first, Toast.LENGTH_SHORT).show()
            } else {
                PiterfyOfflinePrep.runSoon(context)
                Toast.makeText(context, R.string.offprep_run_queued, Toast.LENGTH_SHORT).show()
            }
        }
        clear.setOnClickListener {
            val count = PiterfyOfflinePrepStore.usage(context).first
            if (count == 0) {
                Toast.makeText(context, R.string.offprep_clear_none, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            MaterialAlertDialogBuilder(context)
                .setMessage(context.getString(R.string.offprep_clear_confirm, count))
                .setNegativeButton(R.string.offprep_cancel, null)
                .setPositiveButton(R.string.offprep_clear_confirm_button) { _, _ ->
                    val removed = PiterfyOfflinePrepStore.clear(context)
                    Toast.makeText(context, context.getString(R.string.offprep_clear_done, removed), Toast.LENGTH_SHORT).show()
                    refresh()
                }.show()
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.offprep_title)
            .setView(ScrollView(context).apply { addView(body) })
            .setNegativeButton(R.string.offprep_close, null)
            .show()
    }
}
