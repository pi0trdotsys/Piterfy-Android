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
import com.eddyizm.tempus.ui.components.PiterfyEnqueue
import com.eddyizm.tempus.ui.components.PiterfyUndo
import com.eddyizm.tempus.util.MusicUtil
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyPlayHistory
import com.eddyizm.tempus.util.PiterfyPlayHistory.AgeUnit
import com.eddyizm.tempus.util.PiterfyPlayHistory.Bucket
import com.eddyizm.tempus.util.PiterfyPlayHistoryStore
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import java.util.TimeZone

/**
 * Piterfy: historia odtwarzania (arkusz od dołu) — ostatnie ~50 utworów i odcinków, najnowsze na górze, pogrupowane na dziś,
 * wczoraj i wcześniej. Stuknięcie gra utwór jeszcze raz bez ruszania reszty kolejki (MediaManager.replay), menu „⋮” daje
 * „Zagraj następny” i „Dodaj na koniec”, przesunięcie wiersza w bok usuwa wpis z „Cofnij”. Na górze, gdy w ciągu ostatnich
 * 10 minut pominąłeś utwór, wisi propozycja „Wróć” — skok na to samo miejsce utworu, w którym go pominąłeś.
 */
@UnstableApi
class PiterfyHistorySheet : BottomSheetDialogFragment() {
    private sealed class Row {
        data class Header(val bucket: Bucket) : Row()
        data class Item(val entry: PiterfyPlayHistory.Entry) : Row()
    }

    private var rows: List<Row> = emptyList()
    private var adapter: Adapter? = null
    private var recycler: RecyclerView? = null
    private var empty: com.eddyizm.tempus.ui.components.PiterfyStateView? = null
    private var banner: View? = null
    private var bannerText: TextView? = null
    private var bannerButton: MaterialButton? = null
    private var clearButton: MaterialButton? = null
    private val onStore = Runnable { reload() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(16))
        }
        val titleRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setText(R.string.piterfy_history_title)
            setPadding(dp(8), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        clearButton = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setText(R.string.piterfy_history_clear)
            minimumHeight = dp(48)
            setOnClickListener { clearAll(it) }
        }
        titleRow.addView(clearButton)
        column.addView(titleRow)

        // propozycja „Wróć do pominiętego”
        banner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(4), dp(8))
            setBackgroundResource(R.drawable.piterfy_history_banner)
            visibility = View.GONE
            bannerText = TextView(context).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            bannerButton = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                setText(R.string.piterfy_history_skip_back)
                minimumHeight = dp(48)
            }
            addView(bannerText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(bannerButton)
        }
        column.addView(banner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
            bottomMargin = dp(4)
        })

        // pusta historia w jednym wspólnym wyglądzie (PiterfyStateView)
        empty = com.eddyizm.tempus.ui.components.PiterfyStateView(context)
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

        column.minimumHeight = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        reload()
        return column
    }

    override fun onStart() {
        super.onStart()
        PiterfySheets.expand(dialog)   // w poziomie arkusz bez tego startuje zwinięty i widać tylko tytuł
        PiterfyPlayHistoryStore.addListener(onStore)
        reload()   // coś mogło się zmienić, gdy arkusz był schowany (np. dograł utwór)
    }

    override fun onStop() {
        PiterfyPlayHistoryStore.removeListener(onStore)
        super.onStop()
    }

    override fun onDestroyView() {
        recycler?.adapter = null
        recycler = null
        adapter = null
        empty = null
        banner = null
        bannerText = null
        bannerButton = null
        clearButton = null
        super.onDestroyView()
    }

    private fun reload() {
        val entries = PiterfyPlayHistoryStore.list()
        val now = System.currentTimeMillis()
        val offset = TimeZone.getDefault().getOffset(now).toLong()
        val built = ArrayList<Row>(entries.size + 3)
        var last: Bucket? = null
        for (e in entries) {
            val bucket = PiterfyPlayHistory.bucket(e.playedAt, now, offset)
            if (bucket != last) { built.add(Row.Header(bucket)); last = bucket }
            built.add(Row.Item(e))
        }
        rows = built
        adapter?.notifyDataSetChanged()
        empty?.bind(entries.isNotEmpty(), false, null, true, com.eddyizm.tempus.util.PiterfyStatePlan.Screen.HISTORY)
        recycler?.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        clearButton?.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        showSkipBanner()
    }

    private fun showSkipBanner() {
        val skipped = PiterfyPlayHistoryStore.latestSkip()
        if (skipped == null) { banner?.visibility = View.GONE; return }
        bannerText?.text = getString(R.string.piterfy_history_skip_banner, skipped.title.ifEmpty { skipped.id }, position(skipped.positionMs))
        bannerButton?.setOnClickListener { play(skipped, resume = true) }
        banner?.visibility = View.VISIBLE
    }

    private fun position(ms: Long): String = MusicUtil.getReadableDurationString((ms / 1000L).coerceAtLeast(0L), false)

    /** Gra [entry] jeszcze raz; [resume] wznawia w miejscu pominięcia, w przeciwnym razie utwór leci od początku. */
    private fun play(entry: PiterfyPlayHistory.Entry, resume: Boolean) {
        val activity = activity as? MainActivity ?: return
        val child = PiterfyPlayHistoryStore.childOf(entry)
        if (child == null) {
            PiterfyFeedback.error(requireContext(), R.string.piterfy_history_failed)
            return
        }
        MediaManager.replay(activity.mediaBrowserListenableFuture, child, if (resume) entry.positionMs else 0L)
        PiterfyHaptics.confirm(view)
        dismissAllowingStateLoss()
    }

    private fun enqueue(entry: PiterfyPlayHistory.Entry, next: Boolean) {
        val activity = activity as? MainActivity ?: return
        val child = PiterfyPlayHistoryStore.childOf(entry)
        if (child == null) {
            PiterfyFeedback.error(requireContext(), R.string.piterfy_history_failed)
            return
        }
        PiterfyEnqueue.enqueue(activity, child, next)
    }

    private fun clearAll(host: View) {
        val before = PiterfyPlayHistoryStore.list()
        if (before.isEmpty()) return
        PiterfyPlayHistoryStore.clear()
        PiterfyHaptics.heavy(host)
        PiterfyUndo.show(host, getString(R.string.piterfy_history_cleared)) { PiterfyPlayHistoryStore.replaceAll(before) }
    }

    private fun removeAt(position: Int, host: View) {
        val entry = (rows.getOrNull(position) as? Row.Item)?.entry ?: return
        val index = PiterfyPlayHistoryStore.list().indexOfFirst { it.id == entry.id }.coerceAtLeast(0)
        PiterfyPlayHistoryStore.remove(entry.id)
        PiterfyUndo.show(host, getString(R.string.piterfy_history_removed, entry.title)) { PiterfyPlayHistoryStore.restore(entry, index) }
    }

    private fun ageText(at: Long): String {
        val age = PiterfyPlayHistory.age(at, System.currentTimeMillis())
        return when (age.unit) {
            AgeUnit.NOW -> getString(R.string.piterfy_history_age_now)
            AgeUnit.MINUTES -> getString(R.string.piterfy_history_age_minutes, age.value)
            AgeUnit.HOURS -> getString(R.string.piterfy_history_age_hours, age.value)
            AgeUnit.DAYS -> getString(R.string.piterfy_history_age_days, age.value)
        }
    }

    private fun touchHelper() = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
        override fun onMove(rv: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

        override fun getSwipeDirs(rv: RecyclerView, holder: RecyclerView.ViewHolder): Int =
            if (holder is ItemHolder) super.getSwipeDirs(rv, holder) else 0   // nagłówków dni nie usuwamy

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
            val position = holder.bindingAdapterPosition
            if (position >= 0) removeAt(position, holder.itemView)
        }
    })

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) HEADER else ITEM

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val context = parent.context
            if (viewType == HEADER) {
                val text = TextView(context).apply {
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                    alpha = 0.7f
                    setPadding(dp(8), dp(16), dp(8), dp(4))
                    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
                }
                return HeaderHolder(text)
            }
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
                contentDescription = context.getString(R.string.piterfy_history_more)
            }
            row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(more)
            return ItemHolder(row, title, subtitle, more)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is Row.Header -> (holder as HeaderHolder).text.setText(
                    when (row.bucket) {
                        Bucket.TODAY -> R.string.piterfy_history_today
                        Bucket.YESTERDAY -> R.string.piterfy_history_yesterday
                        Bucket.EARLIER -> R.string.piterfy_history_earlier
                    },
                )
                is Row.Item -> bindItem(holder as ItemHolder, row.entry)
            }
        }

        private fun bindItem(holder: ItemHolder, entry: PiterfyPlayHistory.Entry) {
            val context = holder.itemView.context
            holder.title.text = entry.title.ifEmpty { entry.id }
            val parts = ArrayList<String>(3)
            if (entry.artist.isNotEmpty()) parts.add(entry.artist)
            parts.add(ageText(entry.playedAt))
            if (entry.skipped) parts.add(context.getString(R.string.piterfy_history_skipped_tag, position(entry.positionMs)))
            holder.subtitle.text = parts.joinToString(" · ")
            holder.itemView.setOnClickListener { play(entry, resume = entry.skipped) }
            holder.more.setOnClickListener { anchor ->
                val at = holder.bindingAdapterPosition
                if (at < 0) return@setOnClickListener
                val menu = PopupMenu(anchor.context, anchor)
                PiterfyActionMenuUi.populate(menu.menu, anchor.context, PiterfyActionMenu.Kind.HISTORY_ITEM, PiterfyActionMenu.historyItem())
                menu.setOnMenuItemClickListener {
                    when (PiterfyActionMenuUi.actionOf(it.itemId)) {
                        PiterfyActionMenu.Action.PLAY -> play(entry, resume = false)
                        PiterfyActionMenu.Action.PLAY_NEXT -> enqueue(entry, next = true)
                        PiterfyActionMenu.Action.ADD_TO_QUEUE -> enqueue(entry, next = false)
                        PiterfyActionMenu.Action.REMOVE_FROM_HISTORY -> removeAt(at, holder.itemView)
                        else -> Unit
                    }
                    true
                }
                menu.show()
            }
        }
    }

    private class HeaderHolder(val text: TextView) : RecyclerView.ViewHolder(text)
    private class ItemHolder(row: View, val title: TextView, val subtitle: TextView, val more: View) : RecyclerView.ViewHolder(row)

    companion object {
        const val TAG = "PiterfyHistorySheet"
        private const val HEADER = 0
        private const val ITEM = 1

        @JvmStatic
        fun show(manager: androidx.fragment.app.FragmentManager) {
            if (manager.findFragmentByTag(TAG) != null || manager.isStateSaved) return
            PiterfyHistorySheet().show(manager, TAG)
        }
    }
}
