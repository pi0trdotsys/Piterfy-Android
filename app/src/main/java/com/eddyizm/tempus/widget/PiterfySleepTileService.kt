package com.eddyizm.tempus.widget

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyWidgetPlan
import com.eddyizm.tempus.util.PiterfyWidgetPrefs
import com.eddyizm.tempus.util.SleepTimerManager

/**
 * Piterfy: kafelek szybkich ustawień „Sleep timer”. Każde stuknięcie przechodzi do następnego kroku (15, 30, 60 minut, do końca
 * utworu, wyłączony; kolejność w [PiterfyWidgetPlan.nextSleep]) i używa tego samego timera co ekran odtwarzacza ([SleepTimerManager]),
 * więc wyciszanie i pauza po czasie działają tak samo. Kafelek pokazuje stan i, gdy widać panel, odlicza pozostały czas.
 * Działa w obu wariantach aplikacji (TileService nie wymaga usług Google).
 */
class PiterfySleepTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            render()
            if (SleepTimerManager.getInstance().isActive && !SleepTimerManager.getInstance().isEndOfTrack) {
                handler.postDelayed(this, 1000L)
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    override fun onStopListening() {
        handler.removeCallbacks(refresh)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val manager = SleepTimerManager.getInstance()
        val next = PiterfyWidgetPlan.nextSleep(PiterfyWidgetPrefs.sleepStep(), manager.isActive)
        when {
            next == PiterfyWidgetPlan.SleepStep.OFF -> manager.cancelTimer()
            next.endOfTrack -> manager.startEndOfTrack()
            else -> manager.startTimer(next.minutes)
        }
        PiterfyWidgetPrefs.setSleepStep(next)
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    private fun render() {
        val tile = qsTile ?: return
        val manager = SleepTimerManager.getInstance()
        val caption = PiterfyWidgetPlan.sleepCaption(manager.isActive, manager.isEndOfTrack, manager.remainingMs)
        tile.label = getString(R.string.tile_sleep_label)
        tile.state = if (caption.kind == PiterfyWidgetPlan.Kind.OFF) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        val text = when (caption.kind) {
            PiterfyWidgetPlan.Kind.OFF -> getString(R.string.tile_sleep_off)
            PiterfyWidgetPlan.Kind.END_OF_TRACK -> getString(R.string.tile_sleep_end_of_track)
            PiterfyWidgetPlan.Kind.COUNTDOWN -> getString(R.string.tile_sleep_remaining, caption.remaining ?: "")
        }
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = text
        else if (caption.kind != PiterfyWidgetPlan.Kind.OFF) tile.label = "${getString(R.string.tile_sleep_label)} · $text"
        tile.updateTile()
    }
}
