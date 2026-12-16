package com.eddyizm.tempus.util

/**
 * Reguły paska u góry. Druga linia pod tytułem „Piterfy” pokazuje nazwę serwera na zakładkach, na których nie ma wyboru biblioteki.
 * Gdy serwer nazywa się tak samo jak aplikacja (domyślnie „Piterfy”), druga linia powtarzała tytuł („Piterfy / Piterfy”) i nic nie
 * mówiła, więc jest wtedy ukryta. Kontener paska ma minimalną wysokość, więc tytuł zostaje na tym samym miejscu na każdym ekranie.
 */
object PiterfyToolbarPlan {
    /** Czy pokazać nazwę serwera: niepusta i inna niż tytuł aplikacji (bez względu na wielkość liter i spacje na brzegach). */
    @JvmStatic
    fun showServerLine(serverName: String?, appName: String?): Boolean {
        val server = serverName?.trim().orEmpty()
        if (server.isEmpty()) return false
        return !server.equals(appName?.trim().orEmpty(), ignoreCase = true)
    }
}
