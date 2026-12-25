package com.eddyizm.tempus.ui.activity.base;

import android.Manifest;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.offline.DownloadService;
import androidx.media3.session.MediaBrowser;
import androidx.media3.session.SessionToken;

import com.eddyizm.tempus.helper.ThemeHelper;
import com.eddyizm.tempus.service.DownloaderService;
import com.eddyizm.tempus.service.MediaService;
import com.eddyizm.tempus.ui.dialog.BatteryOptimizationDialog;
import com.eddyizm.tempus.util.Flavors;
import com.eddyizm.tempus.util.Preferences;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;

@UnstableApi
public class BaseActivity extends AppCompatActivity {
    private static final String TAG = "BaseActivity";

    private String themeSignature = "";
    private boolean localNetworkRequestOpen = false;

    private ListenableFuture<MediaBrowser> mediaBrowserListenableFuture;

    @Override
    protected void attachBaseContext(android.content.Context newBase) {
        // Piterfy: rozmiar tekstu z ustawień Wyglądu (85–130%) obejmuje cały interfejs
        super.attachBaseContext(com.eddyizm.tempus.util.PiterfyTextScale.wrap(newBase));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ThemeHelper.enableThemeSwitch(this);
        themeSignature = generateThemeSignature();
        super.onCreate(savedInstanceState);
        Flavors.initializeCastContext(this);
        initializeDownloader();
        checkBatteryOptimization();
        checkPermission();
        checkAlwaysOnDisplay();
    }

    @Override
    protected void onStart() {
        // Fragments start inside super.onStart(), and an observer that reaches the browser can run there, so the browser has to exist first.
        initializeBrowser();
        super.onStart();
        ThemeHelper.setNavigationBarColor(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!ThemeHelper.themeSignature().equals(themeSignature)) {
            ThemeHelper.applyNightMode();  // Piterfy: nowy motyw (np. okazja) może zmienić jasny/ciemny tryb
            ActivityCompat.recreate(this);
        }
    }

    @Override
    protected void onStop() {
        // Piterfy: ikona okolicznościowa zmienia się, gdy aplikacja schodzi z ekranu (zmiana launchera potrafi ją zamknąć)
        // Obrót ekranu i przejście do innego ekranu aplikacji też wołają onStop, ale aplikacja zostaje wtedy widoczna.
        releaseBrowser();
        super.onStop();
        if (isChangingConfigurations() || com.eddyizm.tempus.util.PiterfyFeedback.appVisible()) return;
        try { com.eddyizm.tempus.appearance.PiterfyAppIcon.apply(this); } catch (RuntimeException ignored) { }
    }

    private void checkBatteryOptimization() {
        if (detectBatteryOptimization() && Preferences.askForOptimization()) {
            showBatteryOptimizationDialog();
        }
    }

    private void checkPermission() {
        // One request for everything, since Android refuses a second request while the first is still open.
        List<String> missing = new ArrayList<>();
        boolean television = getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);

        // The notification shade is not a useful destination on Google TV. Media
        // controls live in Piterfy itself, so don't interrupt the first-run flow
        // with a phone-only permission request.
        if (!television && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.ACCESS_LOCAL_NETWORK);
            }
        }

        if (!missing.isEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), 101);
            // Set after the call, since a recreate's repeat request is refused inside it with empty arrays while the first is still open.
            localNetworkRequestOpen = missing.contains(Manifest.permission.ACCESS_LOCAL_NETWORK);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 101) localNetworkRequestOpen = false;
    }

    protected boolean isLocalNetworkRequestOpen() {
        return localNetworkRequestOpen;
    }

    private void checkAlwaysOnDisplay() {
        if (Preferences.isDisplayAlwaysOn()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private boolean detectBatteryOptimization() {
        // TV hardware is mains-powered; asking to optimise a non-existent battery
        // blocks the first screen and is particularly awkward to dismiss by remote.
        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return false;
        String packageName = getPackageName();
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        return !powerManager.isIgnoringBatteryOptimizations(packageName);
    }

    private void showBatteryOptimizationDialog() {
        BatteryOptimizationDialog dialog = new BatteryOptimizationDialog();
        dialog.show(getSupportFragmentManager(), null);
    }

    private void initializeBrowser() {
        mediaBrowserListenableFuture = new MediaBrowser.Builder(this, new SessionToken(this, new ComponentName(this, MediaService.class))).buildAsync();
    }

    private void releaseBrowser() {
        MediaBrowser.releaseFuture(mediaBrowserListenableFuture);
    }

    public ListenableFuture<MediaBrowser> getMediaBrowserListenableFuture() {
        return mediaBrowserListenableFuture;
    }

    private void initializeDownloader() {
        try {
            DownloadService.start(this, DownloaderService.class);
        } catch (IllegalStateException e) {
            DownloadService.startForeground(this, DownloaderService.class);
        }
    }

    /**
     * Piterfy: jedna sygnatura motywu dla zapisu (onCreate) i porownania (onResume). Wczesniej byly dwie osobne
     * implementacje; po dopisaniu motywu kolorystycznego do jednej z nich ekran przebudowywal sie przy kazdym
     * wznowieniu w nieskonczonosc.
     */
    private String generateThemeSignature() {
        return ThemeHelper.themeSignature();
    }
}
