package com.eddyizm.tempus.ui.adapter

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.databinding.ItemPiterfyShowBinding
import com.eddyizm.tempus.glide.CustomGlideRequest
import com.eddyizm.tempus.interfaces.ClickCallback
import com.eddyizm.tempus.subsonic.models.AlbumID3
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.PiterfyDiff
import com.eddyizm.tempus.util.PiterfyPodcastData
import com.eddyizm.tempus.util.PiterfyPodcastLibrary
import com.eddyizm.tempus.util.PiterfyTokens

/**
 * Piterfy: siatka audycji podcastowych: okładka, nazwa, znaczek z liczbą nieodsłuchanych odcinków i podpis „N nowe” (odcinki
 * z ostatniego tygodnia, których jeszcze nie zaczęto). Znaczki liczy [PiterfyPodcastData.badge] z indeksu odcinków i postępu z
 * biblioteki; dopóki audycja nie jest zaindeksowana, zostaje sama okładka z liczbą odcinków.
 */
class PiterfyShowGridAdapter(private val click: ClickCallback) : RecyclerView.Adapter<PiterfyShowGridAdapter.Holder>() {
    private var shows: List<AlbumID3> = emptyList()

    fun setItems(items: List<AlbumID3>) {
        val previous = shows
        shows = items
        PiterfyDiff.update(
            this, previous, items,
            { it.id ?: it.name },
            { PiterfyDiff.key(it.name, it.artist, it.coverArtId, it.songCount) },
        )
        // znaczki zależą od indeksu odcinków (PiterfyPodcastData), nie od samej audycji: odśwież je także w niezmienionych kafelkach
        refreshBadges()
    }

    /** Odświeża same znaczki (np. po dociągnięciu indeksu albo po powrocie z odtwarzania), bez przebudowy układu. */
    fun refreshBadges() {
        if (shows.isNotEmpty()) notifyItemRangeChanged(0, shows.size, PAYLOAD_BADGE)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemPiterfyShowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = shows.size

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(shows[position], full = true)

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_BADGE)) holder.bind(shows[position], full = false) else holder.bind(shows[position], full = true)
    }

    inner class Holder(private val item: ItemPiterfyShowBinding) : RecyclerView.ViewHolder(item.root) {
        init {
            item.piterfyShowName.isSelected = true
            itemView.setOnClickListener { bundle()?.let { click.onAlbumClick(it) } }
            itemView.setOnLongClickListener { bundle()?.let { click.onAlbumLongClick(it); true } ?: false }
            com.eddyizm.tempus.util.PiterfyActionMenuUi.exposeLongPress(itemView)   // czytnik ekranu: „Więcej opcji” zamiast długiego przytrzymania
        }

        private fun bundle(): Bundle? {
            val position = bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION) return null
            return Bundle().apply { putParcelable(Constants.ALBUM_OBJECT, shows[position].strippedForNav()) }
        }

        fun bind(show: AlbumID3, full: Boolean) {
            val context = itemView.context
            if (full) {
                item.piterfyShowName.text = show.name
                CustomGlideRequest.Builder
                    .from(context, show.coverArtId, CustomGlideRequest.ResourceType.Album)
                    .label(show.name, show.artist)
                    .build()
                    .into(item.piterfyShowCover)
            }
            val badge = show.id?.let { PiterfyPodcastData.badge(it) }
            val unplayed = badge?.unplayed ?: 0
            val text = PiterfyPodcastLibrary.badgeText(unplayed)
            item.piterfyShowBadge.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            item.piterfyShowBadge.text = text
            val episodes = show.songCount ?: 0
            val caption = item.piterfyShowCaption
            if (badge != null && badge.fresh > 0) {
                caption.text = context.resources.getQuantityString(R.plurals.piterfy_show_new, badge.fresh, badge.fresh)
                caption.setTextColor(PiterfyTokens.accent(context))
            } else {
                caption.text = if (episodes > 0) context.resources.getQuantityString(R.plurals.piterfy_show_episodes, episodes, episodes) else ""
                caption.setTextColor(PiterfyTokens.muted(context))
            }
            itemView.contentDescription = if (unplayed > 0)
                context.getString(R.string.piterfy_show_cd_unplayed, show.name ?: "", unplayed) else show.name
        }
    }

    private companion object {
        const val PAYLOAD_BADGE = "badge"
    }
}
