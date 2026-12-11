package com.eddyizm.tempus.util

import android.content.Context
import android.view.View
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.Observer
import com.eddyizm.tempus.util.PiterfyConnectionPlan.State
import com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need

/**
 * Piterfy: akcje, które potrzebują połączenia, są bez niego wyszarzone z krótkim „dlaczego”, a nie znikają ani nie kończą się błędem.
 *
 * Dwa kroki na ekranie:
 *  - [mark] oznacza kontrolkę: przygasza ją, gdy akcja jest niedostępna, i dopisuje powód do opisu dla czytnika ekranu (stan zmienia się
 *    na bieżąco, gdy wraca albo znika połączenie, a nasłuch żyje tylko, póki widok jest na ekranie);
 *  - [check] w obsłudze kliknięcia: gdy akcja jest niedostępna, pokazuje powód komunikatem ([PiterfyFeedback]) i zwraca false.
 *
 * Kontrolka zostaje włączona (inaczej nie dałoby się jej dotknąć, żeby dowiedzieć się, czemu nie działa), a w menu kontekstowych wystarczy
 * [menuEnabled] dla flagi dostępności pozycji. Logika jest w [PiterfyOfflineGatePlan].
 */
object PiterfyOfflineGate {
    /** Poziom krycia przygaszonej kontrolki (jak wyłączone elementy Material). */
    private const val DIMMED_ALPHA = 0.38f

    @JvmStatic
    fun blocked(need: Need): Boolean = PiterfyOfflineGatePlan.blocked(PiterfyConnectionMonitor.current(), need)

    /** Dla pozycji menu: `item.isEnabled = PiterfyOfflineGate.menuEnabled(need)` (nie przebudowuje menu, tylko ustawia flagę dostępności). */
    @JvmStatic
    fun menuEnabled(need: Need): Boolean = !blocked(need)

    /** True, gdy akcję wolno wykonać; w przeciwnym razie pokazuje powód i zwraca false. */
    @JvmStatic
    fun check(context: Context?, need: Need): Boolean {
        if (!blocked(need)) return true
        PiterfyFeedback.info(context, need.reason)
        return false
    }

    /** Przygasza [view] i opisuje powód, gdy [need] jest niedostępne; odświeża się razem ze stanem połączenia, póki widok jest dołączony. */
    @JvmStatic
    fun mark(view: View, need: Need) {
        // ponowne oznaczenie tej samej kontrolki (np. przy każdym bindowaniu wiersza listy) zastępuje poprzednie, nie dokłada nasłuchu
        marks.remove(view)?.let { (listener, observer) ->
            view.removeOnAttachStateChangeListener(listener)
            PiterfyConnectionMonitor.state.removeObserver(observer)
        }
        // słaba referencja: wartość w [marks] nie może trzymać widoku, który jest kluczem (inaczej wpis nigdy by nie zniknął)
        val ref = java.lang.ref.WeakReference(view)
        val observer = Observer<State> { state -> ref.get()?.let { apply(it, need, PiterfyOfflineGatePlan.blocked(state, need)) } }
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                PiterfyConnectionMonitor.state.observeForever(observer)
            }

            override fun onViewDetachedFromWindow(v: View) {
                PiterfyConnectionMonitor.state.removeObserver(observer)
            }
        }
        marks[view] = listener to observer
        view.addOnAttachStateChangeListener(listener)
        if (view.isAttachedToWindow) listener.onViewAttachedToWindow(view)
        else apply(view, need, blocked(need))
    }

    // tylko wątek główny; słaba mapa, żeby oznaczenie nie trzymało widoku
    private val marks = java.util.WeakHashMap<View, Pair<View.OnAttachStateChangeListener, Observer<State>>>()

    private fun apply(view: View, need: Need, blocked: Boolean) {
        if (blocked) {
            view.alpha = DIMMED_ALPHA
            val reason = view.context.getString(need.reason)
            ViewCompat.setStateDescription(view, reason)
            ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isEnabled = false  // czytnik mówi „wyszarzone”, a dotknięcie i tak wyjaśnia powód
                }
            })
        } else {
            view.alpha = 1f
            ViewCompat.setStateDescription(view, null)
            ViewCompat.setAccessibilityDelegate(view, null)
        }
    }
}
