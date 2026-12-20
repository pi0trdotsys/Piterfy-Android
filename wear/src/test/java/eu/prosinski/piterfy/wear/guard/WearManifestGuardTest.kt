package eu.prosinski.piterfy.wear.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pilnuje wymagań Wear OS i usług, od których zależy tarcza (media, pobieranie, kafelek, komplikacja). */
class WearManifestGuardTest {
    private val manifest = Project.wearFile("src/main/AndroidManifest.xml").readText()

    @Test fun `aplikacja jest zegarkiem i dziala samodzielnie`() {
        assertTrue(manifest.contains("""android:name="android.hardware.type.watch""""))
        assertTrue(Regex("""com\.google\.android\.wearable\.standalone"\s+android:value="true"""").containsMatchIn(manifest))
    }

    @Test fun `usluga odtwarzania jest sesja multimedialna typu mediaPlayback`() {
        val service = Regex("""<service[^>]*PlaybackService[^>]*>.*?</service>""", RegexOption.DOT_MATCHES_ALL).find(manifest)!!.value
        assertTrue(service.contains("""android:foregroundServiceType="mediaPlayback""""))
        assertTrue(service.contains("androidx.media3.session.MediaSessionService"))
        assertTrue(manifest.contains("FOREGROUND_SERVICE_MEDIA_PLAYBACK"))
    }

    @Test fun `usluga pobierania jest pierwszoplanowa typu dataSync`() {
        val service = Regex("""<service[^>]*PiterfyDownloadService[^>]*>.*?</service>""", RegexOption.DOT_MATCHES_ALL).find(manifest)!!.value
        assertTrue(service.contains("""android:foregroundServiceType="dataSync""""))
        assertTrue(manifest.contains("FOREGROUND_SERVICE_DATA_SYNC"))
    }

    @Test fun `kafelek jest zarejestrowany z uprawnieniem systemowym i podgladem`() {
        val tile = Regex("""<service[^>]*NowPlayingTileService[^>]*>.*?</service>""", RegexOption.DOT_MATCHES_ALL).find(manifest)!!.value
        assertTrue(tile.contains("com.google.android.wearable.permission.BIND_TILE_PROVIDER"))
        assertTrue(tile.contains("androidx.wear.tiles.action.BIND_TILE_PROVIDER"))
        assertTrue(tile.contains("androidx.wear.tiles.PREVIEW"))
    }

    @Test fun `komplikacja obsluguje trzy typy danych`() {
        val c = Regex("""<service[^>]*NowPlayingComplicationService[^>]*>.*?</service>""", RegexOption.DOT_MATCHES_ALL).find(manifest)!!.value
        assertTrue(c.contains("com.google.android.wearable.permission.BIND_COMPLICATION_PROVIDER"))
        assertTrue(c.contains("SHORT_TEXT,LONG_TEXT,RANGED_VALUE"))
        assertTrue(c.contains("ACTION_COMPLICATION_UPDATE_REQUEST"))
    }

    @Test fun `tylko jedna aktywnosc startowa i jest eksportowana`() {
        assertEquals(1, Regex("android.intent.category.LAUNCHER").findAll(manifest).count())
        assertTrue(Regex("""<activity[^>]*MainActivity[^>]*android:exported="true"""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(manifest))
    }

    @Test fun `serwisy bez intent-filter nie sa eksportowane`() {
        val download = Regex("""<service[^>]*PiterfyDownloadService[^>]*>""").find(manifest)!!.value
        assertTrue(download.contains("""android:exported="false""""))
    }

    @Test fun `nie prosimy o zbedne uprawnienia`() {
        val forbidden = listOf("READ_CONTACTS", "ACCESS_FINE_LOCATION", "RECORD_AUDIO", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "CAMERA", "SYSTEM_ALERT_WINDOW")
        forbidden.forEach { assertTrue("Niedozwolone uprawnienie $it", !manifest.contains(it)) }
    }
}
