package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Angielskie i polskie teksty błędów mają te same klucze i te same podstawienia (%1$s...), żeby żaden język nie dostał dziury albo złego formatu. */
class PiterfyErrorStringsTest {
    private fun load(dir: String): Map<String, String> {
        val file = listOf("src/main/res/$dir/piterfy_errors.xml", "app/src/main/res/$dir/piterfy_errors.xml").map(::File).first { it.exists() }
        val re = Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        return re.findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun placeholders(s: String) = Regex("""%\d+\$[sd]""").findAll(s).map { it.value }.sorted().toList()

    @Test fun polishAndEnglishHaveTheSameKeys() {
        val en = load("values")
        val pl = load("values-pl")
        assertTrue(en.size > 30)
        assertEquals(en.keys, pl.keys)
    }

    @Test fun placeholdersMatchAndNothingIsEmpty() {
        val en = load("values")
        val pl = load("values-pl")
        for ((key, text) in en) {
            assertFalse("$key EN pusty", text.isBlank())
            assertFalse("$key PL pusty", pl.getValue(key).isBlank())
            assertEquals("$key: podstawienia", placeholders(text), placeholders(pl.getValue(key)))
        }
    }

    @Test fun everyTitleHintAndActionHasAPolishText() {
        val pl = load("values-pl")
        assertTrue(pl.keys.count { it.endsWith("_title") } >= 14)
        assertTrue(pl.keys.count { it.startsWith("piterfy_err_hint_") } >= 15)
        assertEquals(4, pl.keys.count { it.startsWith("piterfy_err_action_") })
    }
}
