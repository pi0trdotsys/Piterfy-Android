package com.eddyizm.tempus.github.utils

import com.eddyizm.tempus.github.utils.PiterfyUpdateLogic.Changes

/**
 * Piterfy: kiedy zadanie w tle pyta GitHuba, kiedy pokazuje powiadomienie o nowej wersji i co w nim jest.
 * Bez Androida, więc testowane na JVM; telefonem jest [PiterfyUpdateManager].
 */
object PiterfyUpdateWatch {
    /** Po nieudanej próbie (brak sieci, limit zapytań GitHuba) następna najwcześniej po tym czasie. */
    const val RETRY_MS = 60L * 60 * 1000

    enum class Result { SWITCHED_OFF, BLOCKED, FAILED, UP_TO_DATE, IN_APP, ALREADY_SAID, SAID }

    interface Phone {
        val now: Long

        /** Przełącznik sprawdzania w ustawieniach. */
        val wanted: Boolean

        /** Android pozwala pokazać powiadomienie. */
        val allowed: Boolean

        /** Piterfy jest na ekranie, więc wystarczy okno w aplikacji. */
        val inUse: Boolean

        /** Ostatnie udane sprawdzenie, także z aplikacji; 0 = nigdy. */
        val checkedAt: Long

        /** Ostatnia nieudana próba w tle; 0 = nigdy. */
        var failedAt: Long

        /** Wersja, o której użytkownik już wie, albo „”. */
        var said: String

        /** Pyta GitHuba i zapamiętuje odpowiedź; brak sieci albo odmowa rzuca wyjątek. */
        fun fetch()

        /** Zapamiętana wersja nowsza od zainstalowanej albo „”. */
        fun newer(): String

        /** false, gdy Android nie pokazał powiadomienia. */
        fun say(): Boolean

        /** Usuwa powiadomienie, bo nie ma już nic nowszego. */
        fun clear()
    }

    fun check(phone: Phone): Result {
        if (!phone.wanted) return Result.SWITCHED_OFF
        if (!phone.allowed) return Result.BLOCKED
        if (PiterfyUpdateLogic.checkDue(phone.now, phone.checkedAt, PiterfyUpdateLogic.BACKGROUND_EVERY_MS)) {
            if (!PiterfyUpdateLogic.checkDue(phone.now, phone.failedAt, RETRY_MS)) return Result.FAILED
            try {
                phone.fetch()
            } catch (_: Exception) {
                phone.failedAt = phone.now
                return Result.FAILED
            }
        }
        val version = phone.newer()
        return when {
            version.isEmpty() -> { phone.clear(); Result.UP_TO_DATE }
            phone.inUse -> Result.IN_APP
            version == phone.said -> Result.ALREADY_SAID
            // Zapamiętujemy dopiero po pokazaniu, inaczej wersja przepada, gdy Android akurat odmówi.
            phone.say() -> { phone.said = version; Result.SAID }
            else -> Result.BLOCKED
        }
    }

    /** Od 22 do 8 powiadomienie przychodzi bez dźwięku. */
    fun quietHour(hour: Int): Boolean = hour >= 22 || hour < 8

    /**
     * Lista zmian do rozwiniętego powiadomienia, najwyżej [max] znaków, bo dłuższy tekst Android ucina w środku słowa.
     * Kończy się całym punktem, a resztę liczy [more]; pełna lista jest w oknie aktualizacji.
     */
    fun summary(changes: List<Changes>, max: Int, more: (Int) -> String): String {
        val points = changes.flatMap { c ->
            val items = c.items.map { "• $it" }
            if (changes.size == 1 || items.isEmpty()) items else listOf("${c.version}\n${items.first()}") + items.drop(1)
        }
        for (kept in points.size downTo 1) {
            val left = points.size - kept
            val text = (points.take(kept) + if (left > 0) listOf(more(left)) else emptyList()).joinToString("\n")
            if (text.length <= max) return text
        }
        val first = points.firstOrNull() ?: return ""
        val rest = if (points.size > 1) "\n" + more(points.size - 1) else ""
        return first.take(max - rest.length - 1) + "…" + rest
    }
}
