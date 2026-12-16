package com.eddyizm.tempus.util

import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListUpdateCallback
import androidx.recyclerview.widget.RecyclerView
import java.util.function.Function

/**
 * Piterfy: różnicowe odświeżanie list. `notifyDataSetChanged()` przebudowuje każdy widoczny wiersz i gasi animacje, więc przy
 * szukaniu, sortowaniu i synchronizacji lista „mruga” i gubi okładki w trakcie ładowania. Tutaj liczymy różnicę starej i nowej listy
 * ([DiffUtil]) i zgłaszamy adapterowi tylko wstawione, usunięte, przesunięte i zmienione wiersze.
 *
 * Wiersz to ten sam wiersz, gdy zgadza się [id] (stabilny identyfikator, NIE pozycja); jego zawartość jest ta sama, gdy zgadza się
 * klucz [content] (pola rysowane w wierszu, patrz [key]). Adapter musi podmienić własną listę na nową PRZED wywołaniem [update].
 * Dla bardzo dużych list obliczenie różnicy (O(N·D), D = liczba zmian) potrafi trwać dłużej niż pełne odświeżenie, więc powyżej
 * [MAX_DIFF_SIZE] wierszy [update] wraca do `notifyDataSetChanged()`.
 */
object PiterfyDiff {
    /** Suma rozmiarów starej i nowej listy, powyżej której pełne odświeżenie jest tańsze niż liczenie różnicy. */
    const val MAX_DIFF_SIZE = 6000

    /** Klucz zawartości z kilku pól (porównywany przez `equals`); wygodny także z Javy: `PiterfyDiff.key(a, b, c)`. */
    @JvmStatic
    fun key(vararg parts: Any?): List<Any?> = parts.asList()

    @JvmStatic
    fun shouldDiff(oldSize: Int, newSize: Int): Boolean = oldSize.toLong() + newSize <= MAX_DIFF_SIZE

    /** Wywołanie zwrotne [DiffUtil] z lambd: tożsamość wiersza i klucz zawartości. */
    @JvmStatic
    fun <T> callback(old: List<T>, new: List<T>, id: Function<in T, Any?>, content: Function<in T, Any?>): DiffUtil.Callback =
        object : DiffUtil.Callback() {
            override fun getOldListSize() = old.size
            override fun getNewListSize() = new.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                id.apply(old[oldItemPosition]) == id.apply(new[newItemPosition])
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                content.apply(old[oldItemPosition]) == content.apply(new[newItemPosition])
        }

    /** Różnica [old] → [new] przekazana do [updates]. Zwraca false (nic nie robi), gdy lista jest za duża na liczenie różnicy. */
    @JvmStatic
    fun <T> dispatch(old: List<T>, new: List<T>, id: Function<in T, Any?>, content: Function<in T, Any?>, updates: ListUpdateCallback): Boolean {
        if (!shouldDiff(old.size, new.size)) return false
        // detectMoves=false: przy sortowaniu i szukaniu wykrywanie przesunięć kosztuje więcej, niż daje
        DiffUtil.calculateDiff(callback(old, new, id, content), false).dispatchUpdatesTo(updates)
        return true
    }

    /**
     * Odświeża [adapter] po zmianie listy [old] → [new] (adapter ma już [new]). Przy zbyt dużej liście wraca do pełnego odświeżenia.
     */
    @JvmStatic
    fun <T> update(adapter: RecyclerView.Adapter<*>, old: List<T>, new: List<T>, id: Function<in T, Any?>, content: Function<in T, Any?>) {
        if (!dispatch(old, new, id, content, AdapterUpdates(adapter))) adapter.notifyDataSetChanged()
    }

    /** Zdarzenia różnicy przekazane do adaptera. */
    private class AdapterUpdates(private val adapter: RecyclerView.Adapter<*>) : ListUpdateCallback {
        override fun onInserted(position: Int, count: Int) = adapter.notifyItemRangeInserted(position, count)
        override fun onRemoved(position: Int, count: Int) = adapter.notifyItemRangeRemoved(position, count)
        override fun onMoved(fromPosition: Int, toPosition: Int) = adapter.notifyItemMoved(fromPosition, toPosition)
        override fun onChanged(position: Int, count: Int, payload: Any?) = adapter.notifyItemRangeChanged(position, count, payload)
    }
}
