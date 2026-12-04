package com.eddyizm.tempus.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyLibraryPlan
import com.eddyizm.tempus.util.PiterfyTokens
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: pasek liter przy prawej krawędzi listy (szybkie przewijanie po alfabecie). Przeciągnięcie palcem pokazuje dymek z literą
 * i skacze listą ([onJump]); pasek podświetla literę, na której jest teraz lista ([highlight]). Gdy lista nie jest sortowana
 * alfabetycznie albo ma jedną literę, przystanków nie ma i pasek jest ukryty ([setStops]). Które przystanki istnieją i dokąd prowadzą,
 * liczy [PiterfyLibraryPlan]; tu jest tylko rysowanie i dotyk.
 *
 * Pasek ma stałą szerokość, a dymek wystaje na lewo od niego (rodzic nie może przycinać dzieci do ramki paska). Wymiary, promień, elewacja
 * i tekst dymka z tokenów (piterfy_tokens.xml), kolory z motywu (jasny, ciemny, OLED).
 */
class PiterfyLetterIndex(context: Context) : FrameLayout(context) {
    var onJump: ((PiterfyLibraryPlan.Stop) -> Unit)? = null

    private val bar = Bar(context)
    private val bubble = TextView(context)
    private var stops: List<PiterfyLibraryPlan.Stop> = emptyList()
    private var current = 0

    init {
        clipChildren = false
        clipToPadding = false
        visibility = View.GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO       // dostępność daje sam pasek
        addView(bar, LayoutParams(PiterfyTokens.dimen(context, R.dimen.piterfy_letter_index_width), LayoutParams.MATCH_PARENT))

        bubble.apply {
            setTextAppearance(R.style.TextAppearance_Piterfy_Display)
            gravity = Gravity.CENTER
            visibility = View.GONE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.BLACK))
            background = GradientDrawable().apply {
                cornerRadius = PiterfyTokens.radius(context, PiterfyTokens.Radius.M).toFloat()
                setColor(MaterialColors.getColor(this@PiterfyLetterIndex, com.google.android.material.R.attr.colorSecondaryContainer, Color.LTGRAY))
            }
            elevation = PiterfyTokens.dimen(context, R.dimen.piterfy_elevation_overlay).toFloat()
        }
        val size = PiterfyTokens.dimen(context, R.dimen.piterfy_letter_bubble)
        addView(bubble, LayoutParams(size, size, Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = 0 })
        bubble.translationX = -(size + PiterfyTokens.space(context, PiterfyTokens.Space.S)).toFloat()
    }

    /** Ustawia przystanki; pusta lista chowa pasek. */
    fun setStops(newStops: List<PiterfyLibraryPlan.Stop>) {
        stops = newStops
        current = current.coerceIn(0, (newStops.size - 1).coerceAtLeast(0))
        visibility = if (newStops.isEmpty()) View.GONE else View.VISIBLE
        bar.invalidate()
    }

    /** Podświetla literę odpowiadającą pierwszej widocznej pozycji listy (bez skakania listą). */
    fun highlight(firstVisible: Int) {
        if (stops.isEmpty()) return
        val index = PiterfyLibraryPlan.currentStop(stops, firstVisible)
        if (index != current) {
            current = index
            describeCurrent()
            bar.invalidate()
        }
    }

    private fun describeCurrent() {
        val letter = stops.getOrNull(current)?.letter?.toString() ?: return
        ViewCompat.setStateDescription(bar, context.getString(R.string.library_letter_current, letter))
    }

    private fun jumpTo(index: Int, fromTouch: Boolean) {
        val stop = stops.getOrNull(index) ?: return
        if (index != current || fromTouch) {
            if (index != current) PiterfyHaptics.tick(bar)
            current = index
            describeCurrent()
            bar.invalidate()
        }
        bubble.text = stop.letter.toString()
        onJump?.invoke(stop)
    }

    private inner class Bar(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val normal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11f * density
            typeface = Typeface.DEFAULT_BOLD
            color = MaterialColors.getColor(this@Bar, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
            alpha = 200
        }
        private val active = Paint(normal).apply {
            color = MaterialColors.getColor(this@Bar, com.google.android.material.R.attr.colorPrimary, Color.WHITE)
            alpha = 255
            textSize = 13f * density
        }

        init {
            contentDescription = context.getString(R.string.library_letter_index_cd)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        override fun onDraw(canvas: Canvas) {
            if (stops.isEmpty() || height <= 0) return
            val lineHeight = normal.textSize * 1.35f
            val capacity = (height / lineHeight).toInt().coerceAtLeast(1)
            val step = (stops.size + capacity - 1) / capacity            // wyświetlamy co k-tą literę, jeśli nie mieszczą się wszystkie
            val shown = stops.indices.filter { it % step == 0 || it == current }
            val slot = height.toFloat() / stops.size
            for (i in shown) {
                val paint = if (i == current) active else normal
                val y = slot * i + slot / 2f - (paint.ascent() + paint.descent()) / 2f
                canvas.drawText(stops[i].letter.toString(), width / 2f, y, paint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (stops.isEmpty()) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val stop = PiterfyLibraryPlan.stopAt(stops, event.y / height.toFloat()) ?: return true
                    bubble.visibility = View.VISIBLE
                    jumpTo(stops.indexOf(stop), fromTouch = true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    bubble.visibility = View.GONE
                    performClick()
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, context.getString(R.string.library_letter_next)))
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, context.getString(R.string.library_letter_previous)))
        }

        override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { jumpTo((current + 1).coerceAtMost(stops.size - 1), fromTouch = false); true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { jumpTo((current - 1).coerceAtLeast(0), fromTouch = false); true }
            else -> super.performAccessibilityAction(action, arguments)
        }
    }

}
