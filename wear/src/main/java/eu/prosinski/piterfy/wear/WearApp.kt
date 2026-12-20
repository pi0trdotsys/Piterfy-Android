package eu.prosinski.piterfy.wear

import android.app.Application
import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import eu.prosinski.piterfy.wear.data.Account
import eu.prosinski.piterfy.wear.data.AccountStore
import eu.prosinski.piterfy.wear.data.EncryptedAccountStore
import eu.prosinski.piterfy.wear.data.ListenLaterStore
import eu.prosinski.piterfy.wear.data.PiterfyServer
import eu.prosinski.piterfy.wear.data.PodcastProgressClient
import eu.prosinski.piterfy.wear.data.Salt
import eu.prosinski.piterfy.wear.data.SubsonicApi
import eu.prosinski.piterfy.wear.data.WearSettings
import eu.prosinski.piterfy.wear.download.DownloadCenter
import eu.prosinski.piterfy.wear.playback.NowPlayingStore
import eu.prosinski.piterfy.wear.playback.PlayerConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class WearApp : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
    }
}

val Context.graph: Graph get() = (applicationContext as WearApp).graph

/** Ręcznie składane zależności zegarka (jeden proces, jeden użytkownik); ekrany i usługi biorą je stąd. */
@androidx.annotation.OptIn(UnstableApi::class)
class Graph(private val app: Application) {
    val settings = WearSettings(app.getSharedPreferences("piterfy_wear_settings", Context.MODE_PRIVATE))
    val listenLater = ListenLaterStore(app.getSharedPreferences("piterfy_wear_listen_later", Context.MODE_PRIVATE))
    val nowPlayingStore = NowPlayingStore(app.getSharedPreferences("piterfy_wear_now_playing", Context.MODE_PRIVATE))
    val accountStore: AccountStore by lazy { EncryptedAccountStore(app) }

    private val accountState = MutableStateFlow<Account?>(null)
    val account: StateFlow<Account?> get() = accountState

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(true).build()

    val library = SubsonicApi({ accountState.value }, http)
    val piterfy = PiterfyServer({ accountState.value }, http)
    val progress = PodcastProgressClient(piterfy)
    val connect = eu.prosinski.piterfy.wear.remote.ConnectClient(piterfy, settings.deviceId)

    val databaseProvider: DatabaseProvider by lazy { StandaloneDatabaseProvider(app) }

    /** Pliki pobrane na zegarek (nigdy nie są usuwane automatycznie). */
    val downloadCache: Cache by lazy {
        SimpleCache(File(app.filesDir, "downloads"), NoOpCacheEvictor(), databaseProvider)
    }

    /** Pamięć podręczna strumieni (do 64 MB, usuwana najstarsze-najpierw). */
    private val streamCache: Cache by lazy {
        SimpleCache(File(app.cacheDir, "stream"), LeastRecentlyUsedCacheEvictor(64L * 1024 * 1024), databaseProvider)
    }

    private val upstream: DataSource.Factory = OkHttpDataSource.Factory(http)

    /** Najpierw pobrane pliki, potem pamięć podręczna strumieni, na końcu sieć. */
    val playbackDataSource: DataSource.Factory by lazy {
        val streaming = CacheDataSource.Factory().setCache(streamCache).setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        CacheDataSource.Factory().setCache(downloadCache).setUpstreamDataSourceFactory(streaming)
            .setCacheWriteDataSinkFactory(null).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    val downloads: DownloadCenter by lazy { DownloadCenter(app, this) }
    val player = PlayerConnection(app)

    init { accountState.value = accountStore.load() }

    /** Sprawdza dane (ping) i dopiero wtedy zapisuje konto. Rzuca wyjątek z kodem Subsonic przy błędzie. */
    suspend fun signIn(serverUrl: String, user: String, password: String) {
        val account = Account(serverUrl, user.trim(), password, Salt.random())
        val candidate = SubsonicApi({ account }, http)
        candidate.ping()
        accountStore.save(account)
        accountState.value = account
    }

    fun signOut() {
        accountStore.clear()
        accountState.value = null
    }
}
