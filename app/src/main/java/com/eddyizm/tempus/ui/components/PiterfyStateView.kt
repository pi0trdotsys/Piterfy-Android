package com.eddyizm.tempus.ui.components

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyErrorExplainer
import com.eddyizm.tempus.util.PiterfyStatePlan
import com.eddyizm.tempus.util.PiterfyStatePlan.Kind
import com.eddyizm.tempus.util.PiterfyStatePlan.Tone
import com.eddyizm.tempus.util.PiterfyTokens
import com.google.android.material.button.MaterialButton

/**
 * Piterfy: jeden wspólny wygląd stanów ekranu z listą: pusto, ładowanie (szkielet), błąd i offline. Ilustracja to ikona w kółku z
 * gradientem z tokenów (bez rastrów), pod nią tytuł, jedno zdanie wyjaśnienia, ewentualny kod techniczny i JEDNA akcja (przycisk).
 * Kolory biorą się z motywu ([PiterfyTokens]), więc wygląd jest spójny w trybie jasnym, ciemnym, OLED, szklanym i klasycznym.
 * Przy ograniczonym ruchu (Wygląd → Ruch albo systemowo) nie ma animacji: stan pojawia się od razu, a szkielet stoi w miejscu.
 *
 * Użycie: [bind] z danymi ekranu (wybór stanu robi [PiterfyStatePlan.decide]) albo [render] z gotowym [PiterfyStatePlan.Spec];
 * [twin] wstawia widok w miejsce listy (te same parametry układu) i sam chowa/pokazuje listę, a [replaceIn] zastępuje dawny,
 * ręcznie zbudowany pusty stan w istniejącym kontenerze.
 */
class PiterfyStateView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    /** Wołane po stuknięciu przycisku akcji (interfejs SAM, żeby dało się go użyć z Javy jako lambdę). */
    fun interface ActionListener { fun onAction(action: PiterfyStatePlan.Action) }

    private var listener: ActionListener? = null
    fun setActionListener(listener: ActionListener?) { this.listener = listener }

    /** Powiązana lista (z [twin]): chowana, gdy widać stan. */
    private var linkedList: View? = null

    var spec: PiterfyStatePlan.Spec? = null
        private set

    private val illustration = FrameLayout(context)
    private val icon = ImageView(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val skeleton = PiterfySkeletonView(context).apply {
        shape = PiterfySkeletonView.Shape.LIST
        rows = 5
        visibility = GONE
    }
    private val title = TextView(context, null, 0, R.style.Widget_Piterfy_State_Title)
    private val message = TextView(context, null, 0, R.style.Widget_Piterfy_State_Message)
    private val code = TextView(context).apply {
        setTextAppearance(R.style.TextAppearance_Piterfy_Caption)
        setTextColor(PiterfyTokens.muted(context))
        gravity = Gravity.CENTER
        visibility = GONE
    }
    // przycisk tonalny z tokenów (MaterialButton nie ma konstruktora ze stylem, więc te same wartości ustawiamy w kodzie)
    private val action = MaterialButton(context).apply {
        visibility = GONE
        setTextAppearance(R.style.TextAppearance_Piterfy_Label)
        isAllCaps = false
        minimumHeight = PiterfyTokens.dimen(context, R.dimen.piterfy_touch_min)
        cornerRadius = PiterfyTokens.radius(context, PiterfyTokens.Radius.L)
        backgroundTintList = android.content.res.ColorStateList.valueOf(
            PiterfyTokens.color(context, com.google.android.material.R.attr.colorSecondaryContainer, PiterfyTokens.surface(context)))
        setTextColor(PiterfyTokens.color(context, com.google.android.material.R.attr.colorOnSecondaryContainer, PiterfyTokens.onSurface(context)))
        setOnClickListener { spec?.action?.let { listener?.onAction(it) } }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        visibility = GONE
        val xl = PiterfyTokens.space(context, PiterfyTokens.Space.XL)
        val l = PiterfyTokens.space(context, PiterfyTokens.Space.L)
        val s = PiterfyTokens.space(context, PiterfyTokens.Space.S)
        setPadding(xl, xl, xl, xl)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE

        val size = PiterfyTokens.dimen(context, R.dimen.piterfy_state_illustration)
        val iconSize = PiterfyTokens.dimen(context, R.dimen.piterfy_state_icon)
        illustration.addView(icon, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
        addView(illustration, LayoutParams(size, size))
        addView(skeleton, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val maxWidth = PiterfyTokens.dimen(context, R.dimen.piterfy_state_max_width)
        addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = l })
        addView(message, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = s })
        addView(code, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = s })
        addView(action, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = xl })
        title.maxWidth = maxWidth
        message.maxWidth = maxWidth
    }

    /** Wersja zwarta (mniejsza ilustracja i odstępy) dla stanu w sekcji, a nie na całym ekranie. */
    fun setCompact(compact: Boolean) {
        val size = PiterfyTokens.dimen(context, if (compact) R.dimen.piterfy_state_illustration_compact else R.dimen.piterfy_state_illustration)
        val iconSize = PiterfyTokens.dimen(context, if (compact) R.dimen.piterfy_state_icon_compact else R.dimen.piterfy_state_icon)
        illustration.layoutParams = LayoutParams(size, size)
        icon.layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
        val pad = PiterfyTokens.space(context, if (compact) PiterfyTokens.Space.M else PiterfyTokens.Space.XL)
        setPadding(pad, pad, pad, pad)
    }

    /** Wybiera stan z danych ekranu ([PiterfyStatePlan.decide]) i go pokazuje; zwraca wybrany stan. */
    fun bind(
        hasContent: Boolean,
        loading: Boolean,
        failure: PiterfyErrorExplainer.Explanation?,
        online: Boolean,
        screen: PiterfyStatePlan.Screen,
    ): PiterfyStatePlan.Spec {
        val next = PiterfyStatePlan.decide(hasContent, loading, failure, online, screen)
        render(next)
        return next
    }

    /** Pokazuje gotowy stan; [Kind.CONTENT] chowa widok (i pokazuje powiązaną listę). */
    fun render(next: PiterfyStatePlan.Spec) {
        val previous = spec
        spec = next
        linkedList?.visibility = if (next.visible) GONE else VISIBLE
        if (!next.visible) {
            visibility = GONE
            skeleton.visibility = GONE
            return
        }
        val loading = next.kind == Kind.LOADING
        illustration.visibility = if (loading) GONE else VISIBLE
        skeleton.visibility = if (loading) VISIBLE else GONE
        if (!loading) styleIllustration(next)
        title.setText(next.title)
        message.setText(next.message)
        title.visibility = VISIBLE
        message.visibility = VISIBLE
        // przy szkielecie tekst jest tylko dla czytników ekranu: układ nie skacze, gdy dane przychodzą
        if (loading) { title.visibility = GONE; message.visibility = GONE; contentDescription = context.getString(next.title) } else contentDescription = null
        code.text = next.code
        code.visibility = if (next.code.isNullOrBlank() || loading) GONE else VISIBLE
        val labelRes = next.action.labelRes
        action.visibility = if (labelRes == 0 || loading) GONE else VISIBLE
        if (labelRes != 0) action.setText(labelRes)
        val wasHidden = visibility != VISIBLE
        visibility = VISIBLE
        if (wasHidden || previous?.kind != next.kind) fadeIn()
    }

    private fun fadeIn() {
        animate().cancel()
        if (!PiterfyTokens.animate()) { alpha = 1f; return }
        alpha = 0f
        animate().alpha(1f).setDuration(PiterfyTokens.duration(NORMAL_MS)).start()
    }

    private fun styleIllustration(next: PiterfyStatePlan.Spec) {
        val tone = when (next.tone) {
            Tone.NEUTRAL -> PiterfyTokens.Tone.NEUTRAL
            Tone.ACCENT -> PiterfyTokens.Tone.ACCENT
            Tone.WARNING -> PiterfyTokens.Tone.WARNING
            Tone.ERROR -> PiterfyTokens.Tone.ERROR
        }
        val accent = PiterfyTokens.toneAccent(context, tone)
        val container = PiterfyTokens.container(context, tone)
        val onContainer = PiterfyTokens.onContainer(context, tone)
        // klasycznie: gradient od kontenera ku lekkiemu nalotowi akcentu; szklany: półprzezroczysty nalot akcentu (jak karty odtwarzacza)
        val from = if (PiterfyTokens.glass()) ColorUtils.setAlphaComponent(accent, 56) else container
        val to = if (PiterfyTokens.glass()) ColorUtils.setAlphaComponent(accent, 24) else ColorUtils.blendARGB(container, accent, 0.22f)
        val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(from, to)).apply {
            shape = GradientDrawable.OVAL
            setStroke(PiterfyTokens.dimen(context, R.dimen.piterfy_stroke), ColorUtils.setAlphaComponent(accent, 72))
        }
        illustration.background = bg
        ContextCompat.getDrawable(context, next.icon)?.let { icon.setImageDrawable(it.mutate()) }
        icon.setColorFilter(onContainer)
    }

    /** Dostępność: po zmianie stanu czytnik ekranu odczyta tytuł (region „polite” robi to sam przy zmianie tekstu). */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ViewCompat.requestApplyInsets(this)
    }

    companion object {
        private const val NORMAL_MS = 260L

        /**
         * Wstawia stan w miejsce [list] (tego samego rodzica, z kopią jego parametrów układu) i zwraca go; lista jest chowana, gdy
         * widać stan, i pokazywana, gdy jest treść (przy [linkList] false widok tylko zajmuje jej miejsce, a o liście decyduje ekran).
         * Wołaj raz po zbudowaniu widoku ekranu.
         */
        @JvmStatic
        @JvmOverloads
        fun twin(list: View, linkList: Boolean = true): PiterfyStateView {
            val parent = list.parent as ViewGroup
            val state = PiterfyStateView(list.context)
            if (linkList) state.linkedList = list
            val index = parent.indexOfChild(list) + 1
            parent.addView(state, index, copyParams(list.layoutParams))
            return state
        }

        /** Zastępuje wszystko, co jest w [container], jednym [PiterfyStateView] na całą jego powierzchnię (dawny, ręcznie zbudowany stan pusty). */
        @JvmStatic
        fun replaceIn(container: ViewGroup): PiterfyStateView {
            container.removeAllViews()
            val state = PiterfyStateView(container.context)
            container.addView(state, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            return state
        }

        private fun copyParams(src: ViewGroup.LayoutParams): ViewGroup.LayoutParams = when (src) {
            is ConstraintLayout.LayoutParams -> ConstraintLayout.LayoutParams(src)
            // zachowanie (np. przewijanie pod AppBarLayout) ma stan per widok, więc dostaje własny egzemplarz tej samej klasy
            is CoordinatorLayout.LayoutParams -> CoordinatorLayout.LayoutParams(src.width, src.height).also { lp ->
                lp.setMargins(src.leftMargin, src.topMargin, src.rightMargin, src.bottomMargin)
                lp.gravity = src.gravity
                lp.behavior = runCatching { src.behavior?.javaClass?.getDeclaredConstructor()?.newInstance() }.getOrNull()
            }
            is LinearLayout.LayoutParams -> LinearLayout.LayoutParams(src)
            is FrameLayout.LayoutParams -> FrameLayout.LayoutParams(src)
            is ViewGroup.MarginLayoutParams -> ViewGroup.MarginLayoutParams(src)
            else -> ViewGroup.LayoutParams(src)
        }
    }
}
