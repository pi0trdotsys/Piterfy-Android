package com.eddyizm.tempus.ui.components

import android.content.Context
import android.util.AttributeSet
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyConnectionPlan.Banner
import com.eddyizm.tempus.util.PiterfyMotion
import com.eddyizm.tempus.util.PiterfyTokens
import com.google.android.material.button.MaterialButton

/**
 * Piterfy: jedna belka stanu u góry ekranu: „Brak połączenia” albo „Serwer nie odpowiada”, z przyciskiem „Spróbuj ponownie”
 * (i „Pobrane” przy braku sieci), a po powrocie połączenia na chwilę „Połączono” i znika sama.
 *
 * Nie zasłania nagłówka ekranu: [onContentHeight] podaje wysokość paska (bez systemowego paska stanu), a MainActivity o tyle
 * przesuwa zawartość w dół, więc nagłówek zaczyna się tam, gdzie belka się kończy. Stan dostaje z [render].
 */
class PiterfyConnectionBanner @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    /** Wysokość paska bez pola pod paskiem stanu: 0, gdy belka jest schowana. */
    var onContentHeight: ((Int) -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onDownloads: (() -> Unit)? = null

    private val rowHeight = PiterfyTokens.dimen(context, R.dimen.piterfy_banner_row)
    private var statusInset = 0
    private var shown: Banner = Banner.HIDDEN

    private val message = TextView(context).apply {
        setTextAppearance(R.style.TextAppearance_Piterfy_Caption)
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val downloads = action(R.string.piterfy_conn_downloads) { onDownloads?.invoke() }
    private val retry = action(R.string.piterfy_err_action_retry) { onRetry?.invoke() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        setPadding(PiterfyTokens.space(context, PiterfyTokens.Space.L), 0, PiterfyTokens.space(context, PiterfyTokens.Space.XS), 0)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        addView(message, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(downloads, LayoutParams(LayoutParams.WRAP_CONTENT, rowHeight))
        addView(retry, LayoutParams(LayoutParams.WRAP_CONTENT, rowHeight))

        // pole pod paskiem stanu systemu: belka sięga do samej krawędzi ekranu, tekst zaczyna się pod paskiem
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            statusInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            applyHeight()
            insets
        }
    }

    private fun action(label: Int, onClick: () -> Unit) =
        MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            setText(label)
            isAllCaps = false
            setTextAppearance(R.style.TextAppearance_Piterfy_Caption)
            typeface = Typeface.DEFAULT_BOLD
            minimumWidth = 0
            minimumHeight = 0
            insetTop = 0
            insetBottom = 0
            setPadding(PiterfyTokens.space(context, PiterfyTokens.Space.S), 0, PiterfyTokens.space(context, PiterfyTokens.Space.S), 0)
            setOnClickListener { onClick() }
        }

    /** Pokazuje belkę w danym stanie (HIDDEN chowa ją). */
    fun render(banner: Banner) {
        if (banner == shown) return
        val previous = shown
        shown = banner
        if (banner == Banner.HIDDEN) {
            onContentHeight?.invoke(0)
            if (PiterfyMotion.enabled() && isShown) {
                animate().alpha(0f).setDuration(PiterfyMotion.FAST).withEndAction { if (shown == Banner.HIDDEN) visibility = GONE }.start()
            } else visibility = GONE
            return
        }

        // brak sieci to ostrzeżenie (bursztyn), awaria serwera błąd, powrót połączenia akcent
        val tone = when (banner) {
            Banner.RECOVERED -> PiterfyTokens.Tone.ACCENT
            Banner.OFFLINE -> PiterfyTokens.Tone.WARNING
            else -> PiterfyTokens.Tone.ERROR
        }
        setBackgroundColor(PiterfyTokens.container(context, tone))
        val onColor = PiterfyTokens.onContainer(context, tone)
        message.setTextColor(onColor)
        downloads.setTextColor(onColor)
        retry.setTextColor(onColor)
        message.setText(when (banner) {
            Banner.OFFLINE -> R.string.piterfy_err_offline_title
            Banner.SERVER_DOWN -> R.string.piterfy_err_unreachable_title
            else -> R.string.piterfy_conn_connected
        })
        downloads.visibility = if (banner == Banner.OFFLINE) VISIBLE else GONE
        retry.visibility = if (banner == Banner.RECOVERED) GONE else VISIBLE

        applyHeight()
        onContentHeight?.invoke(rowHeight)
        if (previous == Banner.HIDDEN) {
            visibility = VISIBLE
            if (PiterfyMotion.enabled()) {
                alpha = 0f
                animate().alpha(1f).setDuration(PiterfyMotion.NORMAL).start()
            } else alpha = 1f
        } else {
            visibility = VISIBLE
            animate().cancel()
            alpha = 1f
        }
    }

    // wysokość to wysokość wiersza plus pole pod paskiem stanu (WRAP_CONTENT, więc wystarczy górny margines wewnętrzny)
    private fun applyHeight() {
        setPadding(paddingLeft, statusInset, paddingRight, 0)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ViewCompat.requestApplyInsets(this)
    }
}
