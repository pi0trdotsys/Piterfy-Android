package eu.prosinski.piterfy.wear.remote

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Bez tych połączeń zegarek przestaje być urządzeniem Connect, a żaden test jednostkowy tego nie zauważy. */
class ConnectWiringGuardTest {
    private fun src(path: String) = sequenceOf(
        File("src/main/java/eu/prosinski/piterfy/wear/$path"), File("wear/src/main/java/eu/prosinski/piterfy/wear/$path"),
    ).first { it.exists() }.readText()

    @Test fun `polaczenie startuje z aplikacja i wie, czy jest na ekranie`() {
        assertTrue(src("WearApp.kt").contains("graph.hub.start()"))
        val activity = src("MainActivity.kt")
        assertTrue(activity.contains("graph.hub.visible = true"))
        assertTrue(activity.contains("graph.hub.visible = false"))
    }

    @Test fun `wybor muzyki sprawdza, czy gra inne urzadzenie`() {
        assertTrue(src("ui/Playback.kt").contains("g.hub.playElsewhere(entries, index, shuffle)"))
    }

    @Test fun `ekrany pokazuja odtwarzanie z innych urzadzen`() {
        assertTrue(src("ui/HomeScreen.kt").contains("hub.ui.collectAsState()"))
        assertTrue(src("ui/RemoteScreen.kt").contains("R.string.remote_play_here"))
    }
}
