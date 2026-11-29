package com.eddyizm.tempus.ui.components

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatTextView
import com.eddyizm.tempus.util.PiterfyDjFeatures
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: dyskretny podpis „128 BPM · 8A” (tempo i tonacja w kole Camelota) zaraz pod linią jakości źródła w pełnym odtwarzaczu.
 * Pojawia się tylko, gdy serwer przeanalizował utwór i jest pewny tempa albo tonacji; w innym razie jest ukryty (cicho, bez
 * zapytań na pierwszym planie). Nie jest klikalny ani fokusowalny, więc nic nie zmienia w obsłudze dotykiem i pilotem.
 */
class PiterfyDjBadge private constructor(context: Context) : AppCompatTextView(context) {
    private var currentId: String? = null
    private var watch: PiterfyDjFeatures.Watch? = null

    init {
        visibility = View.GONE
        gravity = Gravity.CENTER
        textSize = 11f
        isFocusable = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        val vertical = (2 * resources.displayMetrics.density + 0.5f).toInt()
        setPadding(0, vertical, 0, vertical)
        setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFB3B3B3.toInt()))
        alpha = 0.8f
    }

    /** Pokazuje podpis dla [songId] ([music] = false dla podcastów i radia: wtedy nic). */
    fun bind(songId: String?, music: Boolean) {
        watch?.cancel(); watch = null
        currentId = songId
        visibility = View.GONE
        if (songId.isNullOrEmpty() || !music) return
        watch = PiterfyDjFeatures.whenReady(songId) { features ->
            if (currentId != songId) return@whenReady
            val badge = features.badge() ?: return@whenReady
            text = badge
            contentDescription = badge
            visibility = View.VISIBLE
        }
    }

    fun release() { watch?.cancel(); watch = null; currentId = null }

    companion object {
        /** Dokłada podpis zaraz pod [anchor] (w pionowym kontenerze); null w innym układzie. */
        @JvmStatic
        fun install(anchor: View): PiterfyDjBadge? {
            val parent = anchor.parent as? LinearLayout ?: return null
            if (parent.orientation != LinearLayout.VERTICAL) return null
            val badge = PiterfyDjBadge(anchor.context)
            parent.addView(badge, parent.indexOfChild(anchor) + 1,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return badge
        }
    }
}
