package com.eddyizm.tempus.ui.components

import android.content.Context
import android.text.util.Linkify
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.databinding.ViewPiterfyEpisodeDetailBinding
import com.eddyizm.tempus.glide.CustomGlideRequest
import com.eddyizm.tempus.ui.adapter.PiterfyEpisodeAdapter.Item
import com.eddyizm.tempus.util.MusicUtil
import com.eddyizm.tempus.util.PiterfyChapters
import com.eddyizm.tempus.util.PiterfyMarkersClient
import com.eddyizm.tempus.util.PiterfyPodcastData
import com.eddyizm.tempus.util.PiterfyPodcastLibrary
import com.eddyizm.tempus.util.PiterfyTokens
import com.eddyizm.tempus.util.PiterfyTranscriptClient

/**
 * Piterfy: szczegóły odcinka podcastu (arkusz na telefonie, prawy panel na szerokim ekranie): okładka, tytuł, audycja, data i czas,
 * przyciski odtwarzania/pobrania/„odsłuchany”, opis (zwykły tekst z linkami, skracany z „Więcej”), Spis treści (rozdziały z serwera;
 * stuknięcie zaczyna odtwarzanie od rozdziału) i podgląd transkrypcji (pierwsze wypowiedzi, „Otwórz pełną”). Sekcje bez danych są
 * ukryte. Dane dociągają się asynchronicznie i są odrzucane, gdy w międzyczasie otwarto inny odcinek.
 */
class PiterfyEpisodeDetail(private val context: Context, parent: ViewGroup?) {
    interface Actions {
        /** Zagraj odcinek; [startMs] = 0 oznacza „od zapisanej pozycji”, wartość dodatnia to początek rozdziału. */
        fun play(item: Item, startMs: Long)
        fun download(item: Item)
        fun setPlayed(item: Item, played: Boolean)
        fun openTranscript(item: Item)
    }

    private val bind = ViewPiterfyEpisodeDetailBinding.inflate(LayoutInflater.from(context), parent, false)
    val root: View get() = bind.root

    init {
        // nagłówki sekcji dla czytników ekranu (przeskakiwanie między sekcjami)
        for (heading in listOf(bind.piterfyDetailTitle, bind.piterfyDetailDescriptionTitle, bind.piterfyDetailChaptersTitle, bind.piterfyDetailTranscriptTitle))
            androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true)
    }

    private var token = 0
    private var chaptersRequest: PiterfyMarkersClient.Request? = null
    private var transcriptRequest: PiterfyTranscriptClient.Request? = null
    private var descriptionExpanded = false

    fun release() {
        token++
        chaptersRequest?.cancel(); chaptersRequest = null
        transcriptRequest?.cancel(); transcriptRequest = null
    }

    fun bind(item: Item, showName: String?, actions: Actions) {
        release()
        val mine = token
        val row = item.row
        descriptionExpanded = false

        bind.piterfyDetailTitle.text = item.child.title
        bind.piterfyDetailShow.text = showName ?: item.child.album.orEmpty()
        val meta = ArrayList<String>(3)
        if (row.createdMs > 0L) meta.add(android.text.format.DateUtils.formatDateTime(context, row.createdMs,
            android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_MONTH or android.text.format.DateUtils.FORMAT_SHOW_YEAR))
        if (row.durationSec > 0) meta.add(MusicUtil.getReadablePodcastDurationString(row.durationSec.toLong()))
        bind.piterfyDetailMeta.text = meta.joinToString(" · ")
        CustomGlideRequest.Builder
            .from(context, item.child.coverArtId, CustomGlideRequest.ResourceType.Song)
            .label(item.child.title, item.child.album)
            .size(288)
            .build()
            .into(bind.piterfyDetailCover)

        bind.piterfyDetailPlay.setText(if (PiterfyPodcastLibrary.inProgress(row.progress)) R.string.piterfy_episode_resume else R.string.piterfy_episode_play)
        bind.piterfyDetailPlay.setOnClickListener { actions.play(item, 0L) }
        bind.piterfyDetailDownload.isEnabled = !row.downloaded
        bind.piterfyDetailDownload.setText(if (row.downloaded) R.string.piterfy_episode_downloaded_full else R.string.piterfy_episode_download)
        bind.piterfyDetailDownload.setOnClickListener {
            if (com.eddyizm.tempus.util.PiterfyOfflineGate.check(bind.root.context, com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need.DOWNLOAD)) actions.download(item)
        }
        com.eddyizm.tempus.util.PiterfyOfflineGate.mark(bind.piterfyDetailDownload, com.eddyizm.tempus.util.PiterfyOfflineGatePlan.Need.DOWNLOAD)
        val done = row.progress.completed
        bind.piterfyDetailPlayed.setText(if (done) R.string.piterfy_episode_mark_unplayed else R.string.piterfy_episode_mark_played)
        bind.piterfyDetailPlayed.setOnClickListener { actions.setPlayed(item, !done) }

        resetSections()
        loadDescription(item, mine)
        loadChapters(item, mine, actions)
        loadTranscript(item, mine, actions)
    }

    private fun resetSections() {
        for (view in listOf(bind.piterfyDetailDescriptionTitle, bind.piterfyDetailDescription, bind.piterfyDetailMore,
            bind.piterfyDetailChaptersTitle, bind.piterfyDetailChapters, bind.piterfyDetailTranscriptTitle,
            bind.piterfyDetailTranscript, bind.piterfyDetailTranscriptOpen)) view.visibility = View.GONE
        bind.piterfyDetailChapters.removeAllViews()
    }

    private fun loadDescription(item: Item, mine: Int) {
        PiterfyPodcastData.description(item.child.id) { text ->
            if (mine != token || text == null) return@description
            bind.piterfyDetailDescriptionTitle.visibility = View.VISIBLE
            bind.piterfyDetailDescription.visibility = View.VISIBLE
            val long = text.length > PREVIEW_CHARS
            fun show() {
                bind.piterfyDetailDescription.text = if (descriptionExpanded || !long) text else PiterfyPodcastLibrary.shorten(text, PREVIEW_CHARS)
                Linkify.addLinks(bind.piterfyDetailDescription, Linkify.WEB_URLS)      // tylko adresy http(s) z tekstu, bez kodu ani HTML
                bind.piterfyDetailMore.visibility = if (long) View.VISIBLE else View.GONE
                bind.piterfyDetailMore.setText(if (descriptionExpanded) R.string.piterfy_episode_less_text else R.string.piterfy_episode_more_text)
            }
            bind.piterfyDetailMore.setOnClickListener { descriptionExpanded = !descriptionExpanded; show() }
            show()
        }
    }

    private fun loadChapters(item: Item, mine: Int, actions: Actions) {
        val durationMs = maxOf(item.row.progress.durationMs, item.row.durationSec * 1000L)
        chaptersRequest = PiterfyMarkersClient.load(item.child.id, onChapters = { raw ->
            if (mine != token) return@load
            val chapters = PiterfyChapters.build(raw, durationMs) { context.getString(R.string.piterfy_episode_chapter_n, it) }
            if (chapters.isEmpty()) return@load
            PiterfyPodcastData.noteChapters(item.child.id, true)      // zapamiętujemy tylko „jest”: brak odpowiedzi bywa błędem sieci
            bind.piterfyDetailChaptersTitle.visibility = View.VISIBLE
            bind.piterfyDetailChapters.visibility = View.VISIBLE
            bind.piterfyDetailChapters.removeAllViews()
            for (chapter in chapters) bind.piterfyDetailChapters.addView(chapterRow(chapter, item, actions))
        }, onSkips = { _, _ -> })
    }

    private fun chapterRow(chapter: PiterfyChapters.Chapter, item: Item, actions: Actions): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = PiterfyTokens.dimen(context, R.dimen.piterfy_touch_min)
            isClickable = true
            isFocusable = true
            val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            background = attrs.getDrawable(0)
            attrs.recycle()
            setOnClickListener { actions.play(item, chapter.startMs.coerceAtLeast(1L)) }
        }
        val time = TextView(context).apply {
            text = PiterfyChapters.formatTime(chapter.startMs)
            setTextAppearance(R.style.TextAppearance_Piterfy_Label)
            setTextColor(PiterfyTokens.accent(context))
            minWidth = PiterfyTokens.dimen(context, R.dimen.piterfy_chapter_time_width)
        }
        val title = TextView(context).apply {
            text = if (chapter.auto) context.getString(R.string.piterfy_episode_chapter_auto, chapter.title) else chapter.title
            setTextAppearance(R.style.TextAppearance_Piterfy_Body)
            setTextColor(PiterfyTokens.onSurface(context))
        }
        row.addView(time)
        row.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.contentDescription = context.getString(R.string.piterfy_episode_chapter_cd, chapter.title, PiterfyChapters.formatTime(chapter.startMs))
        return row
    }

    private fun loadTranscript(item: Item, mine: Int, actions: Actions) {
        transcriptRequest = PiterfyTranscriptClient.load(item.child.id, onReady = { transcript ->
            if (mine != token) return@load
            PiterfyPodcastData.noteTranscript(item.child.id, true)
            val preview = transcript.segments.take(PREVIEW_SEGMENTS).joinToString("\n\n") { it.text }
            if (preview.isBlank()) return@load
            bind.piterfyDetailTranscriptTitle.visibility = View.VISIBLE
            bind.piterfyDetailTranscript.visibility = View.VISIBLE
            bind.piterfyDetailTranscript.text = PiterfyPodcastLibrary.shorten(preview, PREVIEW_TRANSCRIPT_CHARS)
            bind.piterfyDetailTranscriptOpen.visibility = View.VISIBLE
            bind.piterfyDetailTranscriptOpen.setOnClickListener { actions.openTranscript(item) }
        }, onNone = { })
    }

    private companion object {
        const val PREVIEW_CHARS = 320
        const val PREVIEW_SEGMENTS = 6
        const val PREVIEW_TRANSCRIPT_CHARS = 700
    }
}
