package com.eddyizm.tempus.util

/**
 * Piterfy: natychmiastowy start. Czysta logika (bez Androida, testy jednostkowe) decyzji przy przywracaniu zapisanej kolejki.
 *
 * Adresy strumieni w kolejce niosą adres serwera obowiązujący w chwili budowania (lokalny albo publiczny), dlatego serwis
 * dotąd czekał na odpowiedź pinga i dopiero wtedy wstawiał kolejkę. Przy wolnym albo niedostępnym serwerze ping potrafi
 * trwać kilka sekund, a przez ten czas pasek odtwarzacza był pusty. Teraz czekanie jest ograniczone ([GRACE_MS]): jeśli
 * ping dalej trwa, kolejka z pozycją wchodzi od razu (spauzowana, BEZ przygotowania źródła, więc bez ruchu w sieci), a gdy
 * ping się rozstrzygnie, [settle] mówi, co zrobić: przygotować źródło albo przemapować adresy, jeśli adres się zmienił.
 */
object PiterfyStartupPlan {
    /** Tyle najwyżej czekamy na ping, zanim pokażemy zapisaną kolejkę. Zwykły ping lokalny mieści się w tym czasie. */
    const val GRACE_MS = 700L

    /** Co ile sprawdzamy, czy ping się skończył. */
    const val POLL_MS = 25L

    /** Rozstrzygnięcie po pingu: nic, przygotować źródło albo przemapować adresy strumieni. */
    enum class Settle { NOTHING, PREPARE, REMAP }

    /** Czy wstawić kolejkę teraz: gdy nie ma pingu w toku albo minął czas karencji. */
    @JvmStatic
    @JvmOverloads
    fun installNow(pingsOutstanding: Boolean, waitedMs: Long, graceMs: Long = GRACE_MS): Boolean =
        !pingsOutstanding || waitedMs >= graceMs

    /** Czy od razu przygotować źródło (prepare): tylko gdy adres jest już pewny, czyli nie ma pingu w toku. */
    @JvmStatic
    fun prepareOnInstall(pingsOutstanding: Boolean): Boolean = !pingsOutstanding

    /**
     * Co zrobić, gdy ping się rozstrzygnął po wstawieniu kolejki bez przygotowania.
     *
     * - kolejka w odtwarzaczu różni się od wstawionej (użytkownik zaczął coś innego): NOTHING, jego wybór już ją przygotował,
     * - adres się zmienił (lokalny ↔ publiczny): REMAP, bo adresy w kolejce wskazują nieaktualny serwer,
     * - inaczej: PREPARE (przygotowanie jest nieszkodliwe, gdy użytkownik zdążył już nacisnąć play).
     */
    @JvmStatic
    fun settle(restoredIds: List<String>, currentIds: List<String>, addressWhenMapped: String?, addressNow: String?): Settle = when {
        restoredIds != currentIds -> Settle.NOTHING
        normalize(addressWhenMapped) != normalize(addressNow) -> Settle.REMAP
        else -> Settle.PREPARE
    }

    private fun normalize(address: String?): String = address.orEmpty().trim().trimEnd('/')
}
