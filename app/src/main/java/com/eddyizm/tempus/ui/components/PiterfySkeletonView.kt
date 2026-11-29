package com.eddyizm.tempus.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.eddyizm.tempus.util.PiterfyConnectionMonitor
import com.eddyizm.tempus.util.PiterfyConnectionPrefs
import com.eddyizm.tempus.util.PiterfyMotion
import com.eddyizm.tempus.util.PiterfySkeletonPlan
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: szkielet zamiast pustej strony albo kręcącego się kółka: szare prostokąty w kształcie treści, która zaraz się
 * pojawi (półki z okładkami, lista wierszy albo siatka), z delikatnym połyskiem. Przy ograniczonym ruchu (ustawienia Wyglądu
 * albo systemowe wyłączenie animacji) stoi w miejscu.
 *
 * Dwa sposoby użycia:
 *  - ręczny: ekran sam przełącza widoczność ([View.setVisibility]); połysk startuje i staje, gdy widok jest widoczny,
 *  - samoczynny: [watch] dostaje sondę „czy ekran ma już treść” i sam decyduje wg [PiterfySkeletonPlan] (bez migania przy
 *    szybkim ładowaniu, znika przy awarii serwera, rezygnuje po limicie czasu).
 */
class PiterfySkeletonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    enum class Shape { SHELF, LIST, GRID }

    /** Kształt placeholdera. */
    var shape: Shape = Shape.SHELF
        set(value) { field = value; if (width > 0) layoutBars(width); requestLayout(); invalidate() }

    /** Ile półek albo wierszy narysować (siatka: ile rzędów). */
    var rows: Int = 2
        set(value) { field = value.coerceIn(1, 12); if (width > 0) layoutBars(width); requestLayout(); invalidate() }

    private val handler = Handler(Looper.getMainLooper())
    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bars = ArrayList<RectF>()
    private val matrix = Matrix()
    private val radius = dp(8f)
    private var animator: ValueAnimator? = null
    private var shineFraction = 0f

    // tryb samoczynny
    private var probe: (() -> Boolean)? = null
    private var startedAt = 0L
    private var shownAt = 0L

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val ink = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
        base.color = ColorUtils.setAlphaComponent(ink, 26)
        shine.color = ink
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density

    /**
     * Włącza tryb samoczynny: widok sam się pokazuje i chowa. [hasContent] mówi, czy ekran ma już coś do pokazania.
     * Gdy szkielety są wyłączone w ustawieniach, widok zostaje schowany.
     */
    fun watch(hasContent: () -> Boolean) {
        if (!PiterfyConnectionPrefs.skeletonsEnabled(context)) { visibility = GONE; return }
        probe = hasContent
        startedAt = SystemClock.elapsedRealtime()
        shownAt = 0L
        visibility = GONE
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val has = probe ?: return
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - startedAt
            val shownFor = if (shownAt == 0L) 0L else now - shownAt
            val show = PiterfySkeletonPlan.visible(has(), elapsed, shownFor, PiterfyConnectionMonitor.isUnavailable())
            if (show && shownAt == 0L) shownAt = now
            if (!show) shownAt = 0L
            val target = if (show) VISIBLE else GONE
            if (visibility != target) visibility = target
            // koniec, gdy treść jest i szkielet już zszedł, albo po limicie czasu
            if (!show && (has() || elapsed >= PiterfySkeletonPlan.GIVE_UP_MS)) { probe = null; return }
            handler.postDelayed(this, PiterfySkeletonPlan.TICK_MS)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(suggestedMinimumWidth, widthMeasureSpec)
        val perRow = when (shape) {
            Shape.SHELF -> 214f
            Shape.LIST -> 64f
            Shape.GRID -> 196f
        }
        setMeasuredDimension(width, resolveSize((perRow * rows * resources.displayMetrics.density).toInt(), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutBars(w)
        shine.shader = LinearGradient(
            0f, 0f, w * 0.45f, 0f,
            intArrayOf(0, ColorUtils.setAlphaComponent(shine.color, 34), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
    }

    private fun layoutBars(w: Int) {
        bars.clear()
        val pad = dp(16f)
        when (shape) {
            Shape.SHELF -> repeat(rows) { shelf ->
                val top = shelf * dp(214f)
                bars.add(RectF(pad, top + dp(16f), pad + w * 0.38f, top + dp(34f)))               // tytuł półki
                val tile = dp(124f)
                val gap = dp(12f)
                var x = pad
                var tileTop = top + dp(46f)
                while (x < w) {
                    bars.add(RectF(x, tileTop, x + tile, tileTop + tile))
                    bars.add(RectF(x, tileTop + tile + dp(10f), x + tile * 0.85f, tileTop + tile + dp(22f)))
                    bars.add(RectF(x, tileTop + tile + dp(28f), x + tile * 0.55f, tileTop + tile + dp(38f)))
                    x += tile + gap
                }
            }
            Shape.LIST -> repeat(rows) { row ->
                val top = row * dp(64f) + dp(8f)
                bars.add(RectF(pad, top, pad + dp(48f), top + dp(48f)))
                bars.add(RectF(pad + dp(60f), top + dp(8f), pad + dp(60f) + (w - pad * 2 - dp(60f)) * 0.7f, top + dp(22f)))
                bars.add(RectF(pad + dp(60f), top + dp(30f), pad + dp(60f) + (w - pad * 2 - dp(60f)) * 0.45f, top + dp(42f)))
            }
            Shape.GRID -> {
                val columns = (w / dp(168f)).toInt().coerceAtLeast(2)
                val gap = dp(12f)
                val cell = (w - pad * 2 - gap * (columns - 1)) / columns
                repeat(rows) { row ->
                    val top = row * dp(196f) + dp(8f)
                    for (c in 0 until columns) {
                        val left = pad + c * (cell + gap)
                        bars.add(RectF(left, top, left + cell, top + cell))
                        bars.add(RectF(left, top + cell + dp(10f), left + cell * 0.8f, top + cell + dp(22f)))
                        bars.add(RectF(left, top + cell + dp(28f), left + cell * 0.5f, top + cell + dp(38f)))
                    }
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        for (bar in bars) canvas.drawRoundRect(bar, radius, radius, base)
        if (animator?.isRunning == true) {
            // ten sam gradient, przesuwany z lewej na prawą; poza jego zasięgiem jest przezroczysty
            matrix.setTranslate(-width * 0.45f + width * 1.45f * shineFraction, 0f)
            shine.shader?.setLocalMatrix(matrix)
            for (bar in bars) canvas.drawRoundRect(bar, radius, radius, shine)
        }
    }

    private fun updateAnimation() {
        val shouldRun = isShown && windowVisibility == VISIBLE && PiterfyMotion.enabled()
        if (shouldRun && animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = PiterfySkeletonPlan.SHIMMER_PERIOD_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { shineFraction = it.animatedValue as Float; invalidate() }
                start()
            }
        } else if (!shouldRun) {
            animator?.cancel()
            animator = null
            invalidate()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(tick)
        probe = null
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
