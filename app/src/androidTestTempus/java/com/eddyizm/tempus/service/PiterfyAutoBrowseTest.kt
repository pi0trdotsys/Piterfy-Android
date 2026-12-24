package com.eddyizm.tempus.service

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Bundle
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import androidx.media3.session.SessionToken
import androidx.media3.session.legacy.MediaBrowserCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.repository.QueueRepository
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.ui.components.PiterfySettingsLayout
import com.eddyizm.tempus.util.ConstantsAA
import com.eddyizm.tempus.util.PiterfyAutoLight
import com.eddyizm.tempus.util.Preferences
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Lekki tryb Android Auto od strony samochodu: łączymy się z usługą tak jak Auto (platformowy MediaBrowser z podpowiedziami), a serwerem jest
 * mały serwer HTTP w teście. Sprawdza to, czego testy jednostkowe nie widzą: co naprawdę przechodzi do samochodu.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PiterfyAutoBrowseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val requests = CopyOnWriteArrayList<String>()
    private lateinit var server: ServerSocket
    private lateinit var browser: MediaBrowser
    private var saved: List<String?> = emptyList()

    /** 10 minut ciszy (WAV 8 kHz, 8 bitów, mono): prawdziwy strumień, żeby odtwarzacz nie przeskakiwał dalej po błędzie. */
    private val silence: ByteArray by lazy {
        val data = 8_000 * 600
        ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16)
            putShort(1).putShort(1).putInt(8_000).putInt(8_000).putShort(1).putShort(8)
            put("data".toByteArray()).putInt(data)
        }.array().also { it.fill(0x80.toByte(), 44) }
    }

    private fun song(id: String, album: String, created: String, genre: String) =
        """{"id":"$id","title":"Tytuł $id","album":"$album","albumId":"$album","artist":"Ktoś","coverArt":"$album","duration":600,"genre":"$genre","created":"${created}T08:00:00Z"}"""

    private fun answer(method: String, query: String): String = when {
        method == "getAlbumList2" && query.contains("byGenre") -> """"albumList2":{"album":[{"id":"pod","name":"Podcast Testowy","artist":"Ktoś","coverArt":"pod"}]}"""
        method == "getAlbumList2" -> """"albumList2":{"album":[{"id":"alb","name":"Album","artist":"Ktoś","coverArt":"alb"}]}"""
        method == "getAlbum" && query.contains("id=pod") -> """"album":{"id":"pod","name":"Podcast Testowy","song":[${song("e1", "pod", "2026-01-01", "Podcast")},${song("e3", "pod", "2026-03-01", "Podcast")},${song("e2", "pod", "2026-02-01", "Podcast")}]}"""
        method == "getAlbum" && query.contains("id=mix") -> """"album":{"id":"mix","name":"Mieszany","song":[${song("e1", "pod", "2026-01-01", "Podcast")},${song("s1", "alb", "2026-01-01", "Rock")},${song("e2", "pod", "2026-02-01", "Podcast")},${song("s2", "alb", "2026-01-01", "Rock")}]}"""
        method == "getRandomSongs" -> """"randomSongs":{"song":[${song("e1", "pod", "2026-01-01", "Podcast")},${song("s1", "alb", "2026-01-01", "Rock")},${song("s2", "alb", "2026-01-01", "Rock")}]}"""
        method == "getAlbum" -> """"album":{"id":"alb","name":"Album","song":[${song("s1", "alb", "2026-01-01", "Rock")},${song("s2", "alb", "2026-01-01", "Rock")},${song("s3", "alb", "2026-01-01", "Rock")}]}"""
        method == "getStarred2" -> """"starred2":{}"""
        method == "getInternetRadioStations" -> """"internetRadioStations":{}"""
        else -> ""
    }

    private fun serve(socket: Socket) {
        socket.use { answerRequest(it) }
    }

    private fun answerRequest(it: Socket) {
        val reader = it.getInputStream().bufferedReader()
        val target = reader.readLine()?.split(" ")?.getOrNull(1) ?: return
        var from = 0
        while (true) {
            val header = reader.readLine()
            if (header.isNullOrEmpty()) break
            if (header.startsWith("Range: bytes=", ignoreCase = true)) from = header.substringAfter("=").substringBefore("-").toIntOrNull() ?: 0
        }
        requests.add(target)
        val method = target.substringBefore("?").substringAfterLast("/").removeSuffix(".view")
        val (type, body) = if (method == "getCoverArt") {
            val out = ByteArrayOutputStream()
            Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 90, out)
            "image/jpeg" to out.toByteArray()
        } else if (method == "stream") {
            "audio/wav" to silence.copyOfRange(from.coerceAtMost(silence.size), silence.size)
        } else {
            val data = answer(method, target)
            "application/json" to """{"subsonic-response":{"status":"ok","version":"1.16.1"${if (data.isEmpty()) "" else ",$data"}}}""".toByteArray()
        }
        it.getOutputStream().apply {
            val status = if (method == "stream" && from > 0) "206 Partial Content\r\nContent-Range: bytes $from-${silence.size - 1}/${silence.size}" else "200 OK"
            write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n".toByteArray())
            write(body)
            flush()
        }
    }

    @Before fun connect() {
        for (i in 0 until 100) if (App.isReady()) break else Thread.sleep(100)
        server = ServerSocket(0)
        thread(isDaemon = true) { while (!server.isClosed) runCatching { val s = server.accept(); thread(isDaemon = true) { runCatching { serve(s) } } } }
        saved = listOf(Preferences.getServer(), Preferences.getUser(), Preferences.getPassword(), Preferences.getServerId())
        Preferences.setServer("http://127.0.0.1:${server.localPort}")
        Preferences.setUser("tester")
        Preferences.setPassword("test")
        Preferences.setServerId("auto-test-${server.localPort}")
        App.getSubsonicClientInstance(true)

        val ready = CountDownLatch(1)
        val hints = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 4)
            putInt(MediaConstants.EXTRAS_KEY_MEDIA_ART_SIZE_PIXELS, 256)
        }
        instrumentation.runOnMainSync {
            browser = MediaBrowser(context, ComponentName(context, MediaService::class.java), object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() = ready.countDown()
            }, hints)
            browser.connect()
        }
        assertTrue("samochód nie połączył się z usługą", ready.await(20, TimeUnit.SECONDS))
    }

    @After fun disconnect() {
        instrumentation.runOnMainSync { browser.disconnect() }
        server.close()
        context.getSharedPreferences("piterfy_podcasts", 0).edit().remove(Preferences.getServerId()).commit()
        Preferences.setServer(saved[0]); Preferences.setUser(saved[1]); Preferences.setPassword(saved[2]); Preferences.setServerId(saved[3])
        App.getSubsonicClientInstance(true)
    }

    private fun open(id: String): List<MediaBrowser.MediaItem> {
        val done = CountDownLatch(1)
        var result: List<MediaBrowser.MediaItem>? = null
        instrumentation.runOnMainSync {
            browser.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
                override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                    result = children
                    done.countDown()
                }

                override fun onError(parentId: String) = done.countDown()
            })
        }
        assertTrue("lista $id nie przyszła", done.await(20, TimeUnit.SECONDS))
        instrumentation.runOnMainSync { browser.unsubscribe(id) }
        assertNotNull("lista $id zwróciła błąd", result)
        return result!!
    }

    private fun ids(list: List<MediaBrowser.MediaItem>) = list.map { it.mediaId }

    @Test fun rootShowsTheFourLightTabs() {
        assertEquals(PiterfyAutoLight.TABS, ids(open(browser.root)))
    }

    @Test fun startNeedsNoServer() {
        requests.clear()
        val start = ids(open(ConstantsAA.HOME_ID))
        assertTrue(start.contains(ConstantsAA.DOWNLOADED_ID))
        assertTrue("Start pytał serwer: $requests", requests.none { it.contains("getPlaylists") || it.contains("getAlbum") || it.contains("getStarred") })
    }

    @Test fun podcastsAreShowsWithEpisodesNewestFirst() {
        assertTrue(ids(open(ConstantsAA.PODCAST_ID)).containsAll(listOf(ConstantsAA.NEW_EPISODES_ID, ConstantsAA.SHOW_ID + "pod")))
        assertEquals(listOf("e3", "e2", "e1"), ids(open(ConstantsAA.SHOW_ID + "pod")))
        assertEquals(listOf("e3", "e2", "e1"), ids(open(ConstantsAA.NEW_EPISODES_ID)))
    }

    @Test fun rowsAreSmallAndCarryNoStreamAddress() {
        val row = open(ConstantsAA.ALBUM_ID + "alb").first()
        assertNull(row.description.mediaUri)
        assertFalse(row.description.extras?.containsKey("uri") == true)
        assertEquals("256", row.description.iconUri?.getQueryParameter("s"))
    }

    @Test fun coverIsAskedForAndDeliveredSmall() {
        val uri = open(ConstantsAA.ALBUM_ID + "alb").first().description.iconUri!!
        val bitmap = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
        assertTrue("okładka ${bitmap.width}x${bitmap.height}", bitmap.width <= 256 && bitmap.height <= 256)
        assertTrue(requests.any { it.contains("getCoverArt") && it.contains("size=256") })
    }

    @Test fun emptyFavouritesAreAMessageNotAnError() {
        val list = open(ConstantsAA.STARRED_TRACKS_ID)
        assertEquals(listOf(ConstantsAA.EMPTY_PLACEHOLDER_ID), ids(list))
    }

    @Test fun reopeningAListDoesNotAskTheServerAgain() {
        open(ConstantsAA.ALBUM_ID + "alb")
        requests.clear()
        open(ConstantsAA.ALBUM_ID + "alb")
        assertTrue("$requests", requests.none { it.contains("getAlbum") })
    }

    @Test fun clickedSongPlaysItsAlbumAlthoughAnotherListLoadedLater() {
        open(ConstantsAA.ALBUM_ID + "alb")
        open(ConstantsAA.SHOW_ID + "pod")
        val controller = MediaController(context, browser.sessionToken)
        instrumentation.runOnMainSync { controller.transportControls.playFromMediaId("s2", null) }
        var titles: List<String> = emptyList()
        for (i in 0 until 100) {
            titles = controller.queue.orEmpty().map { it.description.title.toString() }
            if (titles.size == 3 && controller.metadata?.description?.title?.toString() == "Tytuł s2") break
            Thread.sleep(100)
        }
        assertEquals(listOf("Tytuł s1", "Tytuł s2", "Tytuł s3"), titles)
        assertEquals("Tytuł s2", controller.metadata?.description?.title?.toString())
        // potem pierwszy utwór tej samej listy: gra on, a nie poprzednio wybrany
        instrumentation.runOnMainSync { controller.transportControls.playFromMediaId("s1", null) }
        waitFor("pierwszy utwór") { controller.metadata?.description?.title?.toString() == "Tytuł s1" }
        Thread.sleep(1_500)
        assertEquals("Tytuł s1", controller.metadata?.description?.title?.toString())
        instrumentation.runOnMainSync { controller.transportControls.stop() }
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        for (i in 0 until 100) if (check()) return else Thread.sleep(100)
        throw AssertionError("nie doczekałem się: $what")
    }

    /** Przy włączonym losowaniu gra stuknięty utwór, a nie pierwszy z losowej kolejności. */
    @Test fun tappedSongPlaysAlsoWithShuffleOn() {
        open(ConstantsAA.ALBUM_ID + "alb")
        val controller = MediaController(context, browser.sessionToken)
        fun tap(id: String) {
            instrumentation.runOnMainSync { controller.transportControls.playFromMediaId(id, null) }
            waitFor("utwór $id") { controller.queue.orEmpty().size == 3 && controller.metadata?.description?.title?.toString() == "Tytuł $id" }
            Thread.sleep(400)
            assertEquals("Tytuł $id", controller.metadata?.description?.title?.toString())
        }
        val before = Preferences.isShuffleModeEnabled()
        val phone = androidx.media3.session.MediaController.Builder(context, SessionToken(context, ComponentName(context, MediaService::class.java))).buildAsync().get(10, TimeUnit.SECONDS)
        instrumentation.runOnMainSync { phone.shuffleModeEnabled = true }
        waitFor("losowanie") { Preferences.isShuffleModeEnabled() }
        try {
            // kolejność losowa jest za każdym razem inna, więc kilka prób
            repeat(4) { listOf("s1", "s3", "s2").forEach { tap(it) } }
        } finally {
            instrumentation.runOnMainSync {
                phone.shuffleModeEnabled = before
                controller.transportControls.stop()
                phone.release()
            }
        }
    }

    /** Kolejka z muzyką i podcastami naraz odcinała telefon od Connect: z samochodu trafia do niej tylko rodzaj stukniętego utworu. */
    @Test fun carQueueNeverMixesMusicWithEpisodes() {
        assertEquals(listOf("s1", "s2"), ids(open(ConstantsAA.RANDOM_ID)).filter { it?.length == 2 })
        open(ConstantsAA.ALBUM_ID + "mix")
        val controller = MediaController(context, browser.sessionToken)
        instrumentation.runOnMainSync { controller.transportControls.playFromMediaId("s2", null) }
        waitFor("stuknięty utwór") { controller.metadata?.description?.title?.toString() == "Tytuł s2" }
        assertEquals(listOf("Tytuł s1", "Tytuł s2"), controller.queue.orEmpty().map { it.description.title.toString() })
        instrumentation.runOnMainSync { controller.transportControls.stop() }
    }

    /** Otwarty Start sam zmienia „Wznów” na to, co właśnie gra, bez ponownego łączenia i bez pauzy. */
    @Test fun startFollowsWhatIsPlaying() {
        val titles = AtomicReference<List<String>>(emptyList())
        instrumentation.runOnMainSync {
            browser.subscribe(ConstantsAA.HOME_ID, object : MediaBrowser.SubscriptionCallback() {
                override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) =
                    titles.set(children.map { it.description.title.toString() })
            })
        }
        try {
            checkStartFollows(titles)
        } finally {
            instrumentation.runOnMainSync { browser.unsubscribe(ConstantsAA.HOME_ID) }
        }
    }

    /** To samo dla przeglądarki z biblioteki zgodności: zapisuje się na zmiany inną drogą niż systemowa. */
    @Test fun startFollowsWhatIsPlayingForCompatBrowsers() {
        val titles = AtomicReference<List<String>>(emptyList())
        val ready = CountDownLatch(1)
        lateinit var compat: MediaBrowserCompat
        instrumentation.runOnMainSync {
            compat = MediaBrowserCompat(context, ComponentName(context, MediaService::class.java), object : MediaBrowserCompat.ConnectionCallback() {
                override fun onConnected() = ready.countDown()
            }, null)
            compat.connect()
        }
        try {
            assertTrue("brak połączenia", ready.await(20, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                compat.subscribe(ConstantsAA.HOME_ID, Bundle(), object : MediaBrowserCompat.SubscriptionCallback() {
                    override fun onChildrenLoaded(parentId: String?, children: List<MediaBrowserCompat.MediaItem>?, options: Bundle?) =
                        titles.set(children.orEmpty().map { it.description.title.toString() })
                })
            }
            checkStartFollows(titles)
        } finally {
            instrumentation.runOnMainSync { compat.disconnect() }
        }
    }

    private fun checkStartFollows(titles: AtomicReference<List<String>>) {
        waitFor("Start") { titles.get().isNotEmpty() }
        open(ConstantsAA.ALBUM_ID + "alb")
        open(ConstantsAA.SHOW_ID + "pod")
        val controller = MediaController(context, browser.sessionToken)
        try {
            listOf("s3", "s1", "e1").forEach { id ->
                instrumentation.runOnMainSync { controller.transportControls.playFromMediaId(id, null) }
                waitFor("„Wznów” dla $id, jest ${titles.get().firstOrNull()}") { titles.get().firstOrNull()?.contains("Tytuł $id") == true }
            }
        } finally {
            instrumentation.runOnMainSync { controller.transportControls.stop() }
        }
    }

    @Test fun lastPlayedEpisodeIsOnStartOnlyOnce() {
        open(ConstantsAA.SHOW_ID + "pod")
        val controller = MediaController(context, browser.sessionToken)
        instrumentation.runOnMainSync { controller.transportControls.playFromMediaId("e1", null) }
        waitFor("odcinek w ostatniej kolejce") {
            controller.metadata?.description?.title?.toString() == "Tytuł e1" && runCatching { QueueRepository().lastPlayedMedia?.id }.getOrNull() == "e1"
        }
        instrumentation.runOnMainSync { controller.transportControls.stop() }
        Preferences.saveResumePoint("e1", 300_000L, "Tytuł e1", "pod", "Ktoś", "pod", "pod", "podcast", 600_000L)
        try {
            val start = ids(open(ConstantsAA.CONTINUE_ID))
            assertTrue("$start", start.contains(ConstantsAA.RESUME_QUEUE_SOURCE) && !start.contains("e1"))
        } finally {
            Preferences.clearResumePoint("e1")
        }
    }

    @Test fun interruptedEpisodeShowsProgressAndStartsWhereItStopped() {
        Preferences.saveResumePoint("e2", 300_000L, "Tytuł e2", "pod", "Ktoś", "pod", "pod", "podcast", 600_000L)
        try {
            val row = open(ConstantsAA.SHOW_ID + "pod").first { it.mediaId == "e2" }
            assertEquals(0.5, row.description.extras!!.getDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE), 0.01)

            val controller = MediaController(context, browser.sessionToken)
            instrumentation.runOnMainSync { controller.transportControls.playFromMediaId("e2", null) }
            waitFor("odcinek od połowy") {
                controller.metadata?.description?.title?.toString() == "Tytuł e2" && (controller.playbackState?.position ?: 0L) >= 300_000L
            }
            // dalsze odcinki z listy grają po nim
            assertEquals(listOf("Tytuł e2", "Tytuł e1"), controller.queue.orEmpty().map { it.description.title.toString() })
            instrumentation.runOnMainSync { controller.transportControls.stop() }
        } finally {
            Preferences.clearResumePoint("e2")
        }
    }

    /** Przełącznik lekkiego trybu wyłącza ręczny wybór zakładek, a przebudowa ekranu ustawień nie gubi tej zależności. */
    @Test fun lightModeSwitchLocksTheManualTabs() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val fragment = AutoSettings()
            scenario.onActivity { it.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow() }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                val light = fragment.findPreference<SwitchPreference>("androidauto_light_mode")!!
                val tab = fragment.findPreference<Preference>("androidauto_first_tab")!!
                val tiles = fragment.findPreference<Preference>("androidauto_album_view")!!
                assertTrue(light.isChecked)
                assertFalse(tab.isEnabled || tiles.isEnabled)
                light.isChecked = false
                assertTrue(tab.isEnabled && tiles.isEnabled)
                assertFalse(Preferences.isAndroidAutoLightMode())
                light.isChecked = true
                assertFalse(tab.isEnabled || tiles.isEnabled)
            }
        }
    }

    class AutoSettings : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.global_preferences, rootKey)
            PiterfySettingsLayout.regroup(preferenceScreen)
            PiterfySettingsLayout.applySummaries(preferenceScreen)
        }
    }
}
