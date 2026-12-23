package com.eddyizm.tempus.util

import java.util.Locale

/**
 * Piterfy: zamiana na małe litery do porównywania i filtrowania, niezależna od języka telefonu (w tureckim „I” zamienia się w „ı”, więc
 * „Indie” nie pasowało do „indie”) i odporna na brak tekstu: utwór lub wykonawca bez nazwy nie może przerwać filtrowania całej listy.
 */
object PiterfyText {
    @JvmStatic
    fun lower(value: CharSequence?): String = value?.toString()?.lowercase(Locale.ROOT) ?: ""

    /** Pierwsza litera nazwy do paska przewijania; „#”, gdy nazwy nie ma. */
    @JvmStatic
    fun initial(name: String?): String = name?.trim()?.takeIf { it.isNotEmpty() }?.let { String(Character.toChars(it.codePointAt(0))).uppercase(Locale.ROOT) } ?: "#"
}
