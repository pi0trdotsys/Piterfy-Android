package com.eddyizm.tempus.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LiveData
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.appearance.PiterfyAppearance
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.PiterfyLoopControl
import com.eddyizm.tempus.subsonic.utils.CacheUtil
import com.eddyizm.tempus.ui.dialog.PiterfyReviewSheet
import com.eddyizm.tempus.ui.dialog.PiterfyWordSheet
import com.eddyizm.tempus.util.PiterfyAmbient
import com.eddyizm.tempus.util.PiterfyChapterHub
import com.eddyizm.tempus.util.PiterfyErrorExplainer
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyLangClient
import com.eddyizm.tempus.util.PiterfyLearnPrefs
import com.eddyizm.tempus.util.PiterfyLearnWords
import com.eddyizm.tempus.util.PiterfyLoopHub
import com.eddyizm.tempus.util.PiterfyLoopPlan
import com.eddyizm.tempus.util.PiterfyLyricsPrefs
import com.eddyizm.tempus.util.PiterfyLyricsSync
import com.eddyizm.tempus.util.PiterfyMedia
import com.eddyizm.tempus.util.PiterfyMotion
import com.eddyizm.tempus.util.PiterfyTranscriptClient
import com.eddyizm.tempus.util.PiterfyTranscriptModel
import com.eddyizm.tempus.util.PiterfyTranscriptReader
import com.eddyizm.tempus.util.PiterfyTranscriptTranslate
import com.eddyizm.tempus.util.PiterfyTranscriptTranslateClient
import com.eddyizm.tempus.util.PiterfyTv
import com.google.android.material.button.MaterialButton
import java.util.function.LongConsumer
import java.util.function.LongSupplier
import kotlin.math.max
import kotlin.math.min

/**
 * Piterfy: transkrypcja odcinka podcastu w odtwarzaczu, w miejscu tekstu piosenki (nakładka na stronę tekstu w
 * [com.eddyizm.tempus.ui.fragment.PlayerLyricsFragment]).
 *
 * Gdy gra odcinek, który ma transkrypcję na serwerze (`GET /piterfy-api/transcript/{id}`, [PiterfyTranscriptClient]), nakładka
 * zasłania zwykły widok tekstu, a bez transkrypcji w ogóle się nie pokazuje. Krótkie segmenty są składane w akapity (zmiana mówcy,
 * pauza, długość: [PiterfyTranscriptReader.paragraphs]) z podpisem „MÓWCA · 3:07”. Zsynchronizowaną transkrypcję czyta się jak tekst
 * piosenki: akapit, który teraz brzmi, jest w pełnej jasności, a w nim podświetlona jest bieżąca wypowiedź; widok przewija się sam.
 * Przewijanie palcem wyłącza śledzenie, które wraca samo po kilku sekundach bez ruchu (4 s, na telewizorze 9 s) albo przyciskiem
 * „Wróć do bieżącego”. Stuknięcie w wypowiedź przewija odtwarzanie do jej początku, a długie przytrzymanie kopiuje akapit.
 * Przyciski A−/A+ zmieniają rozmiar tak jak w tekstach piosenek (to samo ustawienie). Przełącznik „Tłumaczenie” pokazuje pod
 * oryginałem polski przekład (mniejszy i przygaszony), który serwer przygotowuje w tle ([PiterfyTranscriptTranslateClient]); gdy
 * tłumaczenie jeszcze się robi, widok pyta ponownie z rosnącym odstępem. Pole szukania przeskakuje między trafieniami (bez względu na
 * wielkość liter i znaki diakrytyczne) i zaznacza je w tekście. Logika: [PiterfyTranscriptModel], [PiterfyTranscriptReader].
 */
class PiterfyTranscriptPanel private constructor(
    private val fragment: Fragment,
    private val host: FrameLayout,
    private val position: LongSupplier,
    private val seek: LongConsumer,
) {
    private val context: Context = host.context
    private val density = context.resources.displayMetrics.density
    private val tv = PiterfyTv.isTelevision()
    private val main = Handler(Looper.getMainLooper())

    private var request: PiterfyTranscriptClient.Request? = null
    private var currentId: String? = null
    private var transcript: PiterfyTranscriptModel.Transcript? = null
    private var paragraphs: List<PiterfyTranscriptReader.Paragraph> = emptyList()
    private var origBlocks: Array<PiterfyTranscriptReader.Block?> = emptyArray()
    private var transBlocks: Array<PiterfyTranscriptReader.Block?> = emptyArray()
    private var activeSegment = -1
    private var activePara = -1
    // otwarcie w zadanym momencie (rozdział): wypowiedź pokazana bez ruszania odtwarzania; znika, gdy śledzenie wraca
    private var focusSegment = -1
    private var focusPara = -1
    private var pendingOpenAtMs = -1L
    private var follow = true
    private var touching = false
    private var lastActivityAt = 0L
    private var resumed = false
    private var query = ""
    private var matches: List<Int> = emptyList()
    private var matchPos = -1
    private var sizeStep = PiterfyLyricsPrefs.sizeStep()
    private var accent = DEFAULT_ACCENT

    // tłumaczenie obok oryginału
    private enum class TState { OFF, LOADING, PENDING, STALLED, READY, FAILED, UNAVAILABLE }
    private var tState = TState.OFF
    private var tAttempt = 0
    private var tRequest: PiterfyTranscriptClient.Request? = null
    private var tLines: List<String?>? = null
    private var tFailure: String? = null

    // tryb nauki: słowo wybrane dotknięciem (podświetlone, dopóki arkusz jest otwarty) i otwarty arkusz
    private var pickPara = -1
    private var pickStart = 0
    private var pickEnd = 0
    private var lastWide = false
    private var wordSheet: PiterfyWordSheet? = null

    // widoki powstają przy pierwszym pokazaniu
    private var built = false
    private lateinit var learnButton: MaterialButton
    private lateinit var learnScroll: HorizontalScrollView
    private lateinit var loopSentenceButton: MaterialButton
    private lateinit var loopChapterButton: MaterialButton
    private lateinit var reviewButton: MaterialButton
    private lateinit var loopStatus: TextView
    private lateinit var list: RecyclerView
    private lateinit var manager: LinearLayoutManager
    private lateinit var title: TextView
    private lateinit var untimedHint: TextView
    private lateinit var searchRow: LinearLayout
    private lateinit var searchField: EditText
    private lateinit var searchCount: TextView
    private lateinit var searchToggle: MaterialButton
    private lateinit var sizeDown: MaterialButton
    private lateinit var sizeUp: MaterialButton
    private lateinit var translateButton: MaterialButton
    private lateinit var statusRow: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var statusButton: MaterialButton
    private lateinit var backButton: MaterialButton
    private val adapter = Adapter()

    private val tick = object : Runnable {
        override fun run() {
            if (!resumed || transcript == null) return
            resumeIfIdle()
            followPlayback()
            main.postDelayed(this, TICK_MS)
        }
    }

    private val applyQuery = Runnable { runSearch(searchField.text?.toString().orEmpty()) }
    private val pollTranslation = Runnable { requestTranslation(reset = false) }
    private val onLoop = Runnable { updateLoopUi() }

    private fun dp(value: Int) = (value * density).toInt()
    private fun now() = SystemClock.elapsedRealtime()

    // ── życie panelu ─────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun start(media: LiveData<Child>) {
        fragment.viewLifecycleOwner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    resumed = true; main.removeCallbacks(tick); main.post(tick)
                    if (built && PiterfyLyricsPrefs.sizeStep() != sizeStep) applySize()   // zmiana w Ustawieniach albo w tekście piosenki
                }
                Lifecycle.Event.ON_PAUSE -> { resumed = false; main.removeCallbacks(tick) }
                else -> {}
            }
        })
        // kolory strony odtwarzacza (z okładki) wpływają na podpisy akapitów; w trakcie przejścia przychodzi wiele kroków,
        // więc przemalowujemy tylko to, co widać
        PiterfyAmbient.observe(fragment.viewLifecycleOwner) { color -> onAmbient(color) }
        PiterfyLoopHub.addListener(onLoop)
        media.observe(fragment.viewLifecycleOwner) { song -> onMedia(song) }
    }

    fun detach() {
        request?.cancel(); request = null
        PiterfyLoopHub.removeListener(onLoop)
        wordSheet?.dismiss(); wordSheet = null
        stopTranslation()
        main.removeCallbacks(tick); main.removeCallbacks(applyQuery)
        transcript = null; currentId = null; paragraphs = emptyList()
        host.removeAllViews()
        host.visibility = View.GONE
        built = false
    }

    private fun onMedia(song: Child?) {
        val id = song?.id
        if (id == currentId) return
        if (currentId != null) pendingOpenAtMs = -1L      // prośba dotyczyła poprzedniego odcinka
        currentId = id
        request?.cancel(); request = null
        hide()
        if (song == null || id.isNullOrEmpty() || !PiterfyMedia.isPodcast(song)) return
        request = PiterfyTranscriptClient.load(id, { loaded -> if (currentId == id) show(loaded) }, { /* bez transkrypcji: zostaje zwykły widok tekstu */ })
    }

    private fun hide() {
        transcript = null; paragraphs = emptyList()
        origBlocks = emptyArray(); transBlocks = emptyArray()
        activeSegment = -1; activePara = -1; follow = true
        focusSegment = -1; focusPara = -1
        pickPara = -1
        wordSheet?.dismiss(); wordSheet = null
        query = ""; matches = emptyList(); matchPos = -1
        stopTranslation(); tLines = null; tState = TState.OFF
        main.removeCallbacks(tick); main.removeCallbacks(applyQuery)
        host.visibility = View.GONE
        if (built) {
            learnScroll.visibility = View.GONE
            loopStatus.visibility = View.GONE
            searchRow.visibility = View.GONE
            searchField.setText("")
            backButton.visibility = View.GONE
            statusRow.visibility = View.GONE
            adapter.notifyDataSetChanged()
        }
    }

    private fun show(loaded: PiterfyTranscriptModel.Transcript) {
        if (!built) build()
        transcript = loaded
        paragraphs = PiterfyTranscriptReader.paragraphs(loaded)
        origBlocks = arrayOfNulls(paragraphs.size)
        transBlocks = arrayOfNulls(paragraphs.size)
        activeSegment = if (loaded.timed) PiterfyTranscriptModel.activeIndex(loaded, position.asLong) else -1
        activePara = PiterfyTranscriptReader.paragraphOf(paragraphs, activeSegment)
        follow = true; touching = false; lastActivityAt = 0L
        focusSegment = -1; focusPara = -1
        if (pendingOpenAtMs >= 0) applyOpenAt(scroll = false)
        untimedHint.visibility = if (loaded.timed) View.GONE else View.VISIBLE
        backButton.visibility = View.GONE
        updateBackButton()                                  // po otwarciu w zadanym momencie śledzenie jest wstrzymane
        applySize(notify = false)
        updateTranslateUi()
        updateLearnUi()
        adapter.notifyDataSetChanged()
        host.visibility = View.VISIBLE
        list.post {
            if (transcript !== loaded) return@post
            val target = if (focusPara >= 0) focusPara else activePara
            if (target >= 0) scrollTo(target, smooth = false)
        }
        main.removeCallbacks(tick)
        if (resumed) main.post(tick)
        if (translationWanted()) requestTranslation(reset = true)
    }

    // ── śledzenie odtwarzania ────────────────────────────────────────────────────────────────────────────────────────────

    private fun followPlayback() {
        val t = transcript ?: return
        if (!t.timed) return
        val next = PiterfyTranscriptModel.activeIndex(t, position.asLong)
        if (next == activeSegment) return
        setActive(next)
        if (follow && activePara >= 0 && activePara != lastScrolledPara) scrollTo(activePara, smooth = true)
    }

    /** Zmienia bieżącą wypowiedź i odświeża tylko akapity, których wygląd się zmienia (poprzedni i nowy). */
    private fun setActive(segment: Int) {
        val oldPara = activePara
        activeSegment = segment
        activePara = PiterfyTranscriptReader.paragraphOf(paragraphs, segment)
        if (oldPara >= 0) adapter.notifyItemChanged(oldPara)
        if (activePara >= 0 && activePara != oldPara) adapter.notifyItemChanged(activePara)
    }

    private var lastScrolledPara = -1

    /** Po kilku sekundach bez ruchu palca wracamy do śledzenia (jak w tekście piosenki; nie w trakcie szukania). */
    private fun resumeIfIdle() {
        val t = transcript ?: return
        if (!t.timed || follow) return
        if (wordSheet != null) return                     // czytelnik patrzy na znaczenie słowa: widok nie ucieka
        val searching = PiterfyTranscriptModel.foldQuery(query).isNotEmpty()
        if (!PiterfyTranscriptReader.shouldResume(follow, touching, searching, lastActivityAt, now(), tv)) return
        clearFocus()
        follow = true; updateBackButton()
        if (activePara >= 0) scrollTo(activePara, smooth = true)
    }

    // ── dolny odstęp listy ───────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Ile pikseli od dołu panelu zasłania karta odtwarzacza (jej górną krawędź wyznacza tytuł odcinka); 0, gdy karta nie nachodzi na
     * panel (klasyczny układ: okładka i tekst są nad tytułem).
     */
    private fun cardOverlap(): Int {
        val anchor = host.rootView.findViewById<View>(R.id.player_media_title_label) ?: return 0
        if (!anchor.isShown || host.height <= 0) return 0
        val a = IntArray(2); val h = IntArray(2)
        anchor.getLocationOnScreen(a); host.getLocationOnScreen(h)
        val overlap = h[1] + host.height - (a[1] - dp(CARD_PADDING_DP))
        return if (overlap > 0) minOf(overlap, host.height * 3 / 4) else 0
    }

    /**
     * Gdy karta zasłania dół panelu, lista kończy się nad nią (przycinanie do dolnego odstępu), więc żaden akapit nie chowa się
     * pod kartą. Bez nakładania zostaje zapas 160 dp pod ostatnim akapitem, żeby dało się go przewinąć w górę widoku.
     */
    private fun fitBottom() {
        if (!::list.isInitialized) return
        val overlap = cardOverlap()
        val pad = if (overlap > 0) overlap + dp(8) else dp(160)
        val clip = overlap > 0
        if (list.paddingBottom != pad || list.clipToPadding != clip) {
            list.clipToPadding = clip
            list.setPadding(0, dp(8), 0, pad)
        }
    }

    // ── otwarcie w zadanym momencie ──────────────────────────────────────────────────────────────────────────────────────

    /**
     * Przewija widok do wypowiedzi z momentu [ms] (od początku odcinka) i ją podświetla, BEZ przewijania odtwarzanego odcinka; śledzenie
     * wstrzymuje na kilka sekund, jak po ręcznym przewinięciu. Jeśli transkrypcja jeszcze się ładuje, prośba czeka na nią; dla tekstu
     * bez znaczników czasu nic nie robi. To samo przyjmuje argument `pf_open_at_ms` ([PiterfyTranscriptReader.ARG_OPEN_AT_MS]).
     */
    fun openAt(ms: Long) {
        if (ms < 0) return
        pendingOpenAtMs = ms
        if (built && transcript != null) applyOpenAt(scroll = true)
    }

    private fun applyOpenAt(scroll: Boolean) {
        val t = transcript ?: return
        val ms = pendingOpenAtMs
        pendingOpenAtMs = -1L
        val segment = PiterfyTranscriptReader.segmentForTime(t, ms)
        if (segment < 0) return
        val oldPara = focusPara
        focusSegment = segment
        focusPara = PiterfyTranscriptReader.paragraphOf(paragraphs, segment)
        follow = false; touching = false; lastActivityAt = now()
        updateBackButton()
        if (oldPara >= 0 && oldPara != focusPara) adapter.notifyItemChanged(oldPara)
        if (focusPara >= 0) adapter.notifyItemChanged(focusPara)
        if (scroll && focusPara >= 0) scrollTo(focusPara, smooth = false)
    }

    /** Zdejmuje podświetlenie z otwarcia w zadanym momencie; wygląd wraca do bieżącej wypowiedzi. */
    private fun clearFocus() {
        if (focusSegment < 0) return
        val old = focusPara
        focusSegment = -1; focusPara = -1
        if (old >= 0) adapter.notifyItemChanged(old)
        if (activePara >= 0) adapter.notifyItemChanged(activePara)
    }

    private fun shownSegment() = if (focusSegment >= 0) focusSegment else activeSegment
    private fun shownPara() = if (focusPara >= 0) focusPara else activePara

    /** Ustawia akapit [index] w okolicy 30% wysokości listy: płynnie (gdy animacje włączone) albo od razu. */
    private fun scrollTo(index: Int, smooth: Boolean) {
        if (!built || index < 0 || index >= adapter.itemCount) return
        lastScrolledPara = index
        val offset = (list.height * 0.3f).toInt()
        if (!smooth || !PiterfyMotion.enabled()) {
            manager.scrollToPositionWithOffset(index, offset)
            return
        }
        val scroller = object : LinearSmoothScroller(context) {
            override fun getVerticalSnapPreference() = SNAP_TO_START
            override fun calculateDtToFit(viewStart: Int, viewEnd: Int, boxStart: Int, boxEnd: Int, snapPreference: Int) =
                (boxStart + offset) - viewStart
        }
        scroller.targetPosition = index
        manager.startSmoothScroll(scroller)
    }

    // ── kolory i rozmiar ─────────────────────────────────────────────────────────────────────────────────────────────────

    private fun onAmbient(color: Int) {
        // tło strony jest ciemne (kontrast białego tekstu pilnuje PiterfyAmbient), więc podpisy to rozjaśniony kolor okładki
        accent = ColorUtils.blendARGB(color, Color.WHITE, 0.72f)
        if (!built) return
        title.setTextColor(accent)
        loopStatus.setTextColor(accent)
        for (i in 0 until list.childCount) (list.getChildViewHolder(list.getChildAt(i)) as? Holder)?.caption?.setTextColor(accent)
    }

    private fun applySize(notify: Boolean = true) {
        sizeStep = PiterfyLyricsPrefs.sizeStep()
        if (!built) return
        sizeDown.isEnabled = sizeStep > 0
        sizeUp.isEnabled = sizeStep < PiterfyLyricsSync.maxStep()
        if (notify) {
            adapter.notifyDataSetChanged()
            // po zmianie rozmiaru zostajemy przy bieżącej wypowiedzi, o ile czytelnik za nią podąża
            if (follow && activePara >= 0) list.post { scrollTo(activePara, smooth = false) }
        }
    }

    private fun changeSize(delta: Int) {
        val next = PiterfyLyricsSync.stepBy(sizeStep, delta)
        if (next == sizeStep) return
        PiterfyLyricsPrefs.setSizeStep(next)
        PiterfyHaptics.tick(list)
        applySize()
    }

    // ── budowa widoków ───────────────────────────────────────────────────────────────────────────────────────────────────

    private fun textButton(label: CharSequence, description: CharSequence? = null) =
        MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = label
            if (description != null) contentDescription = description
            minimumHeight = dp(48); minimumWidth = dp(48)
            isFocusable = true
        }

    private fun build() {
        built = true
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        // nagłówek: tytuł i przycisk szukania
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title = TextView(context).apply {
            setText(R.string.transcript_title)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(accent)
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchToggle = textButton(context.getString(R.string.transcript_search), context.getString(R.string.transcript_search_cd))
        searchToggle.setOnClickListener { toggleSearch() }
        header.addView(searchToggle)
        content.addView(header)

        // narzędzia: rozmiar tekstu (A−/A+, to samo ustawienie co w tekstach piosenek) i przełącznik tłumaczenia
        val tools = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sizeDown = textButton(context.getString(R.string.lyrics_size_smaller_label), context.getString(R.string.transcript_size_smaller_cd))
            .apply { setOnClickListener { changeSize(-1) } }
        sizeUp = textButton(context.getString(R.string.lyrics_size_larger_label), context.getString(R.string.transcript_size_larger_cd))
            .apply { setOnClickListener { changeSize(1) } }
        tools.addView(sizeDown); tools.addView(sizeUp)
        tools.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        learnButton = textButton(context.getString(R.string.learn_mode), context.getString(R.string.learn_mode_cd)).apply {
            isCheckable = true
            visibility = View.GONE
            setOnClickListener { toggleLearn() }
        }
        tools.addView(learnButton)
        translateButton = textButton(context.getString(R.string.transcript_translate), context.getString(R.string.transcript_translate_cd)).apply {
            isCheckable = true
            visibility = View.GONE
            setOnClickListener { toggleTranslation() }
        }
        tools.addView(translateButton)
        content.addView(tools)

        // tryb nauki: pętla zdania i rozdziału oraz powtórki słówek (rząd można przewijać w bok na wąskim ekranie)
        val learnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        loopSentenceButton = textButton(context.getString(R.string.learn_loop_sentence)).apply {
            isCheckable = true
            setOnClickListener { toggleLoop(PiterfyLoopPlan.Kind.SENTENCE) }
        }
        loopChapterButton = textButton(context.getString(R.string.learn_loop_chapter)).apply {
            isCheckable = true
            setOnClickListener { toggleLoop(PiterfyLoopPlan.Kind.CHAPTER) }
        }
        reviewButton = textButton(context.getString(R.string.learn_review)).apply { setOnClickListener { openReview() } }
        learnRow.addView(loopSentenceButton); learnRow.addView(loopChapterButton); learnRow.addView(reviewButton)
        learnScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(learnRow)
        }
        content.addView(learnScroll)
        loopStatus = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(accent)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(dp(8), 0, 0, dp(4))
            visibility = View.GONE
        }
        content.addView(loopStatus)

        // stan tłumaczenia: „Tłumaczę…”, „jeszcze nie gotowe”, błąd — z przyciskiem odświeżenia tam, gdzie ma sens
        statusRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        statusText = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 200))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        statusRow.addView(statusText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        statusButton = textButton(context.getString(R.string.transcript_translate_refresh)).apply {
            visibility = View.GONE
            setOnClickListener { requestTranslation(reset = true, show = true) }
        }
        statusRow.addView(statusButton)
        content.addView(statusRow)

        untimedHint = TextView(context).apply {
            setText(R.string.transcript_untimed_hint)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 170))
            setPadding(0, 0, 0, dp(8))
            visibility = View.GONE
        }
        content.addView(untimedHint)

        // pole szukania
        searchRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        searchField = EditText(context).apply {
            setHint(R.string.transcript_search_hint)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(Color.WHITE)
            setHintTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 120))
            minHeight = dp(48)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { main.removeCallbacks(applyQuery); main.postDelayed(applyQuery, SEARCH_DEBOUNCE_MS) }
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) { main.removeCallbacks(applyQuery); runSearch(text?.toString().orEmpty()); step(true); hideKeyboard(); true } else false
            }
        }
        searchRow.addView(searchField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchCount = TextView(context).apply {
            setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 200)); gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), 0)
        }
        searchRow.addView(searchCount)
        searchRow.addView(textButton("▲", context.getString(R.string.transcript_search_prev)).apply { setOnClickListener { step(false) } })
        searchRow.addView(textButton("▼", context.getString(R.string.transcript_search_next)).apply { setOnClickListener { step(true) } })
        searchRow.addView(textButton("✕", context.getString(R.string.transcript_search_close)).apply { setOnClickListener { closeSearch() } })
        content.addView(searchRow)

        // lista akapitów
        manager = LinearLayoutManager(context)
        list = RecyclerView(context).apply {
            layoutManager = manager
            adapter = this@PiterfyTranscriptPanel.adapter
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(160))
            itemAnimator = null
            // Karta odtwarzacza (tytuł, pasek, przyciski; w trybie szklanym unosi się nad stroną tekstu) zasłania dół listy: dolny
            // odstęp liczymy z jej położenia, a lista kończy się dokładnie nad nią (patrz fitBottom).
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitBottom() }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    when (newState) {
                        // palec na liście = czytelnik sam decyduje, gdzie jest; śledzenie wraca po kilku sekundach albo przez „Wróć do bieżącego”
                        RecyclerView.SCROLL_STATE_DRAGGING -> {
                            touching = true; lastActivityAt = now()
                            if (transcript?.timed == true && follow) { follow = false; updateBackButton() }
                        }
                        RecyclerView.SCROLL_STATE_SETTLING, RecyclerView.SCROLL_STATE_IDLE -> { touching = false; lastActivityAt = now() }
                    }
                }
            })
        }
        content.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        host.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->   // karta może się przesunąć bez zmiany rozmiaru listy
            fitBottom()
            val wide = wideLayout()                                       // obrót ekranu: dwie kolumny ⇄ jedna
            if (wide != lastWide) { lastWide = wide; adapter.notifyDataSetChanged() }
        }
        host.post { fitBottom() }

        backButton = MaterialButton(context).apply {
            setText(R.string.transcript_back_to_current)
            minimumHeight = dp(48)
            visibility = View.GONE
            isFocusable = true
            setOnClickListener {
                clearFocus()
                follow = true; updateBackButton()
                PiterfyHaptics.tick(this)
                if (activePara >= 0) scrollTo(activePara, smooth = true)
            }
        }
        host.addView(backButton, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(28) })
        applySize(notify = false)
    }

    private fun updateBackButton() {
        if (!built) return
        backButton.visibility = if (!follow && transcript?.timed == true && (activePara >= 0 || focusPara >= 0)) View.VISIBLE else View.GONE
    }

    // ── tłumaczenie ──────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun prefs() = context.getSharedPreferences(PREFS, 0)
    private fun translateOn() = runCatching { prefs().getBoolean(KEY_TRANSLATE, false) }.getOrDefault(false)

    /** Przełącznik ma sens tylko dla odcinka w innym języku niż polski i dopóki serwer nie powiedział „niedostępne”. */
    private fun translationAvailable(): Boolean =
        transcript?.let { PiterfyTranscriptReader.needsTranslation(it.language) } == true && tState != TState.UNAVAILABLE

    /** Tryb nauki zawsze pokazuje tłumaczenie obok oryginału; poza nim decyduje przełącznik „Tłumaczenie”. */
    private fun translationShown() = translateOn() || learnActive()

    private fun translationWanted() = built && translationShown() && translationAvailable()

    private fun updateTranslateUi() {
        if (!built) return
        translateButton.visibility = if (translationAvailable() && !learnActive()) View.VISIBLE else View.GONE
        translateButton.isChecked = translateOn()
        val show = translationWanted() && tState in setOf(TState.LOADING, TState.PENDING, TState.STALLED, TState.FAILED)
        statusRow.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        statusText.text = when (tState) {
            TState.STALLED -> context.getString(R.string.transcript_translate_stalled)
            TState.FAILED -> tFailure ?: context.getString(R.string.transcript_translate_stalled)
            else -> context.getString(R.string.transcript_translate_busy)
        }
        statusButton.visibility = if (tState == TState.STALLED || tState == TState.FAILED) View.VISIBLE else View.GONE
    }

    private fun toggleTranslation() {
        val on = !translateOn()
        runCatching { prefs().edit().putBoolean(KEY_TRANSLATE, on).apply() }
        PiterfyHaptics.tick(translateButton)
        if (on) {
            if (tLines != null) tState = TState.READY else requestTranslation(reset = true)
        } else {
            stopTranslation()
            if (tState != TState.UNAVAILABLE) tState = if (tLines != null) TState.READY else TState.OFF
        }
        updateTranslateUi()
        adapter.notifyDataSetChanged()
    }

    private fun stopTranslation() {
        tRequest?.cancel(); tRequest = null
        main.removeCallbacks(pollTranslation)
    }

    /** Prosi serwer o tłumaczenie; przy „jeszcze się robi” planuje kolejne pytanie ([PiterfyTranscriptReader.pollDelayMs]). */
    private fun requestTranslation(reset: Boolean, show: Boolean = false) {
        val t = transcript ?: return
        val id = currentId ?: return
        if (!translationWanted()) return
        stopTranslation()
        if (reset) tAttempt = 0
        if (reset || show) tState = TState.LOADING
        updateTranslateUi()
        tRequest = PiterfyTranscriptTranslateClient.load(id) { result -> if (currentId == id && transcript === t) onTranslation(t, result) }
    }

    private fun onTranslation(t: PiterfyTranscriptModel.Transcript, result: PiterfyTranscriptTranslate.Result) {
        when (result) {
            is PiterfyTranscriptTranslate.Result.Ready -> {
                tLines = PiterfyTranscriptReader.alignTranslation(t, result.lines)
                transBlocks = arrayOfNulls(paragraphs.size)
                tAttempt = 0
                tState = TState.READY
                adapter.notifyDataSetChanged()
            }
            PiterfyTranscriptTranslate.Result.Pending -> {
                tAttempt++
                val delay = PiterfyTranscriptReader.pollDelayMs(tAttempt)
                if (delay == null) tState = TState.STALLED
                else { tState = TState.PENDING; main.postDelayed(pollTranslation, delay) }
            }
            PiterfyTranscriptTranslate.Result.Unavailable -> tState = TState.UNAVAILABLE
            is PiterfyTranscriptTranslate.Result.Failed -> {
                val explanation = PiterfyErrorExplainer.explain(PiterfyErrorExplainer.Failure(
                    PiterfyErrorExplainer.Source.LIST, result.error, result.httpStatus, online = CacheUtil.isConnected()))
                tFailure = PiterfyErrorSnackbar.message(context, explanation)
                tState = TState.FAILED
            }
        }
        updateTranslateUi()
    }

    // ── tryb nauki ───────────────────────────────────────────────────────────────────────────────────────────────────────

    /** Tryb nauki ma sens dla odcinka w obcym języku (nieznany język też): dla polskiego odcinka przełącznika nie ma. */
    private fun learnAvailable(): Boolean = transcript?.let { PiterfyTranscriptReader.needsTranslation(it.language) } == true

    private fun learnActive(): Boolean = built && PiterfyLearnPrefs.enabled() && learnAvailable()

    /** Dwie kolumny (oryginał | tłumaczenie) tylko w trybie nauki i na szerokim ekranie albo telewizorze. */
    private fun wideLayout(): Boolean {
        if (!learnActive()) return false
        val width = if (host.width > 0) host.width.toFloat() else context.resources.displayMetrics.widthPixels.toFloat()
        return PiterfyLearnPrefs.wide(width / density, tv)
    }

    private fun toggleLearn() {
        val on = !PiterfyLearnPrefs.enabled()
        PiterfyLearnPrefs.setEnabled(on)
        PiterfyHaptics.tick(learnButton)
        if (on) {
            if (tLines != null) tState = TState.READY
            else if (tState != TState.UNAVAILABLE) requestTranslation(reset = true)
        } else {
            closeWordSheet()
            val loop = PiterfyLoopHub.forEpisode(currentId)
            if (loop != null && loop.kind != PiterfyLoopPlan.Kind.ONCE) PiterfyLoopControl.stop()
            if (!translateOn()) {
                stopTranslation()
                if (tState != TState.UNAVAILABLE) tState = if (tLines != null) TState.READY else TState.OFF
            }
        }
        updateTranslateUi()
        updateLearnUi()
        adapter.notifyDataSetChanged()
    }

    private fun updateLearnUi() {
        if (!built) return
        learnButton.visibility = if (learnAvailable()) View.VISIBLE else View.GONE
        learnButton.isChecked = PiterfyLearnPrefs.enabled()
        val active = learnActive()
        learnScroll.visibility = if (active) View.VISIBLE else View.GONE
        updateLoopUi()
        if (!active) return
        val due = PiterfyLangClient.cachedDue()
        reviewButton.text = if (due > 0) context.getString(R.string.learn_review_count, due) else context.getString(R.string.learn_review)
        // licznik „do powtórki” bierzemy z pamięci; świeżą listę pobieramy po cichu tylko komuś, kto już uczył się słówek
        if (PiterfyLearnPrefs.used() && !PiterfyLangClient.vocabFresh(VOCAB_FRESH_MS)) {
            val id = currentId
            PiterfyLangClient.vocab { if (id == currentId && built) updateLearnUi() }
        }
    }

    private fun updateLoopUi() {
        if (!built) return
        val loop = PiterfyLoopHub.forEpisode(currentId)
        loopSentenceButton.isChecked = loop?.kind == PiterfyLoopPlan.Kind.SENTENCE
        loopChapterButton.isChecked = loop?.kind == PiterfyLoopPlan.Kind.CHAPTER
        val text = when {
            loop == null -> null
            loop.kind == PiterfyLoopPlan.Kind.SENTENCE -> context.getString(R.string.learn_loop_status_sentence, loop.number, loop.count)
            loop.kind == PiterfyLoopPlan.Kind.CHAPTER -> context.getString(R.string.learn_loop_status_chapter, loop.number, loop.count)
            else -> null
        }
        loopStatus.visibility = if (text != null && learnActive()) View.VISIBLE else View.GONE
        if (text != null) loopStatus.text = text
    }

    /** Pętla zdania (z tego, które teraz brzmi) albo rozdziału (z bieżącego); drugie stuknięcie ją zatrzymuje. */
    private fun toggleLoop(kind: PiterfyLoopPlan.Kind) {
        val t = transcript ?: return
        val id = currentId ?: return
        if (PiterfyLoopHub.forEpisode(id)?.kind == kind) {
            PiterfyLoopControl.stop()
            PiterfyHaptics.tick(list)
            return
        }
        val now = position.asLong
        val loop = when (kind) {
            PiterfyLoopPlan.Kind.SENTENCE -> {
                if (!t.timed) { Toast.makeText(context, R.string.learn_loop_untimed, Toast.LENGTH_SHORT).show(); return }
                val segment = if (activeSegment >= 0) activeSegment else PiterfyTranscriptModel.activeIndex(t, now).coerceAtLeast(0)
                PiterfyLoopPlan.sentenceRange(t, segment, id)
            }
            PiterfyLoopPlan.Kind.CHAPTER -> PiterfyLoopPlan.chapterRange(PiterfyChapterHub.forEpisode(id), now, id)
            PiterfyLoopPlan.Kind.ONCE -> null
        }
        if (loop == null) {
            Toast.makeText(context, if (kind == PiterfyLoopPlan.Kind.CHAPTER) R.string.learn_loop_no_chapters else R.string.learn_loop_untimed,
                Toast.LENGTH_SHORT).show()
            return
        }
        PiterfyHaptics.confirm(list)
        PiterfyLoopControl.start(loop)
    }

    private fun openReview() {
        PiterfyHaptics.tick(reviewButton)
        PiterfyReviewSheet.open(fragment.parentFragmentManager, currentId)
    }

    private fun closeWordSheet() {
        wordSheet?.dismiss(); wordSheet = null
        clearPick()
    }

    private fun clearPick() {
        if (pickPara < 0) return
        val old = pickPara
        pickPara = -1
        if (old in paragraphs.indices) adapter.notifyItemChanged(old)
    }

    /** Czy dotknięcie (x, y względem widoku tekstu) trafia w samo słowo, a nie w pustą przestrzeń obok niego (tylko słowo w jednym wierszu). */
    private fun touchesWord(view: TextView, span: PiterfyLearnWords.Span, x: Float, y: Float): Boolean {
        val layout = view.layout ?: return true
        val line = layout.getLineForOffset(span.start)
        if (layout.getLineForOffset(span.end - 1) != line) return true
        val top = layout.getLineTop(line) - dp(6)
        val bottom = layout.getLineBottom(line) + dp(6)
        if (y < top || y > bottom) return false
        val left = minOf(layout.getPrimaryHorizontal(span.start), layout.getPrimaryHorizontal(span.end)) - dp(10)
        val right = maxOf(layout.getPrimaryHorizontal(span.start), layout.getPrimaryHorizontal(span.end)) + dp(10)
        return x + view.scrollX in left..right
    }

    /** Słowo [span] z akapitu [index]: arkusz ze znaczeniem, kontekstem, dodaniem do powtórek i odtworzeniem zdania. */
    private fun openWord(index: Int, block: PiterfyTranscriptReader.Block, span: PiterfyLearnWords.Span) {
        val t = transcript ?: return
        val id = currentId ?: return
        val p = paragraphs.getOrNull(index) ?: return
        val word = block.text.substring(span.start, span.end)
        val sentence = PiterfyLearnWords.sentenceAround(block.text, span.start, span.end)
        val k = PiterfyTranscriptReader.segmentAt(block, span.start)
        val segment = if (k >= 0) p.first + k else p.first
        val range = PiterfyLoopPlan.sentenceRange(t, segment, id, maxRepeats = 1, kind = PiterfyLoopPlan.Kind.ONCE)
        val startMs = range?.startMs ?: t.segments.getOrNull(segment)?.startMs ?: 0L
        PiterfyLearnPrefs.markUsed()
        closeWordSheet()
        pickPara = index; pickStart = span.start; pickEnd = span.end
        adapter.notifyItemChanged(index)
        PiterfyHaptics.tick(list)
        follow = false; lastActivityAt = now(); updateBackButton()
        var created: PiterfyWordSheet? = null
        val sheet = PiterfyWordSheet(context, word, sentence, t.language.orEmpty(), id, startMs,
            playSentence = range?.let { loop -> { PiterfyLoopControl.start(loop) } }, onDismiss = {
                // zamknięcie starego arkusza może dojść po otwarciu nowego: dotyczy tylko arkusza, który jest „bieżący”
                if (wordSheet === created) { wordSheet = null; clearPick() }
                lastActivityAt = now()
            })
        created = sheet
        wordSheet = sheet
        sheet.show()
    }

    // ── szukanie w tekście ───────────────────────────────────────────────────────────────────────────────────────────────

    private fun toggleSearch() {
        if (searchRow.visibility == View.VISIBLE) { closeSearch(); return }
        searchRow.visibility = View.VISIBLE
        searchField.requestFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(searchField, 0)
    }

    private fun closeSearch() {
        searchRow.visibility = View.GONE
        main.removeCallbacks(applyQuery)
        searchField.setText("")
        runSearch("")
        lastActivityAt = now()          // po zamknięciu szukania śledzenie wraca po zwykłej chwili
        hideKeyboard()
    }

    private fun hideKeyboard() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(searchField.windowToken, 0)
    }

    private fun runSearch(text: String) {
        val t = transcript ?: return
        query = text
        matches = PiterfyTranscriptModel.matchingSegments(t, text)
        matchPos = PiterfyTranscriptModel.firstMatchFrom(matches, activeSegment)
        updateCount(text)
        adapter.notifyDataSetChanged()
        if (matchPos >= 0) { follow = false; updateBackButton(); scrollTo(PiterfyTranscriptReader.paragraphOf(paragraphs, matches[matchPos]), smooth = false) }
    }

    private fun step(forward: Boolean) {
        if (matches.isEmpty()) return
        matchPos = PiterfyTranscriptModel.stepMatch(matches.size, matchPos, forward)
        updateCount(query)
        adapter.notifyDataSetChanged()
        follow = false; updateBackButton()
        if (matchPos >= 0) scrollTo(PiterfyTranscriptReader.paragraphOf(paragraphs, matches[matchPos]), smooth = false)
        PiterfyHaptics.tick(list)
    }

    private fun updateCount(text: String) {
        searchCount.text = when {
            PiterfyTranscriptModel.foldQuery(text).isEmpty() -> ""
            matches.isEmpty() -> context.getString(R.string.transcript_search_none)
            else -> context.getString(R.string.transcript_search_count, matchPos + 1, matches.size)
        }
    }

    // ── lista ────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun originalBlock(index: Int): PiterfyTranscriptReader.Block {
        val t = transcript!!
        return origBlocks[index] ?: PiterfyTranscriptReader.block(paragraphs[index]) { t.segments[it].text }.also { origBlocks[index] = it }
    }

    /** Tłumaczenie akapitu albo null, gdy nie ma co pokazać (wyłączone, jeszcze niegotowe, brak przekładu w tym akapicie). */
    private fun translationBlock(index: Int): PiterfyTranscriptReader.Block? {
        val lines = tLines ?: return null
        if (!translationShown() || index >= transBlocks.size) return null
        val block = transBlocks[index] ?: PiterfyTranscriptReader.block(paragraphs[index]) { lines.getOrNull(it) }.also { transBlocks[index] = it }
        return block.takeIf { it.text.isNotEmpty() }
    }

    /** Stuknięcie: przewija do wypowiedzi, w którą trafił palec (bez współrzędnych, np. pilot, do bieżącej albo pierwszej w akapicie). */
    private fun onParagraphClick(holder: Holder) {
        val t = transcript ?: return
        val index = holder.bindingAdapterPosition.takeIf { it in paragraphs.indices } ?: return
        val p = paragraphs[index]
        var segment = if (activeSegment in p.first..p.last) activeSegment else p.first
        if (holder.touchX >= 0f) {
            // współrzędne dotknięcia są względem wiersza; tekst i tłumaczenie leżą w `body` (jedno pod drugim albo obok siebie)
            val bx = holder.touchX - holder.body.left
            val by = holder.touchY - holder.body.top
            val tr = holder.translation
            val inTranslation = tr.visibility == View.VISIBLE && bx >= tr.left && bx < tr.right && by >= tr.top
            val view = if (inTranslation) tr else holder.text
            val block = if (inTranslation) translationBlock(index) else originalBlock(index)
            if (block != null) {
                val vx = bx - view.left
                val vy = by - view.top
                val offset = view.getOffsetForPosition(vx, vy)
                // tryb nauki: dotknięcie SŁOWA w oryginale otwiera podpowiedź (znaczenie, dodanie do powtórek); gdzie indziej przewija jak dotąd
                if (learnActive() && !inTranslation) {
                    val span = PiterfyLearnWords.wordAt(view.text, offset)
                    if (span != null && touchesWord(view, span, vx, vy)) {
                        holder.touchX = -1f
                        openWord(index, block, span)
                        return
                    }
                }
                val k = PiterfyTranscriptReader.segmentAt(block, offset)
                if (k >= 0) segment = p.first + k
            }
        }
        holder.touchX = -1f
        val target = PiterfyTranscriptModel.seekTarget(t, segment) ?: return
        PiterfyHaptics.tick(holder.row)
        seek.accept(target)
        clearFocus()
        follow = true; updateBackButton()
        setActive(segment)
    }

    private fun onParagraphLongClick(holder: Holder): Boolean {
        val index = holder.bindingAdapterPosition.takeIf { it in paragraphs.indices } ?: return false
        val text = originalBlock(index).text.takeIf { it.isNotEmpty() } ?: return false
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.transcript_title), text))
        PiterfyHaptics.confirm(holder.row)
        Toast.makeText(context, R.string.transcript_copied, Toast.LENGTH_SHORT).show()
        return true
    }

    /** Tryb nauki: stuknięcie znacznika „▶ 3:07” nad akapitem przewija odtwarzanie na jego początek (stuknięcie w słowo otwiera podpowiedź). */
    private fun onCaptionClick(holder: Holder) {
        val t = transcript ?: return
        val index = holder.bindingAdapterPosition.takeIf { it in paragraphs.indices } ?: return
        val segment = paragraphs[index].first
        val target = PiterfyTranscriptModel.seekTarget(t, segment) ?: return
        PiterfyHaptics.tick(holder.row)
        seek.accept(target)
        clearFocus()
        follow = true; updateBackButton()
        setActive(segment)
    }

    private inner class Holder(
        val row: LinearLayout, val caption: TextView, val body: LinearLayout, val text: TextView, val translation: TextView,
    ) : RecyclerView.ViewHolder(row) {
        var touchX = -1f
        var touchY = -1f
        var boundIndex = -1
        /** Układ `body`: obok siebie (tryb nauki na szerokim ekranie) albo jedno pod drugim. */
        var wide = false
    }

    private fun applyBodyLayout(holder: Holder, wide: Boolean) {
        if (holder.wide == wide) return
        holder.wide = wide
        holder.body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (wide) {
            holder.text.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            holder.translation.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) }
            holder.translation.setPadding(0, 0, 0, 0)
        } else {
            holder.text.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            holder.translation.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            holder.translation.setPadding(0, dp(6), 0, 0)
        }
    }

    private fun weight(value: Int): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, value, false) else if (value >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = paragraphs.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true
                isFocusable = true                       // pilot na telewizorze: D-pad przechodzi po akapitach
                val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                foreground = attrs.getDrawable(0)
                attrs.recycle()
            }
            val caption = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = weight(700)
                letterSpacing = 0.04f
                setTextColor(accent)
                isAllCaps = true
                setPadding(0, 0, 0, dp(4))
                visibility = View.GONE
            }
            val text = TextView(context).apply {
                typeface = weight(500)
                setTextColor(Color.WHITE)
                setLineSpacing(dp(5).toFloat(), 1f)
            }
            val translation = TextView(context).apply {
                typeface = weight(400)
                setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, TRANSLATION_ALPHA))
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(6), 0, 0)
                visibility = View.GONE
            }
            // tekst i tłumaczenie w jednym kontenerze: jedno pod drugim albo (tryb nauki, szeroki ekran) w dwóch kolumnach
            val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            body.addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            body.addView(translation, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(caption)
            row.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val holder = Holder(row, caption, body, text, translation)
            caption.setOnClickListener { onCaptionClick(holder) }
            caption.isClickable = false
            row.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) { holder.touchX = event.x; holder.touchY = event.y }
                false
            }
            row.setOnClickListener { onParagraphClick(holder) }
            row.setOnLongClickListener { onParagraphLongClick(holder) }
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val t = transcript ?: return
            val p = paragraphs[position]
            val isActive = t.timed && position == shownPara()
            val currentSegment = matches.getOrNull(matchPos) ?: -1
            val currentMatch = currentSegment in p.first..p.last
            val original = originalBlock(position)
            val translated = translationBlock(position)

            val learn = learnActive()
            val wide = wideLayout()
            applyBodyLayout(holder, wide)
            var caption = PiterfyTranscriptReader.caption(p, PiterfyTranscriptReader.showWho(paragraphs, position))
            // tryb nauki: znacznik czasu jest przyciskiem „▶ 3:07” (przewija odtwarzanie na początek akapitu), więc jest zawsze
            val playable = learn && t.timed && p.startMs != null
            if (playable) caption = "▶  " + (caption ?: PiterfyTranscriptModel.formatTime(p.startMs ?: 0L))
            holder.caption.visibility = if (caption != null) View.VISIBLE else View.GONE
            if (caption != null) { holder.caption.text = caption; holder.caption.setTextColor(accent) }
            holder.caption.isClickable = playable
            holder.caption.isFocusable = playable
            holder.caption.minHeight = if (playable) dp(40) else 0
            holder.caption.gravity = if (playable) Gravity.CENTER_VERTICAL else Gravity.START
            holder.caption.setPadding(0, 0, if (playable) dp(16) else 0, dp(4))
            holder.caption.contentDescription = if (playable) context.getString(R.string.learn_play_from_cd, PiterfyTranscriptModel.formatTime(p.startMs ?: 0L)) else null

            holder.text.setTextSize(TypedValue.COMPLEX_UNIT_SP, PiterfyTranscriptReader.textSizeSp(sizeStep, tv))
            holder.text.text = styledOriginal(position, p, original, isActive, currentSegment)
            if (translated != null) {
                holder.translation.visibility = View.VISIBLE
                holder.translation.setTextSize(TypedValue.COMPLEX_UNIT_SP, PiterfyTranscriptReader.translationSizeSp(sizeStep, tv))
                holder.translation.text = styledTranslation(p, translated, isActive)
            } else holder.translation.visibility = if (wide) View.INVISIBLE else View.GONE

            // aktywny akapit w pełnej jasności, pozostałe przygaszone (jak w tekście piosenki); bez znaczników czasu wszystkie czytelne
            val target = if (!t.timed || isActive || currentMatch) 1f else 0.55f
            if (holder.boundIndex == position && holder.row.alpha != target && PiterfyMotion.enabled()) {
                holder.row.animate().cancel()
                holder.row.animate().alpha(target).setDuration(FADE_MS).start()    // płynne przejście bieżącego akapitu
            } else {
                holder.row.animate().cancel()
                holder.row.alpha = target
            }
            holder.boundIndex = position
            holder.row.background = if (isActive) pill() else null
            holder.row.contentDescription = description(t, p, position, translated)
        }

        private fun description(t: PiterfyTranscriptModel.Transcript, p: PiterfyTranscriptReader.Paragraph, position: Int,
                                translated: PiterfyTranscriptReader.Block?): String {
            val body = originalBlock(position).text
            val said = if (PiterfyTranscriptReader.showWho(paragraphs, position) && p.who != null)
                context.getString(R.string.transcript_speaker_cd, p.who, body) else body
            val withTime = if (t.timed) context.getString(R.string.transcript_segment_timed_cd, said, PiterfyTranscriptModel.formatTime(p.startMs ?: 0L)) else said
            return if (translated != null) withTime + ". " + context.getString(R.string.transcript_translation_cd, translated.text) else withTime
        }
    }

    /**
     * Tekst akapitu: w aktywnym akapicie bieżąca wypowiedź jest w pełnej jasności, a pozostałe lekko przygaszone; trafienia szukanego
     * tekstu są zaznaczone (bieżące trafienie mocniej).
     */
    private fun styledOriginal(index: Int, p: PiterfyTranscriptReader.Paragraph, block: PiterfyTranscriptReader.Block, isActive: Boolean, currentSegment: Int): CharSequence {
        val dimSegments = isActive && p.count > 1
        val picked = index == pickPara && pickEnd > pickStart && pickEnd <= block.text.length
        if (!dimSegments && query.isEmpty() && !picked) return block.text
        val out = SpannableString(block.text)
        if (picked) {   // słowo z otwartej podpowiedzi trybu nauki
            out.setSpan(BackgroundColorSpan(ColorUtils.setAlphaComponent(accent, 110)), pickStart, pickEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(android.text.style.UnderlineSpan(), pickStart, pickEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (dimSegments) {
            val dim = ColorUtils.setAlphaComponent(Color.WHITE, 150)
            for (k in 0 until block.size) {
                if (p.first + k == shownSegment() || block.ends[k] <= block.starts[k]) continue
                out.setSpan(ForegroundColorSpan(dim), block.starts[k], block.ends[k], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        if (query.isNotEmpty()) {
            for (range in PiterfyTranscriptModel.matchRanges(block.text, query)) {
                val end = min(block.text.length, range.last + 1)
                if (range.first >= end) continue
                val current = p.first + max(0, PiterfyTranscriptReader.segmentAt(block, range.first)) == currentSegment
                out.setSpan(BackgroundColorSpan(if (current) 0xFFFFC107.toInt() else 0x80FFD54F.toInt()), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (current) out.setSpan(ForegroundColorSpan(Color.BLACK), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return out
    }

    /** Tłumaczenie jest przygaszone; w aktywnym akapicie tłumaczenie bieżącej wypowiedzi jest wyraźniejsze. */
    private fun styledTranslation(p: PiterfyTranscriptReader.Paragraph, block: PiterfyTranscriptReader.Block, isActive: Boolean): CharSequence {
        val k = shownSegment() - p.first
        if (!isActive || p.count < 2 || k !in 0 until block.size || block.ends[k] <= block.starts[k]) return block.text
        val out = SpannableString(block.text)
        out.setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(Color.WHITE, 235)), block.starts[k], block.ends[k], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return out
    }

    /** Szklana pigułka pod aktywnym akapitem (Liquid Glass) — te same wartości co pod linijką tekstu piosenki. */
    private fun pill(): GradientDrawable? {
        if (!PiterfyAppearance.glassEnabled()) return null
        val glass = PiterfyGlass.plan(context)
        if (!glass.enabled) return null
        return GradientDrawable().apply {
            cornerRadius = 16 * density
            setColor(ColorUtils.setAlphaComponent(Color.WHITE, min(110, (46 + glass.sheenAlpha * 120).toInt())))
            setStroke(max(1, density.toInt()), ColorUtils.setAlphaComponent(Color.WHITE, (glass.edgeAlpha * 255 * 0.7f).toInt()))
        }
    }

    companion object {
        private const val TICK_MS = 250L
        private const val SEARCH_DEBOUNCE_MS = 200L
        private const val FADE_MS = 180L
        private const val TRANSLATION_ALPHA = 165
        /** Lista słówek nie starsza niż to nie jest pobierana ponownie przy wejściu do trybu nauki. */
        private const val VOCAB_FRESH_MS = 60_000L

        /** Odstęp nad tytułem do górnej krawędzi karty odtwarzacza (wewnętrzny margines karty), dp. */
        private const val CARD_PADDING_DP = 36
        private const val PREFS = "piterfy_lyrics"
        private const val KEY_TRANSLATE = "transcript_translate"
        private const val DEFAULT_ACCENT = 0xFFB8D9C3.toInt()

        /** Argument ekranu (fragmentu tekstu): moment odcinka w ms, do którego ma przewinąć się widok ([openAt]). */
        const val ARG_OPEN_AT_MS = PiterfyTranscriptReader.ARG_OPEN_AT_MS

        /**
         * Podpina nakładkę transkrypcji do strony tekstu: [host] to pusty `FrameLayout` nad całym widokiem tekstu, [media] to grający
         * element, [position] aktualna pozycja w milisekundach, a [seek] przewija odtwarzanie. Zwolnij przez [detach].
         */
        @JvmStatic
        fun attach(fragment: Fragment, host: FrameLayout, media: LiveData<Child>, position: LongSupplier, seek: LongConsumer): PiterfyTranscriptPanel {
            val panel = PiterfyTranscriptPanel(fragment, host, position, seek)
            panel.start(media)
            return panel
        }
    }
}
