package com.eddyizm.tempus.ui.components

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyConnectionPlan.Banner
import com.eddyizm.tempus.util.PiterfyMotion
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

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

    private val rowHeight = dp(40)
    private var statusInset = 0
    private var shown: Banner = Banner.HIDDEN

    private val message = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val downloads = action(R.string.piterfy_conn_downloads) { onDownloads?.invoke() }
    private val retry = action(R.string.piterfy_conn_retry) { onRetry?.invoke() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        setPadding(dp(16), 0, dp(4), 0)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            minimumWidth = 0
            minimumHeight = 0
            insetTop = 0
            insetBottom = 0
            setPadding(dp(10), 0, dp(10), 0)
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

        val (container, content) = when (banner) {
            Banner.RECOVERED -> com.google.android.material.R.attr.colorPrimaryContainer to com.google.android.material.R.attr.colorOnPrimaryContainer
            else -> com.google.android.material.R.attr.colorErrorContainer to com.google.android.material.R.attr.colorOnErrorContainer
        }
        setBackgroundColor(MaterialColors.getColor(this, container))
        val onColor = MaterialColors.getColor(this, content)
        message.setTextColor(onColor)
        downloads.setTextColor(onColor)
        retry.setTextColor(onColor)
        message.setText(when (banner) {
            Banner.OFFLINE -> R.string.piterfy_conn_offline
            Banner.SERVER_DOWN -> R.string.piterfy_conn_server_down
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

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
