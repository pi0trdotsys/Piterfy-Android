package com.eddyizm.tempus.util

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Wydanie .66 wywalało aplikację przy obrocie ekranu na stronie audycji: wariant poziomy listy miał korzeń CoordinatorLayout, a pionowy
 * LinearLayout, oba pod tym samym id (nadanym przez include). Android odtwarza stan widoków po id, więc po obrocie próbował wczytać stan
 * CoordinatorLayout do LinearLayoutu: „Wrong state class, expecting View State but received class ... instead”.
 *
 * Zasada: ten sam układ (ta sama nazwa pliku) w różnych wariantach zasobów (layout, layout-land, layout-w600dp, ...) ma pod tym samym id
 * ten sam typ widoku. Inaczej obrót, zmiana rozmiaru okna lub złożenie telefonu mogą wywalić aplikację, a testy jednostkowe tego nie zobaczą.
 */
class PiterfyLayoutVariantStateGuardTest {
    private fun resDir(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    // AppCompat podmienia przy inflacji ToggleButton na AppCompatToggleButton (itd.), więc w czasie działania to ten sam widok i ten sam stan
    private fun runtimeTag(tag: String): String = tag.removePrefix("androidx.appcompat.widget.AppCompat")

    private fun idsToTags(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val all = doc.getElementsByTagName("*")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until all.length) {
            val e = all.item(i) as Element
            val id = e.getAttribute("android:id")
            if (id.startsWith("@+id/")) out.putIfAbsent(id, runtimeTag(e.tagName))
        }
        return out
    }

    private fun layoutDirs(): List<File> = resDir().listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }!!.sortedBy { it.name }

    @Test fun sameIdHasTheSameViewTypeInEveryVariantOfALayout() {
        val byName = HashMap<String, MutableList<File>>()
        for (dir in layoutDirs()) dir.listFiles { f -> f.extension == "xml" }!!.forEach { byName.getOrPut(it.name) { ArrayList() }.add(it) }
        val violations = ArrayList<String>()
        for ((name, files) in byName) {
            if (files.size < 2) continue
            val seen = HashMap<String, Pair<String, String>>()   // id -> (tag, katalog)
            for (file in files) for ((id, tag) in idsToTags(file)) {
                val first = seen[id]
                if (first == null) seen[id] = tag to file.parentFile.name
                else if (first.first != tag) violations += "$name $id: ${first.first} w ${first.second}, ale $tag w ${file.parentFile.name}"
            }
        }
        assertEquals("ten sam id musi mieć ten sam typ widoku we wszystkich wariantach układu (inaczej obrót wywala aplikację):\n" +
            violations.joinToString("\n"), emptyList<String>(), violations)
    }

    @Test fun theScanSeesTheVariantsItIsMeantToGuard() {
        val names = layoutDirs().flatMap { dir -> dir.listFiles { f -> f.extension == "xml" }!!.map { it.name } }
        assertTrue(names.count { it == "piterfy_show_list_pane.xml" } >= 3)
        assertTrue(names.count { it == "inner_fragment_player_controller.xml" } >= 2)
    }
}
