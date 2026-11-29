package com.eddyizm.tempus.ui.dialog

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.PiterfyPodcastPlayback
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyPodcastPlan
import com.eddyizm.tempus.util.PiterfyPodcastStore
import com.eddyizm.tempus.util.Preferences
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Piterfy: arkusz prędkości i ciszy dla bieżącej audycji. Szybki wybór (1×, 1,25×, 1,5×, 1,75×, 2×) i dokładna regulacja co 0,1×
 * w zakresie 0,8×–3×; wybór od razu działa w odtwarzaczu i jest zapamiętany dla audycji, więc jej kolejne odcinki startują z nim.
 * Wszystko jest budowane w kodzie (bez układu XML), a przyciski mają min. 48 dp, żeby dało się je obsłużyć pilotem.
 */
@UnstableApi
object PiterfyPodcastSpeedSheet {
    @JvmStatic
    fun show(context: Context, key: String?, showName: String?, onChanged: Runnable) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val dialog = BottomSheetDialog(context)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(24))
        }
        val title = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setText(R.string.podcast_speed_title)
        }
        column.addView(title)

        var speed = PiterfyPodcastStore.speed(key) ?: Preferences.getPlaybackSpeed()
        speed = PiterfyPodcastPlan.clamp(speed)
        val value = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_DisplaySmall)
            gravity = Gravity.CENTER
            minHeight = dp(56)
        }
        val minus = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "−"
            textSize = 24f
            minimumHeight = dp(56)
            minimumWidth = dp(72)
            contentDescription = context.getString(R.string.podcast_speed_slower)
        }
        val plus = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "+"
            textSize = 24f
            minimumHeight = dp(56)
            minimumWidth = dp(72)
            contentDescription = context.getString(R.string.podcast_speed_faster)
        }
        val stepper = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(minus)
            addView(value, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(plus)
        }
        column.addView(stepper, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        val presets = ChipGroup(context).apply { isSingleSelection = true; isSelectionRequired = false }
        val chips = PiterfyPodcastPlan.PRESETS.map { preset ->
            Chip(context).apply {
                text = PiterfyPodcastPlan.label(preset)
                isCheckable = true
                isFocusable = true
                minimumHeight = dp(48)
                tag = preset
            }.also { presets.addView(it) }
        }
        column.addView(presets, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        val remembered = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            alpha = 0.7f
            text = if (showName.isNullOrBlank()) context.getString(R.string.podcast_speed_remembered_generic)
            else context.getString(R.string.podcast_speed_remembered, showName)
            visibility = if (key == null) View.GONE else View.VISIBLE
        }
        column.addView(remembered, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val silence = MaterialSwitch(context).apply {
            text = context.getString(R.string.podcast_skip_silence)
            minimumHeight = dp(56)
            isChecked = PiterfyPodcastStore.settings(key).skipSilence
        }
        column.addView(silence, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val adSkip = MaterialSwitch(context).apply {
            text = context.getString(R.string.piterfy_adskip_show_switch)
            minimumHeight = dp(56)
            isChecked = PiterfyPodcastStore.adSkipEnabled(key)
            visibility = if (key == null) View.GONE else View.VISIBLE
        }
        column.addView(adSkip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        fun render() {
            value.text = PiterfyPodcastPlan.label(speed)
            chips.forEach { chip -> chip.isChecked = Math.round((chip.tag as Float) * 100f) == Math.round(speed * 100f) }
            minus.isEnabled = speed > PiterfyPodcastPlan.MIN_SPEED + 0.001f
            plus.isEnabled = speed < PiterfyPodcastPlan.MAX_SPEED - 0.001f
        }

        fun apply(next: Float, view: View?) {
            speed = PiterfyPodcastPlan.clamp(next)
            PiterfyPodcastStore.setSpeed(key, speed)
            PiterfyPodcastPlayback.setSpeed(speed)
            PiterfyHaptics.tick(view)
            render()
            onChanged.run()
        }

        minus.setOnClickListener { apply(PiterfyPodcastPlan.step(speed, -1), it) }
        plus.setOnClickListener { apply(PiterfyPodcastPlan.step(speed, +1), it) }
        chips.forEach { chip -> chip.setOnClickListener { apply(chip.tag as Float, it) } }
        silence.setOnCheckedChangeListener { button, checked ->
            PiterfyPodcastStore.setSkipSilence(key, checked)
            PiterfyPodcastPlayback.setSkipSilence(checked)
            PiterfyHaptics.tick(button)
            onChanged.run()
        }

        adSkip.setOnCheckedChangeListener { button, checked ->
            PiterfyPodcastStore.setAdSkipEnabled(key, checked)
            PiterfyHaptics.tick(button)
            onChanged.run()
        }

        render()
        dialog.setContentView(column)
        dialog.show()
    }
}
