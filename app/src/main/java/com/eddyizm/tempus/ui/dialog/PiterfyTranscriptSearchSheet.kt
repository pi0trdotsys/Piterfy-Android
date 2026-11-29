package com.eddyizm.tempus.ui.dialog

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.eddyizm.tempus.App
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.subsonic.base.ApiResponse
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.NetworkUtil
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyMedia
import com.eddyizm.tempus.util.PiterfyTranscriptClient
import com.eddyizm.tempus.util.PiterfyTranscriptModel
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import kotlin.math.min

/**
 * Piterfy: „Szukaj w transkrypcjach” — arkusz od dołu z polem szukania, który pyta serwer (`GET /piterfy-api/transcript/search`) o
 * frazę wypowiedzianą w odcinkach podcastów. Wynik pokazuje audycję, odcinek, moment i fragment tekstu ze zaznaczoną frazą;
 * stuknięcie otwiera odcinek i zaczyna go od tego momentu (tak jak „Kontynuuj”: [MediaManager.startQueue] z pozycją startową).
 */
@UnstableApi
class PiterfyTranscriptSearchSheet : BottomSheetDialogFragment() {
    private val main = Handler(Looper.getMainLooper())
    private var input: EditText? = null
    private var status: TextView? = null
    private var recycler: RecyclerView? = null
    private var hits: List<PiterfyTranscriptModel.Hit> = emptyList()
    private var query = ""
    private var request: PiterfyTranscriptClient.Request? = null
    private var opening = false
    private val run = Runnable { search(input?.text?.toString().orEmpty()) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(16))
        }
        column.addView(TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setText(R.string.transcript_search_all)
            setPadding(dp(8), 0, dp(8), dp(8))
        })
        input = EditText(context).apply {
            setHint(R.string.transcript_search_all_hint)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            minHeight = dp(48)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { main.removeCallbacks(run); main.postDelayed(run, DEBOUNCE_MS) }
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) { main.removeCallbacks(run); search(text?.toString().orEmpty()); true } else false
            }
        }
        column.addView(input)
        status = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            alpha = 0.75f
            setPadding(dp(8), dp(12), dp(8), dp(12))
            setText(R.string.transcript_search_all_intro)
        }
        column.addView(status)
        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            isNestedScrollingEnabled = true
            clipToPadding = false
            adapter = Adapter()
        }
        recycler = list
        column.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        column.minimumHeight = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        return column
    }

    override fun onStart() {
        super.onStart()
        input?.requestFocus()
    }

    override fun onDestroyView() {
        main.removeCallbacks(run)
        request?.cancel(); request = null
        recycler?.adapter = null
        recycler = null; input = null; status = null
        super.onDestroyView()
    }

    private fun search(text: String) {
        request?.cancel()
        query = text.trim()
        if (PiterfyTranscriptModel.foldQuery(query).isEmpty()) {
            hits = emptyList(); recycler?.adapter?.notifyDataSetChanged()
            status?.setText(R.string.transcript_search_all_intro); status?.visibility = View.VISIBLE
            return
        }
        status?.setText(R.string.transcript_search_all_busy); status?.visibility = View.VISIBLE
        val asked = query
        request = PiterfyTranscriptClient.search(asked, done@{ result ->
            if (view == null || asked != query) return@done
            if (result == null) {
                hits = emptyList()
                status?.setText(R.string.transcript_search_all_failed)
            } else {
                hits = result
                if (result.isEmpty()) status?.setText(R.string.transcript_search_all_none) else status?.visibility = View.GONE
            }
            recycler?.adapter?.notifyDataSetChanged()
            if (result == null || result.isEmpty()) status?.visibility = View.VISIBLE
        })
    }

    private fun open(hit: PiterfyTranscriptModel.Hit, anchor: View) {
        if (opening) return
        val activity = activity as? MainActivity ?: return
        if (NetworkUtil.isOffline()) {
            Toast.makeText(requireContext(), R.string.transcript_open_failed, Toast.LENGTH_SHORT).show()
            return
        }
        opening = true
        PiterfyHaptics.tick(anchor)
        App.getSubsonicClientInstance(false).getBrowsingClient().getSong(hit.id).enqueue(object : Callback<ApiResponse> {
            override fun onResponse(call: Call<ApiResponse>, response: Response<ApiResponse>) {
                opening = false
                val song: Child? = response.body()?.subsonicResponse?.song
                if (song == null || !isAdded) { failed(); return }
                if (song.type == null && PiterfyMedia.isPodcast(song)) song.type = Constants.MEDIA_TYPE_PODCAST
                val start = hit.startMs ?: 0L
                MediaManager.startQueue(activity.mediaBrowserListenableFuture, listOf(song), 0, start)
                PiterfyHaptics.confirm(anchor)
                if (hit.startMs != null) Toast.makeText(requireContext(), getString(R.string.transcript_playing_from, PiterfyTranscriptModel.formatTime(start)), Toast.LENGTH_SHORT).show()
                dismissAllowingStateLoss()
            }

            override fun onFailure(call: Call<ApiResponse>, t: Throwable) { opening = false; failed() }

            private fun failed() { if (isAdded) Toast.makeText(requireContext(), R.string.transcript_open_failed, Toast.LENGTH_SHORT).show() }
        })
    }

    /** Fragment tekstu ze zaznaczoną szukaną frazą. */
    private fun marked(text: String): CharSequence {
        val ranges = PiterfyTranscriptModel.matchRanges(text, query)
        if (ranges.isEmpty()) return text
        val out = SpannableString(text)
        for (range in ranges) {
            val end = min(text.length, range.last + 1)
            if (range.first < end) out.setSpan(BackgroundColorSpan(0x80FFD54F.toInt()), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    private inner class Holder(val row: LinearLayout, val title: TextView, val meta: TextView, val snippet: TextView) : RecyclerView.ViewHolder(row)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = hits.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                minimumHeight = dp(56)
                isClickable = true
                isFocusable = true
                val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                foreground = attrs.getDrawable(0)
                attrs.recycle()
            }
            val title = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); typeface = Typeface.DEFAULT_BOLD
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val meta = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); alpha = 0.7f
                setPadding(0, dp(2), 0, dp(4))
            }
            val snippet = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            row.addView(title); row.addView(meta); row.addView(snippet)
            val holder = Holder(row, title, meta, snippet)
            row.setOnClickListener { holder.bindingAdapterPosition.takeIf { it >= 0 }?.let { open(hits[it], row) } }
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val hit = hits[position]
            holder.title.text = hit.title.ifEmpty { hit.show }
            val at = hit.startMs?.let { getString(R.string.transcript_hit_at, PiterfyTranscriptModel.formatTime(it)) }
            holder.meta.text = listOfNotNull(hit.show.takeIf { it.isNotEmpty() && it != hit.title }, at).joinToString(" · ")
            holder.meta.visibility = if (holder.meta.text.isEmpty()) View.GONE else View.VISIBLE
            holder.snippet.text = marked(hit.snippet)
            holder.snippet.visibility = if (hit.snippet.isEmpty()) View.GONE else View.VISIBLE
            holder.row.contentDescription = getString(R.string.transcript_hit_cd, hit.title, hit.show, hit.snippet)
        }
    }

    companion object {
        private const val TAG = "PiterfyTranscriptSearch"
        private const val DEBOUNCE_MS = 350L

        @JvmStatic
        fun show(manager: FragmentManager) {
            if (manager.findFragmentByTag(TAG) != null || manager.isStateSaved) return
            PiterfyTranscriptSearchSheet().show(manager, TAG)
        }

        /** Przycisk „Transkrypcje” obok „Subskrypcje” na stronie podcastów. [anchor] to przycisk, za którym wchodzi nowy. */
        @JvmStatic
        fun addButton(anchor: View, fragment: Fragment) {
            val parent = anchor.parent as? ViewGroup ?: return
            val button = MaterialButton(anchor.context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                setText(R.string.transcript_search_all_short)
                contentDescription = context.getString(R.string.transcript_search_all)
                setOnClickListener { show(fragment.parentFragmentManager) }
            }
            parent.addView(button, parent.indexOfChild(anchor) + 1)
        }
    }
}
