package com.eddyizm.tempus.ui.dialog

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.format.DateUtils
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyBackgroundActions
import com.eddyizm.tempus.util.PiterfyBackgroundHealth
import com.eddyizm.tempus.util.PiterfyFeedback
import com.eddyizm.tempus.util.PiterfyKillLog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Piterfy: „Praca w tle”. Stan optymalizacji baterii, jedno zdanie o tym, ile razy system zamknął aplikację w ostatnich 7 dniach
 * (liczba mnoga przez `plurals`), kilka ostatnich zatrzymań w dwóch kolumnach (godzina, powód) i osobno, wyszarzone, zwykłe zamknięcia,
 * które do podsumowania się nie liczą. Przewija się tylko treść; przyciski do ustawień baterii (i „Autostartu” na Xiaomi) są przypięte
 * na dole okna. Odczyt dziennika to kilka linii z SharedPreferences, więc robimy go od razu. Przyciski mają ≥ 48 dp (też pilot na TV),
 * odstępy z tokenów.
 */
object PiterfyBackgroundDialog {
    private const val RECENT = 5
    private const val RECENT_NORMAL = 3

    @JvmStatic
    fun show(context: Context) {
        val res = context.resources
        val pad = res.getDimensionPixelSize(R.dimen.piterfy_space_xl)
        val gap = res.getDimensionPixelSize(R.dimen.piterfy_space_s)
        val touch = res.getDimensionPixelSize(R.dimen.piterfy_touch_min)
        val muted = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, gap)
        }
        fun text(value: String, bold: Boolean = false, color: Int? = null) = TextView(context).apply {
            text = value
            setPadding(0, gap, 0, gap / 2)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (color != null) setTextColor(color)
            body.addView(this)
        }
        /** Wiersz zdarzenia: godzina w lewej kolumnie, powód w prawej; [color] != null wycisza oba teksty. */
        fun row(time: String, reason: String, color: Int?) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, gap / 2, 0, gap / 2) }
            fun cell(value: String, weight: Float) = TextView(context).apply {
                text = value
                if (color != null) setTextColor(color)
                line.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight))
            }
            cell(time, 2f)
            cell(reason, 3f)
            body.addView(line)
        }
        fun button(container: LinearLayout, label: Int, onClick: () -> Unit) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(label)
            isAllCaps = false
            minimumHeight = touch
            setOnClickListener { onClick() }
            container.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = gap / 2 })
        }
        fun time(at: Long) = DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

        val now = System.currentTimeMillis()
        val events = PiterfyKillLog.events(context)
        val restricted = !PiterfyBackgroundActions.ignoringBatteryOptimizations(context)
        text(context.getString(R.string.bg_explain))
        text(context.getString(if (restricted) R.string.bg_battery_restricted else R.string.bg_battery_unrestricted))
        if (!PiterfyKillLog.supported()) {
            text(context.getString(R.string.bg_unsupported))
        } else {
            val summary = PiterfyBackgroundHealth.summary(events, now)
            text(summaryText(context, summary), bold = true)
            if (summary.warrantsAdvice && restricted) text(context.getString(R.string.bg_summary_advice))
            val (stops, normal) = PiterfyBackgroundHealth.recent(events, RECENT)
            if (stops.isNotEmpty()) {
                text(context.getString(R.string.bg_recent_title), bold = true)
                for (e in stops) {
                    val reason = PiterfyKillLog.reasonLabel(context, e.reason)
                    row(time(e.at), if (e.wasPlaying) context.getString(R.string.bg_event_playing, reason) else reason, null)
                }
            }
            if (normal.isNotEmpty()) {
                text(context.getString(R.string.bg_normal_title), color = muted)
                for (e in normal.take(RECENT_NORMAL)) row(time(e.at), PiterfyKillLog.reasonLabel(context, e.reason), muted)
            }
        }

        fun open(vararg intents: android.content.Intent?) {
            if (!PiterfyBackgroundActions.open(context, *intents, PiterfyBackgroundActions.appDetailsIntent(context))) {
                PiterfyFeedback.error(context, R.string.bg_open_failed)
            }
        }
        // przyciski poza przewijaną treścią: zawsze widoczne na dole okna
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, gap)
        }
        button(actions, R.string.bg_open_battery) { open(PiterfyBackgroundActions.batteryIntent()) }
        PiterfyBackgroundActions.autostartIntent(context)?.let { autostart -> button(actions, R.string.bg_open_autostart) { open(autostart) } }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(ScrollView(context).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.bg_title)
            .setView(root)
            .setNegativeButton(R.string.bg_close, null)
            .show()
    }

    /** Jedno zdanie o tygodniu; liczbę mnogą wybiera `plurals` (dla „w tym N razy” według liczby zamknięć w trakcie muzyki). */
    private fun summaryText(context: Context, summary: PiterfyBackgroundHealth.Summary): String {
        val res = context.resources
        return when (summary.kind) {
            PiterfyBackgroundHealth.SummaryKind.NONE -> context.getString(R.string.bg_kills_none)
            PiterfyBackgroundHealth.SummaryKind.IDLE_ONLY -> res.getQuantityString(R.plurals.bg_summary_idle, summary.kills, summary.kills)
            PiterfyBackgroundHealth.SummaryKind.SOME_PLAYING ->
                res.getQuantityString(R.plurals.bg_summary_some, summary.whilePlaying, summary.kills, summary.whilePlaying)
            PiterfyBackgroundHealth.SummaryKind.ALL_PLAYING -> res.getQuantityString(R.plurals.bg_summary_all, summary.kills, summary.kills)
        }
    }
}
