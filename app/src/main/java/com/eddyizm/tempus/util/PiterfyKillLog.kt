package com.eddyizm.tempus.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyBackgroundHealth.KillEvent

/**
 * Piterfy: lokalny dziennik „system ubił aplikację w tle” (SharedPreferences, ostatnie [PiterfyBackgroundHealth.MAX_EVENTS] wpisów).
 * Nic nie jest wysyłane. [scan] czyta historię zakończeń procesu (`getHistoricalProcessExitReasons`, API 30+) na wątku startowym,
 * dokłada nowe wpisy i ewentualnie przygotowuje jednorazową podpowiedź, którą [showPendingHint] pokazuje, gdy aplikacja jest na ekranie.
 * Flaga „grało” ([markPlaying]) jest zapisywana przy zmianie stanu odtwarzania; jeśli po restarcie nadal jest ustawiona, poprzedni
 * proces zakończył się w trakcie odtwarzania (zwykłe zatrzymanie czyści ją wcześniej).
 */
object PiterfyKillLog {
    private const val PREFS = "piterfy_background_health"
    private const val KEY_EVENTS = "events"
    private const val KEY_PLAYING = "playing"
    private const val KEY_LAST_SEEN = "last_seen_exit"
    private const val KEY_LAST_HINT = "last_hint"
    @Volatile private var hintPending = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Zapamiętuje, czy muzyka ma teraz grać (apply: bez blokowania wątku, w razie zabicia procesu flaga zostaje). */
    @JvmStatic
    fun markPlaying(playing: Boolean) {
        try {
            val p = prefs(App.getContext())
            if (p.getBoolean(KEY_PLAYING, false) != playing) p.edit().putBoolean(KEY_PLAYING, playing).apply()
        } catch (_: RuntimeException) { /* diagnostyka nigdy nie psuje odtwarzania */ }
    }

    @JvmStatic
    fun events(context: Context): List<KillEvent> = PiterfyBackgroundHealth.decode(prefs(context).getString(KEY_EVENTS, null))

    /** Czy system ma w ogóle te dane (Android 11+). Na starszych dziennik zostaje pusty i okno mówi o tym wprost. */
    @JvmStatic
    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /**
     * Czyta nowe zakończenia procesu i dokłada je do dziennika. Wołać poza wątkiem głównym (IPC do systemu). Ustawia wewnętrzny znacznik
     * podpowiedzi, jeśli próg został przekroczony.
     */
    @JvmStatic
    fun scan(context: Context) {
        val app = context.applicationContext
        val p = prefs(app)
        val wasPlaying = p.getBoolean(KEY_PLAYING, false)
        p.edit().putBoolean(KEY_PLAYING, false).apply()   // nowy proces: do następnego odtwarzania nic nie gra
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return   // starsze Androidy nie podają powodów zakończenia procesu
        val lastSeen = p.getLong(KEY_LAST_SEEN, 0L)
        val fresh = try {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.getHistoricalProcessExitReasons(app.packageName, 0, PiterfyBackgroundHealth.MAX_EVENTS)
                .filter { it.timestamp > lastSeen }
                .map { KillEvent(it.timestamp, it.reason, false) }
        } catch (_: RuntimeException) { emptyList() }   // OEM bez tych danych albo wyjątek systemu: brak wpisów, bez błędu
        if (fresh.isEmpty()) {
            evaluateHint(app, events(app))
            return
        }
        val merged = PiterfyBackgroundHealth.merge(events(app), fresh, wasPlaying)
        p.edit()
            .putString(KEY_EVENTS, PiterfyBackgroundHealth.encode(merged))
            .putLong(KEY_LAST_SEEN, fresh.maxOf { it.at })
            .apply()
        evaluateHint(app, merged)
    }

    private fun evaluateHint(context: Context, events: List<KillEvent>) {
        hintPending = PiterfyBackgroundHealth.shouldHint(
            events, System.currentTimeMillis(), prefs(context).getLong(KEY_LAST_HINT, 0L),
            PiterfyBackgroundActions.ignoringBatteryOptimizations(context), PiterfyBackgroundActions.hasOemAutostart(context),
        )
    }

    /**
     * Pokazuje jednorazową podpowiedź (pasek z akcją), jeśli [scan] ją przygotował i aplikacja jest na ekranie; inaczej nie robi nic
     * (żeby nie wyskoczył zapasowy toast bez aktywności). Po pokazaniu zapisuje czas, więc kolejna może być najwcześniej za dwa tygodnie.
     * Wołać z głównego wątku. Zwraca true, gdy pokazała.
     */
    @JvmStatic
    fun showPendingHint(context: Context): Boolean {
        if (!hintPending || PiterfyFeedback.foregroundActivity() == null) return false
        hintPending = false
        prefs(context).edit().putLong(KEY_LAST_HINT, System.currentTimeMillis()).apply()
        PiterfyFeedback.show(
            context, context.getString(R.string.bg_hint), PiterfyFeedback.Kind.INFO, true,
            context.getString(R.string.bg_hint_action),
        ) { PiterfyFeedback.foregroundActivity()?.let { com.eddyizm.tempus.ui.dialog.PiterfyBackgroundDialog.show(it) } }
        return true
    }

    /** Próbuje pokazać podpowiedź po 10 s, 1 min i 5 min od startu (aplikacja może wtedy dopiero wejść na ekran); potem odpuszcza. */
    @JvmStatic
    fun scheduleHint(context: Context) {
        if (!hintPending) return
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val app = context.applicationContext
        for (delay in longArrayOf(10_000, 60_000, 300_000)) main.postDelayed({ showPendingHint(app) }, delay)
    }

    /** Tekst powodu do okna „Praca w tle” (po polsku/angielsku według języka aplikacji). */
    @JvmStatic
    fun reasonLabel(context: Context, reason: Int): String = context.getString(
        when (reason) {
            PiterfyBackgroundHealth.REASON_LOW_MEMORY -> R.string.bg_reason_low_memory
            PiterfyBackgroundHealth.REASON_SIGNALED -> R.string.bg_reason_signaled
            PiterfyBackgroundHealth.REASON_EXCESSIVE_RESOURCE_USAGE -> R.string.bg_reason_resources
            PiterfyBackgroundHealth.REASON_FREEZER -> R.string.bg_reason_freezer
            PiterfyBackgroundHealth.REASON_DEPENDENCY_DIED -> R.string.bg_reason_dependency
            PiterfyBackgroundHealth.REASON_OTHER -> R.string.bg_reason_other
            PiterfyBackgroundHealth.REASON_CRASH, PiterfyBackgroundHealth.REASON_CRASH_NATIVE, PiterfyBackgroundHealth.REASON_ANR,
            PiterfyBackgroundHealth.REASON_INITIALIZATION_FAILURE -> R.string.bg_reason_fault
            else -> R.string.bg_reason_normal
        },
    )
}

/** Piterfy: zapytania do systemu i skróty do ustawień baterii (bez nowych uprawnień). */
object PiterfyBackgroundActions {
    private const val MIUI_PACKAGE = "com.miui.securitycenter"
    private const val MIUI_AUTOSTART = "com.miui.permcenter.autostart.AutoStartManagementActivity"

    @JvmStatic
    fun ignoringBatteryOptimizations(context: Context): Boolean = try {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)
    } catch (_: RuntimeException) { false }

    @JvmStatic
    fun isXiaomi(): Boolean = PiterfyBackgroundHealth.isXiaomiFamily(Build.MANUFACTURER, Build.BRAND)

    /** Ekran „Autostart” MIUI/HyperOS, tylko gdy faktycznie istnieje na tym telefonie. */
    @JvmStatic
    fun autostartIntent(context: Context): android.content.Intent? {
        if (!isXiaomi()) return null
        val intent = android.content.Intent().setClassName(MIUI_PACKAGE, MIUI_AUTOSTART).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent.takeIf { context.packageManager.resolveActivity(it, 0) != null }
    }

    @JvmStatic
    fun hasOemAutostart(context: Context): Boolean = autostartIntent(context) != null

    /** Lista aplikacji z optymalizacją baterii (ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS nie wymaga uprawnienia). */
    @JvmStatic
    fun batteryIntent(): android.content.Intent =
        android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Awaryjnie: szczegóły aplikacji, gdy żaden z ekranów wyżej nie istnieje na tym telefonie. */
    @JvmStatic
    fun appDetailsIntent(context: Context): android.content.Intent =
        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Uruchamia pierwszy działający intent; zwraca false, gdy nic się nie otworzyło. */
    @JvmStatic
    fun open(context: Context, vararg intents: android.content.Intent?): Boolean {
        for (intent in intents) {
            if (intent == null) continue
            try { context.startActivity(intent); return true } catch (_: Exception) { /* następny */ }
        }
        return false
    }
}
