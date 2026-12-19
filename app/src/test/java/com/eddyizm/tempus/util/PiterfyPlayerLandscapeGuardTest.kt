package com.eddyizm.tempus.util

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Pełny odtwarzacz w poziomie. Telefon ma tam ~400dp wysokości; dodatki Piterfy (tryb, wyjście dźwięku, jakość źródła, BPM,
 * „Podobne do…”) zabierały karcie sterowania ponad 160dp, więc przyciski nakładały się na siebie i były ucinane (zrzut z wydania .64).
 * Wariant poziomy ma kartę o stałej wysokości jako pierwszą i dodatki pod nią w przewijanym układzie.
 */
class PiterfyPlayerLandscapeGuardTest {
    private fun res(path: String): File = listOf(File("src/main/res/$path"), File("app/src/main/res/$path")).first { it.exists() }

    private fun parse(path: String): Document =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(res(path))

    private fun ids(doc: Document): Set<String> {
        val all = doc.getElementsByTagName("*")
        return (0 until all.length).mapNotNull { (all.item(it) as Element).getAttribute("android:id").takeIf { id -> id.startsWith("@+id/") } }.toSet()
    }

    private fun element(doc: Document, id: String): Element {
        val all = doc.getElementsByTagName("*")
        return (0 until all.length).map { all.item(it) as Element }.first { it.getAttribute("android:id") == "@+id/$id" }
    }

    private fun dimenDp(path: String, name: String): Int {
        val match = Regex("""<dimen name="$name">(\d+)dp</dimen>""").find(res(path).readText(Charsets.UTF_8)) ?: error("brak $name w $path")
        return match.groupValues[1].toInt()
    }

    private val portrait = "layout/inner_fragment_player_controller.xml"
    private val landscape = "layout-land/inner_fragment_player_controller.xml"

    @Test fun landscapeVariantKeepsEveryIdOfThePortraitLayout() {
        // jedna klasa powiązań dla obu układów: brakujący id staje się nullem i wywala NPE przy pierwszym użyciu
        val missing = ids(parse(portrait)) - ids(parse(landscape))
        assertEquals("id z układu pionowego, których brakuje w poziomym", emptySet<String>(), missing)
    }

    @Test fun landscapeRootScrollsSoTheExtrasAreReachable() {
        val root = parse(landscape).documentElement
        assertEquals("androidx.core.widget.NestedScrollView", root.tagName)
    }

    @Test fun controlsCardComesFirstAndHasAFixedHeightFromTheDimen() {
        val doc = parse(landscape)
        val card = element(doc, "now_playing_media_controller_view")
        assertEquals("@dimen/piterfy_player_land_card_height", card.getAttribute("android:layout_height"))
        val quality = element(doc, "piterfy_source_quality")
        val text = res(landscape).readText(Charsets.UTF_8)
        assertTrue("karta sterowania ma być przed dodatkami", text.indexOf("now_playing_media_controller_view") < text.indexOf("piterfy_source_quality"))
        assertTrue("dodatki są w osobnym kontenerze pod kartą", quality.parentNode !== card.parentNode)
    }

    @Test fun anchorOfTheDjBadgeAndWhyRowSitsInAVerticalLinearLayoutInEveryVariant() {
        // PiterfyDjBadge.install i PiterfyWhyRow.install dokładają widoki pod kotwicą tylko w pionowym LinearLayoucie; inaczej cicho nic nie pokażą
        for (path in listOf(portrait, landscape, "layout-land-television/inner_fragment_player_controller.xml")) {
            val parent = element(parse(path), "piterfy_source_quality").parentNode as Element
            assertEquals("$path: rodzic kotwicy", "LinearLayout", parent.tagName)
            assertEquals("$path: orientacja rodzica kotwicy", "vertical", parent.getAttribute("android:orientation"))
        }
    }

    @Test fun cardHeightFitsAPhoneInLandscapeAndGrowsOnTablets() {
        val phone = dimenDp("values/piterfy_spacing.xml", "piterfy_player_land_card_height")
        val tablet = dimenDp("values-sw600dp/piterfy_player.xml", "piterfy_player_land_card_height")
        assertTrue("karta ($phone dp) ma się zmieścić w ~400dp wysokości telefonu w poziomie", phone in 340..396)
        assertTrue("na tablecie karta ($tablet dp) ma być wyższa niż na telefonie ($phone dp)", tablet > phone)
    }

    @Test fun landscapeControllerLayoutDoesNotWasteVerticalSpace() {
        val xml = res("layout-land/inner_fragment_player_controller_layout.xml").readText(Charsets.UTF_8)
        assertTrue("przycisk informacji o strumieniu: wysokość z tokenu dotyku, nie 50sdp (~62dp)", !xml.contains("android:layout_height=\"@dimen/_50sdp\""))
        assertTrue("odstęp nad przyciskiem odtwarzania z tokenu, nie 36dp", !Regex("""layout_marginTop="36dp"""").containsMatchIn(xml))
    }
}
