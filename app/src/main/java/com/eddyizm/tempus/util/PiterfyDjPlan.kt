package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyDjModel.Features
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Piterfy: plan przejścia między dwoma utworami z cech DJ (czysta logika, testy: PiterfyDjPlanTest). Zwraca null, gdy cech brakuje
 * — wtedy [com.eddyizm.tempus.service.PiterfyCrossfade] robi dokładnie to, co dotąd. Ustawienie użytkownika (długość przejścia)
 * jest górną granicą: plan tylko skraca (gdy utwory do siebie nie pasują), dopasowuje długość do uderzeń (4/8/16) i przesuwa
 * początek i koniec nakładania tam, gdzie muzyka naprawdę się zaczyna i kończy ([Plan.tailMs], [Plan.introMs]).
 */
object PiterfyDjPlan {
    enum class Kind { HARD_CUT, SHORT, NORMAL, LONG }

    /**
     * @property durationMs długość nakładania (zawsze ≤ granicy użytkownika i ≤ połowa każdego z utworów)
     * @property tailMs o ile nakładanie kończy się wcześniej niż koniec poprzedniego utworu (cichy ogon, który pomijamy)
     * @property introMs od którego miejsca zaczyna grać następny utwór (pomija cichy wstęp)
     * @property beatAligned tempa pasują i długość jest wielokrotnością uderzeń (4/8/16)
     */
    data class Plan(val kind: Kind, val durationMs: Long, val tailMs: Long, val introMs: Long, val beatAligned: Boolean, val reason: String)

    private const val HARD_CUT_MS = 300L
    private const val SHORT_MIN_MS = 1200L
    private const val SHORT_FACTOR = 0.4
    private const val BIG_JUMP = 0.5
    private const val MAX_TAIL_MS = 6000L
    private const val MAX_INTRO_MS = 4000L
    private const val MIN_QUIET_S = 1.5
    private val BEAT_STEPS = intArrayOf(16, 8, 4)

    /** Długość 16, 8 albo 4 uderzeń (największa, która mieści się w [capMs]); gdy żadna się nie mieści, [capMs]. */
    @JvmStatic
    fun beatMillis(bpm: Double, capMs: Long): Long {
        if (bpm <= 0.0) return capMs
        for (beats in BEAT_STEPS) {
            val ms = Math.round(beats * 60_000.0 / bpm)
            if (ms <= capMs) return ms
        }
        return capMs
    }

    /**
     * @param a cechy utworu, który się kończy; @param b cechy następnego
     * @param maxMs ustawienie użytkownika (górna granica), @param aLenMs/@param bLenMs długości utworów (do ograniczenia)
     */
    @JvmStatic
    fun transition(a: Features?, b: Features?, maxMs: Long, aLenMs: Long, bLenMs: Long): Plan? {
        if (a == null || b == null) return null
        val cap = min(maxMs, min(aLenMs / 2, bLenMs / 2))
        if (cap < 500) return null

        val bpmBoth = a.bpmKnown() && b.bpmKnown()
        val beat = bpmBoth && PiterfyDjModel.bpmCompatible(a.bpm!!, b.bpm!!)
        val bpmClash = bpmBoth && !beat
        val distance = if (a.keyKnown() && b.keyKnown()) PiterfyDjModel.keyDistance(a.key, b.key) else null
        val harmonic = distance != null && distance <= 1
        val keyClash = distance != null && distance >= 4
        val jump = if (a.energy != null && b.energy != null) abs(a.energy - b.energy) else 0.0

        // nic pewnego (ani tempa, ani tonacji, ani energii): zostaje dotychczasowe zachowanie
        if (!bpmBoth && distance == null && a.energy == null && b.energy == null && a.outroS < MIN_QUIET_S && b.introS < MIN_QUIET_S) return null

        val tail = if (a.outroS >= MIN_QUIET_S) min((a.outroS * 800).toLong(), MAX_TAIL_MS).coerceAtMost(aLenMs / 4) else 0L
        val intro = if (b.introS >= MIN_QUIET_S) min((b.introS * 700).toLong(), MAX_INTRO_MS).coerceAtMost(bLenMs / 4) else 0L

        val kind: Kind
        var duration = cap
        val reason: String
        when {
            keyClash && bpmClash && jump >= BIG_JUMP -> {
                kind = Kind.HARD_CUT; duration = min(HARD_CUT_MS, cap); reason = "tonacje i tempa się gryzą, skok energii"
            }
            beat && harmonic -> {
                kind = Kind.LONG; duration = beatMillis(a.bpm!!, cap); reason = "tempa i tonacje pasują"
            }
            beat -> {
                kind = Kind.NORMAL; duration = beatMillis(a.bpm!!, cap); reason = "tempa pasują"
            }
            harmonic -> {
                kind = Kind.NORMAL; reason = "tonacje pasują"
            }
            keyClash || bpmClash || jump >= BIG_JUMP -> {
                kind = Kind.SHORT; duration = max(SHORT_MIN_MS, (cap * SHORT_FACTOR).toLong()).coerceAtMost(cap)
                reason = if (jump >= BIG_JUMP) "duży skok energii" else "tempa albo tonacje się nie zgadzają"
            }
            else -> {
                kind = Kind.NORMAL; reason = "bez wyraźnych różnic"
            }
        }
        return Plan(kind, duration, tail, intro, beat && kind != Kind.HARD_CUT, reason)
    }
}
