package com.eddyizm.tempus.glide

import android.graphics.Bitmap
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import com.bumptech.glide.load.resource.bitmap.TransformationUtils
import com.eddyizm.tempus.util.PiterfyCoverShape
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.min

/**
 * Piterfy: zaokrąglenie okładki proporcjonalne do jej rozmiaru ([PiterfyCoverShape.radiusPx]). Zwykłe `RoundedCorners(12)`
 * daje 12 px zarówno na miniaturze 150 px, jak i na okładce 1000 px, więc duże okładki wyglądały na ostre. Tu miniatury
 * zostają jak dotąd (ustawienie użytkownika to dolna granica), a duże zaokrąglają się tak samo „miękko”.
 */
class PiterfyRoundedCorners(private val base: Int) : BitmapTransformation() {
    override fun transform(pool: BitmapPool, toTransform: Bitmap, outWidth: Int, outHeight: Int): Bitmap {
        if (base <= 1) return toTransform
        val radius = PiterfyCoverShape.radiusPx(min(outWidth, outHeight), base).toFloat()
        return TransformationUtils.roundedCorners(pool, toTransform, radius, radius, radius, radius)
    }

    override fun equals(other: Any?): Boolean = other is PiterfyRoundedCorners && other.base == base

    override fun hashCode(): Int = ID.hashCode() * 31 + base

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update(ID_BYTES)
        messageDigest.update(ByteBuffer.allocate(4).putInt(base).array())
    }

    private companion object {
        const val ID = "eu.prosinski.piterfy.PiterfyRoundedCorners.v1"
        val ID_BYTES: ByteArray = ID.toByteArray(Charsets.UTF_8)
    }
}
