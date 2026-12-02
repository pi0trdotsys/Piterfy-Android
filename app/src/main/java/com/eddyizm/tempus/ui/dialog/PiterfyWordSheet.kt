package com.eddyizm.tempus.ui.dialog

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyLangClient
import com.eddyizm.tempus.util.PiterfyLangModel
import com.eddyizm.tempus.util.PiterfyLearnPrefs
import com.eddyizm.tempus.util.PiterfyLearnWords
import com.eddyizm.tempus.util.PiterfyTranscriptClient
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup

/**
 * Piterfy: arkusz dolny z podpowiedzią słowa w trybie nauki (dotknięcie słowa w transkrypcji): słowo, jego znaczenie z serwera
 * (`/piterfy-api/lang/lookup`, zakładka „Znaczenie”) i inne znaczenia (zakładka „Inne znaczenia”), zdanie z kontekstu, przycisk
 * „Dodaj do powtórek” (stan „Dodano” albo „Już masz”) i „Odtwórz zdanie”. Prośby do serwera kończą się razem z zamknięciem arkusza.
 */
class PiterfyWordSheet(
    private val context: Context,
    private val word: String,
    private val sentence: String,
    private val lang: String,
    private val episode: String,
    private val startMs: Long,
    private val playSentence: (() -> Unit)?,
    private val onDismiss: () -> Unit = {},
) {
    private val dialog = BottomSheetDialog(context)
    private val density = context.resources.displayMetrics.density
    private val requests = ArrayList<PiterfyTranscriptClient.Request>()

    private lateinit var meaning: TextView
    private lateinit var addButton: MaterialButton
    private var lookup: PiterfyLangModel.Lookup? = null
    private var lookupState = LookupState.LOADING
    private var tab = 0
    private var existing: PiterfyLangModel.Item? = null
    private var addState = AddState.READY

    private enum class LookupState { LOADING, READY, UNAVAILABLE }
    private enum class AddState { READY, ADDING, ADDED, FAILED }

    private fun dp(value: Int) = (value * density).toInt()
    private val clean = PiterfyLearnWords.clean(word)

    /** Zamyka arkusz (np. gdy panel transkrypcji jest zwalniany); wywołanie zwrotne zamknięcia zadziała jak przy zamknięciu palcem. */
    fun dismiss() {
        runCatching { dialog.dismiss() }
    }

    fun show() {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(24))
        }
        column.addView(TextView(context).apply {
            text = clean
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineMedium)
            contentDescription = clean
        })

        val tabs = MaterialButtonToggleGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            val first = tabButton(R.string.learn_word_meaning).also { addView(it) }
            addView(tabButton(R.string.learn_word_alternatives))
            check(first.id)
            addOnButtonCheckedListener { group, checkedId, isChecked ->
                if (!isChecked) return@addOnButtonCheckedListener
                tab = group.indexOfChild(group.findViewById(checkedId))
                renderMeaning()
            }
        }
        column.addView(tabs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })

        meaning = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setPadding(0, dp(12), 0, dp(4))
            minHeight = dp(40)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        column.addView(meaning)

        if (sentence.isNotBlank()) {
            column.addView(TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
                setText(R.string.learn_word_context)
                alpha = 0.7f
                setPadding(0, dp(12), 0, dp(2))
            })
            column.addView(TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setLineSpacing(dp(3).toFloat(), 1f)
                text = highlighted(sentence, clean)
            })
        }

        val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(16), 0, 0) }
        addButton = MaterialButton(context).apply {
            minimumHeight = dp(48)
            isFocusable = true
            setOnClickListener { add() }
        }
        actions.addView(addButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (playSentence != null) {
            val play = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(R.string.learn_word_play_sentence)
                minimumHeight = dp(48)
                isFocusable = true
                setOnClickListener { PiterfyHaptics.tick(this); playSentence.invoke(); dialog.dismiss() }
            }
            actions.addView(play, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        }
        column.addView(actions)

        dialog.setContentView(column)
        dialog.setOnDismissListener {
            requests.forEach { it.cancel() }
            requests.clear()
            onDismiss()
        }
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        renderMeaning()
        renderAdd()
        dialog.show()
        load()
    }

    private fun tabButton(label: Int) =
        MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId()
            setText(label)
            minimumHeight = dp(48)
            isFocusable = true
        }

    private fun highlighted(text: String, target: String): CharSequence {
        val out = SpannableString(text)
        if (target.isEmpty()) return out
        var from = 0
        while (true) {
            val at = text.indexOf(target, from, ignoreCase = true)
            if (at < 0) break
            out.setSpan(StyleSpan(Typeface.BOLD), at, at + target.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            from = at + target.length
        }
        return out
    }

    // ── dane z serwera ───────────────────────────────────────────────────────────────────────────────────────────────────

    private fun load() {
        val from = lang.substringBefore('-').substringBefore('_').ifBlank { "auto" }
        requests.add(PiterfyLangClient.lookup(clean, sentence, from) { result ->
            when (result) {
                is PiterfyLangModel.LookupResult.Ready -> { lookup = result.lookup; lookupState = LookupState.READY }
                else -> lookupState = LookupState.UNAVAILABLE
            }
            renderMeaning()
        })
        val known = PiterfyLangClient.cachedVocab()
        if (known != null) { existing = PiterfyLangModel.find(known.items, clean, lang); renderAdd() }
        if (!PiterfyLangClient.vocabFresh(FRESH_MS)) {
            requests.add(PiterfyLangClient.vocab { result ->
                if (result is PiterfyLangModel.VocabResult.Ready) { existing = PiterfyLangModel.find(result.vocab.items, clean, lang); renderAdd() }
            })
        }
    }

    private fun renderMeaning() {
        if (!::meaning.isInitialized) return
        meaning.text = when {
            lookupState == LookupState.LOADING -> context.getString(R.string.learn_word_loading)
            lookupState == LookupState.UNAVAILABLE -> context.getString(R.string.learn_word_unavailable)
            tab == 0 -> lookup?.translation.orEmpty()
            lookup?.alternatives.isNullOrEmpty() -> context.getString(R.string.learn_word_no_alternatives)
            else -> lookup!!.alternatives.joinToString("\n") { "• $it" }
        }
        meaning.alpha = if (lookupState == LookupState.READY) 1f else 0.7f
    }

    private fun renderAdd() {
        if (!::addButton.isInitialized) return
        val have = existing != null
        when {
            addState == AddState.ADDED -> { addButton.setText(R.string.learn_word_added); addButton.isEnabled = false }
            addState == AddState.ADDING -> { addButton.setText(R.string.learn_word_adding); addButton.isEnabled = false }
            have -> { addButton.setText(R.string.learn_word_have); addButton.isEnabled = false }
            addState == AddState.FAILED -> { addButton.setText(R.string.learn_word_add_failed); addButton.isEnabled = true }
            else -> { addButton.setText(R.string.learn_word_add); addButton.isEnabled = true }
        }
    }

    private fun add() {
        if (addState == AddState.ADDING || addState == AddState.ADDED || existing != null) return
        addState = AddState.ADDING
        renderAdd()
        PiterfyLearnPrefs.markUsed()
        requests.add(PiterfyLangClient.add(clean, lookup?.translation.orEmpty(), sentence, lang, episode, startMs) { result ->
            addState = if (result is PiterfyLangModel.ActionResult.Ok) AddState.ADDED else AddState.FAILED
            if (addState == AddState.ADDED) PiterfyHaptics.confirm(addButton)
            renderAdd()
        })
    }

    private companion object {
        const val FRESH_MS = 60_000L
    }
}
