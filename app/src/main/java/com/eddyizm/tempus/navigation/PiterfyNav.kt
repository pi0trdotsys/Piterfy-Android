package com.eddyizm.tempus.navigation

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.IdRes
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import com.eddyizm.tempus.util.PiterfyNavPlan

/**
 * Piterfy: jedyne miejsce, z którego ekrany wołają `NavController.navigate(R.id…)`. Pomija przejście, którego bieżący ekran już nie
 * zna (podwójne stuknięcie albo stuknięcie w trakcie przejścia) zamiast zamykać aplikację, oraz powtórzone żądanie z tego samego
 * ekranu w ciągu [PiterfyNavPlan.DEBOUNCE_MS]. Decyzję podejmuje [PiterfyNavPlan]. Wołać z wątku głównego.
 */
object PiterfyNav {
    private const val TAG = "PiterfyNav"

    /** Zegar do podmiany w testach. */
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    private var lastKey = 0L
    private var lastAt = 0L
    private var hasLast = false

    /** Zapomina ostatnie przejście (testy). */
    internal fun reset() { hasLast = false; lastKey = 0L; lastAt = 0L }

    /**
     * Pyta, czy wolno teraz wykonać przejście [id], i od razu je zapisuje jako wykonane (powtórka w oknie [PiterfyNavPlan.DEBOUNCE_MS]
     * dostanie false). Wołać tuż przed własnym `navigate` (np. z animacją przejścia); zwykłe ekrany wołają [go].
     */
    @JvmStatic
    fun allow(controller: NavController?, @IdRes id: Int): Boolean {
        val current = controller?.currentDestination
        val reachable = current != null && (current.getAction(id) != null || runCatching { controller.graph.findNode(id) != null }.getOrDefault(false))
        val key = PiterfyNavPlan.key(current?.id ?: 0, id)
        val now = clock()
        val verdict = PiterfyNavPlan.verdict(
            hasScreen = current != null,
            reachable = reachable,
            sameAsLast = hasLast && key == lastKey,
            sinceLastMs = if (hasLast) now - lastAt else Long.MAX_VALUE,
        )
        if (verdict != PiterfyNavPlan.Verdict.GO) {
            Log.w(TAG, "przejście $id pominięte: $verdict")
            return false
        }
        lastKey = key; lastAt = now; hasLast = true
        return true
    }

    /** Zwraca true, gdy przejście wykonano; false, gdy je pominięto albo nie udało się go wykonać. */
    @JvmStatic
    @JvmOverloads
    fun go(controller: NavController?, @IdRes id: Int, args: Bundle? = null, options: NavOptions? = null): Boolean {
        if (!allow(controller, id)) return false
        return try {
            controller!!.navigate(id, args, options)
            true
        } catch (e: IllegalArgumentException) {
            // ostatnia deska ratunku: graf zmienił się między sprawdzeniem a przejściem; następna próba nie ma być wzięta za powtórkę
            Log.w(TAG, "przejście $id odrzucone przez NavController", e)
            hasLast = false
            false
        }
    }
}
