package com.eddyizm.tempus.ui.components

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.appearance.PiterfyAppearance
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyQueuePlan
import com.eddyizm.tempus.util.PiterfyTv
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: przeciągnięcie wiersza na liście utworów jednym ruchem kolejkuje utwór: w prawo — „Zagraj następny”, w lewo —
 * „Dodaj na koniec kolejki” (wybór kierunku: [PiterfyQueuePlan.swipeFor]). Wiersz wraca na miejsce, a pasek z „Cofnij” siedzi nad
 * mini odtwarzaczem ([PiterfyEnqueue]). Pod palcem widać kolorowe tło z podpisem, a po przekroczeniu progu — lekki impuls
 * („puść, a się wykona”). Gest działa tylko na pionowych listach, wyłącza go przełącznik w „Wyglądzie”, a na telewizorze go
 * nie ma (pilot ma menu „⋮”). Sterowanie dostępnością zostaje po staremu: te same akcje są w menu „⋮” przy utworze.
 */
@OptIn(markerClass = [UnstableApi::class])
class PiterfySongSwipe(private val songAt: (Int) -> Child?) : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var armedFor: RecyclerView.ViewHolder? = null

    override fun onMove(rv: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

    override fun getSwipeDirs(rv: RecyclerView, holder: RecyclerView.ViewHolder): Int {
        val manager = rv.layoutManager
        val vertical = manager is LinearLayoutManager && manager !is GridLayoutManager && manager.orientation == RecyclerView.VERTICAL
        if (!vertical || !PiterfyAppearance.swipeQueueEnabled()) return 0
        return if (songAt(holder.bindingAdapterPosition) == null) 0 else super.getSwipeDirs(rv, holder)
    }

    override fun getSwipeThreshold(holder: RecyclerView.ViewHolder) = 0.32f

    override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
        val position = holder.bindingAdapterPosition
        val song = songAt(position)
        val recycler = holder.itemView.parent as? RecyclerView
        recycler?.adapter?.notifyItemChanged(position)   // wiersz wraca na miejsce
        val activity = activityOf(holder.itemView.context)
        if (song == null || activity == null) return
        val swipe = PiterfyQueuePlan.swipeFor(direction == ItemTouchHelper.RIGHT)
        PiterfyEnqueue.enqueue(activity, song, swipe == PiterfyQueuePlan.Swipe.PLAY_NEXT)
    }

    override fun onChildDraw(
        canvas: Canvas, rv: RecyclerView, holder: RecyclerView.ViewHolder, dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean,
    ) {
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE && dX != 0f) drawBackground(canvas, holder.itemView, dX)
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE && isCurrentlyActive) {
            val armed = Math.abs(dX) >= holder.itemView.width * getSwipeThreshold(holder)
            if (armed && armedFor !== holder) { armedFor = holder; PiterfyHaptics.tick(holder.itemView) }
            if (!armed && armedFor === holder) armedFor = null
        }
        super.onChildDraw(canvas, rv, holder, dX, dY, actionState, isCurrentlyActive)
    }

    override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
        super.clearView(rv, holder)
        if (armedFor === holder) armedFor = null
    }

    private fun drawBackground(canvas: Canvas, row: View, dX: Float) {
        val next = dX > 0f
        val context = row.context
        val background = MaterialColors.getColor(row, if (next) com.google.android.material.R.attr.colorPrimaryContainer else com.google.android.material.R.attr.colorSecondaryContainer)
        val foreground = MaterialColors.getColor(row, if (next) com.google.android.material.R.attr.colorOnPrimaryContainer else com.google.android.material.R.attr.colorOnSecondaryContainer)
        val density = context.resources.displayMetrics.density
        paint.style = Paint.Style.FILL
        paint.color = background
        rect.set(
            if (next) row.left.toFloat() else row.right + dX, row.top.toFloat(),
            if (next) row.left + dX else row.right.toFloat(), row.bottom.toFloat(),
        )
        canvas.drawRect(rect, paint)
        // podpis przy krawędzi, z której wyjeżdża wiersz; ucinamy go, gdy tło jest jeszcze węższe od tekstu
        val label = context.getString(if (next) R.string.piterfy_swipe_play_next else R.string.piterfy_swipe_add_end)
        paint.color = foreground
        paint.textSize = 14f * density
        paint.isFakeBoldText = true
        val pad = 20f * density
        if (rect.width() >= paint.measureText(label) + 2 * pad) {
            paint.textAlign = if (next) Paint.Align.LEFT else Paint.Align.RIGHT
            val baseline = row.top + row.height / 2f - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(label, if (next) rect.left + pad else rect.right - pad, baseline, paint)
        }
        paint.isFakeBoldText = false
    }

    companion object {
        /** Podpina gest do [recycler]; zwraca pomocnika (do odpięcia w onDetached) albo null, gdy gestu tu nie ma (telewizor). */
        @JvmStatic
        fun attach(recycler: RecyclerView, songAt: (Int) -> Child?): ItemTouchHelper? {
            if (PiterfyTv.isTelevision()) return null
            return ItemTouchHelper(PiterfySongSwipe(songAt)).also { it.attachToRecyclerView(recycler) }
        }

        private fun activityOf(context: Context): MainActivity? {
            var c: Context? = context
            while (c is ContextWrapper) {
                if (c is MainActivity) return c
                c = c.baseContext
            }
            return null
        }
    }
}
