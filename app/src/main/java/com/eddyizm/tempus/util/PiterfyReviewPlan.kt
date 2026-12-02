package com.eddyizm.tempus.util

/**
 * Piterfy: powtórki słówek z trybu nauki — czysta logika kolejki w jednej sesji (bez Androida, testy: PiterfyReviewPlanTest).
 * Serwer liczy terminy (SM-2) po ocenie `grade` 0–5; tu tylko wybieramy kartki do przerobienia „teraz” i układamy je w sesji.
 */
object PiterfyReviewPlan {
    /** Oceny z fiszki i ich liczbowy odpowiednik w `POST /piterfy-api/vocab` (`action: review`). */
    enum class Rating(val grade: Int) { AGAIN(0), HARD(3), GOOD(4), EASY(5) }

    /** Po tylu kartkach wraca „Znów” w tej samej sesji (jeśli tyle ich jest) i najwyżej tyle razy na kartkę. */
    const val AGAIN_GAP = 3
    const val MAX_AGAIN = 2

    @JvmStatic
    fun gradeFor(rating: Rating): Int = rating.grade

    /** Kartki, które są już do powtórki: termin minął albo go nie ma (nowe); najpierw najstarszy termin. */
    @JvmStatic
    fun due(items: List<PiterfyLangModel.Item>, nowMs: Long): List<PiterfyLangModel.Item> =
        items.filter { it.dueMs == null || it.dueMs <= nowMs }.sortedBy { it.dueMs ?: Long.MIN_VALUE }

    /**
     * Sesja powtórek: kolejka kartek od najstarszego terminu. Ocena „Znów” wstawia kartkę ponownie kilka pozycji dalej (najwyżej
     * [MAX_AGAIN] razy), pozostałe oceny ją zamykają. [answered] liczy oceny, [remaining] kartki, które jeszcze czekają.
     */
    class Session(items: List<PiterfyLangModel.Item>) {
        private val queue = ArrayDeque(items)
        private val againCount = HashMap<String, Int>()
        var answered = 0
            private set

        val remaining: Int get() = queue.size
        val current: PiterfyLangModel.Item? get() = queue.firstOrNull()
        val finished: Boolean get() = queue.isEmpty()

        /** Usuwa bieżącą kartkę z sesji bez oceny (słówko skasowane z listy); zwraca ją albo null. */
        fun dropCurrent(): PiterfyLangModel.Item? = queue.removeFirstOrNull()

        /** Zapisuje ocenę bieżącej kartki i przechodzi do następnej; zwraca ocenianą kartkę (null, gdy kolejka pusta). */
        fun answer(rating: Rating): PiterfyLangModel.Item? {
            val item = queue.removeFirstOrNull() ?: return null
            answered++
            if (rating == Rating.AGAIN) {
                val times = (againCount[item.id] ?: 0) + 1
                againCount[item.id] = times
                if (times <= MAX_AGAIN) queue.add(AGAIN_GAP.coerceAtMost(queue.size), item)
            }
            return item
        }
    }
}
