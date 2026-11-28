package com.eddyizm.tempus.ui.components

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.PiterfySmartPlayback
import com.eddyizm.tempus.util.PiterfyTv
import com.eddyizm.tempus.util.PiterfyWhyClient
import com.eddyizm.tempus.util.PiterfyWhyModel
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: wiersz „Dlaczego to polecone?” pod tytułem w pełnym odtwarzaczu: zdanie z powodem (lokalnym dla utworów polecanych
 * przez inteligentne odtwarzanie, z serwera dla odkryć) i dwa przyciski „Mniej takich” / „Więcej takich”. Wiersz jest ukryty,
 * dopóki nie ma powodu; zapytanie do serwera idzie w tle i przy błędzie albo 404 nic się nie pojawia. Co robią przyciski, ustala
 * fragment odtwarzacza ([Listener]), bo tam są ocena, gwiazdka, „Cofnij” i przejście do następnego utworu.
 * Na telewizorze wiersza nie ma (pilot nie ma gdzie go sensownie sfokusować, a „Cofnij” jest tam osobno).
 */
@OptIn(markerClass = [UnstableApi::class])
class PiterfyWhyRow private constructor(context: Context) : LinearLayout(context) {
    interface Listener {
        fun onLess(why: PiterfyWhyModel.Why)
        fun onMore(why: PiterfyWhyModel.Why)
    }

    private val reasonView = TextView(context)
    private val lessButton = button(context, R.string.piterfy_why_less)
    private val moreButton = button(context, R.string.piterfy_why_more)
    private var request: PiterfyWhyClient.Request? = null
    private var currentId: String? = null
    private var why: PiterfyWhyModel.Why? = null
    private var listener: Listener? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        val side = dp(16)
        reasonView.apply {
            gravity = Gravity.CENTER
            textSize = 12.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(side, 0, side, 0)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFB3B3B3.toInt()))
        }
        addView(reasonView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val buttons = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        buttons.addView(lessButton, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        buttons.addView(moreButton, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginStart = dp(8) })
        addView(buttons, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setPadding(0, dp(2), 0, dp(4))
        lessButton.setOnClickListener { why?.let { w -> listener?.onLess(w) } }
        moreButton.setOnClickListener { why?.let { w -> listener?.onMore(w) } }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun button(context: Context, label: Int) = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
        setText(label)
        isAllCaps = false
        textSize = 12.5f
        minHeight = 0
        minimumHeight = 0
        insetTop = 0
        insetBottom = 0
    }

    /**
     * Pokazuje powód dla utworu [songId] ([music] = false dla podcastów i radia: wtedy nic). Lokalny powód jest od ręki, odpowiedź
     * serwera (jeśli to odkrycie) wymienia go, gdy utwór na ekranie jest wciąż ten sam.
     */
    fun bind(songId: String?, music: Boolean, listener: Listener?) {
        request?.cancel()
        request = null
        this.listener = listener
        currentId = songId
        show(null)
        if (songId.isNullOrEmpty() || !music) return
        val local = PiterfySmartPlayback.reasonFor(songId)
        show(PiterfyWhyModel.merge(null, local))
        request = PiterfyWhyClient.load(songId) { server ->
            if (currentId == songId) show(PiterfyWhyModel.merge(server, local))
        }
    }

    /** Odpina zapytanie i ukrywa wiersz (zniszczenie widoku odtwarzacza). */
    fun release() {
        request?.cancel()
        request = null
        listener = null
        currentId = null
        show(null)
    }

    private fun show(value: PiterfyWhyModel.Why?) {
        why = value
        if (value == null) {
            visibility = View.GONE
            return
        }
        reasonView.text = value.reason
        contentDescription = value.reason
        lessButton.isEnabled = true
        moreButton.isEnabled = true
        visibility = View.VISIBLE
    }

    companion object {
        /** Dokłada wiersz zaraz pod [anchor] (w pionowym kontenerze); null na telewizorze albo w innym układzie. */
        @JvmStatic
        fun install(anchor: View): PiterfyWhyRow? {
            if (PiterfyTv.isTelevision()) return null
            val parent = anchor.parent as? LinearLayout ?: return null
            if (parent.orientation != LinearLayout.VERTICAL) return null
            val row = PiterfyWhyRow(anchor.context)
            parent.addView(row, parent.indexOfChild(anchor) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return row
        }
    }
}
