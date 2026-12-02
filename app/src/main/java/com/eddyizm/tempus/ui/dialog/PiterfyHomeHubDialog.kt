package com.eddyizm.tempus.ui.dialog

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyHomeHubPrefs
import com.eddyizm.tempus.util.PiterfyHomePlan
import com.eddyizm.tempus.util.PiterfyHomePlan.Hub
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Piterfy: układ centrum „Teraz dla Ciebie”: prosta lista sekcji z przełącznikiem (pokaż/ukryj) i strzałkami w górę i w dół.
 * Zapis dopiero po „Zapisz”; „Domyślne” przywraca kolejność fabryczną. Logika kolejności jest w [PiterfyHomePlan].
 */
object PiterfyHomeHubDialog {
    @JvmStatic
    fun label(context: Context, hub: Hub): String = context.getString(
        when (hub) {
            Hub.CONTINUE -> R.string.home_hub_section_continue
            Hub.NEW_EPISODES -> R.string.home_hub_section_episodes
            Hub.MIX_OF_DAY -> R.string.home_hub_section_mix
            Hub.DISCOVERIES -> R.string.home_hub_section_discover
            Hub.MORE -> R.string.home_hub_section_more
        }
    )

    @JvmStatic
    fun show(context: Context, onSaved: Runnable) {
        var layout = PiterfyHomeHubPrefs.layout()
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(12), dp(8))
        }
        val hint = TextView(context).apply {
            setText(R.string.home_hub_layout_hint)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, 0, 0, dp(12))
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(hint)
            addView(list)
            setPadding(dp(4), dp(8), dp(4), 0)
        }

        fun rebuild() {
            list.removeAllViews()
            layout.order.forEachIndexed { index, hub ->
                val name = label(context, hub)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(52)
                }
                val toggle = SwitchCompat(context).apply {
                    text = name
                    isChecked = hub !in layout.hidden
                    contentDescription = name
                    setOnCheckedChangeListener { _, _ ->
                        layout = PiterfyHomePlan.toggle(layout, hub)
                    }
                }
                row.addView(toggle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                fun arrow(symbol: String, description: String, enabled: Boolean, delta: Int) = MaterialButton(
                    context, null, androidx.appcompat.R.attr.borderlessButtonStyle
                ).apply {
                    text = symbol
                    this.isEnabled = enabled
                    contentDescription = description
                    minimumWidth = dp(48)
                    minimumHeight = dp(48)
                    setOnClickListener {
                        layout = PiterfyHomePlan.move(layout, hub, delta)
                        rebuild()
                    }
                }
                row.addView(arrow("▲", context.getString(R.string.home_hub_layout_up, name), index > 0, -1))
                row.addView(arrow("▼", context.getString(R.string.home_hub_layout_down, name), index < layout.order.size - 1, 1))
                list.addView(row)
            }
        }
        rebuild()

        val scroll = ScrollView(context).apply { addView(root) }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.home_hub_layout_title)
            .setView(scroll)
            .setPositiveButton(R.string.home_hub_layout_save) { _, _ ->
                PiterfyHomeHubPrefs.saveLayout(layout)
                onSaved.run()
            }
            .setNeutralButton(R.string.home_hub_layout_reset) { _, _ ->
                PiterfyHomeHubPrefs.resetLayout()
                onSaved.run()
            }
            .setNegativeButton(R.string.home_hub_layout_cancel, null)
            .show()
    }
}
