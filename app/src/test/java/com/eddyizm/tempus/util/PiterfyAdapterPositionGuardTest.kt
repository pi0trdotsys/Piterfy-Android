package com.eddyizm.tempus.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stuknięcie w wiersz, który właśnie znika z listy (odświeżenie, usunięcie, animacja), daje `getBindingAdapterPosition() == NO_POSITION` (-1),
 * a `lista.get(-1)` zamyka aplikację. Każda procedura obsługi stuknięcia w adapterze, która czyta pozycję wiersza, ma ją najpierw sprawdzić.
 */
class PiterfyAdapterPositionGuardTest {
    private fun adapters(): List<File> {
        val dir = listOf(File("src/main/java/com/eddyizm/tempus/ui/adapter"), File("app/src/main/java/com/eddyizm/tempus/ui/adapter")).first { it.exists() }
        return dir.listFiles { f -> f.extension == "java" }!!.sortedBy { it.name }
    }

    private val position = Regex("""get(?:Binding|Absolute)?AdapterPosition\(\)""")
    private val signature = Regex("""^\s*(?:(?:public|private|protected)\s+)?(?:void|boolean|int)\s+\w+\s*\([^)]*\)\s*\{|->\s*\{\s*$""")

    /** Numery linii, w których pozycja jest czytana bez sprawdzenia NO_POSITION w tej samej procedurze (wstecz do sygnatury metody albo otwarcia lambdy, albo 2 linie w przód). */
    private fun unguarded(file: File): List<String> {
        val lines = file.readLines()
        val found = ArrayList<String>()
        for ((i, line) in lines.withIndex()) {
            if (!position.containsMatchIn(line) || line.contains("NO_POSITION")) continue
            // odczyt do zmiennej ("int pos = …") bywa sprawdzany dopiero w następnej linii
            val after = lines.subList(i + 1, minOf(lines.size, i + 3)).joinToString("\n")
            if (after.contains("NO_POSITION") || Regex("""\w+\s*<\s*0""").containsMatchIn(after)) continue
            // od najbliższej sygnatury metody albo otwarcia lambdy do tej linii
            var start = i
            while (start > 0 && !signature.containsMatchIn(lines[start])) start--
            val window = lines.subList(start, i).joinToString("\n")
            if (!window.contains("NO_POSITION")) found.add("${file.name}:${i + 1}")
        }
        return found
    }

    @Test fun clickHandlersCheckForNoPositionBeforeIndexingTheList() {
        val offenders = adapters().flatMap { unguarded(it) }
        assertEquals("odczyt pozycji wiersza bez sprawdzenia NO_POSITION: $offenders", emptyList<String>(), offenders)
    }

    @Test fun guardsUseTheRecyclerViewConstantNotALiteral() {
        for (file in adapters()) {
            val text = file.readText(Charsets.UTF_8)
            assertTrue("${file.name}: porównanie z -1 zamiast NO_POSITION", !Regex("""getBindingAdapterPosition\(\)\s*==\s*-1""").containsMatchIn(text))
        }
    }


    private fun temp(body: String): File = File.createTempFile("adapter", ".java").apply { writeText(body); deleteOnExit() }

    @Test fun detectorFlagsAnUnguardedHandler() {
        val file = temp("""
            class A {
                private void onClick() {
                    Bundle b = new Bundle();
                    b.putParcelable("x", albums.get(getBindingAdapterPosition()));
                }
            }
        """.trimIndent())
        assertEquals(1, unguarded(file).size)
    }

    @Test fun detectorAcceptsGuardsInMethodsLambdasAndFollowingLines() {
        val file = temp("""
            class A {
                private void onClick() {
                    if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;
                    albums.get(getBindingAdapterPosition());
                }
                void bind() {
                    itemView.setOnClickListener(v -> {
                        int pos = getBindingAdapterPosition();
                        if (pos == RecyclerView.NO_POSITION) return;
                        albums.get(pos);
                    });
                    itemView.setOnLongClickListener(v -> {
                        int pos = getBindingAdapterPosition();
                        if (pos < 0 || pos >= items.size()) return false;
                        return true;
                    });
                }
            }
        """.trimIndent())
        assertEquals(emptyList<String>(), unguarded(file))
    }

    @Test fun aGuardInAnotherMethodDoesNotCoverALaterUnguardedOne() {
        val file = temp("""
            class A {
                private void first() {
                    if (getBindingAdapterPosition() == RecyclerView.NO_POSITION) return;
                }
                private void second() {
                    albums.get(getBindingAdapterPosition());
                }
            }
        """.trimIndent())
        assertEquals(1, unguarded(file).size)
    }
}
