package com.eddyizm.tempus;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.preference.PreferenceManager;

import com.eddyizm.tempus.github.Github;
import com.eddyizm.tempus.helper.ThemeHelper;
import com.eddyizm.tempus.model.Server;
import com.eddyizm.tempus.subsonic.Subsonic;
import com.eddyizm.tempus.subsonic.SubsonicPreferences;
import com.eddyizm.tempus.ui.crash.CrashActivity;
import com.eddyizm.tempus.util.ClientCertManager;
import com.eddyizm.tempus.util.Preferences;

import cat.ereza.customactivityoncrash.config.CaocConfig;

public class App extends Application {
    private static App instance;
    private static Context context;
    private static Subsonic subsonic;
    private static Github github;
    private static SharedPreferences preferences;

    @OptIn(markerClass = UnstableApi.class)
    @Override
    public void onCreate() {
        super.onCreate();
        com.eddyizm.tempus.util.PiterfyStrictMode.install();  // Piterfy: tylko debug; naruszenia głównego wątku w logu (adb logcat -s StrictMode)

        // Capture crash logs
        CaocConfig.Builder.create()
                .backgroundMode(CaocConfig.BACKGROUND_MODE_SHOW_CUSTOM) //default: CaocConfig.BACKGROUND_MODE_SHOW_CUSTOM
                .enabled(true) //default: true
                .showErrorDetails(true) //default: true
                .showRestartButton(true) //default: true
                .logErrorOnRestart(true) //default: true
                .trackActivities(false) //default: false
                .minTimeBetweenCrashesMs(3000) //default: 3000
                .errorDrawable(R.drawable.ui_crash) //default: bug image
                // Piterfy: wprost, bo ikona startowa to alias (IconClassic…), a biblioteka szuka klasy o jego nazwie, nie znajduje jej
                // i „Uruchom ponownie” na ekranie awarii samo kończyło się awarią
                .restartActivity(com.eddyizm.tempus.ui.activity.MainActivity.class)
                .errorActivity(CrashActivity.class) //default: null (default error activity)
                .eventListener(null) //default: null
                .customCrashDataCollector(null) //default: null
                .apply();
        // Piterfy: lokalny dziennik awarii; ZAWSZE po CaocConfig (zawija jego handler, bez I/O na starcie), wyjątek idzie dalej bez zmian
        com.eddyizm.tempus.util.PiterfyCrashLog.install(this, BuildConfig.VERSION_NAME);

        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
        // Piterfy: domyślnie ciemny — tak jak Preferences.getTheme()
        String themePref = sharedPreferences.getString(Preferences.THEME, ThemeHelper.DARK_MODE);
        ThemeHelper.applyTheme(themePref);

        instance = new App();
        context = getApplicationContext();
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
        com.eddyizm.tempus.helper.ThemeHelper.applyNightMode();  // Piterfy: motyw kolorystyczny może wymusić jasny lub ciemny tryb

        ClientCertManager.setupSslSocketFactory(context);
        com.eddyizm.tempus.util.PiterfyConnectionMonitor.install(context);  // Piterfy: stan połączenia (belka offline / serwer nie odpowiada)
        com.eddyizm.tempus.util.PiterfyFeedback.install(this);  // Piterfy: wierzchnia aktywność dla komunikatów z kontekstu aplikacji
        com.eddyizm.tempus.util.FavoriteRegistry.onAcceptedSongStar=()->com.eddyizm.tempus.service.PiterfyFavoriteDownloads.refreshSoon(context);
        scheduleBackgroundWork(context);
    }

    /**
     * Piterfy: planowanie zadań w tle i kanały powiadomień to rozmowy z systemem przez IPC (JobScheduler,
     * NotificationManager) — niepotrzebne na ścieżce zimnego startu w wątku głównym. Wszystko jest idempotentne
     * i nic z tego nie jest potrzebne przed pierwszą klatką, więc idzie do osobnego wątku.
     */
    @OptIn(markerClass = UnstableApi.class)
    private static void scheduleBackgroundWork(Context context) {
        Thread worker = new Thread(() -> {
            runStartupStep("podcasts", () -> com.eddyizm.tempus.service.PiterfyPodcastDownloads.schedule(context));
            runStartupStep("update", () -> com.eddyizm.tempus.service.PiterfyUpdateJob.schedule(context));
            runStartupStep("appearance", () -> com.eddyizm.tempus.service.PiterfyAppearanceJob.schedule(context));
            runStartupStep("favorites", () -> com.eddyizm.tempus.service.PiterfyFavoriteDownloads.schedule(context));
            runStartupStep("offline", () -> com.eddyizm.tempus.service.PiterfyOfflinePrep.schedule(context));  // Przygotuj offline: planuje albo usuwa zadanie wg ustawień
            runStartupStep("cache", () -> com.eddyizm.tempus.service.PiterfyCacheJob.schedule(context));         // sprzątanie pamięci podręcznej: raz na dobę, tylko podczas ładowania
            runStartupStep("reconcile", () -> com.eddyizm.tempus.service.PiterfyDownloadReconcileJob.schedule(context));   // uzgadnianie pobrań (Room, Media3): raz na dobę, tylko podczas ładowania
            runStartupStep("channels", () -> com.eddyizm.tempus.service.PiterfyNotifier.ensureChannels(context));   // kanały powiadomień o nowościach (osobne wyciszanie w systemie)
            runStartupStep("notify", () -> com.eddyizm.tempus.service.PiterfyNotifyJob.schedule(context));        // powiadomienia o nowościach: planuje albo usuwa zadanie wg ustawień
            runStartupStep("crashreports", () -> com.eddyizm.tempus.util.PiterfyCrashReporter.sendPending(context));   // raporty awarii na własny serwer: tylko przy włączonym ustawieniu
            runStartupStep("killlog", () -> {                                                                     // dziennik „system ubił aplikację w tle” (historia zakończeń procesu)
                com.eddyizm.tempus.util.PiterfyKillLog.scan(context);
                com.eddyizm.tempus.util.PiterfyKillLog.scheduleHint(context);
            });
        }, "PiterfyStartup");
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    // Jeden zepsuty krok nie może zatrzymać pozostałych ani wywrócić aplikacji w wątku tła.
    private static void runStartupStep(String name, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            android.util.Log.w("App", "Startup step failed: " + name, e);
        }
    }

    public static App getInstance() {
        if (instance == null) {
            instance = new App();
        }

        return instance;
    }

    /**
     * Piterfy: czy aplikacja skończyła start (onCreate). System potrafi poprosić o okładkę
     * (AlbumArtContentProvider) wcześniej — np. ekran blokady po tym, jak system ubił aplikację w tle.
     */
    public static boolean isReady() {
        return context != null && preferences != null;
    }

    public static Context getContext() {
        if (context == null) {
            context = getInstance();
        }

        return context;
    }

    public static Subsonic getSubsonicClientInstance(boolean override) {
        if (subsonic == null || override) {
            subsonic = getSubsonicClient();
        }
        return subsonic;
    }

    // Pinned to one address instead of the one in use, so an address can be reached without the
    // app being moved onto it first.
    public static Subsonic getSubsonicClientInstance(String serverAddress) {
        return buildSubsonicClient(
                serverAddress,
                Preferences.getUser(),
                Preferences.getPassword(),
                Preferences.getToken(),
                Preferences.getSalt(),
                Preferences.isLowScurity()
        );
    }

    // For a server the app is not signed in to, so it can be reached before anything about it is
    // written to the preferences.
    public static Subsonic getSubsonicClientInstance(Server server) {
        return buildSubsonicClient(
                server.getAddress(),
                server.getUsername(),
                server.getPassword(),
                null,
                null,
                server.isLowSecurity()
        );
    }

    private static Subsonic buildSubsonicClient(String serverAddress, String username,
                                                String password, String token, String salt,
                                                boolean isLowSecurity) {
        SubsonicPreferences preferences = new SubsonicPreferences();
        // Piterfy: „HTTPS://serwer” (np. po autokorekcie klawiatury) psuło wszystkie okładki — Glide rozpoznaje
        // adresy tylko po małych literach. Ujednolicamy też adresy zapisane wcześniej.
        preferences.setServerUrl(Preferences.normalizeServerUrl(serverAddress));
        preferences.setUsername(username);
        preferences.setAuthentication(password, token, salt, isLowSecurity);

        return new Subsonic(preferences);
    }

    public static Github getGithubClientInstance() {
        if (github == null) {
            github = new Github();
        }
        return github;
    }

    public SharedPreferences getPreferences() {
        if (preferences == null) {
            preferences = PreferenceManager.getDefaultSharedPreferences(context);
        }

        return preferences;
    }

    public static void refreshSubsonicClient() {
        subsonic = getSubsonicClient();
    }

    private static Subsonic getSubsonicClient() {
        SubsonicPreferences preferences = getSubsonicPreferences();

        if (preferences.getAuthentication() != null) {
            if (preferences.getAuthentication().getPassword() != null)
                Preferences.setPassword(preferences.getAuthentication().getPassword());
            if (preferences.getAuthentication().getToken() != null)
                Preferences.setToken(preferences.getAuthentication().getToken());
            if (preferences.getAuthentication().getSalt() != null)
                Preferences.setSalt(preferences.getAuthentication().getSalt());
        }

        return new Subsonic(preferences);
    }

    @NonNull
    private static SubsonicPreferences getSubsonicPreferences() {
        String server = Preferences.getInUseServerAddress();
        String username = Preferences.getUser();
        String password = Preferences.getPassword();
        String token = Preferences.getToken();
        String salt = Preferences.getSalt();
        boolean isLowSecurity = Preferences.isLowScurity();

        SubsonicPreferences preferences = new SubsonicPreferences();
        preferences.setServerUrl(server);
        preferences.setUsername(username);
        preferences.setAuthentication(password, token, salt, isLowSecurity);

        return preferences;
    }
}
