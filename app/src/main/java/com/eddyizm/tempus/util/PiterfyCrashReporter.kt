package com.eddyizm.tempus.util

import android.content.Context
import android.os.Build
import androidx.preference.PreferenceManager
import com.eddyizm.tempus.BuildConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * Piterfy: raporty awarii na WŁASNY serwer użytkownika (ten z logowania; nic nie trafia do nikogo innego). Wysyłka tylko za zgodą:
 * jednorazowo przyciskiem (ekran awarii, „Dziennik awarii”) albo sama po włączeniu ustawienia [KEY_AUTO], które domyślnie jest
 * wyłączone. Źródłem jest [PiterfyCrashLog], więc hasła i tokeny są już zamaskowane; raport ma wersję aplikacji, Androida i model
 * telefonu, bez identyfikatorów urządzenia. Serwer rozpoznaje powtórzony wpis, więc ponowienie nie robi duplikatów.
 */
object PiterfyCrashReporter {
    const val KEY_AUTO = "piterfy_crash_reports_auto"
    private const val FILE = "piterfy_crash_reports"
    private const val KEY_SENT = "sent_until"

    enum class Result { SENT, NOTHING, FAILED }

    @JvmStatic
    fun autoEnabled(context: Context): Boolean = PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEY_AUTO, false)

    @JvmStatic
    fun setAuto(context: Context, enabled: Boolean) =
        PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(KEY_AUTO, enabled).apply()

    // ── czysta część (testy jednostkowe) ──

    /** Wpisy jeszcze niewysłane, od najnowszego. */
    @JvmStatic
    fun pending(entries: List<PiterfyCrashLog.Entry>, sentUntil: Long): List<PiterfyCrashLog.Entry> =
        entries.filter { it.at > sentUntil }.sortedByDescending { it.at }.take(PiterfyCrashLog.MAX_ENTRIES)

    @JvmStatic
    fun payload(entries: List<PiterfyCrashLog.Entry>, app: String, android: String, model: String): JSONObject {
        val rows = JSONArray()
        entries.forEach {
            rows.put(JSONObject().put("at", it.at).put("thread", it.thread).put("type", it.type)
                .put("message", it.message).put("stack", it.stack).put("version", it.version))
        }
        return JSONObject().put("app", app.take(80)).put("android", android.take(80)).put("model", model.take(80)).put("entries", rows)
    }

    // ── wysyłka ──

    /** Na starcie aplikacji, w wątku tła: wysyła nowe awarie, jeśli użytkownik włączył automatyczne raporty. */
    @JvmStatic
    fun sendPending(context: Context) {
        if (autoEnabled(context)) send(context, onlyNew = true, done = null)
    }

    /**
     * Wysyła dziennik; [onlyNew] pomija to, co już poszło. Plik czytany poza głównym wątkiem, [done] wołane na głównym.
     * Awaria sprzed logowania albo serwer bez Piterfy kończą się wynikiem [Result.FAILED] — wpisy zostają w dzienniku na telefonie.
     */
    @JvmStatic
    fun send(context: Context, onlyNew: Boolean, done: java.util.function.Consumer<Result>?) {
        val app = context.applicationContext
        PiterfyBackground.load({ PiterfyCrashLog.load(PiterfyCrashLog.file(app)) }, { loaded ->
            val sent = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val entries = pending(loaded.orEmpty(), if (onlyNew) sent.getLong(KEY_SENT, 0) else 0)
            if (entries.isEmpty()) { done?.accept(Result.NOTHING); return@load }
            val body = payload(entries, "${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME}",
                "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", "${Build.MANUFACTURER} ${Build.MODEL}")
            PiterfyLibrary.crash(body, {
                sent.edit().putLong(KEY_SENT, maxOf(sent.getLong(KEY_SENT, 0), entries.first().at)).apply()
                done?.accept(Result.SENT)
            }, { done?.accept(Result.FAILED) })
        })
    }
}
