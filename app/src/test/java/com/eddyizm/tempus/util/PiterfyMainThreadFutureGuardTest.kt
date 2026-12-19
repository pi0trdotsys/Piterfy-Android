package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Adaptery nie blokują wątku głównego na `mediaBrowserListenableFuture.get()`: albo to robi gotowy już wynik (isDone), albo wołanie siedzi w `addListener`. */
class PiterfyMainThreadFutureGuardTest {
    private fun adapters(): List<File> {
        val dir = listOf(File("src/main/java/com/eddyizm/tempus/ui/adapter"), File("app/src/main/java/com/eddyizm/tempus/ui/adapter")).first { it.exists() }
        return dir.listFiles { f -> f.extension == "java" }!!.sortedBy { it.name }
    }

    private fun blocking(lines: List<String>): List<Int> = lines.indices.filter { i ->
        lines[i].contains("mediaBrowserListenableFuture.get()") &&
            lines.subList(maxOf(0, i - 8), i + 1).none { it.contains("isDone()") || it.contains("addListener(") }
    }

    @Test fun adaptersNeverBlockOnAnUnfinishedBrowserFuture() {
        val offenders = adapters().flatMap { f -> blocking(f.readLines()).map { "${f.name}:${it + 1}" } }
        assertEquals("blokujące get() na wątku głównym: $offenders", emptyList<String>(), offenders)
    }

    @Test fun detectorFlagsABareGetAndAcceptsTheGuardedForms() {
        assertEquals(listOf(1), blocking(listOf("a();", "var b = mediaBrowserListenableFuture.get();")))
        assertEquals(emptyList<Int>(), blocking(listOf("if (!mediaBrowserListenableFuture.isDone()) return;", "var b = mediaBrowserListenableFuture.get();")))
        assertEquals(emptyList<Int>(), blocking(listOf("mediaBrowserListenableFuture.addListener(() -> {", "  var b = mediaBrowserListenableFuture.get();")))
    }

    @Test fun theCurrentSongToggleFallsBackToANormalTapWhenTheBrowserIsNotReady() {
        val dir = listOf(File("src/main/java/com/eddyizm/tempus/ui/adapter"), File("app/src/main/java/com/eddyizm/tempus/ui/adapter")).first { it.exists() }
        val source = File(dir, "SongHorizontalAdapter.java").readText(Charsets.UTF_8)
        val toggle = source.substringAfter("Tapping on currently playing song").substringBefore("click.onMediaClick(bundle);\n            }\n        }")
        assertEquals(true, toggle.indexOf("isDone()") in 0 until toggle.indexOf("mediaBrowserListenableFuture.get()"))
        assertEquals(true, toggle.contains("click.onMediaClick(bundle)"))
    }
}
