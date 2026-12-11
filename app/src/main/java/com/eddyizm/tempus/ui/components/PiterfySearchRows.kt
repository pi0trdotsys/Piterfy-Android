package com.eddyizm.tempus.ui.components

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.eddyizm.tempus.R
import com.eddyizm.tempus.ui.dialog.PiterfyWordSheet
import com.eddyizm.tempus.util.PiterfyTokens
import com.eddyizm.tempus.util.PiterfyTranscriptModel
import com.eddyizm.tempus.util.PiterfyUnifiedSearch
import kotlin.math.min

/**
 * Piterfy: wiersze sekcji „W transkrypcjach” i „Słówka” wyszukiwania zunifikowanego (układ `item_search_hit`) oraz podświetlenie
 * trafienia. Wierszy jest niewiele (najwyżej [PiterfyUnifiedSearch.MAX_TRANSCRIPT_ROWS] i [PiterfyUnifiedSearch.MAX_WORD_ROWS]), więc
 * wstawiamy je wprost do kontenera, bez RecyclerView. Dopasowanie nie zależy od wielkości liter ani znaków diakrytycznych
 * ([PiterfyTranscriptModel.matchRanges]); kolor zaznaczenia to akcent motywu, więc działa w jasnym, ciemnym i OLED.
 */
object PiterfySearchRows {
    fun interface HitClick { fun onHit(hit: PiterfyTranscriptModel.Hit, anchor: View) }

    private const val MARK_ALPHA = 0x55

    /** [text] ze zaznaczonymi trafieniami [query] (tło z akcentu i pogrubienie, żeby było widać także bez koloru). */
    @JvmStatic
    fun highlight(context: Context, text: String, query: String): CharSequence {
        val ranges = PiterfyUnifiedSearch.highlightRanges(text, query)
        if (ranges.isEmpty()) return text
        val color = ColorUtils.setAlphaComponent(PiterfyTokens.accent(context), MARK_ALPHA)
        val out = SpannableString(text)
        for (range in ranges) {
            val end = min(text.length, range.last + 1)
            if (range.first >= end) continue
            out.setSpan(BackgroundColorSpan(color), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(StyleSpan(Typeface.BOLD), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    /** Wiersze transkrypcji: odcinek, audycja i moment, a pod spodem fragment rozmowy ze zaznaczoną frazą; stuknięcie otwiera odcinek od tego momentu. */
    @JvmStatic
    fun fillTranscripts(container: LinearLayout, hits: List<PiterfyTranscriptModel.Hit>, query: String, click: HitClick) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(container.context)
        for (hit in hits) {
            val row = inflater.inflate(R.layout.item_search_hit, container, false)
            val context = container.context
            row.findViewById<TextView>(R.id.search_hit_title).text = hit.title.ifEmpty { hit.show }
            val at = hit.startMs?.let { context.getString(R.string.transcript_hit_at, PiterfyTranscriptModel.formatTime(it)) }
            val meta = listOfNotNull(hit.show.takeIf { it.isNotEmpty() && it != hit.title }, at).joinToString(" · ")
            row.findViewById<TextView>(R.id.search_hit_meta).apply { text = meta; visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE }
            row.findViewById<TextView>(R.id.search_hit_snippet).apply {
                text = highlight(context, hit.snippet, query)
                visibility = if (hit.snippet.isEmpty()) View.GONE else View.VISIBLE
            }
            row.contentDescription = context.getString(R.string.transcript_hit_cd, hit.title, hit.show, hit.snippet)
            row.setOnClickListener { click.onHit(hit, row) }
            container.addView(row)
        }
    }

    /** Wiersze słówek: słowo (z zaznaczeniem), jego znaczenie i odcinek, z którego pochodzi; pod spodem zdanie z kontekstu. Stuknięcie otwiera kartę słowa. */
    @JvmStatic
    fun fillWords(container: LinearLayout, hits: List<PiterfyUnifiedSearch.WordHit>, query: String) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(container.context)
        val now = System.currentTimeMillis()
        for (hit in hits) {
            val item = hit.item
            val context = container.context
            val row = inflater.inflate(R.layout.item_search_hit, container, false)
            row.findViewById<TextView>(R.id.search_hit_title).text = highlight(context, item.word, query)
            val due = (item.dueMs ?: 0L) <= now
            val rest = listOfNotNull(
                item.episode.takeIf { it.isNotEmpty() },
                context.getString(R.string.piterfy_search_word_due).takeIf { due },
            ).joinToString(" · ")
            val meta = SpannableStringBuilder().apply {
                if (item.translation.isNotEmpty()) append(highlight(context, item.translation, if (hit.field == PiterfyUnifiedSearch.WordField.TRANSLATION) query else ""))
                if (rest.isNotEmpty()) { if (isNotEmpty()) append(" · "); append(rest) }
            }
            row.findViewById<TextView>(R.id.search_hit_meta).apply {
                text = meta
                visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE
            }
            row.findViewById<TextView>(R.id.search_hit_snippet).apply {
                text = if (hit.field == PiterfyUnifiedSearch.WordField.SENTENCE) highlight(context, item.sentence, query) else item.sentence
                visibility = if (item.sentence.isEmpty()) View.GONE else View.VISIBLE
            }
            row.contentDescription = context.getString(R.string.piterfy_search_word_cd, item.word, item.translation)
            row.setOnClickListener { PiterfyWordSheet(context, item.word, item.sentence, item.lang, item.episode, item.startMs, null).show() }
            container.addView(row)
        }
    }
}
