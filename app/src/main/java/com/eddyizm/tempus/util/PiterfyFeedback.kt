package com.eddyizm.tempus.util

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.util.UnstableApi
import com.eddyizm.tempus.R
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.ui.components.PiterfyErrorSnackbar
import com.eddyizm.tempus.ui.components.PiterfyUndo
import com.google.android.material.snackbar.Snackbar
import java.lang.ref.WeakReference

/**
 * Piterfy: jedyne miejsce, które pokazuje użytkownikowi krótkie komunikaty. Zamiast ~145 rozproszonych toastów (każdy z własnym
 * czasem, bez „Cofnij”, bez kotwicy nad odtwarzaczem i bez ogłaszania przez TalkBack) są cztery rodzaje o jednym zachowaniu:
 *
 * - [info], [success] – krótki pasek (2,5 s); wersje `...Long` dla dłuższego tekstu (4,5 s),
 * - [error] – dłuższy pasek (4,5 s, do 5 linii); z akcją „Spróbuj ponownie” albo z wyjaśnieniem z [PiterfyErrorExplainer],
 * - [undo] – pasek z akcją „Cofnij”.
 *
 * Zasady wspólne: pasek siedzi nad mini odtwarzaczem albo dolną nawigacją ([MainActivity.getSnackbarAnchor]), w arkuszu lub oknie
 * dialogowym — wewnątrz niego (inaczej zasłoniłby go ekran dialogu), jest ogłaszany czytnikowi ekranu (błąd natychmiast, reszta
 * grzecznie), a sukces i błąd dają lekki impuls. Toast zostaje wyłącznie zapasem tam, gdzie paska nie da się pokazać: kontekst bez
 * aktywności (serwis, odbiornik) albo okno inne niż aplikacji, które przejęło fokus (np. zwykły AlertDialog bez fragmentu).
 *
 * Toast.makeText poza tym plikiem jest zabroniony (test `PiterfyFeedbackGuardTest`).
 */
@OptIn(markerClass = [UnstableApi::class])
object PiterfyFeedback {
    enum class Kind { INFO, SUCCESS, ERROR }

    const val SHORT_MS = 2_500
    const val LONG_MS = 4_500

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var foreground: WeakReference<Activity>? = null
    private var started = 0
    private var installed = false
    private var pendingAfterRestart = 0

    /** Aktywność aplikacji, która jest teraz na ekranie, albo null (wtedy komunikat spadłby na zapasowy toast). */
    @JvmStatic
    fun foregroundActivity(): Activity? = foreground?.get()

    /**
     * Czy któryś ekran aplikacji jest widoczny, także pod systemowym oknem (np. prośbą o zgodę), gdy [foregroundActivity] jest
     * null. Wołać w wątku głównym.
     */
    @JvmStatic
    fun appVisible(): Boolean = started > 0

    /** Zapamiętuje wierzchnią aktywność, żeby komunikat z kontekstu aplikacji (np. [com.eddyizm.tempus.App.getContext]) też trafił na pasek. */
    @JvmStatic
    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                foreground = WeakReference(activity)
                val pending = pendingAfterRestart
                if (pending != 0) {
                    pendingAfterRestart = 0
                    // okno dostaje fokus chwilę po wznowieniu, a pasek bez fokusu zszedłby do zapasowego Toastu
                    main.postDelayed({ success(activity, pending) }, 600)
                }
            }
            override fun onActivityPaused(activity: Activity) { if (foreground?.get() === activity) foreground = null }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) { started++ }
            override fun onActivityStopped(activity: Activity) { started-- }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Komunikat „po restarcie”: pokaże się po odtworzeniu aktywności (np. po `recreate()` przy przywracaniu ustawień domyślnych). */
    @JvmStatic
    fun showAfterRestart(@StringRes message: Int) {
        pendingAfterRestart = message
    }

    // ── krótkie komunikaty ──

    @JvmStatic fun info(context: Context?, @StringRes message: Int) = show(context, str(context, message), Kind.INFO, false)
    @JvmStatic fun info(context: Context?, message: CharSequence?) = show(context, message, Kind.INFO, false)
    @JvmStatic fun infoLong(context: Context?, @StringRes message: Int) = show(context, str(context, message), Kind.INFO, true)
    @JvmStatic fun infoLong(context: Context?, message: CharSequence?) = show(context, message, Kind.INFO, true)

    @JvmStatic fun success(context: Context?, @StringRes message: Int) = show(context, str(context, message), Kind.SUCCESS, false)
    @JvmStatic fun success(context: Context?, message: CharSequence?) = show(context, message, Kind.SUCCESS, false)
    @JvmStatic fun successLong(context: Context?, @StringRes message: Int) = show(context, str(context, message), Kind.SUCCESS, true)
    @JvmStatic fun successLong(context: Context?, message: CharSequence?) = show(context, message, Kind.SUCCESS, true)

    // ── błędy ──

    @JvmStatic fun error(context: Context?, @StringRes message: Int) = show(context, str(context, message), Kind.ERROR, true)
    @JvmStatic fun error(context: Context?, message: CharSequence?) = show(context, message, Kind.ERROR, true)

    /** Błąd z akcją „Spróbuj ponownie” wołającą [retry]. */
    @JvmStatic
    fun error(context: Context?, message: CharSequence?, retry: Runnable?) {
        val label = context?.getString(R.string.piterfy_err_action_retry)
        show(context, message, Kind.ERROR, true, label, retry)
    }

    /** Błąd po ludzku: tytuł, wskazówka i (jeśli jest) kod z [PiterfyErrorExplainer]; akcja tylko, gdy wyjaśnienie ją przewiduje i podano [onAction]. */
    @JvmStatic
    @JvmOverloads
    fun error(context: Context?, t: Throwable?, source: PiterfyErrorExplainer.Source, onAction: Runnable? = null) {
        val ctx = context ?: return
        val online = runCatching { com.eddyizm.tempus.subsonic.utils.CacheUtil.isConnected() }.getOrDefault(true)
        val explanation = PiterfyErrorExplainer.explain(PiterfyErrorExplainer.failureOf(source, t, online))
        runOnMain {
            val host = hostFor(ctx)
            if (host == null) {
                toast(ctx, PiterfyErrorSnackbar.message(ctx, explanation), true)
            } else if (host.mainWindow) {
                PiterfyErrorSnackbar.show(host.view, explanation, onAction, true)
            } else {
                val action = explanation.action
                val label = if (action != PiterfyErrorExplainer.Action.NONE && onAction != null) ctx.getString(action.labelRes) else null
                display(host, PiterfyErrorSnackbar.message(ctx, explanation), Kind.ERROR, true, label, onAction)
            }
        }
    }

    // ── „Cofnij” ──

    /** Komunikat z akcją „Cofnij” (usunięcie, wyczyszczenie, ocena). */
    @JvmStatic
    fun undo(context: Context?, message: CharSequence?, onUndo: Runnable) {
        val ctx = context ?: return
        if (message.isNullOrEmpty()) return
        runOnMain {
            val host = hostFor(ctx)
            when {
                host == null -> toast(ctx, message, false)
                host.mainWindow -> PiterfyUndo.show(host.view, message, onUndo)
                else -> display(host, message, Kind.INFO, true, ctx.getString(R.string.song_bottom_sheet_undo), onUndo)
            }
        }
    }

    // ── rdzeń ──

    @JvmStatic
    @JvmOverloads
    fun show(
        context: Context?,
        message: CharSequence?,
        kind: Kind,
        lengthy: Boolean,
        actionLabel: CharSequence? = null,
        action: Runnable? = null,
    ) {
        val ctx = context ?: return
        if (message.isNullOrEmpty()) return
        runOnMain {
            val host = hostFor(ctx)
            if (host == null) toast(ctx, message, lengthy || kind == Kind.ERROR) else display(host, message, kind, lengthy, actionLabel, action)
        }
    }

    private fun display(host: Host, message: CharSequence, kind: Kind, lengthy: Boolean, actionLabel: CharSequence?, action: Runnable?) {
        val tv = PiterfyTv.isTelevision()
        val ms = durationMs(kind, lengthy, actionLabel != null)
        val snackbar = Snackbar.make(host.view, message, if (tv) Snackbar.LENGTH_LONG else ms)
        snackbar.view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.maxLines = 5
        // czytnik ekranu: błąd od razu, resztę grzecznie (po bieżącej wypowiedzi)
        ViewCompat.setAccessibilityLiveRegion(
            snackbar.view,
            if (kind == Kind.ERROR) ViewCompat.ACCESSIBILITY_LIVE_REGION_ASSERTIVE else ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE,
        )
        if (host.mainWindow) (activityOf(host.view.context) as? MainActivity)?.getSnackbarAnchor()?.let { snackbar.setAnchorView(it) }
        if (actionLabel != null && action != null) {
            snackbar.setAction(actionLabel) {
                PiterfyHaptics.confirm(it)
                action.run()
            }
        }
        when (kind) {
            Kind.SUCCESS -> PiterfyHaptics.confirm(host.view)
            Kind.ERROR -> PiterfyHaptics.reject(host.view)
            Kind.INFO -> Unit
        }
        snackbar.show()
    }

    /** Jak długo pasek jest widoczny: błąd, dłuższy tekst i komunikat z akcją zostają dłużej niż zwykła krótka informacja. */
    internal fun durationMs(kind: Kind, lengthy: Boolean, hasAction: Boolean): Int =
        if (lengthy || kind == Kind.ERROR || hasAction) LONG_MS else SHORT_MS

    // ── gdzie pokazać ──

    private class Host(val view: View, val mainWindow: Boolean)

    private fun hostFor(context: Context): Host? {
        val activity = activityOf(context) ?: foreground?.get() ?: return null
        if (activity.isFinishing || activity.isDestroyed) return null
        // okno dialogu/arkusza opartego na DialogFragment: pasek żyje w nim, inaczej zasłoni go dialog
        (activity as? FragmentActivity)?.let { fa ->
            topDialog(fa.supportFragmentManager.fragments)?.dialog?.window?.decorView
                ?.findViewById<View>(android.R.id.content)?.let { return Host(it, false) }
        }
        // inne okno przejęło fokus (zwykły AlertDialog, menu) – pasek byłby pod nim
        if (!activity.hasWindowFocus()) return null
        val content = activity.findViewById<View>(android.R.id.content) ?: return null
        return Host(content, activity is MainActivity)
    }

    private fun topDialog(fragments: List<Fragment>): DialogFragment? {
        var found: DialogFragment? = null
        for (f in fragments) {
            if (f is DialogFragment && f.isAdded && f.dialog?.isShowing == true) found = f
            topDialog(f.childFragmentManager.fragments)?.let { found = it }
        }
        return found
    }

    private fun activityOf(context: Context?): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    private fun str(context: Context?, @StringRes id: Int): CharSequence? = context?.getString(id)

    private fun runOnMain(block: () -> Unit) {
        // post, nie wołamy od razu: po `dismiss()` dialog znika w tej samej chwili, a komunikat wołany tuż przed nim ma trafić na ekran pod nim
        main.post { runCatching(block) }
    }
    /** Zapas: jedyne miejsce w aplikacji z `Toast.makeText`. */
    private fun toast(context: Context, message: CharSequence, longer: Boolean) {
        Toast.makeText(context.applicationContext ?: context, message, if (longer) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }
}
