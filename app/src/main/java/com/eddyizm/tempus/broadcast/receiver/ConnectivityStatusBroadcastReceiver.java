package com.eddyizm.tempus.broadcast.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;

import com.eddyizm.tempus.ui.activity.MainActivity;
import com.eddyizm.tempus.util.PiterfyConnectionMonitor;

@OptIn(markerClass = UnstableApi.class)
public class ConnectivityStatusBroadcastReceiver extends BroadcastReceiver {
    private final MainActivity activity;

    public ConnectivityStatusBroadcastReceiver(MainActivity activity) {
        this.activity = activity;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ConnectivityManager.CONNECTIVITY_ACTION.equals(intent.getAction())) {
            // Piterfy: belkę stanu połączenia (brak sieci / serwer nie odpowiada) prowadzi PiterfyConnectionMonitor;
            // ten odbiornik tylko prosi go o ponowne sprawdzenie sieci.
            PiterfyConnectionMonitor.recheckNetwork();
        }
    }
}
