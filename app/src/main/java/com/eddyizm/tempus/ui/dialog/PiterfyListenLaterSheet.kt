package com.eddyizm.tempus.ui.dialog

import android.os.Bundle
import com.eddyizm.tempus.util.PiterfyActionMenu
import com.eddyizm.tempus.util.PiterfyActionMenuUi
import com.eddyizm.tempus.util.PiterfyFeedback
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.eddyizm.tempus.R
import com.eddyizm.tempus.service.MediaManager
import com.eddyizm.tempus.ui.activity.MainActivity
import com.eddyizm.tempus.ui.components.PiterfyUndo
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyListenLater
import com.eddyizm.tempus.util.PiterfyPodcastStore
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton

/**
 * Piterfy: ekran kolejki „Do posłuchania” (arkusz od dołu): lista odcinków z całej biblioteki podcastów w kolejności odtwarzania.
 * Zmiana kolejności: przytrzymanie i przeciągnięcie wiersza albo menu „⋮” (na telewizorze pilotem); usunięcie: przesunięcie wiersza
 * w bok albo menu, z „Cofnij”. „Odtwórz” zaczyna kolejkę odtwarzacza od pierwszego odcinka, a „Odtwórz od tego” od wybranego;
 * odsłuchane odcinki znikają z listy same (robi to usługa mediów).
 */
@UnstableApi
class PiterfyListenLaterSheet : BottomSheetDialogFragment() {
    private var entries: MutableList<PiterfyListenLater.Entry> = mutableListOf()
    private var adapter: Adapter? = null
    private var recycler: RecyclerView? = null
    private var empty: TextView? = null
    private var total: TextView? = null
    private var dragging = false
    private val onStore = Runnable { if (!dragging) reload() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(16))
        }
        column.addView(TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setText(R.string.podcast_listen_later)
            setPadding(dp(8), 0, dp(8), 0)
        })
        total = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            alpha = 0.7f
            setPadding(dp(8), dp(2), dp(8), dp(8))
        }
        column.addView(total)

        val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val play = MaterialButton(context).apply {
            setText(R.string.podcast_listen_later_play)
            minimumHeight = dp(48)
            setOnClickListener { playFrom(0) }
        }
        val clear = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setText(R.string.podcast_listen_later_clear)
            minimumHeight = dp(48)
            setOnClickListener { clearAll(it) }
        }
        actions.addView(play)
        actions.addView(clear)
        column.addView(actions)

        empty = TextView(context).apply {
            setText(R.string.podcast_listen_later_empty)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(32), dp(16), dp(32))
        }
        column.addView(empty)

        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            isNestedScrollingEnabled = true
            clipToPadding = false
        }
        adapter = Adapter()
        list.adapter = adapter
        recycler = list
        column.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        touchHelper().attachToRecyclerView(list)

        // wysokość: do ~70% ekranu, żeby arkusz miał sens także na telefonie w poziomie
        column.minimumHeight = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        reload()
        return column
    }

    override fun onStart() {
        super.onStart()
        PiterfySheets.expand(dialog)   // w poziomie arkusz bez tego startuje zwinięty i widać tylko tytuł
        PiterfyPodcastStore.addListener(onStore)
    }

    override fun onStop() {
        PiterfyPodcastStore.removeListener(onStore)
        super.onStop()
    }

    override fun onDestroyView() {
        recycler?.adapter = null
        recycler = null
        adapter = null
        empty = null
        total = null
        super.onDestroyView()
    }

    private fun reload() {
        entries = PiterfyPodcastStore.listenLater().toMutableList()
        adapter?.notifyDataSetChanged()
        empty?.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        recycler?.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        val seconds = PiterfyListenLater.totalSeconds(entries)
        total?.text = if (entries.isEmpty()) "" else getString(R.string.podcast_listen_later_total, entries.size, duration(seconds))
        total?.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun duration(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        return if (h > 0) getString(R.string.podcast_listen_later_hours, h.toInt(), m.toInt())
        else getString(R.string.podcast_listen_later_minutes, m.toInt())
    }

    private fun playFrom(index: Int) {
        val activity = activity as? MainActivity ?: return
        val children = PiterfyListenLater.from(entries, index).mapNotNull { PiterfyPodcastStore.childOf(it) }
        if (children.isEmpty()) {
            PiterfyFeedback.error(requireContext(), R.string.podcast_listen_later_failed)
            return
        }
        MediaManager.startQueue(activity.mediaBrowserListenableFuture, children, 0)
        PiterfyHaptics.confirm(view)
        dismissAllowingStateLoss()
    }

    private fun clearAll(host: View) {
        val before = entries.toList()
        if (before.isEmpty()) return
        PiterfyPodcastStore.clearListenLater()
        PiterfyUndo.show(host, getString(R.string.podcast_listen_later_cleared)) { PiterfyPodcastStore.replaceAll(before) }
    }

    private fun removeAt(position: Int, host: View) {
        val entry = entries.getOrNull(position) ?: return
        PiterfyPodcastStore.remove(entry.id)
        PiterfyUndo.show(host, getString(R.string.podcast_listen_later_removed, entry.title)) { PiterfyPodcastStore.restore(entry, position) }
    }

    private fun touchHelper() = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
    ) {
        private var from = -1
        private var to = -1

        override fun onMove(rv: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val a = holder.bindingAdapterPosition
            val b = target.bindingAdapterPosition
            if (a < 0 || b < 0) return false
            if (from < 0) from = a
            to = b
            entries = PiterfyListenLater.move(entries, a, b).toMutableList()
            adapter?.notifyItemMoved(a, b)
            return true
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
            val position = holder.bindingAdapterPosition
            if (position >= 0) removeAt(position, holder.itemView)
        }

        override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(holder, state)
            if (state == ItemTouchHelper.ACTION_STATE_DRAG) {
                dragging = true
                PiterfyHaptics.gestureStart(holder?.itemView)
            }
        }

        override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(rv, holder)
            if (dragging) {
                dragging = false
                if (from >= 0 && to >= 0 && from != to) {
                    PiterfyPodcastStore.replaceAll(entries)
                    PiterfyHaptics.gestureEnd(holder.itemView)
                }
            }
            from = -1
            to = -1
        }
    })

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = entries.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                setPadding(dp(8), dp(4), dp(4), dp(4))
                isClickable = true
                isFocusable = true
                val ripple = android.util.TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                setBackgroundResource(ripple.resourceId)
                layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
            }
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val subtitle = TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                alpha = 0.7f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            texts.addView(title)
            texts.addView(subtitle)
            val more = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "⋮"
                textSize = 22f
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                contentDescription = context.getString(R.string.podcast_listen_later_more)
            }
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(more)
            return Holder(row, title, subtitle, more)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = entries[position]
            holder.title.text = entry.title
            val minutes = (entry.durationSec / 60).coerceAtLeast(0)
            holder.subtitle.text = if (minutes > 0) holder.itemView.context.getString(R.string.podcast_listen_later_show_minutes, entry.show, minutes) else entry.show
            holder.itemView.setOnClickListener { playFrom(holder.bindingAdapterPosition) }
            holder.more.setOnClickListener { anchor ->
                val at = holder.bindingAdapterPosition
                if (at < 0) return@setOnClickListener
                val menu = PopupMenu(anchor.context, anchor)
                PiterfyActionMenuUi.populate(menu.menu, anchor.context, PiterfyActionMenu.Kind.LISTEN_LATER_ITEM, PiterfyActionMenu.listenLaterItem(canMoveFirst = at > 0))
                menu.setOnMenuItemClickListener {
                    when (PiterfyActionMenuUi.actionOf(it.itemId)) {
                        PiterfyActionMenu.Action.PLAY -> playFrom(at)
                        PiterfyActionMenu.Action.MOVE_FIRST -> PiterfyPodcastStore.move(at, 0)
                        PiterfyActionMenu.Action.REMOVE_FROM_LIST -> removeAt(at, holder.itemView)
                        else -> Unit
                    }
                    true
                }
                menu.show()
            }
        }
    }

    private class Holder(row: View, val title: TextView, val subtitle: TextView, val more: View) : RecyclerView.ViewHolder(row)

    companion object {
        const val TAG = "PiterfyListenLaterSheet"

        @JvmStatic
        fun show(manager: androidx.fragment.app.FragmentManager) {
            if (manager.findFragmentByTag(TAG) != null || manager.isStateSaved) return
            PiterfyListenLaterSheet().show(manager, TAG)
        }
    }
}
