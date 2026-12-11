package com.eddyizm.tempus.ui.dialog

import android.Manifest
import com.eddyizm.tempus.util.PiterfyFeedback
import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.PiterfyNotifier
import com.eddyizm.tempus.service.PiterfyNotifyJob
import com.eddyizm.tempus.service.PiterfyNotifyRunner
import com.eddyizm.tempus.subsonic.utils.CacheUtil
import com.eddyizm.tempus.ui.components.PiterfyErrorSnackbar
import com.eddyizm.tempus.util.PiterfyErrorExplainer
import com.eddyizm.tempus.util.PiterfyNotifyClient
import com.eddyizm.tempus.util.PiterfyNotifyModel
import com.eddyizm.tempus.util.PiterfyNotifyModel.Group
import com.eddyizm.tempus.util.PiterfyNotifyPlan
import com.eddyizm.tempus.util.PiterfyNotifyStore
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import java.util.Locale

/**
 * Piterfy: ustawienia „Powiadomienia o nowościach”: włącznik główny (domyślnie wyłączony do czasu zgody; na Androidzie 13+ prosi o zgodę
 * systemu dopiero tutaj, nie przy starcie), trzy przełączniki grup (kopia ustawień na serwerze, bo to on filtruje zdarzenia), lista
 * wyciszonych audycji i wykonawców z „Odwołaj”, cisza nocna, częstotliwość, „Sprawdź teraz” i próbne powiadomienie. Zwykłe widoki
 * o wysokości ≥ 48 dp, więc działa też pilotem na TV. Błędy opisuje [PiterfyErrorExplainer].
 */
object PiterfyNotifyDialog {
    private const val REQUEST_NOTIFICATIONS = 4711

    private fun activityOf(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    private fun clock(minutes: Int) = String.format(Locale.getDefault(), "%02d:%02d", minutes / 60, minutes % 60)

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
        fun heading(text: String) = label(text).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            setPadding(0, dp(16), 0, dp(4))
        }
        fun switch(title: String, checked: Boolean) = SwitchMaterial(context).apply {
            text = title
            isChecked = checked
            minimumHeight = dp(48)
            body.addView(this)
        }
        fun button(title: String, parent: LinearLayout = body) = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = title
            isAllCaps = false
            minimumHeight = dp(48)
            parent.addView(this)
        }

        label(context.getString(R.string.notify_explain))
        val enable = switch(context.getString(R.string.notify_enable), PiterfyNotifyStore.enabled(context))
        val blocked = label(context.getString(R.string.notify_blocked))
        val systemSettings = button(context.getString(R.string.notify_open_system))

        heading(context.getString(R.string.notify_groups_title))
        val groupSwitches = Group.values().associateWith { group ->
            val title = when (group) {
                Group.EPISODE -> R.string.notify_group_episode
                Group.ALBUM -> R.string.notify_group_album
                Group.DISCOVERY -> R.string.notify_group_discovery
            }
            switch(context.getString(title), PiterfyNotifyStore.groupOn(context, group))
        }

        heading(context.getString(R.string.notify_muted_title))
        val mutedBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; body.addView(this) }

        heading(context.getString(R.string.notify_quiet))
        val quiet = switch(context.getString(R.string.notify_quiet), PiterfyNotifyStore.quietEnabled(context))
        label(context.getString(R.string.notify_quiet_hint))
        val quietFrom = button("")
        val quietTo = button("")

        heading(context.getString(R.string.notify_interval_title))
        val interval = button("")
        val unmetered = switch(context.getString(R.string.notify_unmetered), PiterfyNotifyStore.unmeteredOnly(context))

        val checkNow = button(context.getString(R.string.notify_check_now))
        val sendTest = button(context.getString(R.string.notify_send_test))
        val status = label("").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

        fun showError(error: Throwable?, httpStatus: Int?) {
            val explanation = PiterfyErrorExplainer.explain(PiterfyErrorExplainer.Failure(
                PiterfyErrorExplainer.Source.LIST, error, httpStatus, online = CacheUtil.isConnected()))
            status.text = PiterfyErrorSnackbar.message(context, explanation)
        }

        fun intervalLabel(minutes: Int) = context.getString(when (minutes) {
            30 -> R.string.notify_interval_30
            180 -> R.string.notify_interval_180
            720 -> R.string.notify_interval_720
            else -> R.string.notify_interval_60
        })

        fun renderMuted() {
            mutedBox.removeAllViews()
            val rows = PiterfyNotifyStore.mutedShows(context).map { "show" to it } + PiterfyNotifyStore.mutedArtists(context).map { "artist" to it }
            if (rows.isEmpty()) {
                mutedBox.addView(TextView(context).apply { text = context.getString(R.string.notify_muted_none); setPadding(0, dp(4), 0, dp(4)) })
                return
            }
            rows.forEach { (type, name) ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
                row.addView(TextView(context).apply {
                    text = context.getString(if (type == "show") R.string.notify_muted_show else R.string.notify_muted_artist, name)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = context.getString(R.string.notify_unmute)
                    isAllCaps = false
                    minimumHeight = dp(48)
                    setOnClickListener {
                        isEnabled = false
                        PiterfyNotifyClient.mute(type, name, false) { result ->
                            if (result is PiterfyNotifyModel.ActionResult.Ok) {
                                PiterfyNotifyStore.rememberMute(context, type, name, false)
                                renderMuted()
                            } else {
                                isEnabled = true
                                if (result is PiterfyNotifyModel.ActionResult.Failed) showError(result.error, result.httpStatus)
                            }
                        }
                    }
                })
                mutedBox.addView(row)
            }
        }

        fun refresh() {
            val on = PiterfyNotifyStore.enabled(context)
            val allowed = PiterfyNotifier.allowed(context)
            blocked.visibility = if (on && !allowed) View.VISIBLE else View.GONE
            systemSettings.visibility = blocked.visibility
            quietFrom.text = context.getString(R.string.notify_quiet_from, clock(PiterfyNotifyStore.quietFrom(context)))
            quietTo.text = context.getString(R.string.notify_quiet_to, clock(PiterfyNotifyStore.quietTo(context)))
            val quietOn = PiterfyNotifyStore.quietEnabled(context)
            quietFrom.isEnabled = quietOn
            quietTo.isEnabled = quietOn
            interval.text = context.getString(R.string.notify_interval, intervalLabel(PiterfyNotifyStore.intervalMin(context)))
            val last = PiterfyNotifyStore.lastRun(context)
            status.text = when {
                last == null -> context.getString(R.string.notify_status_never)
                else -> {
                    val note = when (last.note) {
                        "none" -> R.string.notify_note_none
                        "unavailable" -> R.string.notify_note_unavailable
                        "server" -> R.string.notify_note_server
                        "blocked" -> R.string.notify_note_blocked
                        else -> 0
                    }
                    val line = context.getString(R.string.notify_status_last,
                        DateUtils.getRelativeTimeSpanString(last.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS), last.shown)
                    if (note != 0) line + "\n" + context.getString(note) else line
                }
            }
            renderMuted()
        }

        // przełączniki ustawiane z kodu (odczyt z serwera, cofnięcie po błędzie) nie wysyłają zmian z powrotem
        var syncing = false

        fun applyServerSettings() {
            PiterfyNotifyClient.settings { result ->
                when (result) {
                    is PiterfyNotifyModel.SettingsResult.Ready -> {
                        PiterfyNotifyStore.remember(context, result.settings)
                        syncing = true
                        Group.values().forEach { group -> groupSwitches[group]?.isChecked = result.settings.enabled(group) }
                        syncing = false
                        renderMuted()
                    }
                    PiterfyNotifyModel.SettingsResult.Unavailable -> status.text = context.getString(R.string.notify_note_unavailable)
                    is PiterfyNotifyModel.SettingsResult.Failed -> showError(result.error, result.httpStatus)
                }
            }
        }

        refresh()
        if (PiterfyNotifyStore.enabled(context)) applyServerSettings()

        fun bindGroups() {
            groupSwitches.forEach { (group, sw) ->
                sw.setOnCheckedChangeListener { _, on ->
                    if (syncing) return@setOnCheckedChangeListener
                    PiterfyNotifyStore.rememberGroup(context, group, on)
                    PiterfyNotifyClient.setGroup(group, on) { result ->
                        if (result !is PiterfyNotifyModel.ActionResult.Ok) {
                            syncing = true
                            sw.isChecked = !on
                            syncing = false
                            PiterfyNotifyStore.rememberGroup(context, group, !on)
                            when (result) {
                                is PiterfyNotifyModel.ActionResult.Failed -> showError(result.error, result.httpStatus)
                                else -> status.text = context.getString(R.string.notify_note_unavailable)
                            }
                        }
                    }
                }
            }
        }
        bindGroups()

        enable.setOnCheckedChangeListener { _, on ->
            PiterfyNotifyStore.setEnabled(context, on)
            if (on) {
                PiterfyNotifier.ensureChannels(context)
                // zgoda systemu (Android 13+) dopiero tu: z kontekstu, a nie przy pierwszym uruchomieniu aplikacji
                val activity = activityOf(context)
                if (Build.VERSION.SDK_INT >= 33 && activity != null &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                }
                PiterfyNotifyJob.schedule(context)
                applyServerSettings()
            } else {
                PiterfyNotifyJob.cancel(context)
            }
            refresh()
        }
        systemSettings.setOnClickListener {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }
        quiet.setOnCheckedChangeListener { _, on ->
            PiterfyNotifyStore.setQuietEnabled(context, on)
            refresh()
        }
        fun pickTime(from: Boolean) {
            val current = if (from) PiterfyNotifyStore.quietFrom(context) else PiterfyNotifyStore.quietTo(context)
            TimePickerDialog(context, { _, hour, minute ->
                val minutes = hour * 60 + minute
                if (from) PiterfyNotifyStore.setQuiet(context, minutes, PiterfyNotifyStore.quietTo(context))
                else PiterfyNotifyStore.setQuiet(context, PiterfyNotifyStore.quietFrom(context), minutes)
                refresh()
            }, current / 60, current % 60, true).show()
        }
        quietFrom.setOnClickListener { pickTime(true) }
        quietTo.setOnClickListener { pickTime(false) }
        interval.setOnClickListener {
            val values = PiterfyNotifyPlan.INTERVALS_MIN
            MaterialAlertDialogBuilder(context).setTitle(R.string.notify_interval_title)
                .setSingleChoiceItems(values.map { intervalLabel(it) }.toTypedArray(), values.indexOf(PiterfyNotifyStore.intervalMin(context))) { dialog, index ->
                    PiterfyNotifyStore.setIntervalMin(context, values[index])
                    PiterfyNotifyJob.schedule(context)           // zmienia okres istniejącego zadania
                    refresh()
                    dialog.dismiss()
                }.show()
        }
        unmetered.setOnCheckedChangeListener { _, on ->
            PiterfyNotifyStore.setUnmeteredOnly(context, on)
            PiterfyNotifyJob.schedule(context)
        }
        checkNow.setOnClickListener {
            if (!PiterfyNotifyStore.enabled(context)) {
                PiterfyFeedback.info(context, R.string.notify_enable_first)
                return@setOnClickListener
            }
            checkNow.isEnabled = false
            status.text = context.getString(R.string.notify_checking)
            Thread {
                val outcome = PiterfyNotifyRunner.run(context, manual = true)
                (activityOf(context) ?: return@Thread).runOnUiThread {
                    checkNow.isEnabled = true
                    when (outcome) {
                        is PiterfyNotifyRunner.Outcome.Done -> {
                            status.text = context.getString(R.string.notify_result_done, outcome.fetched, outcome.shown, outcome.waiting)
                        }
                        PiterfyNotifyRunner.Outcome.Disabled -> status.text = context.getString(R.string.notify_result_disabled)
                        PiterfyNotifyRunner.Outcome.Skipped -> status.text = context.getString(R.string.notify_result_skipped)
                        PiterfyNotifyRunner.Outcome.Blocked -> { status.text = context.getString(R.string.notify_result_blocked); refresh() }
                        PiterfyNotifyRunner.Outcome.Unavailable -> status.text = context.getString(R.string.notify_result_unavailable)
                        is PiterfyNotifyRunner.Outcome.Failed -> showError(outcome.error, outcome.httpStatus)
                    }
                }
            }.start()
        }
        sendTest.setOnClickListener {
            val sent = PiterfyNotifier.showTest(context)
            if (sent) PiterfyFeedback.success(context, R.string.notify_test_sent) else PiterfyFeedback.error(context, R.string.notify_test_blocked)
            if (!sent) refresh()
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.notify_title)
            .setView(ScrollView(context).apply { addView(body) })
            .setNegativeButton(R.string.notify_close, null)
            .show()
    }
}
