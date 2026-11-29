package com.eddyizm.tempus.ui.dialog

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyAdSkipHub
import com.eddyizm.tempus.util.PiterfyAdSkipPlan
import com.eddyizm.tempus.util.PiterfyAdSkipPrefs
import com.eddyizm.tempus.util.PiterfyChapterHub
import com.eddyizm.tempus.util.PiterfyChapters
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyPodcastStore
import com.eddyizm.tempus.util.PiterfyTranscriptClient
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: „Spis treści” odcinka podcastu (arkusz rozdziałów). Lista z czasami, bieżący rozdział podświetlony i przewinięty do widoku,
 * stuknięcie w rozdział przewija do jego początku i odtwarza (także z pauzy), a przycisk „Tekst” (tylko gdy odcinek ma transkrypcję
 * z czasami) otwiera ekran transkrypcji ustawiony na początku rozdziału. Rozdziały wyznaczone automatycznie (znaczniki czasu z opisu
 * odcinka, segmentacja transkrypcji) mają subtelną etykietę „automatyczny”. Rozdziały, które serwer uznał za reklamę i które zostaną
 * pominięte, mają znacznik „Reklama”. Przyciski „poprzedni / następny rozdział” są w nagłówku. Zbudowany w kodzie (bez układu XML),
 * wiersze mają min. 56 dp i są fokusowalne, więc działa też z pilotem.
 */
@UnstableApi
object PiterfyChaptersSheet {
    /**
     * @param openTranscriptAt wołane po „Tekst” z początkiem rozdziału w ms; arkusz zamyka się przed wywołaniem
     */
    @JvmStatic
    fun show(context: Context, episodeId: String?, browser: () -> MediaBrowser?, openTranscriptAt: (Long) -> Unit) {
        val chapters = PiterfyChapterHub.forEpisode(episodeId)
        if (chapters.isEmpty()) return
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val dialog = BottomSheetDialog(context)
        val handler = Handler(Looper.getMainLooper())
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(16), dp(8), dp(8))
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(8), dp(4))
        }
        val titles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setText(R.string.podcast_chapters)
        })
        val subtitle = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            alpha = 0.7f
        }
        titles.addView(subtitle)
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun navButton(icon: Int, description: Int) = MaterialButton(context, null, com.google.android.material.R.attr.materialIconButtonStyle).apply {
            setIconResource(icon)
            contentDescription = context.getString(description)
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            isFocusable = true
        }
        val previous = navButton(R.drawable.ic_skip_previous, R.string.podcast_chapters_prev)
        val next = navButton(R.drawable.ic_skip_next, R.string.podcast_chapters_next)
        header.addView(previous)
        header.addView(next)
        column.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val adapter = Adapter(
            context, chapters,
            onPick = { chapter ->
                // stuknięcie = przewiń do początku rozdziału i graj, także gdy odtwarzanie było wstrzymane
                browser()?.let { it.seekTo(chapter.startMs); it.play() }
                PiterfyHaptics.confirm(column)
                dialog.dismiss()
            },
            onText = { chapter ->
                PiterfyHaptics.tick(column)
                dialog.dismiss()
                openTranscriptAt(chapter.startMs)
            },
        )
        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = adapter
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        column.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun position(): Long = browser()?.currentPosition ?: 0L

        var lastCurrent = -2
        fun refresh(scroll: Boolean) {
            val now = PiterfyChapterHub.forEpisode(episodeId)
            if (now.isNotEmpty() && now != adapter.chapters) adapter.chapters = now
            val duration = browser()?.duration?.takeIf { it > 0 } ?: 0L
            val settings = PiterfyAdSkipPrefs.settings(PiterfyPodcastStore.keyFor(browser()?.currentMediaItem))
            adapter.ads = PiterfyAdSkipPlan.eligible(PiterfyAdSkipHub.segmentsFor(episodeId), settings, duration)
            val current = PiterfyChapters.indexAt(adapter.chapters, position())
            if (current != lastCurrent || scroll) {
                lastCurrent = current
                adapter.current = current
                // bieżący rozdział zawsze w widoku listy: przy otwarciu i gdy odtwarzanie przejdzie do następnego
                if (current >= 0 && (scroll || !isVisible(list, current))) {
                    (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(current, dp(72))
                }
            }
            subtitle.text = context.getString(R.string.podcast_chapters_sheet_count, adapter.chapters.size)
            previous.isEnabled = adapter.chapters.isNotEmpty()
            next.isEnabled = PiterfyChapters.nextStartMs(adapter.chapters, position()) != null
        }

        previous.setOnClickListener {
            PiterfyChapters.previousStartMs(adapter.chapters, position())?.let { browser()?.seekTo(it) }
            PiterfyHaptics.tick(it)
            refresh(true)
        }
        next.setOnClickListener {
            PiterfyChapters.nextStartMs(adapter.chapters, position())?.let { browser()?.seekTo(it) }
            PiterfyHaptics.tick(it)
            refresh(true)
        }

        // czy odcinek ma transkrypcję z czasami: dopiero wtedy przy rozdziałach pojawia się „Tekst”
        val transcriptRequest = if (episodeId != null) PiterfyTranscriptClient.load(
            episodeId, { transcript -> adapter.hasTranscript = transcript.timed && transcript.size > 0 }, { adapter.hasTranscript = false }) else null

        val ticker = object : Runnable {
            override fun run() {
                refresh(false)
                handler.postDelayed(this, 1000)
            }
        }
        val onHub = Runnable { refresh(false) }
        dialog.setOnShowListener {
            PiterfyChapterHub.addListener(onHub)
            PiterfyAdSkipHub.addListener(onHub)
            handler.postDelayed(ticker, 1000)
            (dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet))?.let {
                BottomSheetBehavior.from(it).state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dialog.setOnDismissListener {
            handler.removeCallbacks(ticker)
            transcriptRequest?.cancel()
            PiterfyChapterHub.removeListener(onHub)
            PiterfyAdSkipHub.removeListener(onHub)
        }
        refresh(true)
        dialog.setContentView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (context.resources.displayMetrics.heightPixels * 0.7f).toInt()))
        dialog.show()
    }

    private fun isVisible(list: RecyclerView, index: Int): Boolean {
        val manager = list.layoutManager as? LinearLayoutManager ?: return true
        return index >= manager.findFirstCompletelyVisibleItemPosition() && index <= manager.findLastCompletelyVisibleItemPosition()
    }

    private class Adapter(
        private val context: Context,
        chapters: List<PiterfyChapters.Chapter>,
        private val onPick: (PiterfyChapters.Chapter) -> Unit,
        private val onText: (PiterfyChapters.Chapter) -> Unit,
    ) : RecyclerView.Adapter<Adapter.Holder>() {
        var chapters: List<PiterfyChapters.Chapter> = chapters
            set(value) { field = value; notifyDataSetChanged() }
        var ads: List<PiterfyAdSkipPlan.Segment> = emptyList()
            set(value) { if (field != value) { field = value; notifyDataSetChanged() } }
        var hasTranscript: Boolean = false
            set(value) { if (field != value) { field = value; notifyDataSetChanged() } }
        var current: Int = -1
            set(value) {
                val old = field
                field = value
                if (old in chapters.indices) notifyItemChanged(old)
                if (value in chapters.indices) notifyItemChanged(value)
            }

        private val density = context.resources.displayMetrics.density
        private fun dp(v: Int) = (v * density).toInt()
        private val accent = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, 0xFF6750A4.toInt())
        private val highlight = (accent and 0x00FFFFFF) or 0x24000000
        private val selectable = TypedValue().also { context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId

        class Holder(
            val row: LinearLayout, val time: TextView, val title: TextView, val auto: TextView, val tag: TextView, val text: MaterialButton,
        ) : RecyclerView.ViewHolder(row)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val time = TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                minWidth = dp(56)
                typeface = android.graphics.Typeface.MONOSPACE
            }
            val title = TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val auto = TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall)
                alpha = 0.6f
                setText(R.string.podcast_chapters_auto_tag)
                visibility = View.GONE
            }
            val titleColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(auto)
            }
            val tag = TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall)
                setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFF1C1B1F.toInt()))
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setBackgroundColor(0x66FFB300)
                visibility = View.GONE
            }
            val text = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                setText(R.string.podcast_chapters_text)
                minimumHeight = dp(48)
                minimumWidth = dp(48)
                isFocusable = true
                visibility = View.GONE
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(16), dp(4), dp(8), dp(4))
                isFocusable = true
                isClickable = true
                if (selectable != 0) foreground = context.getDrawable(selectable)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(time)
                addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8); marginEnd = dp(8) })
                addView(tag)
                addView(text)
            }
            return Holder(row, time, title, auto, tag, text)
        }

        override fun getItemCount() = chapters.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val chapter = chapters[position]
            val playing = position == current
            val ad = PiterfyAdSkipPlan.covering(ads, chapter.startMs, chapter.endMs)
            holder.time.text = PiterfyChapters.formatTime(chapter.startMs)
            holder.title.text = chapter.title
            holder.time.setTextColor(if (playing) accent else holder.title.currentTextColor)
            holder.title.typeface = if (playing) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            holder.row.setBackgroundColor(if (playing) highlight else 0)
            holder.auto.visibility = if (chapter.auto) View.VISIBLE else View.GONE
            holder.tag.visibility = if (ad != null) View.VISIBLE else View.GONE
            if (ad != null) holder.tag.setText(if (ad.kind.isAd) R.string.podcast_chapters_ad_tag else R.string.podcast_chapters_intro_tag)
            holder.text.visibility = if (hasTranscript) View.VISIBLE else View.GONE
            holder.text.contentDescription = context.getString(R.string.podcast_chapters_text_cd, PiterfyChapters.formatTime(chapter.startMs))
            holder.text.setOnClickListener { onText(chapter) }
            holder.row.contentDescription = context.getString(
                if (playing) R.string.podcast_chapters_row_current_cd else R.string.podcast_chapters_row_cd,
                chapter.title, PiterfyChapters.formatTime(chapter.startMs))
            holder.row.setOnClickListener { onPick(chapter) }
        }
    }
}
