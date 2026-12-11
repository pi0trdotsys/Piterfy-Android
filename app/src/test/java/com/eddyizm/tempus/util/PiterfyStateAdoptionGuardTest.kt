package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik wspólnych stanów: pusty, ładowanie i błąd ekranu z listą mają jeden wygląd ([com.eddyizm.tempus.ui.components.PiterfyStateView]),
 * a jedna belka mówi o połączeniu. Test czyta układy i źródła:
 *  - nowy układ nie może wprowadzać własnego tekstu „pusto” (napis o nazwie z `empty` albo `no_results` w `android:text`), chyba że jest
 *    na liście wyjątków poniżej (zapadka: lista nie powinna rosnąć, a przy migracji wpis się usuwa);
 *  - belka połączenia używa tych samych napisów co stany i pasek błędów, a nie własnych.
 */
class PiterfyStateAdoptionGuardTest {
    private fun res(): File =
        listOf("src/main/res", "app/src/main/res").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak katalogu res")

    private fun source(path: String): String =
        listOf("src/main/java/$path", "app/src/main/java/$path").map { File(it) }.firstOrNull { it.exists() }?.readText(Charsets.UTF_8)
            ?: error("brak pliku: $path")

    /**
     * Wyjątki, każdy z powodem. Dodanie wpisu wymaga uzasadnienia w recenzji; docelowo lista maleje.
     *  - fragment_login: ekran logowania nie jest listą („nie dodano serwera” to krok formularza, a nie pusta lista);
     *  - fragment_playlist_page: napis jest tylko kotwicą dla `PiterfyStateView.twin` (widok jest zawsze chowany, tekst nie jest pokazywany).
     */
    private val allowed = setOf(
        "layout/fragment_login.xml:login_empty",
        "layout/fragment_playlist_page.xml:playlist_page_empty",
        "layout-land/fragment_playlist_page.xml:playlist_page_empty",
    )

    private val emptyText = Regex("""android:text="@string/([a-z0-9_]*(?:empty|no_results)[a-z0-9_]*)"""")

    private fun offenders(): List<String> {
        val found = mutableListOf<String>()
        res().listFiles { f -> f.isDirectory && f.name.startsWith("layout") }!!.sortedBy { it.name }.forEach { dir ->
            dir.listFiles { f -> f.extension == "xml" }!!.sortedBy { it.name }.forEach { file ->
                emptyText.findAll(file.readText(Charsets.UTF_8)).forEach { found += "${dir.name}/${file.name}:${it.groupValues[1]}" }
            }
        }
        return found
    }

    @Test fun layoutsDoNotBringTheirOwnEmptyTexts() {
        val extra = offenders().filter { it !in allowed }
        assertEquals("własne teksty „pusto” w układach (użyj PiterfyStateView i ekranu w PiterfyStatePlan.Screen): $extra", emptyList<String>(), extra)
    }

    @Test fun theAllowListHasNoStaleEntries() {
        val present = offenders().toSet()
        val stale = allowed.filter { it !in present }
        assertTrue("wpisy wyjątków bez pokrycia w układach (usuń je): $stale", stale.isEmpty())
    }

    @Test fun migratedScreensKeepNoDeadEmptyViews() {
        // kontener pustego stanu wypełnia kod (replaceIn), więc w XML nie zostają po nim dzieci
        for (name in listOf("fragment_home_tab_podcast", "fragment_home_tab_radio", "fragment_download", "popup_radio_search", "dialog_playlist_chooser")) {
            val text = File(res(), "layout/$name.xml").readText(Charsets.UTF_8)
            assertFalse("$name ma jeszcze ImageView ilustracji pustego stanu", text.contains("ui_empty_"))
            assertFalse("$name ma jeszcze przycisk ukrywania sekcji w XML", text.contains("hide_section_button"))
        }
    }

    @Test fun theConnectionBannerSpeaksWithTheSameWordsAsTheStatesAndTheErrorBar() {
        val banner = source("com/eddyizm/tempus/ui/components/PiterfyConnectionBanner.kt")
        assertTrue(banner.contains("R.string.piterfy_err_offline_title"))
        assertTrue(banner.contains("R.string.piterfy_err_unreachable_title"))
        assertTrue(banner.contains("R.string.piterfy_err_action_retry"))
        for (own in listOf("piterfy_conn_offline", "piterfy_conn_server_down", "piterfy_conn_retry")) {
            assertFalse("belka nie ma własnego napisu $own", banner.contains(own))
        }
    }

    @Test fun errorBusDefersToTheBannerThroughOnePureRule() {
        val bus = source("com/eddyizm/tempus/util/PiterfyErrorBus.kt")
        assertTrue(bus.contains("PiterfyConnectionPlan.coveredByBanner"))
    }
}
