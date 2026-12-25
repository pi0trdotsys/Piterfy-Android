package com.eddyizm.tempus.util;

import android.app.Activity;
import android.app.LocaleManager;
import android.os.Build;
import android.os.LocaleList;

import androidx.annotation.RequiresApi;

import java.util.Locale;

/**
 * Od Androida 13 system pamięta ekran z listy ostatnich razem z jego językiem. Gdy język aplikacji zmieniono
 * w ustawieniach telefonu, a jej proces nie działał, ekran wracał w poprzednim. Ponowne ustawienie tego samego wyboru
 * sprawia, że Android to poprawia.
 */
public final class RestoredLanguage {
    /** Raz na uruchomienie procesu: później Android sam zmienia język, a ekran nie może odtwarzać się w kółko. */
    private static boolean checked = false;

    private RestoredLanguage() {}

    public static void correct(Activity screen) {
        if (checked || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        checked = true;
        LocaleManager manager = screen.getSystemService(LocaleManager.class);
        LocaleList own = manager.getApplicationLocales();
        Locale expected = (own.isEmpty() ? manager.getSystemLocales() : own).get(0);
        if (outdated(screen.getResources().getConfiguration().getLocales().get(0), expected)) manager.setApplicationLocales(own);
    }

    /** Czy ekran jest w innym języku niż wybrany, a bez wyboru: niż telefon. */
    @RequiresApi(Build.VERSION_CODES.O)
    static boolean outdated(Locale screen, Locale expected) {
        return screen != null && expected != null && !screen.stripExtensions().equals(expected.stripExtensions());
    }
}
