package com.eddyizm.tempus.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.util.Constants

/**
 * Piterfy: kafelek szybkich ustawień „Mix dla mnie”. Jedno stuknięcie otwiera aplikację i od razu gra miks kontekstowy, który pasuje do
 * pory dnia, słuchawek i samochodu ([com.eddyizm.tempus.util.PiterfyContextPlan]): wybór i uruchomienie robi aktywność, bo tylko ona
 * ma połączenie z serwerem i z odtwarzaczem ([com.eddyizm.tempus.ui.components.PiterfyMixLauncher]). Działa w obu wariantach.
 */
class PiterfyMixTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_mix_label)
        tile.state = Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = getString(R.string.tile_mix_subtitle)
        tile.updateTile()
    }

    // pod API 34 wołamy wersję z Intent (jedyna dostępna); od 34 idzie PendingIntent
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @OptIn(UnstableApi::class)
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .setAction(Constants.ACTION_PLAY_CONTEXT_MIX)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pending)
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
