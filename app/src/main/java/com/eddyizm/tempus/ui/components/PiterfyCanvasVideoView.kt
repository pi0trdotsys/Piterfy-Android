package com.eddyizm.tempus.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyCanvasClips
import kotlin.math.max

/**
 * Piterfy: film Canvasu pod pełnym odtwarzaczem. Warstwy od spodu: plakat klipu, wideo i zamrożona ostatnia klatka poprzedniego
 * klipu, która zanika nad nowym. Jest tylko jeden odtwarzacz i jeden dekoder, zbudowany z samego wideo: nie ma ścieżki dźwięku
 * ani audio focusu, więc nie może przerwać muzyki. Wszystko zakrywa widok w proporcji 9:16 przycięte do środka.
 */
@OptIn(UnstableApi::class)
class PiterfyCanvasVideoView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private val poster = ImageView(context).apply { id = R.id.player_canvas_poster }
    private val texture = TextureView(context)
    private val freeze = ImageView(context).apply { visibility = GONE }
    private var player: ExoPlayer? = null
    private var media: PiterfyCanvasClips.Media? = null
    private var running = false
    private var awake = false       // panel otwarty: wolno trzymać dekoder
    private var drawn = false       // wideo bieżącego klipu pokazało już klatkę

    init {
        for (child in listOf(poster, texture, freeze)) {
            (child as? ImageView)?.scaleType = ImageView.ScaleType.CENTER_CROP
            addView(child, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        }
        texture.isOpaque = false    // przed pierwszą klatką widać plakat
        texture.alpha = 0f
    }

    /** Dzieci mają 9:16 i zakrywają cały widok; nadmiar wychodzi poza krawędzie. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val cw = max(w, (h * 9 + 15) / 16)
        val ch = max(h, (w * 16 + 8) / 9)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
    }

    fun show(next: PiterfyCanvasClips.Media) {
        cover()
        media = next
        drawn = false
        poster.setImageBitmap(next.poster)
        texture.alpha = 0f
        if (awake) play() else release()
        if (next.video == null || !awake) uncover()
    }

    /** Zamraża to, co widać, żeby nowy klip wszedł przenikaniem. */
    private fun cover() {
        if (media == null || width == 0) return
        freeze.animate().cancel()
        if (drawn) frame()?.let { freeze.setImageBitmap(it) } ?: freeze.setImageDrawable(poster.drawable)
        else if (freeze.visibility != VISIBLE) freeze.setImageDrawable(poster.drawable)
        freeze.alpha = 1f
        freeze.visibility = VISIBLE
    }

    private fun frame(): Bitmap? = if (!texture.isAvailable) null else runCatching { texture.getBitmap(texture.width / 2, texture.height / 2) }.getOrNull()

    private fun uncover() {
        if (freeze.visibility != VISIBLE) return
        freeze.animate().alpha(0f).setDuration(FADE_MS).withEndAction { freeze.visibility = GONE; freeze.setImageDrawable(null) }.start()
    }

    private fun play() {
        val video = media?.video ?: run { release(); return }
        val p = player ?: build().also { player = it }
        p.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(video)))
        p.playWhenReady = running
        p.prepare()
    }

    private fun build(): ExoPlayer {
        val app = context.applicationContext
        val onlyVideo = RenderersFactory { handler, listener, _, _, _ ->
            arrayOf<Renderer>(MediaCodecVideoRenderer.Builder(app).setEnableDecoderFallback(true).setEventHandler(handler).setEventListener(listener)
                .setMaxDroppedFramesToNotify(50).build())
        }
        return ExoPlayer.Builder(app, onlyVideo).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            setVideoTextureView(texture)
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() { if (!drawn) { drawn = true; texture.alpha = 1f; uncover() } }
                override fun onPlayerError(error: PlaybackException) { release(); uncover() }   // zostaje plakat
            })
        }
    }

    /** Film rusza się tylko przy rozwiniętym panelu i grającej muzyce; inaczej stoi na klatce. */
    fun setRunning(value: Boolean) {
        running = value
        player?.playWhenReady = value
    }

    /** Zwinięty panel oddaje dekoder; po ponownym otwarciu widać plakat, a potem film. */
    fun setAwake(value: Boolean) {
        if (awake == value) return
        awake = value
        if (value) { if (media != null) play() } else release()
    }

    private fun release() {
        player?.release()
        player = null
        drawn = false
        texture.alpha = 0f
    }

    fun clear() {
        release()
        freeze.animate().cancel()
        media = null
        poster.setImageDrawable(null)
        freeze.setImageDrawable(null)
        freeze.visibility = View.GONE
    }

    override fun onDetachedFromWindow() { release(); awake = false; super.onDetachedFromWindow() }

    private companion object { const val FADE_MS = 700L }
}
