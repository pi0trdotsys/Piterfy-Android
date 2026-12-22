package eu.prosinski.piterfy.wear

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.material3.AppScaffold
import eu.prosinski.piterfy.wear.ui.FeedbackHost
import eu.prosinski.piterfy.wear.ui.LocalAmbient
import eu.prosinski.piterfy.wear.ui.PiterfyNavHost
import eu.prosinski.piterfy.wear.ui.PiterfyTheme

class MainActivity : ComponentActivity() {
    private val ambient = mutableStateOf(false)
    private val ambientTick = mutableIntStateOf(0)
    private val openNowPlaying = mutableIntStateOf(0)

    private val ambientCallback = object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) { ambient.value = true; graph.hub.visible = false }
        override fun onExitAmbient() { ambient.value = false; graph.hub.visible = true }
        override fun onUpdateAmbient() { ambientTick.intValue++ }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(AmbientLifecycleObserver(this, ambientCallback))
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false)) openNowPlaying.intValue++
        requestNotificationPermission()
        debugSignIn(intent)
        setContent {
            PiterfyTheme {
                AppScaffold {
                    FeedbackHost {
                        CompositionLocalProvider(LocalAmbient provides ambient.value) {
                            // ambientTick odczytany tu wymusza przerysowanie co minutę w trybie ambient
                            ambientTick.intValue
                            PiterfyNavHost(openNowPlaying = openNowPlaying.intValue)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        graph.hub.visible = true
    }

    override fun onPause() {
        graph.hub.visible = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false)) openNowPlaying.intValue++
        debugSignIn(intent)
    }

    /**
     * Tylko kompilacje debug: logowanie z extras (`adb shell am start ... --es debug_server ... --es debug_user ... --es debug_password ...`),
     * bo emulator nie przekazuje tekstu z klawiatury systemowego ekranu RemoteInput. W wydaniu `BuildConfig.DEBUG` jest stałą false.
     */
    private fun debugSignIn(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        // debug_update: plik w files/update/ wgrany przez `adb shell run-as`; sprawdzany tym samym kodem co z telefonu
        if (intent.getBooleanExtra("debug_update", false)) { graph.updater.accept(); return }
        // debug_offer: to samo co wiadomość z telefonu (JSON), przez ten sam kod odbioru
        intent.getStringExtra("debug_offer")?.let { graph.receiveOffer(it.toByteArray(Charsets.UTF_8)); return }
        val server = intent.getStringExtra("debug_server") ?: return
        val user = intent.getStringExtra("debug_user").orEmpty()
        val password = intent.getStringExtra("debug_password").orEmpty()
        lifecycleScope.launch { runCatching { graph.signIn(server, user, password) } }
    }

    /** Powiadomienie odtwarzacza wymaga zgody od Wear OS 4 (API 33). Bez niej muzyka gra, ale bez sterowania z powiadomienia. */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object { const val EXTRA_OPEN_NOW_PLAYING = "eu.prosinski.piterfy.wear.OPEN_NOW_PLAYING" }
}
