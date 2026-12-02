package com.eddyizm.tempus.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyLearnWordsTest {
    private fun word(text: String, offset: Int): String? = PiterfyLearnWords.wordAt(text, offset)?.let { text.substring(it.start, it.end) }

    @Test fun middleOfAWordGivesTheWholeWord() {
        assertEquals("cómo", word("Hola, ¿cómo estás?", 8))
        assertEquals("Hola", word("Hola, ¿cómo estás?", 0))
        assertEquals("estás", word("Hola, ¿cómo estás?", 15))
    }

    @Test fun tapRightAfterTheLastLetterStillHitsTheWord() {
        // getOffsetForPosition zwraca granicę między znakami: tuż za „Hola” to offset 4 (przecinek)
        assertEquals("Hola", word("Hola, ¿cómo estás?", 4))
        assertEquals("estás", word("Hola, ¿cómo estás?", 17))
    }

    @Test fun spacesAndPunctuationAreNotWords() {
        assertNull(word("Hola, ¿cómo estás?", 5))      // spacja po przecinku (offset między „,” a „ ”): przecinek też nie jest słowem
        assertNull(word("... ?!", 2))
        assertNull(word("", 0))
        assertNull(word("a b", 99))
    }

    @Test fun polishAndSpanishAndGermanLettersAreLetters() {
        assertEquals("zażółć", word("Zażółć zażółć gęślą", 9))
        assertEquals("niño", word("el niño come", 5))
        assertEquals("über", word("das ist über alles", 9))
        assertEquals("Straße", word("die Straße ist", 6))
        assertEquals("мир", word("привет мир", 8))
    }

    @Test fun apostropheAndHyphenInsideAWordKeepItWhole() {
        assertEquals("l'amour", word("c'est l'amour pur", 8))
        assertEquals("d’accord", word("on est d’accord ici", 10))
        assertEquals("don't", word("I don't know", 4))
        assertEquals("porte-monnaie", word("un porte-monnaie rouge", 8))
    }

    @Test fun dashesAndQuotesOnTheEdgesAreNotPartOfTheWord() {
        assertEquals("hola", word("-hola- dijo", 2))
        assertEquals("dijo", word("'dijo' ella", 2))
        assertNull(word("a - b", 2))
    }

    @Test fun numbersAloneAreNotLearnable() {
        assertNull(word("en 2026 hubo", 4))
        assertEquals("covid19", word("el covid19 llegó", 5))
        assertTrue(PiterfyLearnWords.isLearnable("a"))
        assertFalse(PiterfyLearnWords.isLearnable("2026"))
        assertFalse(PiterfyLearnWords.isLearnable("-"))
    }

    @Test fun absurdlyLongRunsAreIgnored() {
        assertNull(word("x".repeat(PiterfyLearnWords.MAX_WORD_CHARS + 1), 3))
    }

    @Test fun spanIsHalfOpen() {
        val span = PiterfyLearnWords.wordAt("uno dos tres", 5)!!
        assertEquals(4, span.start)
        assertEquals(7, span.end)
        assertEquals(3, span.length)
    }

    @Test fun keyIgnoresCaseAndPadding() {
        assertEquals(PiterfyLearnWords.key("Hola"), PiterfyLearnWords.key(" HOLA "))
        assertEquals("niño", PiterfyLearnWords.key("NIÑO"))
    }

    @Test fun cleanTrimsJoinersAndSpaces() {
        assertEquals("hola", PiterfyLearnWords.clean("'hola-"))
        assertEquals("l'amour", PiterfyLearnWords.clean(" l'amour "))
    }

    @Test fun sentenceAroundFindsTheSurroundingSentence() {
        val text = "Primera frase. ¿Dónde está la biblioteca? La tercera es corta."
        val start = text.indexOf("biblioteca")
        assertEquals("¿Dónde está la biblioteca?", PiterfyLearnWords.sentenceAround(text, start, start + 10))
    }

    @Test fun sentenceAroundHandlesFirstAndLastSentenceAndNoPunctuation() {
        assertEquals("Hola amigos", PiterfyLearnWords.sentenceAround("Hola amigos", 0, 4))
        val text = "Uno. Dos tres"
        val at = text.indexOf("tres")
        assertEquals("Dos tres", PiterfyLearnWords.sentenceAround(text, at, at + 4))
        assertEquals("", PiterfyLearnWords.sentenceAround("   ", 0, 1))
    }

    @Test fun longSentenceIsTrimmedAroundTheWord() {
        val text = "a ".repeat(400) + "objetivo " + "b ".repeat(400)
        val start = text.indexOf("objetivo")
        val out = PiterfyLearnWords.sentenceAround(text, start, start + 8)
        assertTrue(out.length <= PiterfyLearnWords.MAX_SENTENCE_CHARS + 2)
        assertTrue(out.contains("objetivo"))
        assertTrue(out.startsWith("…") && out.endsWith("…"))
    }
}
