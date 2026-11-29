package com.eddyizm.tempus.ui.components

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import com.eddyizm.tempus.util.PiterfyCoverArt
import com.eddyizm.tempus.util.PiterfyCoverShape
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Piterfy: zastępcza okładka rysowana na Canvasie ([PiterfyCoverArt.Spec]): gradient, delikatny wzór, monogram albo ikona.
 * Bez zasobów rastrowych, więc jest ostra w każdym rozmiarze; zaokrągla się tak samo jak załadowane okładki
 * ([PiterfyCoverShape.radiusPx]), a przy `circle` (zdjęcia wykonawców z `circleCrop`) jest kołem. Nadaje się na placeholder/fallback/error Glide.
 */
class PiterfyCoverArtDrawable(
    private val spec: PiterfyCoverArt.Spec,
    private val cornerBase: Int,
    private val density: Float,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val hairline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clip = Path()
    private val box = RectF()
    private var alphaValue = 255
    private var shapes: List<PiterfyCoverArt.Shape> = emptyList()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val rad = Math.toRadians(spec.angle.toDouble())
        val dx = cos(rad).toFloat() * w / 2f
        val dy = sin(rad).toFloat() * h / 2f
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        fill.shader = LinearGradient(cx - dx, cy - dy, cx + dx, cy + dy, spec.top, spec.bottom, Shader.TileMode.CLAMP)
        box.set(bounds)
        clip.reset()
        if (spec.circle) {
            clip.addOval(box, Path.Direction.CW)
        } else {
            val r = PiterfyCoverShape.radiusPx(min(bounds.width(), bounds.height()), cornerBase).toFloat()
            clip.addRoundRect(box, r, r, Path.Direction.CW)
        }
        shapes = PiterfyCoverArt.shapes(spec)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val size = min(b.width(), b.height())
        val save = canvas.save()
        canvas.clipPath(clip)
        fill.alpha = alphaValue
        canvas.drawRect(box, fill)

        val parts = PiterfyCoverArt.elements(size, spec.monogram.isNotEmpty(), spec.glyph != PiterfyCoverArt.Glyph.NONE)
        if (parts.pattern) drawPattern(canvas, b.left.toFloat(), b.top.toFloat(), b.width().toFloat(), b.height().toFloat())
        if (parts.monogram) drawMonogram(canvas, b, size, withGlyph = parts.glyph)
        if (parts.glyph) drawGlyph(canvas, b, size, centered = !parts.monogram)
        canvas.restoreToCount(save)

        // Subtelny obrys (nie krawędź): oddziela kafel od ciemnego tła, a na jasnym nie jest widoczny.
        if (size >= 40) {
            hairline.strokeWidth = (density * 0.75f).coerceAtLeast(1f)
            hairline.color = withAlpha(0xFFFFFFFF.toInt(), (0.10f * alphaValue / 255f))
            val inset = hairline.strokeWidth / 2f
            val inner = RectF(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset)
            if (spec.circle) canvas.drawOval(inner, hairline)
            else {
                val r = (PiterfyCoverShape.radiusPx(size, cornerBase) - inset).coerceAtLeast(0f)
                canvas.drawRoundRect(inner, r, r, hairline)
            }
        }
    }

    private fun drawPattern(canvas: Canvas, left: Float, top: Float, w: Float, h: Float) {
        val side = min(w, h)
        for (shape in shapes) {
            val a = shape.alpha * alphaValue / 255f
            when (shape) {
                is PiterfyCoverArt.Shape.Ring -> {
                    stroke.color = withAlpha(spec.accent, a)
                    stroke.strokeWidth = shape.width * side
                    canvas.drawCircle(left + shape.cx * w, top + shape.cy * h, shape.r * side, stroke)
                }
                is PiterfyCoverArt.Shape.Disc -> {
                    solid.color = withAlpha(spec.accent, a)
                    canvas.drawCircle(left + shape.cx * w, top + shape.cy * h, shape.r * side, solid)
                }
                is PiterfyCoverArt.Shape.Band -> {
                    stroke.color = withAlpha(spec.accent, a)
                    stroke.strokeWidth = shape.width * side
                    canvas.drawLine(left + shape.x0 * w, top + shape.y0 * h, left + shape.x1 * w, top + shape.y1 * h, stroke)
                }
            }
        }
    }

    private fun drawMonogram(canvas: Canvas, b: android.graphics.Rect, size: Int, withGlyph: Boolean) {
        text.color = withAlpha(spec.ink, 0.95f * alphaValue / 255f)
        text.textSize = size * PiterfyCoverArt.monogramScale(spec.monogram)
        val metrics = text.fontMetrics
        // Monogram trochę wyżej, gdy pod nim mieści się ikona.
        val centerY = b.exactCenterY() + if (withGlyph) -size * 0.04f else 0f
        canvas.drawText(spec.monogram, b.exactCenterX(), centerY - (metrics.ascent + metrics.descent) / 2f, text)
    }

    /** Ikona (nuta / mikrofon / lista / radio) w jednostkowym kwadracie; mała w rogu albo na środku, gdy nie ma monogramu. */
    private fun drawGlyph(canvas: Canvas, b: android.graphics.Rect, size: Int, centered: Boolean) {
        val s = if (centered) size * 0.46f else size * 0.17f
        val ox = if (centered) b.exactCenterX() - s / 2f else b.left + size * 0.12f
        val oy = if (centered) b.exactCenterY() - s / 2f else b.bottom - size * 0.12f - s
        val color = withAlpha(spec.ink, (if (centered) 0.92f else 0.70f) * alphaValue / 255f)
        stroke.color = color
        stroke.strokeWidth = s * 0.09f
        solid.color = color
        fun x(u: Float) = ox + u * s
        fun y(u: Float) = oy + u * s
        when (spec.glyph) {
            PiterfyCoverArt.Glyph.NOTE -> {
                canvas.drawCircle(x(0.28f), y(0.76f), s * 0.17f, solid)
                canvas.drawLine(x(0.44f), y(0.74f), x(0.44f), y(0.14f), stroke)
                val flag = Path().apply {
                    moveTo(x(0.44f), y(0.14f))
                    cubicTo(x(0.60f), y(0.20f), x(0.78f), y(0.28f), x(0.76f), y(0.50f))
                }
                stroke.style = Paint.Style.STROKE
                canvas.drawPath(flag, stroke)
            }
            PiterfyCoverArt.Glyph.MIC -> {
                val capsule = RectF(x(0.36f), y(0.06f), x(0.64f), y(0.56f))
                canvas.drawRoundRect(capsule, s * 0.14f, s * 0.14f, solid)
                val cup = RectF(x(0.24f), y(0.30f), x(0.76f), y(0.72f))
                canvas.drawArc(cup, 0f, 180f, false, stroke)
                canvas.drawLine(x(0.50f), y(0.72f), x(0.50f), y(0.92f), stroke)
                canvas.drawLine(x(0.36f), y(0.92f), x(0.64f), y(0.92f), stroke)
            }
            PiterfyCoverArt.Glyph.LIST -> {
                for (i in 0..2) {
                    val yy = y(0.24f + 0.26f * i)
                    canvas.drawCircle(x(0.14f), yy, s * 0.05f, solid)
                    canvas.drawLine(x(0.30f), yy, x(0.90f - 0.12f * (i % 2)), yy, stroke)
                }
            }
            PiterfyCoverArt.Glyph.RADIO -> {
                canvas.drawCircle(x(0.5f), y(0.62f), s * 0.07f, solid)
                for (i in 1..2) {
                    val r = s * (0.18f * i + 0.06f)
                    val arc = RectF(x(0.5f) - r, y(0.62f) - r, x(0.5f) + r, y(0.62f) + r)
                    canvas.drawArc(arc, 215f, 110f, false, stroke)
                }
            }
            PiterfyCoverArt.Glyph.NONE -> Unit
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = ((color ushr 24) * alpha.coerceIn(0f, 1f) + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    override fun setAlpha(alpha: Int) { alphaValue = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { fill.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getConstantState(): ConstantState = object : ConstantState() {
        override fun newDrawable(): Drawable = PiterfyCoverArtDrawable(spec, cornerBase, density)
        override fun getChangingConfigurations(): Int = 0
    }

    companion object {
        /** Tryb motywu dla kafla: jasny, ciemny albo OLED (przy ciemnym motywie z „prawdziwą czernią”). */
        @JvmStatic
        fun modeOf(context: Context, oledEnabled: Boolean): PiterfyCoverArt.Mode {
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            return when {
                !night -> PiterfyCoverArt.Mode.LIGHT
                oledEnabled -> PiterfyCoverArt.Mode.OLED
                else -> PiterfyCoverArt.Mode.DARK
            }
        }

        @JvmStatic
        @JvmOverloads
        fun create(
            context: Context,
            kind: PiterfyCoverArt.Kind,
            id: String?,
            title: String?,
            subtitle: String?,
            cornerBase: Int,
            oledEnabled: Boolean,
            circle: Boolean = false,
        ): PiterfyCoverArtDrawable {
            val spec = PiterfyCoverArt.spec(kind, id, title, subtitle, modeOf(context, oledEnabled), circle)
            return PiterfyCoverArtDrawable(spec, cornerBase, context.resources.displayMetrics.density)
        }
    }
}

/** Piterfy: jednolity, zaokrąglony kafel w kolorze okładki (placeholder podczas ładowania): ta sama krzywizna co gotowa okładka. */
class PiterfyCoverTileDrawable(private val color: Int, private val cornerBase: Int, private val circle: Boolean = false) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@PiterfyCoverTileDrawable.color }
    private val box = RectF()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        box.set(b)
        if (circle) {
            canvas.drawOval(box, paint)
            return
        }
        val r = PiterfyCoverShape.radiusPx(min(b.width(), b.height()), cornerBase).toFloat()
        canvas.drawRoundRect(box, r, r, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getConstantState(): ConstantState = object : ConstantState() {
        override fun newDrawable(): Drawable = PiterfyCoverTileDrawable(color, cornerBase, circle)
        override fun getChangingConfigurations(): Int = 0
    }
}
