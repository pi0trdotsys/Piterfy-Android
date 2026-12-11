package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik jednego menu akcji (docs/ui-actions.md): nowe ekrany nie budują własnych menu elementów z gołych `menu.add(...)`,
 * każdy arkusz akcji układa wiersze przez [PiterfyActionMenuUi.applySheet], a lista, w której menu otwiera się tylko długim
 * przytrzymaniem, ma też czynność dla czytników ekranu. Wyjątki są jawne i opisane: to nie są menu elementów muzyki i podcastów.
 */
class PiterfyActionMenuGuardTest {
    private fun javaRoot(): File =
        listOf("src/main/java", "app/src/main/java").map { File(it) }.firstOrNull { it.isDirectory } ?: error("brak src/main/java")

    private fun sources(): List<File> = javaRoot().walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()

    @Test fun rawMenuAddCallsOnlyInTheDocumentedExceptions() {
        val pattern = Regex("""(\.menu|getMenu\(\)|\bmenu)\.add\(""")
        // wyjątki: przycisk „Podcast” w odtwarzaczu (dodatkowe pozycje: posłuchaj później, reklamy) i wybór biblioteki w pasku narzędzi
        val allowed = mapOf("PiterfyPodcastControls.kt" to 4, "ToolbarFragment.java" to 2)
        val found = sources().filter { it.name != "PiterfyActionMenuUi.kt" }
            .map { it.name to pattern.findAll(it.readText(Charsets.UTF_8)).count() }.filter { it.second > 0 }.toMap()
        for ((file, count) in found) {
            val limit = allowed[file] ?: 0
            assertTrue("$file ma $count ręcznych `menu.add(` (limit $limit). Użyj PiterfyActionMenu + PiterfyActionMenuUi.populate (docs/ui-actions.md).", count <= limit)
        }
    }

    @Test fun everyActionSheetArrangesItsRowsThroughTheSharedBuilder() {
        val dir = File(javaRoot(), "com/eddyizm/tempus/ui/fragment/bottomsheetdialog")
        val sheets = dir.listFiles { f -> f.extension == "java" }!!.filter { it.name != "ShareBottomSheetDialog.java" }
        assertTrue("nie znaleziono arkuszy akcji", sheets.size >= 8)
        for (sheet in sheets) {
            assertTrue("${sheet.name} nie woła PiterfyActionMenuUi.applySheet", sheet.readText(Charsets.UTF_8).contains("PiterfyActionMenuUi.applySheet("))
        }
    }

    @Test fun longPressListsHaveAMoreButtonOrAScreenReaderAction() {
        val moreButton = Regex("""ore[A-Za-z]*\.setOnClickListener|MoreButton|shareButton\.setOnClickListener|piterfyEpMore""")
        val offenders = File(javaRoot(), "com/eddyizm/tempus/ui/adapter").walkTopDown().filter { it.isFile }
            .filter { it.readText(Charsets.UTF_8).contains("itemView.setOnLongClickListener") }
            .filter { val text = it.readText(Charsets.UTF_8); !text.contains("exposeLongPress") && !moreButton.containsMatchIn(text) }
            .map { it.name }.toList()
        assertEquals("listy tylko z długim przytrzymaniem bez przycisku „więcej” i bez PiterfyActionMenuUi.exposeLongPress(itemView): $offenders", emptyList<String>(), offenders)
    }
}
