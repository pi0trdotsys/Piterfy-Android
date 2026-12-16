package com.eddyizm.tempus.ui.dialog

import android.content.Context
import android.text.format.DateUtils
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyBackgroundActions
import com.eddyizm.tempus.util.PiterfyBackgroundHealth
import com.eddyizm.tempus.util.PiterfyFeedback
import com.eddyizm.tempus.util.PiterfyKillLog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Piterfy: „Praca w tle”. Stan optymalizacji baterii, liczba zatrzymań przez system z ostatnich 7 dni, kilka ostatnich zdarzeń
 * i skróty do ustawień baterii (oraz „Autostartu” na Xiaomi). Odczyt dziennika to kilka linii z SharedPreferences, więc robimy
 * go od razu. Przyciski mają ≥ 48 dp (też pilot na TV), odstępy z tokenów.
 */
object PiterfyBackgroundDialog {
    private const val RECENT = 5

    @JvmStatic
    fun show(context: Context) {
        val res = context.resources
        val pad = res.getDimensionPixelSize(R.dimen.piterfy_space_xl)
        val gap = res.getDimensionPixelSize(R.dimen.piterfy_space_s)
        val touch = res.getDimensionPixelSize(R.dimen.piterfy_touch_min)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, pad)
        }
        fun text(value: String, bold: Boolean = false) = TextView(context).apply {
            text = value
            setPadding(0, gap, 0, gap / 2)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            body.addView(this)
        }
        fun button(label: Int, onClick: () -> Unit) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(label)
            isAllCaps = false
            minimumHeight = touch
            setOnClickListener { onClick() }
            body.addView(this)
        }

        val now = System.currentTimeMillis()
        val events = PiterfyKillLog.events(context)
        text(context.getString(R.string.bg_explain))
        text(
            context.getString(
                if (PiterfyBackgroundActions.ignoringBatteryOptimizations(context)) R.string.bg_battery_unrestricted else R.string.bg_battery_restricted,
            ),
        )
        if (!PiterfyKillLog.supported()) {
            text(context.getString(R.string.bg_unsupported))
        } else {
            val kills = PiterfyBackgroundHealth.systemKills(events, now)
            text(
                if (kills == 0) context.getString(R.string.bg_kills_none)
                else context.getString(R.string.bg_kills_week, kills, PiterfyBackgroundHealth.killsWhilePlaying(events, now)),
            )
            if (events.isNotEmpty()) {
                text(context.getString(R.string.bg_recent_title), bold = true)
                for (e in events.take(RECENT)) {
                    val time = DateUtils.formatDateTime(context, e.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
                    val reason = PiterfyKillLog.reasonLabel(context, e.reason)
                    text(context.getString(if (e.wasPlaying) R.string.bg_event_playing else R.string.bg_event, time, reason))
                }
            }
        }

        fun open(vararg intents: android.content.Intent?) {
            if (!PiterfyBackgroundActions.open(context, *intents, PiterfyBackgroundActions.appDetailsIntent(context))) {
                PiterfyFeedback.error(context, R.string.bg_open_failed)
            }
        }
        button(R.string.bg_open_battery) { open(PiterfyBackgroundActions.batteryIntent()) }
        PiterfyBackgroundActions.autostartIntent(context)?.let { autostart -> button(R.string.bg_open_autostart) { open(autostart) } }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.bg_title)
            .setView(ScrollView(context).apply { addView(body) })
            .setNegativeButton(R.string.bg_close, null)
            .show()
    }
}
