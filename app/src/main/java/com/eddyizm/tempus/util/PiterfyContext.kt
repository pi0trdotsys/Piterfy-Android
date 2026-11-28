package com.eddyizm.tempus.util

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import java.util.Calendar

/**
 * Piterfy: bieżący kontekst słuchania dla [PiterfyContextPlan] — godzina i dzień z zegara systemu, słuchawki z urządzeń wyjścia
 * dźwięku i stan połączenia z samochodem z [PiterfyAutoState]. Wszystko tanie i bez uprawnień (listę urządzeń wyjścia podaje
 * AudioManager bez BLUETOOTH_CONNECT).
 */
object PiterfyContext {
    // Typy urządzeń wpisane liczbowo (część istnieje dopiero w nowszych systemach, a lint ostrzega o InlinedApi); zgodność ze
    // stałymi systemu pilnuje PiterfyContextPlanTest.
    private const val WIRED_HEADSET = 3
    private const val WIRED_HEADPHONES = 4
    private const val BLUETOOTH_A2DP = 8
    private const val USB_HEADSET = 22
    private const val BLE_HEADSET = 26      // API 31
    private const val HEARING_AID = 23      // API 28

    /** Czy typ urządzenia wyjścia to słuchawki (przewodowe, Bluetooth A2DP/LE, USB, aparat słuchowy) na systemie z API [sdk]. */
    @JvmStatic
    fun isHeadphoneType(type: Int, sdk: Int): Boolean = when (type) {
        WIRED_HEADSET, WIRED_HEADPHONES, BLUETOOTH_A2DP, USB_HEADSET -> true
        HEARING_AID -> sdk >= 28
        BLE_HEADSET -> sdk >= 31
        else -> false
    }

    @JvmStatic
    fun headphones(context: Context): Boolean = runCatching {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isHeadphoneType(it.type, android.os.Build.VERSION.SDK_INT) }
    }.getOrDefault(false)

    @JvmStatic
    fun current(context: Context): PiterfyContextPlan.Context {
        val now = Calendar.getInstance()
        return PiterfyContextPlan.Context(
            hour = now.get(Calendar.HOUR_OF_DAY),
            weekday = now.get(Calendar.DAY_OF_WEEK),
            headphones = headphones(context),
            carConnected = PiterfyAutoState.connected,
        )
    }
}
