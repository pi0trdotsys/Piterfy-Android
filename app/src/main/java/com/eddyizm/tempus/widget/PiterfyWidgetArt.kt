package com.eddyizm.tempus.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.eddyizm.tempus.ui.components.PiterfyCoverArtDrawable
import com.eddyizm.tempus.util.PiterfyAmbientCache
import com.eddyizm.tempus.util.PiterfyCoverArt
import com.eddyizm.tempus.util.PiterfyPlayerPalette

/**
 * Piterfy: obrazy rysowane dla widżetu (RemoteViews przyjmuje tylko bitmapy): pasek postępu w dowolnych kolorach, zamiennik braku okładki
 * i kolor okładki do zabarwienia widżetu. Wszystko lekkie i bez pracy na wątku sieciowym; analiza okładki to próbka 24 × 24 px
 * (tak samo jak w odtwarzaczu, [PiterfyPlayerPalette]), a wynik ląduje w pamięci podręcznej [PiterfyAmbientCache].
 */
object PiterfyWidgetArt {
    private const val BAR_W = 480
    private const val BAR_H = 8

    /** Pasek postępu: zaokrąglone tło w kolorze [track] i wypełnienie [fill] do [progress]/[max]. */
    @JvmStatic
    fun progressBitmap(progress: Int, max: Int, track: Int, fill: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(BAR_W, BAR_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = BAR_H / 2f
        paint.color = track
        canvas.drawRoundRect(RectF(0f, 0f, BAR_W.toFloat(), BAR_H.toFloat()), radius, radius, paint)
        val safeMax = if (max > 0) max else 1
        val done = (progress.coerceIn(0, safeMax).toFloat() / safeMax) * BAR_W
        if (done >= 1f) {
            paint.color = fill
            canvas.drawRoundRect(RectF(0f, 0f, maxOf(done, BAR_H.toFloat()), BAR_H.toFloat()), radius, radius, paint)
        }
        return bitmap
    }

    /** Zamiennik braku okładki: ten sam wygląd co w aplikacji ([PiterfyCoverArtDrawable]), narysowany na bitmapie [sizePx] × [sizePx]. */
    @JvmStatic
    @JvmOverloads
    fun placeholder(context: Context, podcast: Boolean, id: String?, title: String?, subtitle: String?, sizePx: Int = 256): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val drawable = PiterfyCoverArtDrawable.create(
            context,
            if (podcast) PiterfyCoverArt.Kind.PODCAST else PiterfyCoverArt.Kind.SONG,
            id, title, subtitle,
            (6 * context.resources.displayMetrics.density).toInt(),
            false,
        )
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    /**
     * Kolor okładki [coverId] do zabarwienia widżetu: z pamięci podręcznej albo, gdy znamy bitmapę, z próbki 24 × 24 px (i zapisany);
     * null, gdy nie wiadomo (wtedy widżet zostaje przy kolorach motywu systemu).
     */
    @JvmStatic
    fun ambientColor(context: Context, coverId: String?, art: Bitmap?): Int? {
        if (coverId.isNullOrEmpty()) return null
        PiterfyAmbientCache.get(context, coverId)?.let { return it }
        if (art == null || art.isRecycled) return null
        return runCatching {
            val side = PiterfyPlayerPalette.SAMPLE_SIDE
            val small = Bitmap.createScaledBitmap(art, side, side, true)
            val pixels = IntArray(side * side)
            small.getPixels(pixels, 0, side, 0, 0, side, side)
            if (small !== art) small.recycle()
            PiterfyPlayerPalette.dominant(pixels).also { PiterfyAmbientCache.put(context, coverId, it) }
        }.getOrNull()
    }
}
