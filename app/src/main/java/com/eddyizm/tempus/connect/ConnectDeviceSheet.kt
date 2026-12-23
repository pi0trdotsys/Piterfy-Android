package com.eddyizm.tempus.connect

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.widget.NestedScrollView
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.connect.ConnectDevicePlan.Status
import com.eddyizm.tempus.lan.LanDevicePicker
import com.eddyizm.tempus.lan.LanRemoteSession
import com.eddyizm.tempus.lan.LanRemoteVolume
import com.eddyizm.tempus.ui.components.PiterfyOutputUi
import com.eddyizm.tempus.ui.dialog.PiterfySheets
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyOutputLine
import com.eddyizm.tempus.util.PiterfyOutputMonitor
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.slider.Slider

/**
 * Piterfy: okno urządzeń. Na górze to, co gra teraz („Odtwarzane na: …”) z głośnością tamtego urządzenia, pod spodem inne urządzenia:
 * stuknięcie przenosi odtwarzanie, wiersz celu pokazuje „Przenoszę…”, a po przeniesieniu okno samo się zamyka i zostaje „Cofnij”
 * (PlayerBottomSheetFragment). Na dole sieć lokalna i wyłącznik Connect.
 */
@UnstableApi
class ConnectDeviceSheet : BottomSheetDialogFragment() {
    private var now: TextView? = null
    private var nowIcon: ImageView? = null
    private var volumeRow: View? = null
    private var volume: Slider? = null
    private var list: LinearLayout? = null
    private var note: TextView? = null
    private var toggle: MaterialSwitch? = null
    private var lan: TextView? = null
    private var monitor: PiterfyOutputMonitor? = null
    private var rendered: Any? = null
    private var wasMoving = false

    private fun px(id: Int) = resources.getDimensionPixelSize(id)
    private fun wide() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    private fun color(attr: Int) = MaterialColors.getColor(requireContext(), attr, 0)
    private fun icon(id: Int, tint: Int): Drawable? = AppCompatResources.getDrawable(requireContext(), id)?.mutate()?.apply { setTint(tint) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val side = px(R.dimen.piterfy_space_xl)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, side, 0, px(R.dimen.piterfy_space_l))
        }

        // co gra teraz
        val accent = color(androidx.appcompat.R.attr.colorPrimary)
        nowIcon = ImageView(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        now = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Piterfy_Title)
            setTextColor(accent)
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }
        column.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(side, 0, side, 0)
            addView(nowIcon, LinearLayout.LayoutParams(px(R.dimen.piterfy_space_xl), px(R.dimen.piterfy_space_xl)).apply { marginEnd = px(R.dimen.piterfy_space_l) })
            addView(now, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }, wide())

        volume = Slider(context).apply {
            valueFrom = 0f; valueTo = 100f; stepSize = 1f
            isTickVisible = false
            setLabelFormatter { "${it.toInt()}%" }
            addOnChangeListener { _, value, fromUser -> if (fromUser) applyVolume(value.toInt()) }
        }
        volumeRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(side, px(R.dimen.piterfy_space_s), px(R.dimen.piterfy_space_l), 0)
            addView(ImageView(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setImageDrawable(icon(R.drawable.piterfy_ic_volume, color(com.google.android.material.R.attr.colorOnSurfaceVariant)))
            }, LinearLayout.LayoutParams(px(R.dimen.piterfy_space_xl), px(R.dimen.piterfy_space_xl)))
            addView(volume, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        column.addView(volumeRow, wide())

        // inne urządzenia
        column.addView(TextView(context).apply {
            setText(R.string.piterfy_devices_other)
            setTextAppearance(R.style.TextAppearance_Piterfy_Label)
            setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(side, px(R.dimen.piterfy_space_xl), side, px(R.dimen.piterfy_space_xs))
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }, wide())
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(list, wide())
        note = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_Piterfy_Body)
            setPadding(side, px(R.dimen.piterfy_space_s), side, px(R.dimen.piterfy_space_s))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        column.addView(note, wide())

        lan = action(context, R.drawable.piterfy_ic_out_speaker, "") {
            val activity = requireActivity()
            dismiss()
            LanDevicePicker.toggle(activity)
        }
        column.addView(lan, wide().apply { topMargin = px(R.dimen.piterfy_space_s) })
        toggle = MaterialSwitch(context).apply {
            text = android.text.SpannableStringBuilder(getString(R.string.piterfy_devices_connect)).append('\n')
                .append(getString(R.string.piterfy_devices_connect_summary), android.text.style.RelativeSizeSpan(.85f), 0)
            minimumHeight = px(R.dimen.piterfy_touch_min)
            setPadding(side, px(R.dimen.piterfy_space_s), side, px(R.dimen.piterfy_space_s))
            isChecked = ConnectSession.enabled
            setOnCheckedChangeListener { _, on -> if (on != ConnectSession.enabled) setConnect(on) }
        }
        column.addView(toggle, wide())

        monitor = PiterfyOutputMonitor(context) { render() }
        ConnectSession.changes.observe(viewLifecycleOwner) { render() }
        LanRemoteSession.state().observe(viewLifecycleOwner) { render() }
        return NestedScrollView(context).apply { addView(column) }
    }

    override fun onStart() {
        super.onStart()
        PiterfySheets.expand(dialog)
        dialog?.setTitle(R.string.piterfy_devices_title)
        // okno ma własny odbiór klawiszy: bez tego przyciski głośności ściszałyby telefon zamiast urządzenia, które gra
        dialog?.setOnKeyListener { _, _, event -> LanRemoteVolume.dispatch(event) }
        monitor?.start()
    }

    override fun onStop() {
        monitor?.stop()
        super.onStop()
    }

    override fun onDestroyView() {
        now = null; nowIcon = null; volumeRow = null; volume = null; list = null; note = null; toggle = null; lan = null
        monitor = null; rendered = null
        super.onDestroyView()
    }

    private fun setConnect(on: Boolean) {
        if (!on) { ConnectSession.disable(); return }
        if (LanRemoteSession.hasLocalNetworkTarget()) LanRemoteSession.disconnect()
        ConnectSession.enable()
    }

    private fun applyVolume(percent: Int) {
        if (LanRemoteSession.isConnect()) { ConnectSession.setVolume(percent); return }
        val max = LanRemoteSession.current().deviceVolumeMax
        if (max > 0) LanRemoteSession.setDeviceVolume(Math.round(percent * max / 100f))
    }

    private fun render() {
        val heading = now ?: return
        val context = requireContext()
        val moving = ConnectSession.movingId()
        if (wasMoving && moving == null && ConnectSession.error.isEmpty()) { dismissAllowingStateLoss(); return }   // przeniesione: zostaje „Cofnij” na ekranie
        wasMoving = moving != null

        val remote = LanRemoteSession.current()
        val line = PiterfyOutputUi.current(context, monitor?.destination().orEmpty())
        heading.text = PiterfyOutputUi.text(context, line)
        nowIcon?.setImageDrawable(icon(PiterfyOutputUi.icon(line.device), color(androidx.appcompat.R.attr.colorPrimary)))

        val adjustable = moving == null && remote.active && remote.connected && (LanRemoteSession.isConnect() || remote.deviceVolumeMax > 0)
        volumeRow?.visibility = if (adjustable) View.VISIBLE else View.GONE
        volume?.apply {
            contentDescription = getString(R.string.piterfy_devices_volume, remote.name)
            val percent = if (LanRemoteSession.isConnect()) ConnectSession.volume() else if (remote.deviceVolumeMax > 0) remote.deviceVolume * 100 / remote.deviceVolumeMax else 0
            if (adjustable && !isPressed) value = percent.coerceIn(0, 100).toFloat()
        }

        val local = LanRemoteSession.hasLocalNetworkTarget()
        lan?.setText(if (local) R.string.piterfy_devices_lan_release else R.string.piterfy_devices_lan)
        toggle?.isChecked = ConnectSession.enabled
        val state = ConnectSession.state()
        val resume = ConnectSession.canResumeShared()
        val rows = if (ConnectSession.enabled) ConnectDevicePlan.rows(ConnectSession.devices(), ConnectSession.deviceId(),
            state?.takeIf { !it.isNull("owner") }?.optString("owner"), moving, ConnectSession.formerId(), resume) else emptyList()
        val share = ConnectSession.enabled && state != null && state.optJSONArray("items")?.length() == 0
        val message = when {
            !ConnectSession.enabled -> getString(R.string.piterfy_devices_off)
            ConnectSession.error.isNotEmpty() -> ConnectSession.error
            state == null -> getString(R.string.piterfy_devices_searching)
            rows.isEmpty() -> getString(R.string.piterfy_devices_empty)
            else -> ""
        }
        note?.text = message
        note?.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        // wiersze budujemy od nowa tylko przy zmianie: co 2 s przychodzi ten sam stan, a przebudowa gubiłaby fokus pilota i czytnika
        val content = Triple(rows, share, resume)
        if (rendered == content) return
        rendered = content
        val target = list ?: return
        target.removeAllViews()
        rows.forEach { target.addView(deviceRow(context, it, resume), wide()) }
        if (share) target.addView(action(context, R.drawable.ic_playlist_add, getString(R.string.piterfy_devices_share_queue)) { ConnectSession.adopt() }, wide())
    }

    private fun deviceRow(context: Context, row: ConnectDevicePlan.Row, resume: Boolean): View {
        val name = when {
            row.here -> getString(R.string.piterfy_device)
            row.device.kind == "web" -> getString(R.string.piterfy_connect_computer)
            else -> row.device.name
        }
        val status = getString(when (row.status) {
            Status.MOVING -> R.string.piterfy_devices_moving
            Status.OFFLINE -> R.string.piterfy_devices_offline
            else -> if (!row.here) R.string.piterfy_devices_play_there
                else if (resume) R.string.piterfy_devices_resume_here else R.string.piterfy_devices_play_here
        })
        val onSurface = color(com.google.android.material.R.attr.colorOnSurface)
        val muted = color(com.google.android.material.R.attr.colorOnSurfaceVariant)
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(R.dimen.piterfy_chapter_time_width)
            setPadding(px(R.dimen.piterfy_space_xl), px(R.dimen.piterfy_space_s), px(R.dimen.piterfy_space_xl), px(R.dimen.piterfy_space_s))
            setBackgroundResource(selectable(context))
            val size = LinearLayout.LayoutParams(px(R.dimen.piterfy_space_xl), px(R.dimen.piterfy_space_xl)).apply { marginEnd = px(R.dimen.piterfy_space_l) }
            if (row.status == Status.MOVING) addView(CircularProgressIndicator(context).apply {
                isIndeterminate = true
                indicatorSize = px(R.dimen.piterfy_space_20)
                trackThickness = px(R.dimen.piterfy_space_2)
            }, size)
            else addView(ImageView(context).apply {
                setImageDrawable(icon(PiterfyOutputUi.icon(PiterfyOutputLine.device(row.device.kind, name, "")), onSurface))
            }, size)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { text = name; setTextAppearance(R.style.TextAppearance_Piterfy_Body); setTextColor(onSurface) })
                addView(TextView(context).apply { text = status; setTextAppearance(R.style.TextAppearance_Piterfy_Caption); setTextColor(muted) })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            contentDescription = "$name. $status"
            isEnabled = row.enabled
            isFocusable = true
            alpha = if (row.status == Status.OFFLINE || row.status == Status.WAITING) .5f else 1f
            if (row.enabled) setOnClickListener {
                PiterfyHaptics.tick(it)
                ConnectSession.transfer(row.device.id)
            }
        }
    }

    private fun action(context: Context, image: Int, label: CharSequence, onClick: () -> Unit) = TextView(context).apply {
        text = label
        setTextAppearance(R.style.TextAppearance_Piterfy_Body)
        setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
        gravity = Gravity.CENTER_VERTICAL
        minHeight = px(R.dimen.piterfy_touch_min)
        setPadding(px(R.dimen.piterfy_space_xl), px(R.dimen.piterfy_space_s), px(R.dimen.piterfy_space_xl), px(R.dimen.piterfy_space_s))
        compoundDrawablePadding = px(R.dimen.piterfy_space_l)
        setCompoundDrawablesRelativeWithIntrinsicBounds(icon(image, color(com.google.android.material.R.attr.colorOnSurface)), null, null, null)
        setBackgroundResource(selectable(context))
        setOnClickListener { onClick() }
    }

    private fun selectable(context: Context): Int = android.util.TypedValue().let {
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true); it.resourceId
    }
}
