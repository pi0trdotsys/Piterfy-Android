package com.eddyizm.tempus.ui.components

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.fragment.app.Fragment
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import com.eddyizm.tempus.R
import com.eddyizm.tempus.subsonic.models.Child
import com.eddyizm.tempus.service.PiterfyPodcastPlayback
import com.eddyizm.tempus.ui.dialog.PiterfyListenLaterSheet
import com.eddyizm.tempus.ui.dialog.PiterfyPodcastSpeedSheet
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.PiterfyChapterHub
import com.eddyizm.tempus.util.PiterfyChapters
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyListenLater
import com.eddyizm.tempus.util.PiterfyMedia
import com.eddyizm.tempus.util.PiterfyPodcastPlan
import com.eddyizm.tempus.util.PiterfyPodcastStore
import com.eddyizm.tempus.util.Preferences
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Piterfy: wiersz sterowania podcastem pod paskiem jakości w pełnym odtwarzaczu: prędkość audycji, pomijanie ciszy, rozdziały
 * i „Do posłuchania”. Wiersz jest dokładany w kodzie do istniejącego układu (bez zmian w plikach XML), widać go tylko przy
 * odcinku podcastu. Statyczne metody poniżej dokładają „Do posłuchania” do menu odcinka, menu odtwarzacza i strony audycji.
 */
@UnstableApi
class PiterfyPodcastControls(
    private val fragment: Fragment,
    private val root: View,
    private val browser: () -> MediaBrowser?,
) {
    private var scroll: HorizontalScrollView? = null
    private var speedChip: Chip? = null
    private var silenceChip: Chip? = null
    private var chaptersChip: Chip? = null
    private var laterChip: Chip? = null
    private var itemId: String? = null
    private var showKey: String? = null
    private var showName: String? = null
    private var listening = false
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refreshChapters()
            if (listening) handler.postDelayed(this, 1000)
        }
    }
    private val onHub = Runnable { refreshChapters() }
    private val onStore = Runnable { refreshLater() }

    /** Czy wiersz udało się dołożyć do układu; jeśli nie, zostają dawne przyciski prędkości i ciszy. */
    val installed: Boolean get() = scroll != null

    private fun context(): Context = root.context
    private fun dp(v: Int) = (v * context().resources.displayMetrics.density).toInt()

    fun install(): Boolean {
        if (scroll != null) return true
        return runCatching {
            val parent = root.findViewById<ConstraintLayout>(R.id.now_playing_media_controller_layout) ?: return false
            val sector = parent.findViewById<View>(R.id.player_media_quality_sector) ?: return false
            val below = parent.findViewById<View>(R.id.player_asset_link_row) ?: return false
            val ctx = context()

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, dp(4))
            }
            fun chip(checkable: Boolean = false): Chip = Chip(ctx).apply {
                isCheckable = checkable
                isFocusable = true
                minimumHeight = dp(48)
                (LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)).also {
                    it.marginEnd = dp(8)
                    layoutParams = it
                }
            }
            speedChip = chip().also { row.addView(it) }
            silenceChip = chip(true).apply { setText(R.string.podcast_skip_silence) }.also { row.addView(it) }
            chaptersChip = chip().apply { setText(R.string.podcast_chapters); maxWidth = dp(220); ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE }.also { row.addView(it) }
            laterChip = chip().apply { setText(R.string.podcast_listen_later) }.also { row.addView(it) }

            val scrollView = HorizontalScrollView(ctx).apply {
                id = View.generateViewId()
                isHorizontalScrollBarEnabled = false
                isFillViewport = false
                visibility = View.GONE
                contentDescription = ctx.getString(R.string.podcast_controls_description)
                addView(row)
            }
            parent.addView(scrollView, ConstraintLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT))
            val set = ConstraintSet()
            set.clone(parent)
            set.connect(scrollView.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, dp(16))
            set.connect(scrollView.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, dp(16))
            set.connect(scrollView.id, ConstraintSet.TOP, sector.id, ConstraintSet.BOTTOM)
            set.connect(below.id, ConstraintSet.TOP, scrollView.id, ConstraintSet.BOTTOM)
            set.applyTo(parent)
            scroll = scrollView

            speedChip?.setOnClickListener { openSpeed(it) }
            silenceChip?.setOnClickListener { toggleSilence(it) }
            chaptersChip?.setOnClickListener { openChapters() }
            laterChip?.setOnClickListener { PiterfyListenLaterSheet.show(fragment.parentFragmentManager) }
            true
        }.getOrDefault(false)
    }

    /** Odświeża wiersz dla bieżącego elementu odtwarzacza: widoczny tylko przy odcinku podcastu. */
    fun update(player: MediaBrowser?) {
        val row = scroll ?: return
        val item = player?.currentMediaItem
        val podcast = item != null && (item.mediaMetadata.extras?.getString("type") == Constants.MEDIA_TYPE_PODCAST ||
            PiterfyMedia.isPodcast(item.mediaMetadata.extras?.getString("genre")))
        if (!podcast || item == null) {
            row.visibility = View.GONE
            stopListening()
            itemId = null
            return
        }
        itemId = item.mediaId
        showKey = PiterfyPodcastStore.keyFor(item)
        showName = item.mediaMetadata.albumTitle?.toString() ?: item.mediaMetadata.artist?.toString()
        row.visibility = View.VISIBLE
        refreshSpeed()
        refreshSilence()
        refreshChapters()
        refreshLater()
        startListening()
    }

    fun release() {
        stopListening()
        scroll?.let { (it.parent as? ViewGroup)?.removeView(it) }
        scroll = null
        speedChip = null
        silenceChip = null
        chaptersChip = null
        laterChip = null
    }

    private fun startListening() {
        if (listening) return
        listening = true
        PiterfyChapterHub.addListener(onHub)
        PiterfyPodcastStore.addListener(onStore)
        handler.postDelayed(ticker, 1000)
    }

    private fun stopListening() {
        if (!listening) return
        listening = false
        PiterfyChapterHub.removeListener(onHub)
        PiterfyPodcastStore.removeListener(onStore)
        handler.removeCallbacks(ticker)
    }

    // ── odświeżanie podpisów ──

    private fun effectiveSpeed(): Float = PiterfyPodcastStore.speed(showKey) ?: Preferences.getPlaybackSpeed()

    private fun refreshSpeed() {
        speedChip?.text = context().getString(R.string.podcast_speed_chip, PiterfyPodcastPlan.label(effectiveSpeed()))
    }

    private fun refreshSilence() {
        silenceChip?.isChecked = PiterfyPodcastStore.settings(showKey).skipSilence
    }

    private fun refreshChapters() {
        val chip = chaptersChip ?: return
        val list = PiterfyChapterHub.forEpisode(itemId)
        if (list.size < PiterfyChapters.MIN_CHAPTERS) {
            chip.visibility = View.GONE
            return
        }
        chip.visibility = View.VISIBLE
        val at = PiterfyChapters.indexAt(list, browser()?.currentPosition ?: 0L)
        val title = list.getOrNull(at)?.title
        chip.text = title ?: context().getString(R.string.podcast_chapters)
        chip.contentDescription = if (title != null) context().getString(R.string.podcast_chapters_now, title) else context().getString(R.string.podcast_chapters)
    }

    private fun refreshLater() {
        val count = PiterfyPodcastStore.listenLater().size
        laterChip?.text = if (count > 0) context().getString(R.string.podcast_listen_later_count, count) else context().getString(R.string.podcast_listen_later)
    }

    // ── akcje ──

    private fun openSpeed(view: View) {
        PiterfyHaptics.tick(view)
        PiterfyPodcastSpeedSheet.show(context(), showKey, showName) {
            refreshSpeed()
            refreshSilence()
        }
    }

    private fun toggleSilence(view: View) {
        val on = silenceChip?.isChecked ?: return
        PiterfyPodcastStore.setSkipSilence(showKey, on)
        PiterfyPodcastPlayback.setSkipSilence(on)
        PiterfyHaptics.tick(view)
    }

    private fun openChapters() {
        val list = PiterfyChapterHub.forEpisode(itemId)
        if (list.isEmpty()) return
        val labels = list.map { "${PiterfyChapters.formatTime(it.startMs)}   ${it.title}" }.toTypedArray<CharSequence>()
        val current = PiterfyChapters.indexAt(list, browser()?.currentPosition ?: 0L)
        MaterialAlertDialogBuilder(context())
            .setTitle(R.string.podcast_chapters)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                browser()?.seekTo(list[which].startMs)
                PiterfyHaptics.confirm(scroll)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        private const val MENU_ADD = 0x70D0001
        private const val MENU_ADD_NEXT = 0x70D0002
        private const val MENU_OPEN = 0x70D0003

        /** Dopisuje odcinek do „Do posłuchania” i pokazuje wynik (dodano, już jest, lista pełna). */
        @JvmStatic
        fun addToList(host: View, child: Child, next: Boolean) {
            val message = when (PiterfyPodcastStore.add(child, next)) {
                PiterfyListenLater.Status.ADDED -> if (next) R.string.podcast_listen_later_added_next else R.string.podcast_listen_later_added
                PiterfyListenLater.Status.MOVED -> R.string.podcast_listen_later_added_next
                PiterfyListenLater.Status.EXISTS -> R.string.podcast_listen_later_exists
                PiterfyListenLater.Status.FULL -> {
                    PiterfyHaptics.reject(host)
                    PiterfyUndo.info(host, host.context.getString(R.string.podcast_listen_later_full, PiterfyListenLater.CAP))
                    return
                }
            }
            PiterfyHaptics.confirm(host)
            PiterfyUndo.info(host, host.context.getString(message))
        }

        /** Pozycje menu odtwarzacza (przy odcinku podcastu). */
        @JvmStatic
        fun addMenuItems(menu: Menu) {
            menu.add(Menu.NONE, MENU_ADD, Menu.NONE, R.string.podcast_listen_later_add)
            menu.add(Menu.NONE, MENU_ADD_NEXT, Menu.NONE, R.string.podcast_listen_later_add_next)
            menu.add(Menu.NONE, MENU_OPEN, Menu.NONE, R.string.podcast_listen_later)
        }

        /** Obsługa pozycji z [addMenuItems]; zwraca true, gdy kliknięcie było nasze. [current] to odcinek, który teraz gra. */
        @JvmStatic
        fun handleMenu(fragment: Fragment, host: View, item: MenuItem, current: Child?): Boolean {
            when (item.itemId) {
                MENU_ADD -> if (current != null) addToList(host, current, false)
                MENU_ADD_NEXT -> if (current != null) addToList(host, current, true)
                MENU_OPEN -> PiterfyListenLaterSheet.show(fragment.parentFragmentManager)
                else -> return false
            }
            return true
        }

        /**
         * Dokłada do arkusza odcinka (SongBottomSheetDialog) dwie pozycje pod „Dodaj do kolejki”, jeśli to odcinek podcastu.
         * [dismiss] zamyka arkusz po wybraniu.
         */
        @JvmStatic
        fun addEpisodeMenu(sheet: View, child: Child?, dismiss: Runnable) {
            if (child == null || !PiterfyMedia.isPodcast(child)) return
            val anchor = sheet.findViewById<TextView>(R.id.add_to_queue_text_view) ?: return
            val parent = anchor.parent as? ViewGroup ?: return
            var at = parent.indexOfChild(anchor) + 1
            fun entry(textRes: Int, next: Boolean) {
                val view = TextView(anchor.context).apply {
                    setText(textRes)
                    setTextColor(anchor.textColors)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, anchor.textSize)
                    typeface = anchor.typeface
                    gravity = anchor.gravity
                    setPaddingRelative(anchor.paddingStart, anchor.paddingTop, anchor.paddingEnd, anchor.paddingBottom)
                    minHeight = anchor.minHeight
                    compoundDrawablePadding = anchor.compoundDrawablePadding
                    val icon = anchor.compoundDrawablesRelative[0]?.constantState?.newDrawable()?.mutate()
                    setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
                    anchor.background?.constantState?.newDrawable()?.let { background = it }
                    isClickable = true
                    isFocusable = true
                    layoutParams = anchor.layoutParams?.let { lp ->
                        when (lp) {
                            is LinearLayout.LayoutParams -> LinearLayout.LayoutParams(lp)
                            is ViewGroup.MarginLayoutParams -> ViewGroup.MarginLayoutParams(lp)
                            else -> ViewGroup.LayoutParams(lp)
                        }
                    }
                    setOnClickListener {
                        addToList(sheet, child, next)
                        dismiss.run()
                    }
                }
                parent.addView(view, at++)
            }
            entry(R.string.podcast_listen_later_add, false)
            entry(R.string.podcast_listen_later_add_next, true)
        }

        /** Przycisk „Do posłuchania · N” obok „Subskrypcje” na stronie podcastów. [anchor] to przycisk, za którym wchodzi nowy. */
        @JvmStatic
        fun addListenLaterButton(anchor: View, fragment: Fragment) {
            val parent = anchor.parent as? ViewGroup ?: return
            val button = MaterialButton(anchor.context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                setOnClickListener { PiterfyListenLaterSheet.show(fragment.parentFragmentManager) }
            }
            fun label() {
                val count = PiterfyPodcastStore.listenLater().size
                button.text = if (count > 0) button.context.getString(R.string.podcast_listen_later_count, count) else button.context.getString(R.string.podcast_listen_later)
            }
            label()
            val listener = Runnable { label() }
            button.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { PiterfyPodcastStore.addListener(listener); label() }
                override fun onViewDetachedFromWindow(v: View) { PiterfyPodcastStore.removeListener(listener) }
            })
            parent.addView(button, parent.indexOfChild(anchor) + 1)
        }
    }
}
