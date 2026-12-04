package com.eddyizm.tempus.ui.dialog

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyLoopControl
import com.eddyizm.tempus.subsonic.utils.CacheUtil
import com.eddyizm.tempus.ui.components.PiterfyErrorSnackbar
import com.eddyizm.tempus.util.PiterfyErrorExplainer
import com.eddyizm.tempus.util.PiterfyStatePlan
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyLangClient
import com.eddyizm.tempus.util.PiterfyLangModel
import com.eddyizm.tempus.util.PiterfyLoopPlan
import com.eddyizm.tempus.util.PiterfyReviewPlan
import com.eddyizm.tempus.util.PiterfyTranscriptClient
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton

/**
 * Piterfy: ekran „Powtórki” trybu nauki (arkusz od dołu): słówka dodane z transkrypcji, jedno po drugim. Kartka pokazuje słowo (i zdanie,
 * w którym padło); „Odsłoń” pokazuje tłumaczenie, a potem ocena Znów / Trudne / Dobrze / Łatwe (0 / 3 / 4 / 5) idzie na serwer
 * (`POST /piterfy-api/vocab`, serwer liczy kolejny termin). „Znów” wraca w tej samej sesji kilka kartek dalej. Licznik „Do powtórki: N”
 * jest na górze. Błędy sieci opisuje [PiterfyErrorExplainer]. Kolejka i oceny: [PiterfyReviewPlan]; protokół: [PiterfyLangModel].
 */
class PiterfyReviewSheet : BottomSheetDialogFragment() {
    private enum class State { LOADING, CARD, EMPTY, DONE, UNAVAILABLE, ERROR }

    private var session: PiterfyReviewPlan.Session? = null
    private var total = 0
    private var due = 0
    private var state = State.LOADING
    private var revealed = false
    private var busy = false
    private var errorText: String? = null
    private var request: PiterfyTranscriptClient.Request? = null
    private var playingEpisode: String? = null

    private lateinit var dueText: TextView
    private lateinit var wordText: TextView
    private lateinit var translationText: TextView
    private lateinit var sentenceText: TextView
    private lateinit var messageText: TextView
    private lateinit var revealButton: MaterialButton
    private lateinit var ratingRow: LinearLayout
    private lateinit var toolsRow: LinearLayout
    private lateinit var playButton: MaterialButton
    private lateinit var retryButton: MaterialButton
    private lateinit var stateView: com.eddyizm.tempus.ui.components.PiterfyStateView
    private var explanation: PiterfyErrorExplainer.Explanation? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playingEpisode = arguments?.getString(ARG_EPISODE)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setText(R.string.learn_review_title)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dueText = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            alpha = 0.8f
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        header.addView(dueText)
        column.addView(header)

        wordText = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineLarge)
            setPadding(0, dp(24), 0, dp(4))
        }
        column.addView(wordText)
        translationText = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setPadding(0, dp(4), 0, dp(4))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        column.addView(translationText)
        sentenceText = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
            alpha = 0.8f
            setPadding(0, dp(12), 0, dp(8))
        }
        column.addView(sentenceText)
        messageText = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, dp(8), 0, dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        column.addView(messageText)

        revealButton = MaterialButton(context).apply {
            setText(R.string.learn_review_reveal)
            minimumHeight = dp(52)
            isFocusable = true
            setOnClickListener { revealed = true; PiterfyHaptics.tick(this); render() }
        }
        column.addView(revealButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        ratingRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        fun rating(label: Int, value: PiterfyReviewPlan.Rating) {
            ratingRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(label)
                minimumHeight = dp(52)
                insetTop = 0; insetBottom = 0
                isFocusable = true
                setPadding(dp(4), 0, dp(4), 0)
                setOnClickListener { answer(value) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        }
        rating(R.string.learn_review_again, PiterfyReviewPlan.Rating.AGAIN)
        rating(R.string.learn_review_hard, PiterfyReviewPlan.Rating.HARD)
        rating(R.string.learn_review_good, PiterfyReviewPlan.Rating.GOOD)
        rating(R.string.learn_review_easy, PiterfyReviewPlan.Rating.EASY)
        column.addView(ratingRow)

        toolsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        playButton = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setText(R.string.learn_review_play)
            minimumHeight = dp(48)
            isFocusable = true
            setOnClickListener { playSentence() }
        }
        toolsRow.addView(playButton)
        toolsRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        toolsRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setText(R.string.learn_review_remove)
            minimumHeight = dp(48)
            isFocusable = true
            setOnClickListener { removeCurrent() }
        })
        column.addView(toolsRow)

        retryButton = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setText(R.string.learn_review_retry)
            minimumHeight = dp(48)
            isFocusable = true
            setOnClickListener { if (state == State.ERROR && session != null) { state = State.CARD; errorText = null; render() } else load() }
        }
        column.addView(retryButton)
        // ładowanie, pusto, błąd i brak trasy w jednym wspólnym wyglądzie (PiterfyStateView); dawny tekst i przycisk zostają dla „Gotowe”
        stateView = com.eddyizm.tempus.ui.components.PiterfyStateView(context)
        stateView.setActionListener { action ->
            if (action == PiterfyStatePlan.Action.RETRY) {
                if (state == State.ERROR && session != null) { state = State.CARD; errorText = null; render() } else load()
            }
        }
        column.addView(stateView)
        render()
        return column
    }

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.behavior?.let { it.state = BottomSheetBehavior.STATE_EXPANDED; it.skipCollapsed = true }
        if (session == null && state == State.LOADING) load()
    }

    override fun onDestroyView() {
        request?.cancel(); request = null
        super.onDestroyView()
    }

    // ── dane ─────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun load() {
        request?.cancel()
        state = State.LOADING; errorText = null
        render()
        request = PiterfyLangClient.vocab { result ->
            when (result) {
                is PiterfyLangModel.VocabResult.Ready -> {
                    val now = System.currentTimeMillis()
                    val items = PiterfyReviewPlan.due(result.vocab.items, now)
                    total = result.vocab.items.size
                    due = items.size
                    session = PiterfyReviewPlan.Session(items)
                    state = if (items.isEmpty()) State.EMPTY else State.CARD
                    revealed = false
                }
                PiterfyLangModel.VocabResult.Unavailable -> state = State.UNAVAILABLE
                is PiterfyLangModel.VocabResult.Failed -> fail(result.error, result.httpStatus)
            }
            render()
        }
    }

    private fun fail(error: Throwable?, status: Int?) {
        val explanation = PiterfyErrorExplainer.explain(PiterfyErrorExplainer.Failure(
            PiterfyErrorExplainer.Source.LIST, error, status, online = CacheUtil.isConnected()))
        errorText = PiterfyErrorSnackbar.message(requireContext(), explanation)
        this.explanation = explanation
        state = State.ERROR
    }

    private fun answer(rating: PiterfyReviewPlan.Rating) {
        val current = session?.current ?: return
        if (busy) return
        busy = true
        render()
        PiterfyLangClient.review(current.id, PiterfyReviewPlan.gradeFor(rating)) { result ->
            busy = false
            when (result) {
                is PiterfyLangModel.ActionResult.Ok -> {
                    PiterfyHaptics.confirm(view ?: return@review)
                    session?.answer(rating)
                    if (due > 0 && rating != PiterfyReviewPlan.Rating.AGAIN) due--
                    next()
                }
                PiterfyLangModel.ActionResult.Unavailable -> state = State.UNAVAILABLE
                is PiterfyLangModel.ActionResult.Failed -> fail(result.error, result.httpStatus)
            }
            render()
        }
    }

    private fun removeCurrent() {
        val current = session?.current ?: return
        if (busy) return
        busy = true
        render()
        PiterfyLangClient.remove(current.id) { result ->
            busy = false
            when (result) {
                is PiterfyLangModel.ActionResult.Ok -> {
                    session?.dropCurrent()
                    total = (total - 1).coerceAtLeast(0)
                    if (due > 0) due--
                    next()
                }
                PiterfyLangModel.ActionResult.Unavailable -> state = State.UNAVAILABLE
                is PiterfyLangModel.ActionResult.Failed -> fail(result.error, result.httpStatus)
            }
            render()
        }
    }

    private fun next() {
        revealed = false
        state = if (session?.finished == true) (if ((session?.answered ?: 0) > 0) State.DONE else State.EMPTY) else State.CARD
    }

    private fun playSentence() {
        val current = session?.current ?: return
        val episode = playingEpisode?.takeIf { it.isNotEmpty() && it == current.episode } ?: return
        PiterfyHaptics.tick(playButton)
        PiterfyLoopControl.start(PiterfyLoopPlan.once(episode, current.startMs, PiterfyLoopPlan.estimatedEndMs(current.startMs, current.sentence)))
        dismiss()
    }

    // ── widok ────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun render() {
        if (!::dueText.isInitialized) return
        val card = state == State.CARD && session?.current != null
        val current = session?.current
        dueText.text = when {
            state == State.LOADING || state == State.UNAVAILABLE -> ""
            else -> getString(R.string.learn_review_due, (session?.remaining ?: 0).coerceAtLeast(0))
        }
        wordText.visibility = if (card) View.VISIBLE else View.GONE
        translationText.visibility = if (card && revealed) View.VISIBLE else View.GONE
        sentenceText.visibility = if (card && current?.sentence?.isNotBlank() == true) View.VISIBLE else View.GONE
        if (card && current != null) {
            wordText.text = current.word
            translationText.text = current.translation.ifBlank { "—" }
            sentenceText.text = current.sentence
        }
        revealButton.visibility = if (card && !revealed) View.VISIBLE else View.GONE
        ratingRow.visibility = if (card && revealed) View.VISIBLE else View.GONE
        for (i in 0 until ratingRow.childCount) ratingRow.getChildAt(i).isEnabled = !busy
        revealButton.isEnabled = !busy
        val canPlay = card && current != null && playingEpisode != null && current.episode == playingEpisode && current.startMs >= 0
        toolsRow.visibility = if (card) View.VISIBLE else View.GONE
        playButton.visibility = if (canPlay) View.VISIBLE else View.GONE
        messageText.visibility = View.VISIBLE
        messageText.text = when (state) {
            State.LOADING -> getString(R.string.learn_review_loading)
            State.EMPTY -> getString(R.string.learn_review_empty) + if (total > 0) "\n" + getString(R.string.learn_review_empty_total, total) else ""
            State.DONE -> getString(R.string.learn_review_done, session?.answered ?: 0)
            State.UNAVAILABLE -> getString(R.string.learn_review_unavailable)
            State.ERROR -> errorText ?: getString(R.string.learn_review_error)
            State.CARD -> ""
        }
        val online = CacheUtil.isConnected()
        val spec = when (state) {
            State.LOADING -> PiterfyStatePlan.decide(false, true, null, online, PiterfyStatePlan.Screen.REVIEWS)
            State.EMPTY -> PiterfyStatePlan.decide(false, false, null, online, PiterfyStatePlan.Screen.REVIEWS)
            State.ERROR -> PiterfyStatePlan.decide(false, false, explanation, online, PiterfyStatePlan.Screen.REVIEWS)
            State.UNAVAILABLE -> PiterfyStatePlan.Spec(PiterfyStatePlan.Kind.ERROR, PiterfyStatePlan.Tone.WARNING, R.drawable.ic_error,
                R.string.piterfy_err_not_found_title, R.string.learn_review_unavailable, null, PiterfyStatePlan.Action.NONE)
            else -> PiterfyStatePlan.decide(true, false, null, online, PiterfyStatePlan.Screen.REVIEWS)
        }
        stateView.render(spec)
        messageText.visibility = if (spec.visible || messageText.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        retryButton.visibility = View.GONE
    }

    companion object {
        private const val ARG_EPISODE = "episode"
        private const val TAG = "piterfy_review_sheet"

        /** Otwiera ekran powtórek; [currentEpisodeId] to odcinek, który gra (tylko dla jego słówek działa „Odtwórz zdanie”). */
        @JvmStatic
        fun open(manager: FragmentManager, currentEpisodeId: String? = null) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            PiterfyReviewSheet().apply { arguments = Bundle().apply { putString(ARG_EPISODE, currentEpisodeId) } }.show(manager, TAG)
        }
    }
}
