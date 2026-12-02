package com.eddyizm.tempus.util

import android.os.Handler
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.Executors

/**
 * Piterfy: klient powiadomień o nowościach (`/piterfy-api/notify/feed` i `/notify/settings`; protokół: [PiterfyNotifyModel]).
 * Logowanie, tylko HTTPS i brak przekierowań dzielimy z [PiterfyRadarClient], tak jak [PiterfyLangClient].
 *
 * Dwa sposoby użycia: funkcje `*Sync` wołamy z wątku tła (zadanie okresowe i odbiornik akcji „Wycisz”: tam wątek już jest, a wynik jest
 * od razu potrzebny), a pozostałe oddają wynik na głównym wątku, tylko dla konta, które pytało, i tylko gdy prośba nie została anulowana.
 */
object PiterfyNotifyClient {
    private val json = "application/json; charset=utf-8".toMediaType()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Jedno zapytanie na wątku wołającego; zwraca wynik [parse] albo [failed] przy wyjątku sieci. */
    private fun <T> callSync(unavailable: T, failed: (Throwable) -> T, parse: (Int, String?) -> T,
                             build: (okhttp3.Request.Builder, String) -> okhttp3.Request.Builder): T {
        val identity = PiterfyLibrary.account()
        val origin = PiterfyRadarClient.origin() ?: return unavailable
        val user = Preferences.getUser() ?: ""
        val password = Preferences.getPassword() ?: ""
        return try {
            val (code, body) = PiterfyRadarClient.call(origin, identity, user, password) { builder -> build(builder, origin) }
            parse(code, body)
        } catch (e: Exception) {
            failed(e)
        }
    }

    /** Zdarzenia od [sinceSec] (zegar serwera). */
    @JvmStatic
    fun feedSync(sinceSec: Long): PiterfyNotifyModel.FeedResult = callSync(
        PiterfyNotifyModel.FeedResult.Unavailable, { PiterfyNotifyModel.FeedResult.Failed(null, it) },
        { code, body -> PiterfyNotifyModel.parseFeed(code, body) },
        { builder, origin -> builder.url(origin + PiterfyNotifyModel.feedPath(sinceSec)).get() },
    )

    @JvmStatic
    fun settingsSync(): PiterfyNotifyModel.SettingsResult = callSync(
        PiterfyNotifyModel.SettingsResult.Unavailable, { PiterfyNotifyModel.SettingsResult.Failed(null, it) },
        { code, body -> PiterfyNotifyModel.parseSettings(code, body) },
        { builder, origin -> builder.url("$origin/piterfy-api/notify/settings").get() },
    )

    @JvmStatic
    fun postSync(body: String): PiterfyNotifyModel.ActionResult = callSync(
        PiterfyNotifyModel.ActionResult.Unavailable, { PiterfyNotifyModel.ActionResult.Failed(null, it) },
        { code, _ -> PiterfyNotifyModel.parseAction(code) },
        { builder, origin -> builder.url("$origin/piterfy-api/notify/settings").post(body.toRequestBody(json)) },
    )

    private fun <T> async(request: PiterfyTranscriptClient.Request, work: () -> T, done: (T) -> Unit): PiterfyTranscriptClient.Request {
        val identity = PiterfyLibrary.account()
        io.execute {
            if (request.cancelled) return@execute
            val result = work()
            main.post { if (!request.cancelled && PiterfyLibrary.account() == identity) done(result) }
        }
        return request
    }

    /** Odczyt ustawień z serwera (przełączniki grup i listy wyciszonych). */
    @JvmStatic
    fun settings(done: (PiterfyNotifyModel.SettingsResult) -> Unit): PiterfyTranscriptClient.Request =
        async(PiterfyTranscriptClient.Request(), { settingsSync() }, done)

    @JvmStatic
    fun setGroup(group: PiterfyNotifyModel.Group, on: Boolean, done: (PiterfyNotifyModel.ActionResult) -> Unit): PiterfyTranscriptClient.Request =
        async(PiterfyTranscriptClient.Request(), { postSync(PiterfyNotifyModel.groupBody(group, on)) }, done)

    @JvmStatic
    fun mute(type: String, name: String, on: Boolean, done: (PiterfyNotifyModel.ActionResult) -> Unit): PiterfyTranscriptClient.Request =
        async(PiterfyTranscriptClient.Request(), { postSync(PiterfyNotifyModel.muteBody(type, name, on)) }, done)
}
