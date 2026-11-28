package com.eddyizm.tempus.util

/**
 * Piterfy: miksy zależne od kontekstu — czysta logika (bez Androida i bez zegara; godzinę, dzień i stan podaje wywołujący).
 *
 * Serwer tworzy cztery playlisty o dokładnie takich nazwach: „Poranek”, „Skupienie”, „Wieczór” i „W drodze”. Aplikacja wybiera,
 * która ma stać pierwsza w rzędzie miksów na ekranie głównym:
 *
 * 1. samochód połączony (Android Auto / głowica) → „W drodze”;
 * 2. dzień roboczy 9–16 i słuchawki → „Skupienie”;
 * 3. rano (5–10) → „Poranek”, wieczorem (18–22) → „Wieczór” (ta sama pora dnia co powitanie, [PiterfyHomePlan.part]);
 * 4. w pozostałych godzinach nic nie wysuwamy (zostaje zwykła kolejność miksów).
 *
 * Słuchawki rano i wieczorem niczego nie włączają same: miks tylko staje pierwszy w rzędzie. Brak playlisty to brak zmiany.
 */
object PiterfyContextPlan {
    const val MORNING = "Poranek"
    const val FOCUS = "Skupienie"
    const val EVENING = "Wieczór"
    const val COMMUTE = "W drodze"

    /** Wszystkie cztery nazwy, w kolejności używanej przy remisach. */
    val ALL = listOf(COMMUTE, MORNING, FOCUS, EVENING)

    /** [weekday] jak w `Calendar.DAY_OF_WEEK` (1 = niedziela … 7 = sobota). */
    data class Context(val hour: Int, val weekday: Int, val headphones: Boolean, val carConnected: Boolean)

    private const val SUNDAY = 1
    private const val SATURDAY = 7
    private const val FOCUS_FROM = 9
    private const val FOCUS_UNTIL = 17   // wyłącznie: ostatnia pełna godzina to 16

    private fun key(name: String?) = PiterfySmartPolicy.fold(name)

    /** Czy [name] to miks o nazwie [wanted] (bez względu na wielkość liter i polskie znaki). */
    @JvmStatic
    fun isNamed(name: String?, wanted: String): Boolean = key(name) == key(wanted)

    /** Czy [name] to jeden z czterech miksów kontekstowych. */
    @JvmStatic
    fun isContextMix(name: String?): Boolean = ALL.any { isNamed(name, it) }

    private fun workday(weekday: Int) = weekday != SUNDAY && weekday != SATURDAY

    /** Nazwa miksu, który pasuje do kontekstu najbardziej, albo null, gdy żaden nie pasuje. */
    @JvmStatic
    fun featured(ctx: Context): String? {
        if (ctx.carConnected) return COMMUTE
        val hour = ((ctx.hour % 24) + 24) % 24
        if (ctx.headphones && workday(ctx.weekday) && hour in FOCUS_FROM until FOCUS_UNTIL) return FOCUS
        return when (PiterfyHomePlan.part(hour)) {
            PiterfyHomePlan.Part.MORNING -> MORNING
            PiterfyHomePlan.Part.EVENING -> EVENING
            else -> null
        }
    }

    /**
     * Indeksy [names] w nowej kolejności: najpierw zwykła kolejność z pory dnia ([PiterfyHomePlan.orderMixes]), potem miks
     * kontekstowy, który pasuje do [ctx], przesunięty na początek. Gdy go nie ma na liście, kolejność się nie zmienia.
     */
    @JvmStatic
    fun orderMixes(names: List<String>, part: PiterfyHomePlan.Part, enabled: Boolean, ctx: Context): List<Int> {
        val base = PiterfyHomePlan.orderMixes(names, part, enabled)
        if (!enabled) return base
        val wanted = featured(ctx) ?: return base
        val at = base.firstOrNull { isNamed(names[it], wanted) } ?: return base
        return listOf(at) + base.filter { it != at }
    }

    /** Znajduje pozycję playlisty „W drodze” na liście nazw; null, gdy jej nie ma (wtedy nic nie robimy). */
    @JvmStatic
    fun findCommute(names: List<String?>): Int? = names.indexOfFirst { isNamed(it, COMMUTE) }.takeIf { it >= 0 }
}
