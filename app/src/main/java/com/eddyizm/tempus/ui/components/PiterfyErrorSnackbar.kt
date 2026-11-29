package com.eddyizm.tempus.ui.components

import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.util.PiterfyErrorExplainer
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyTv
import com.google.android.material.snackbar.Snackbar

/**
 * Piterfy: pasek z błędem po ludzku (tytuł, wskazówka, kod techniczny) i jedną akcją z [PiterfyErrorExplainer.Action].
 * Siedzi nad mini odtwarzaczem jak pozostałe paski. Na telewizorze zostaje dłużej i ma fokus na akcji, bo pilot sam tam nie trafi.
 */
@OptIn(markerClass = [UnstableApi::class])
object PiterfyErrorSnackbar {
    private const val TV_HIDE_MS = 12_000L

    /** Tekst komunikatu: tytuł, wskazówka i (jeśli jest) kod. */
    @JvmStatic
    fun message(context: Context, e: PiterfyErrorExplainer.Explanation): String {
        val title = context.getString(e.titleRes)
        val hint = context.getString(e.hintRes)
        return if (e.code != null) {
            context.getString(com.eddyizm.tempus.R.string.piterfy_err_message_code, title, hint, e.code)
        } else {
            context.getString(com.eddyizm.tempus.R.string.piterfy_err_message, title, hint)
        }
    }

    /** Pokazuje pasek; akcja pojawia się tylko, gdy wyjaśnienie ją przewiduje i podano [onAction]. [anchored]: nad mini odtwarzaczem/nawigacją. */
    @JvmStatic
    @JvmOverloads
    fun show(host: View, e: PiterfyErrorExplainer.Explanation, onAction: Runnable?, anchored: Boolean = true) {
        val tv = PiterfyTv.isTelevision()
        val snackbar = Snackbar.make(host, message(host.context, e), if (tv) Snackbar.LENGTH_INDEFINITE else Snackbar.LENGTH_LONG)
        snackbar.view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.maxLines = 5
        // Na ekranie logowania dolna nawigacja jest ukryta, więc tam pasek nie ma się do czego kotwiczyć
        if (anchored) activityOf(host.context)?.getSnackbarAnchor()?.let { snackbar.setAnchorView(it) }
        val hasAction = e.action != PiterfyErrorExplainer.Action.NONE && onAction != null
        if (hasAction) {
            snackbar.setAction(e.action.labelRes) {
                PiterfyHaptics.confirm(it)
                onAction!!.run()
            }
        }
        PiterfyHaptics.tick(host)
        if (tv) showForRemote(snackbar, host, hasAction)
        snackbar.show()
    }

    private fun showForRemote(snackbar: Snackbar, host: View, hasAction: Boolean) {
        val previous = host.rootView.findFocus()
        val hide = Runnable { if (snackbar.isShown) snackbar.dismiss() }
        snackbar.view.postDelayed(hide, TV_HIDE_MS)
        snackbar.addCallback(object : Snackbar.Callback() {
            override fun onShown(sb: Snackbar) {
                if (hasAction) sb.view.findViewById<View>(com.google.android.material.R.id.snackbar_action)?.requestFocus()
            }

            override fun onDismissed(sb: Snackbar, event: Int) {
                sb.view.removeCallbacks(hide)
                if (previous != null && previous.isAttachedToWindow && previous.isShown) previous.requestFocus()
            }
        })
    }

    private fun activityOf(context: Context): MainActivity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is MainActivity) return c
            c = c.baseContext
        }
        return null
    }
}
