package com.eddyizm.tempus.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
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
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyMedia
import com.eddyizm.tempus.util.PiterfyMotion
import com.eddyizm.tempus.util.PiterfyTranscriptClient
import com.eddyizm.tempus.util.PiterfyTranscriptModel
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
 * zasłania zwykły widok tekstu, a bez transkrypcji w ogóle się nie pokazuje. Zsynchronizowaną transkrypcję czyta się jak tekst
 * piosenki: segment, który teraz brzmi, jest podświetlony i przewija się sam (przewijanie palcem wyłącza śledzenie, a „Wróć do
 * bieżącego” je przywraca), stuknięcie w segment przewija odtwarzanie do jego początku, a długie przytrzymanie kopiuje fragment.
 * Transkrypcja bez znaczników czasu to zwykły, przewijany tekst. Pole szukania przeskakuje między trafieniami (bez względu na wielkość
 * liter i znaki diakrytyczne) i zaznacza je w tekście. Logika (parsowanie, aktywny segment, trafienia): [PiterfyTranscriptModel].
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
    private var active = -1
    private var follow = true
    private var resumed = false
    private var query = ""
    private var matches: List<Int> = emptyList()
    private var matchPos = -1

    // widoki powstają przy pierwszym pokazaniu
    private var built = false
    private lateinit var list: RecyclerView
    private lateinit var manager: LinearLayoutManager
    private lateinit var untimedHint: TextView
    private lateinit var searchRow: LinearLayout
    private lateinit var searchField: EditText
    private lateinit var searchCount: TextView
    private lateinit var searchToggle: MaterialButton
    private lateinit var backButton: MaterialButton
    private val adapter = Adapter()

    private val tick = object : Runnable {
        override fun run() {
            if (!resumed || transcript == null) return
            followPlayback()
            main.postDelayed(this, TICK_MS)
        }
    }

    private val applyQuery = Runnable { runSearch(searchField.text?.toString().orEmpty()) }

    private fun dp(value: Int) = (value * density).toInt()

    // ── życie panelu ─────────────────────────────────────────────────────────────────────────────────────────────────────

    private fun start(media: LiveData<Child>) {
        fragment.viewLifecycleOwner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> { resumed = true; main.removeCallbacks(tick); main.post(tick) }
                Lifecycle.Event.ON_PAUSE -> { resumed = false; main.removeCallbacks(tick) }
                else -> {}
            }
        })
        media.observe(fragment.viewLifecycleOwner) { song -> onMedia(song) }
    }

    fun detach() {
        request?.cancel(); request = null
        main.removeCallbacks(tick); main.removeCallbacks(applyQuery)
        transcript = null; currentId = null
        host.removeAllViews()
        host.visibility = View.GONE
        built = false
    }

    private fun onMedia(song: Child?) {
        val id = song?.id
        if (id == currentId) return
        currentId = id
        request?.cancel(); request = null
        hide()
        if (song == null || id.isNullOrEmpty() || !PiterfyMedia.isPodcast(song)) return
        request = PiterfyTranscriptClient.load(id, { loaded -> if (currentId == id) show(loaded) }, { /* bez transkrypcji: zostaje zwykły widok tekstu */ })
    }

    private fun hide() {
        transcript = null
        active = -1; follow = true
        query = ""; matches = emptyList(); matchPos = -1
        main.removeCallbacks(tick); main.removeCallbacks(applyQuery)
        host.visibility = View.GONE
        if (built) {
            searchRow.visibility = View.GONE
            searchField.setText("")
            backButton.visibility = View.GONE
            adapter.notifyDataSetChanged()
        }
    }

    private fun show(loaded: PiterfyTranscriptModel.Transcript) {
        if (!built) build()
        transcript = loaded
        active = if (loaded.timed) PiterfyTranscriptModel.activeIndex(loaded, position.asLong) else -1
        follow = true
        untimedHint.visibility = if (loaded.timed) View.GONE else View.VISIBLE
        backButton.visibility = View.GONE
        adapter.notifyDataSetChanged()
        host.visibility = View.VISIBLE
        list.post { if (transcript === loaded && active >= 0) scrollTo(active, smooth = false) }
        main.removeCallbacks(tick)
        if (resumed) main.post(tick)
    }

    // ── śledzenie odtwarzania ────────────────────────────────────────────────────────────────────────────────────────────

    private fun followPlayback() {
        val t = transcript ?: return
        if (!t.timed) return
        val next = PiterfyTranscriptModel.activeIndex(t, position.asLong)
        if (next == active) return
        val old = active
        active = next
        if (old >= 0) adapter.notifyItemChanged(old)
        if (next >= 0) adapter.notifyItemChanged(next)
        if (follow && next >= 0) scrollTo(next, smooth = true)
    }

    /** Ustawia segment [index] w okolicy 30% wysokości listy: płynnie (gdy animacje włączone) albo od razu. */
    private fun scrollTo(index: Int, smooth: Boolean) {
        if (!built || index < 0 || index >= adapter.itemCount) return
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
        header.addView(TextView(context).apply {
            setText(R.string.transcript_title)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(0xFFB8D9C3.toInt())
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchToggle = textButton(context.getString(R.string.transcript_search), context.getString(R.string.transcript_search_cd))
        searchToggle.setOnClickListener { toggleSearch() }
        header.addView(searchToggle)
        content.addView(header)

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

        // lista segmentów
        manager = LinearLayoutManager(context)
        list = RecyclerView(context).apply {
            layoutManager = manager
            adapter = this@PiterfyTranscriptPanel.adapter
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(160))
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    // palec na liście = czytelnik sam decyduje, gdzie jest; śledzenie wraca przez „Wróć do bieżącego”
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING && transcript?.timed == true && follow) {
                        follow = false; updateBackButton()
                    }
                }
            })
        }
        content.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        host.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        backButton = MaterialButton(context).apply {
            setText(R.string.transcript_back_to_current)
            minimumHeight = dp(48)
            visibility = View.GONE
            isFocusable = true
            setOnClickListener {
                follow = true; updateBackButton()
                PiterfyHaptics.tick(this)
                if (active >= 0) scrollTo(active, smooth = true)
            }
        }
        host.addView(backButton, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(28) })
    }

    private fun updateBackButton() {
        if (!built) return
        backButton.visibility = if (!follow && transcript?.timed == true && active >= 0) View.VISIBLE else View.GONE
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
        hideKeyboard()
    }

    private fun hideKeyboard() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(searchField.windowToken, 0)
    }

    private fun runSearch(text: String) {
        val t = transcript ?: return
        query = text
        matches = PiterfyTranscriptModel.matchingSegments(t, text)
        matchPos = PiterfyTranscriptModel.firstMatchFrom(matches, active)
        updateCount(text)
        adapter.notifyDataSetChanged()
        if (matchPos >= 0) { follow = false; updateBackButton(); scrollTo(matches[matchPos], smooth = false) }
    }

    private fun step(forward: Boolean) {
        if (matches.isEmpty()) return
        matchPos = PiterfyTranscriptModel.stepMatch(matches.size, matchPos, forward)
        updateCount(query)
        adapter.notifyDataSetChanged()
        follow = false; updateBackButton()
        if (matchPos >= 0) scrollTo(matches[matchPos], smooth = false)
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

    private fun onSegmentClick(view: View, index: Int) {
        val t = transcript ?: return
        val target = PiterfyTranscriptModel.seekTarget(t, index) ?: return
        PiterfyHaptics.tick(view)
        seek.accept(target)
        follow = true; updateBackButton()
        val old = active
        active = index
        if (old >= 0) adapter.notifyItemChanged(old)
        adapter.notifyItemChanged(index)
    }

    private fun onSegmentLongClick(view: View, index: Int): Boolean {
        val text = transcript?.segments?.getOrNull(index)?.text ?: return false
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.transcript_title), text))
        PiterfyHaptics.confirm(view)
        Toast.makeText(context, R.string.transcript_copied, Toast.LENGTH_SHORT).show()
        return true
    }

    private inner class Holder(val row: LinearLayout, val who: TextView, val text: TextView) : RecyclerView.ViewHolder(row)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = transcript?.size ?: 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                isClickable = true
                isFocusable = true                       // pilot na telewizorze: D-pad przechodzi po segmentach
                val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                foreground = attrs.getDrawable(0)
                attrs.recycle()
            }
            val who = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFB8D9C3.toInt())
                isAllCaps = true
                visibility = View.GONE
            }
            val text = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (tv) 26f else 22f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setLineSpacing(dp(4).toFloat(), 1f)
            }
            row.addView(who); row.addView(text)
            val holder = Holder(row, who, text)
            row.setOnClickListener { holder.bindingAdapterPosition.takeIf { it >= 0 }?.let { onSegmentClick(row, it) } }
            row.setOnLongClickListener { holder.bindingAdapterPosition.takeIf { it >= 0 }?.let { onSegmentLongClick(row, it) } ?: false }
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val t = transcript ?: return
            val segment = t.segments[position]
            val isActive = t.timed && position == active
            val currentMatch = matchPos in matches.indices && matches[matchPos] == position
            holder.text.text = highlighted(segment.text, currentMatch)
            val showWho = PiterfyTranscriptModel.showSpeaker(t.segments, position)
            holder.who.visibility = if (showWho) View.VISIBLE else View.GONE
            if (showWho) holder.who.text = segment.who
            // aktywny segment w pełnej jasności, pozostałe przygaszone (jak w tekście piosenki); bez znaczników czasu wszystkie czytelne
            holder.row.alpha = if (!t.timed || isActive || currentMatch) 1f else 0.55f
            holder.row.background = if (isActive) pill() else null
            holder.row.contentDescription = description(t, position)
        }

        private fun description(t: PiterfyTranscriptModel.Transcript, position: Int): String {
            val segment = t.segments[position]
            val said = if (PiterfyTranscriptModel.showSpeaker(t.segments, position))
                context.getString(R.string.transcript_speaker_cd, segment.who, segment.text) else segment.text
            return if (t.timed) context.getString(R.string.transcript_segment_timed_cd, said, PiterfyTranscriptModel.formatTime(segment.startMs)) else said
        }
    }

    /** Tekst segmentu z zaznaczonymi trafieniami szukanego tekstu (bieżące trafienie mocniej). */
    private fun highlighted(text: String, current: Boolean): CharSequence {
        if (query.isEmpty()) return text
        val ranges = PiterfyTranscriptModel.matchRanges(text, query)
        if (ranges.isEmpty()) return text
        val out = SpannableString(text)
        val background = if (current) 0xFFFFC107.toInt() else 0x80FFD54F.toInt()
        for (range in ranges) {
            val end = min(text.length, range.last + 1)
            if (range.first >= end) continue
            out.setSpan(BackgroundColorSpan(background), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (current) out.setSpan(ForegroundColorSpan(Color.BLACK), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    /** Szklana pigułka pod aktywnym segmentem (Liquid Glass) — te same wartości co pod linijką tekstu piosenki. */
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
