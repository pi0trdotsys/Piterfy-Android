package com.eddyizm.tempus.ui.adapter

import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.databinding.ItemPiterfyEpisodeBinding
import com.eddyizm.tempus.glide.CustomGlideRequest
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.util.MusicUtil
import com.eddyizm.tempus.util.PiterfyDiff
import com.eddyizm.tempus.util.PiterfyPodcastLibrary
import com.eddyizm.tempus.util.PiterfyPodcastLibrary.Age
import java.util.Calendar
import java.util.Date

/**
 * Piterfy: lista odcinków audycji: ukończone przygaszone z ✓ na okładce, pasek postępu z „Zostało N min” dla zaczętych, podpis
 * „Dziś / Wczoraj / dzień tygodnia / data · czas · Pobrane”, szybkie „Odtwórz” i menu „⋮”. Zaznaczony odcinek (układ dwupanelowy)
 * ma podświetlone tło. Wiersze liczy [PiterfyPodcastLibrary], adapter niczego nie filtruje ani nie sortuje.
 */
class PiterfyEpisodeAdapter(private val listener: Listener) : RecyclerView.Adapter<PiterfyEpisodeAdapter.Holder>() {
    data class Item(val child: Child, val row: PiterfyPodcastLibrary.Row)

    interface Listener {
        fun onOpen(item: Item)
        fun onPlay(item: Item)
        fun onMore(item: Item, anchor: View)
    }

    private var items: List<Item> = emptyList()
    private var selectedId: String? = null

    fun setItems(list: List<Item>) {
        val previous = items
        items = list
        // podpis „Dziś / Wczoraj” zależy od dnia, więc dzień wchodzi do klucza: po północy wiersze przerysują się z nowym podpisem
        val day = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        PiterfyDiff.update(
            this, previous, list,
            { it.row.id },
            { PiterfyDiff.key(it.row, it.child.title, it.child.coverArtId, it.child.album, day) },
        )
    }

    fun items(): List<Item> = items

    /** Podświetla odcinek otwarty w panelu szczegółów (null, gdy żaden). */
    fun select(id: String?) {
        if (selectedId == id) return
        val before = items.indexOfFirst { it.row.id == selectedId }
        selectedId = id
        val after = items.indexOfFirst { it.row.id == id }
        if (before >= 0) notifyItemChanged(before)
        if (after >= 0) notifyItemChanged(after)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemPiterfyEpisodeBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    inner class Holder(private val item: ItemPiterfyEpisodeBinding) : RecyclerView.ViewHolder(item.root) {
        private fun current(): Item? = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let { items.getOrNull(it) }

        init {
            itemView.setOnClickListener { current()?.let(listener::onOpen) }
            item.piterfyEpPlay.setOnClickListener { current()?.let(listener::onPlay) }
            item.piterfyEpMore.setOnClickListener { view -> current()?.let { listener.onMore(it, view) } }
            itemView.setOnLongClickListener { view -> current()?.let { listener.onMore(it, view); true } ?: false }
        }

        fun bind(entry: Item) {
            val context = itemView.context
            val row = entry.row
            val done = row.progress.completed
            itemView.isSelected = row.id == selectedId
            item.piterfyEpTitle.text = entry.child.title
            CustomGlideRequest.Builder
                .from(context, entry.child.coverArtId, CustomGlideRequest.ResourceType.Song)
                .label(entry.child.title, entry.child.album)
                .size(112)
                .build()
                .into(item.piterfyEpCover)
            // ukończone: przygaszone, z ✓ na okładce (kolor niesie też podpis do czytników ekranu)
            val dim = if (done) 0.55f else 1f
            item.piterfyEpTitle.alpha = dim
            item.piterfyEpMeta.alpha = dim
            item.piterfyEpCover.alpha = if (done) 0.6f else 1f
            item.piterfyEpDone.visibility = if (done) View.VISIBLE else View.GONE

            val parts = ArrayList<String>(3)
            dateLabel(row.createdMs)?.let(parts::add)
            if (row.durationSec > 0) parts.add(MusicUtil.getReadablePodcastDurationString(row.durationSec.toLong()))
            if (row.downloaded) parts.add(context.getString(R.string.piterfy_episode_downloaded))
            item.piterfyEpMeta.text = parts.joinToString(" · ")

            val shown = PiterfyPodcastLibrary.inProgress(row.progress)
            item.piterfyEpProgress.visibility = if (shown) View.VISIBLE else View.GONE
            item.piterfyEpRemaining.visibility = if (shown) View.VISIBLE else View.GONE
            if (shown) {
                item.piterfyEpProgress.progress = (PiterfyPodcastLibrary.fraction(row.progress, row.durationSec) * 1000f).toInt()
                val minutes = PiterfyPodcastLibrary.remainingMinutes(row.progress, row.durationSec)
                item.piterfyEpRemaining.text = if (minutes != null) context.getString(R.string.piterfy_episode_remaining, minutes) else ""
            }
            itemView.contentDescription = listOfNotNull(
                entry.child.title,
                if (done) context.getString(R.string.piterfy_episode_cd_done) else null,
                item.piterfyEpMeta.text.toString(),
            ).joinToString(", ")
        }

        private fun dateLabel(createdMs: Long): String? {
            if (createdMs <= 0L) return null
            val context = itemView.context
            val now = System.currentTimeMillis()
            val dayStart = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            return when (PiterfyPodcastLibrary.ageOf(createdMs, now, dayStart)) {
                Age.TODAY -> context.getString(R.string.piterfy_episode_today)
                Age.YESTERDAY -> context.getString(R.string.piterfy_episode_yesterday)
                Age.THIS_WEEK -> DateUtils.formatDateTime(context, createdMs, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)
                Age.OLDER -> {
                    val sameYear = Calendar.getInstance().apply { time = Date(createdMs) }.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
                    DateUtils.formatDateTime(context, createdMs,
                        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or (if (sameYear) DateUtils.FORMAT_NO_YEAR else DateUtils.FORMAT_SHOW_YEAR))
                }
                Age.UNKNOWN -> null
            }
        }
    }
}
