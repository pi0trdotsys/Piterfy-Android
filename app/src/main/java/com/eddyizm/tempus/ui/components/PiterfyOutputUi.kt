package com.eddyizm.tempus.ui.components

import android.content.Context
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.content.res.AppCompatResources
import com.eddyizm.tempus.R
import com.eddyizm.tempus.connect.ConnectSession
import com.eddyizm.tempus.lan.LanRemoteSession
import com.eddyizm.tempus.util.Flavors
import com.eddyizm.tempus.util.PiterfyOutputLine
import com.eddyizm.tempus.util.PiterfyOutputLine.Device
import com.eddyizm.tempus.util.PiterfyOutputLine.Line
import com.eddyizm.tempus.util.PiterfyOutputLine.State

/** Piterfy: teksty i ikony stałego napisu „Odtwarzane na: …”. Jedno źródło dla mini odtwarzacza, pełnego odtwarzacza i okna urządzeń. */
object PiterfyOutputUi {
    /** Bieżący stan; [local] to wyjście dźwięku tego telefonu z PiterfyOutputMonitor.destination(). */
    @JvmStatic
    fun current(context: Context, local: String): Line {
        val state = LanRemoteSession.current()
        val remote = if (state.active) PiterfyOutputLine.Remote(state.name, state.kind, state.playing, state.connected && state.error == 0) else null
        return PiterfyOutputLine.plan(ConnectSession.movingTo(), remote, Flavors.castDeviceName(), local, context.getString(R.string.piterfy_device))
    }

    @JvmStatic
    fun text(context: Context, line: Line): String = context.getString(
        when (line.state) {
            State.LOCAL, State.CAST, State.REMOTE_PLAYING -> R.string.piterfy_connect_playing_on
            State.REMOTE_PAUSED -> R.string.piterfy_connect_paused_on
            State.CONNECTING -> R.string.piterfy_output_connecting
            State.MOVING -> R.string.piterfy_output_moving
        },
        line.name,
    )

    @DrawableRes
    @JvmStatic
    fun icon(device: Device): Int = when (device) {
        Device.PHONE -> R.drawable.piterfy_ic_out_phone
        Device.HEADPHONES -> R.drawable.piterfy_ic_out_headphones
        Device.SPEAKER -> R.drawable.piterfy_ic_out_speaker
        Device.COMPUTER -> R.drawable.piterfy_ic_out_computer
        Device.WATCH -> R.drawable.piterfy_ic_out_watch
    }

    /** Wpisuje napis i ikonę do [view]; ustawia je tylko przy zmianie, żeby czytnik ekranu nie powtarzał tego samego co dwie sekundy. */
    @JvmStatic
    fun bind(view: TextView, line: Line) {
        if (view.getTag(R.id.piterfy_output_line) == line) return
        view.setTag(R.id.piterfy_output_line, line)
        view.text = text(view.context, line)
        val size = view.resources.getDimensionPixelSize(R.dimen.piterfy_output_icon)
        val icon = AppCompatResources.getDrawable(view.context, icon(line.device))?.mutate()?.apply {
            setTint(view.currentTextColor)
            setBounds(0, 0, size, size)
        }
        view.setCompoundDrawablesRelative(icon, null, null, null)
    }
}
