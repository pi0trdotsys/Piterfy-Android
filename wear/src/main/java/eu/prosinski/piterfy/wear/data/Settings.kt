package eu.prosinski.piterfy.wear.data

import android.content.SharedPreferences

/** Ustawienia zegarka: jakość strumienia, pobieranie tylko przez Wi-Fi, limit miejsca na pobrane. */
class WearSettings(private val prefs: SharedPreferences) {
    /** 0 = oryginał, inaczej maksymalny bitrate w kb/s (transkodowanie po stronie serwera). */
    var maxBitRate: Int
        get() = prefs.getInt(KEY_BITRATE, 0).takeIf { it in BITRATES } ?: 0
        set(value) { prefs.edit().putInt(KEY_BITRATE, if (value in BITRATES) value else 0).apply() }

    var downloadWifiOnly: Boolean
        get() = prefs.getBoolean(KEY_WIFI_ONLY, true)
        set(value) { prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply() }

    /** Limit pobranych w MB; 0 = bez limitu. */
    var downloadLimitMb: Int
        get() = prefs.getInt(KEY_LIMIT, 1024).takeIf { it in LIMITS_MB } ?: 1024
        set(value) { prefs.edit().putInt(KEY_LIMIT, if (value in LIMITS_MB) value else 1024).apply() }

    /** Stały identyfikator tego zegarka w sesji Connect. */
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE, null) ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString(KEY_DEVICE, it).apply() }

    companion object {
        val BITRATES = listOf(0, 96, 128, 192, 320)
        val LIMITS_MB = listOf(256, 512, 1024, 2048, 0)
        private const val KEY_DEVICE = "device_id"
        private const val KEY_BITRATE = "bitrate"
        private const val KEY_WIFI_ONLY = "download_wifi_only"
        private const val KEY_LIMIT = "download_limit_mb"

        /** Następna wartość z listy po [current] (cyklicznie): przycisk ustawienia przełącza po kolei. */
        fun <T> next(options: List<T>, current: T): T = options[(options.indexOf(current) + 1) % options.size]
    }
}
