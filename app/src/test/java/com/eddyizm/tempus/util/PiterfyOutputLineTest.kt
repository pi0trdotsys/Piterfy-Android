package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyOutputLine.Device
import com.eddyizm.tempus.util.PiterfyOutputLine.Line
import com.eddyizm.tempus.util.PiterfyOutputLine.Remote
import com.eddyizm.tempus.util.PiterfyOutputLine.State
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyOutputLineTest {
    private val phone = "Ten telefon"
    private fun plan(moving: Remote? = null, remote: Remote? = null, cast: String? = null, local: String = phone) =
        PiterfyOutputLine.plan(moving, remote, cast, local, phone)

    @Test fun thePhoneItselfIsNamedAndNeverEmpty() {
        assertEquals(Line(State.LOCAL, Device.PHONE, phone), plan())
        assertEquals("brak informacji o wyjściu też daje nazwę", Line(State.LOCAL, Device.PHONE, phone), plan(local = ""))
        assertFalse(plan().elsewhere)
    }

    @Test fun headphonesAreShownByTheirNameWithoutTheBluetoothPrefix() {
        assertEquals(Line(State.LOCAL, Device.HEADPHONES, "WH-1000XM4"), plan(local = "Bluetooth · WH-1000XM4"))
        assertEquals(Line(State.LOCAL, Device.HEADPHONES, "Słuchawki"), plan(local = "Słuchawki"))
    }

    @Test fun anotherDeviceWinsOverCastAndLocalOutput() {
        val line = plan(remote = Remote("Komputer", "web", playing = true, connected = true), cast = "Nest", local = "Bluetooth · X")
        assertEquals(Line(State.REMOTE_PLAYING, Device.COMPUTER, "Komputer"), line)
        assertTrue(line.elsewhere)
        assertEquals(State.REMOTE_PAUSED, plan(remote = Remote("Zegarek", "wear", playing = false, connected = true)).state)
        assertEquals("utrata połączenia nie udaje odtwarzania", State.CONNECTING, plan(remote = Remote("Zegarek", "wear", playing = true, connected = false)).state)
    }

    @Test fun movingIsShownFirst() {
        assertEquals(Line(State.MOVING, Device.WATCH, "Zegarek"),
            plan(moving = Remote("Zegarek", "wear", true, true), remote = Remote("Komputer", "web", true, true)))
    }

    @Test fun castIsASpeaker() = assertEquals(Line(State.CAST, Device.SPEAKER, "Nest"), plan(cast = "Nest"))

    // ── strażnik: napis jest w obu odtwarzaczach, z jednego źródła, i nic go nie chowa ──

    private fun src(path: String) = sequenceOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }.readText()

    @Test fun bothPlayersUseTheSharedLineAndItIsAlwaysVisible() {
        val mini = src("java/com/eddyizm/tempus/ui/fragment/PlayerBottomSheetFragment.java")
        val full = src("java/com/eddyizm/tempus/ui/fragment/PlayerControllerFragment.java")
        assertTrue(mini.contains("PiterfyOutputUi.bind(bind.playerHeaderLayout.playerHeaderOutputLabel"))
        assertTrue(full.contains("PiterfyOutputUi.text("))
        assertFalse("napis ma być stały", mini.contains("playerHeaderOutputLabel.setVisibility"))
        val label = src("res/layout/player_header_bottom_sheet.xml").substringAfter("player_header_output_label\"\n").substringBefore("/>")
        assertFalse(label.contains("android:visibility"))
    }

    @Test fun inPortraitTheFullPlayerShowsItAtTheVeryBottom() {
        val xml = src("res/layout/inner_fragment_player_controller.xml")
        assertTrue(xml.indexOf("player_output_row") > xml.indexOf("now_playing_media_controller_view"))
    }

    @Test fun inLandscapeItSitsOnTheCardUnderTheCoverSoNoScrollingIsNeeded() {
        val card = src("res/layout-land/inner_fragment_player_controller.xml").substringAfter("<FrameLayout").substringBefore("</FrameLayout>")
        assertTrue(card.contains("now_playing_media_controller_view") && card.contains("player_output_row"))
        for (dir in listOf("layout-land", "layout-sw600dp-land")) {
            val cover = src("res/$dir/inner_fragment_player_controller_layout.xml").substringAfter("player_media_cover_view_pager").substringBefore("/>")
            assertTrue("$dir: okładka zostawia miejsce na napis", cover.contains("android:layout_marginBottom=\"@dimen/piterfy_touch_min\""))
        }
    }

    @Test fun queueHasNoFloatingButtons() {
        assertFalse(src("res/layout/inner_fragment_player_queue.xml").contains("FloatingActionButton"))
        val menu = src("res/menu/piterfy_queue_menu.xml")
        assertTrue("czyszczenie jest ostatnie", menu.lastIndexOf("<item") == menu.indexOf("<item android:id=\"@+id/queue_menu_clear"))
    }
}
