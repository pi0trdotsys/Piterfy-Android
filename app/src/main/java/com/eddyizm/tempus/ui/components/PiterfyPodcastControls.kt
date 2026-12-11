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
import com.eddyizm.tempus.ui.dialog.PiterfyChaptersSheet
import com.eddyizm.tempus.ui.fragment.PlayerBottomSheetFragment
import com.eddyizm.tempus.ui.fragment.PlayerControllerFragment
import com.eddyizm.tempus.ui.fragment.PlayerLyricsFragment
import com.eddyizm.tempus.ui.dialog.PiterfyListenLaterSheet
import com.eddyizm.tempus.ui.dialog.PiterfyPodcastSpeedSheet
import com.eddyizm.tempus.util.Constants
import com.eddyizm.tempus.util.PiterfyAdSkipHub
import com.eddyizm.tempus.util.PiterfyAdSkipPlan
import com.eddyizm.tempus.util.PiterfyAdSkipPrefs
import com.eddyizm.tempus.util.PiterfyChapterHub
import com.eddyizm.tempus.util.PiterfyChapters
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyListenLater
import com.eddyizm.tempus.util.PiterfyMedia
import com.eddyizm.tempus.util.PiterfyPodcastPlan
import com.eddyizm.tempus.util.PiterfyPodcastStore
import com.eddyizm.tempus.util.PiterfySeekBackHub
import com.eddyizm.tempus.util.PiterfySeekBackPlan
import com.eddyizm.tempus.util.PiterfyTranscriptJump
import com.eddyizm.tempus.util.Preferences
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip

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
    private var reviewChip: Chip? = null
    private var chapterLine: TextView? = null
    private var seekBackChip: Chip? = null
    private var infoRow: LinearLayout? = null
    private var progressBar: PiterfyWaveformTimeBar? = null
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
    private val onSeekBack = Runnable { refreshSeekBack() }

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
            // powtórki słówek z trybu nauki: chip pojawia się, gdy ktoś już z trybu nauki korzystał
            reviewChip = chip().apply { setText(R.string.learn_review); visibility = View.GONE }.also { row.addView(it) }

            val scrollView = HorizontalScrollView(ctx).apply {
                id = View.generateViewId()
                isHorizontalScrollBarEnabled = false
                isFillViewport = false
                visibility = View.GONE
                contentDescription = ctx.getString(R.string.podcast_controls_description)
                addView(row)
            }
            parent.addView(scrollView, ConstraintLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT))
            val line = createChapterLine(parent)   // dodany do układu przed klonowaniem, żeby ConstraintSet znał jego rozmiar i widoczność
            val set = ConstraintSet()
            set.clone(parent)
            set.connect(scrollView.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, dp(16))
            set.connect(scrollView.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, dp(16))
            set.connect(scrollView.id, ConstraintSet.TOP, sector.id, ConstraintSet.BOTTOM)
            set.connect(below.id, ConstraintSet.TOP, scrollView.id, ConstraintSet.BOTTOM)
            if (line != null) connectChapterLine(parent, set, line)
            set.applyTo(parent)
            scroll = scrollView
            progressBar = root.findViewById<View>(R.id.exo_progress) as? PiterfyWaveformTimeBar
            root.findViewById<View>(R.id.exo_next)?.setOnLongClickListener { chapterStep(true) }
            root.findViewById<View>(R.id.exo_prev)?.setOnLongClickListener { chapterStep(false) }

            PiterfySeekBackHub.addListener(onSeekBack)
            speedChip?.setOnClickListener { openSpeed(it) }
            silenceChip?.setOnClickListener { toggleSilence(it) }
            chaptersChip?.setOnClickListener { openChapters() }
            laterChip?.setOnClickListener { PiterfyListenLaterSheet.show(fragment.parentFragmentManager) }
            reviewChip?.setOnClickListener {
                PiterfyHaptics.tick(it)
                com.eddyizm.tempus.ui.dialog.PiterfyReviewSheet.open(fragment.parentFragmentManager, itemId)
            }
            true
        }.getOrDefault(false)
    }

    /** Odświeża wiersz dla bieżącego elementu odtwarzacza: widoczny tylko przy odcinku podcastu. */
    fun update(player: MediaBrowser?) {
        val row = scroll ?: return
        val item = player?.currentMediaItem
        refreshSeekBack()
        val podcast = item != null && (item.mediaMetadata.extras?.getString("type") == Constants.MEDIA_TYPE_PODCAST ||
            PiterfyMedia.isPodcast(item.mediaMetadata.extras?.getString("genre")))
        if (!podcast || item == null) {
            row.visibility = View.GONE
            stopListening()
            itemId = null
            chapterLine?.visibility = View.GONE
            refreshInfoRow()
            progressBar?.setMarkers(LongArray(0), emptyList())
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
        reviewChip = null
        progressBar?.setMarkers(LongArray(0), emptyList())
        progressBar = null
        PiterfySeekBackHub.removeListener(onSeekBack)
        infoRow?.let { (it.parent as? ViewGroup)?.removeView(it) }
        infoRow = null
        chapterLine = null
        seekBackChip = null
        root.findViewById<View>(R.id.exo_next)?.setOnLongClickListener(null)
        root.findViewById<View>(R.id.exo_prev)?.setOnLongClickListener(null)
    }

    private fun startListening() {
        if (listening) return
        listening = true
        PiterfyChapterHub.addListener(onHub)
        PiterfyAdSkipHub.addListener(onHub)
        PiterfyPodcastStore.addListener(onStore)
        handler.postDelayed(ticker, 1000)
    }

    private fun stopListening() {
        if (!listening) return
        listening = false
        PiterfyChapterHub.removeListener(onHub)
        PiterfyAdSkipHub.removeListener(onHub)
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
            chapterLine?.visibility = View.GONE
            refreshInfoRow()
            refreshMarkers(emptyList())
            return
        }
        chip.visibility = View.VISIBLE
        val at = PiterfyChapters.indexAt(list, browser()?.currentPosition ?: 0L)
        val title = list.getOrNull(at)?.title
        chip.text = title ?: context().getString(R.string.podcast_chapters)
        chip.contentDescription = if (title != null) context().getString(R.string.podcast_chapters_now, title) else context().getString(R.string.podcast_chapters)
        chapterLine?.let { line ->
            if (title == null) line.visibility = View.GONE
            else {
                if (line.text != title) line.text = title
                line.contentDescription = context().getString(R.string.podcast_chapter_line_cd, title)
                line.visibility = View.VISIBLE
            }
            refreshInfoRow()
        }
        refreshMarkers(list)
    }

    /** Wiersz pod nazwą audycji jest widoczny, gdy jest w nim bieżący rozdział albo chip powrotu. */
    private fun refreshInfoRow() {
        val row = infoRow ?: return
        val visible = chapterLine?.visibility == View.VISIBLE || seekBackChip?.visibility == View.VISIBLE
        row.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** „Wróć do 12:03” (albo „Do 45:10” po powrocie) dopóki nowa pozycja nie zagra minuty; dla każdego długiego odcinka, utworu i miksu. */
    private fun refreshSeekBack() {
        val chip = seekBackChip ?: return
        val mark = PiterfySeekBackHub.forEpisode(browser()?.currentMediaItem?.mediaId)
        if (mark == null) {
            chip.visibility = View.GONE
        } else {
            val text = context().getString(if (mark.swapped) R.string.piterfy_seekback_chip_forward else R.string.piterfy_seekback_chip, PiterfySeekBackPlan.clock(mark.fromMs))
            if (chip.text != text) chip.text = text
            chip.visibility = View.VISIBLE
        }
        refreshInfoRow()
    }

    private fun seekBackNow(view: View) {
        val id = browser()?.currentMediaItem?.mediaId ?: return
        PiterfyHaptics.confirm(view)
        PiterfyPodcastPlayback.seekBack(id)
    }

    /** Kreski rozdziałów i paski reklam na pasku postępu (reklamy tylko gdy pomijanie jest włączone: pokazujemy to, co zostanie pominięte). */
    private fun refreshMarkers(chapters: List<PiterfyChapters.Chapter>) {
        val bar = progressBar ?: return
        val duration = browser()?.duration?.takeIf { it > 0 } ?: 0L
        val ads = PiterfyAdSkipPlan.eligible(PiterfyAdSkipHub.segmentsFor(itemId), PiterfyAdSkipPrefs.settings(showKey), duration)
            .map { longArrayOf(it.startMs, it.endMs) }
        bar.setMarkers(PiterfyChapters.tickTimesMs(chapters), ads)
    }

    private fun refreshLater() {
        val count = PiterfyPodcastStore.listenLater().size
        laterChip?.text = if (count > 0) context().getString(R.string.podcast_listen_later_count, count) else context().getString(R.string.podcast_listen_later)
        refreshReview()
    }

    /** Chip „Powtórki (N)”: tylko dla kogoś, kto już uczył się z transkrypcji; licznik z pamięci, bez pytania serwera. */
    private fun refreshReview() {
        val chip = reviewChip ?: return
        val used = com.eddyizm.tempus.util.PiterfyLearnPrefs.used()
        chip.visibility = if (used) View.VISIBLE else View.GONE
        if (!used) return
        val due = com.eddyizm.tempus.util.PiterfyLangClient.cachedDue()
        chip.text = if (due > 0) context().getString(R.string.learn_review_count, due) else context().getString(R.string.learn_review)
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
        if (PiterfyChapterHub.forEpisode(itemId).isEmpty()) return
        PiterfyHaptics.tick(scroll)
        val id = itemId
        PiterfyChaptersSheet.show(context(), id, browser) { startMs -> openTranscriptAt(id, startMs) }
    }

    /**
     * „Tekst” przy rozdziale: przełącza pełny odtwarzacz na stronę tekstu i prosi ekran transkrypcji o ustawienie się na początku
     * rozdziału bez przewijania utworu. Prośba idzie dwoma kanałami (argument fragmentu [PiterfyTranscriptJump.ARG_OPEN_AT_MS]
     * i [PiterfyTranscriptJump.consume]); ekran transkrypcji czyta któryś z nich po swojej stronie.
     */
    private fun openTranscriptAt(id: String?, startMs: Long) {
        if (id == null) return
        PiterfyTranscriptJump.request(id, startMs)
        (fragment as? PlayerControllerFragment)?.goToLyricsPage()
        root.post {
            runCatching {
                // ekran tekstu już istnieje: przewiń od razu (argument fragmentu po utworzeniu nie byłby czytany); w układzie
                // dwupanelowym leży w panelu bocznym arkusza, w jednopanelowym w pagerze okładki
                val sheet = fragment.requireActivity().supportFragmentManager.findFragmentByTag("PlayerBottomSheet") as? PlayerBottomSheetFragment
                val lyrics = sheet?.findLyricsFragment()
                    ?: fragment.childFragmentManager.fragments.filterIsInstance<PlayerLyricsFragment>().firstOrNull()
                lyrics?.openTranscriptAt(startMs)
            }
        }
    }

    /** Przytrzymanie „następny” / „poprzedni” w odtwarzaczu przewija o rozdział; false, gdy odcinek nie ma rozdziałów (zostaje zwykłe zachowanie przycisku). */
    private fun chapterStep(forward: Boolean): Boolean {
        val list = PiterfyChapterHub.forEpisode(itemId)
        val player = browser() ?: return false
        if (scroll?.visibility != View.VISIBLE || list.size < PiterfyChapters.MIN_CHAPTERS) return false
        val position = player.currentPosition
        val target = if (forward) PiterfyChapters.nextStartMs(list, position) else PiterfyChapters.previousStartMs(list, position)
        if (target == null) { PiterfyHaptics.reject(root); return true }
        player.seekTo(target)
        PiterfyHaptics.confirm(root)
        list.getOrNull(PiterfyChapters.indexAt(list, target))?.title?.let { PiterfyUndo.info(root, it) }
        return true
    }

    /**
     * Wiersz pod nazwą audycji: po lewej bieżący rozdział (stuknięcie otwiera Spis treści), po prawej chip „Wróć do 12:03” po przewinięciu.
     * Dokładany w kodzie do układu ConstraintLayout; wiersz jest ukryty, dopóki nie ma w nim nic do pokazania.
     */
    private fun createChapterLine(parent: ConstraintLayout): LinearLayout? {
        if (parent.findViewById<View>(R.id.player_artist_name_label) == null || parent.findViewById<View>(R.id.exo_progress) == null) return null
        val ctx = context()
        val line = TextView(ctx).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(0xFFE0E0E0.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, dp(2))
            minHeight = dp(24)
            isFocusable = true
            isClickable = true
            visibility = View.GONE
            setOnClickListener { openChapters() }
        }
        val back = Chip(ctx).apply {
            isFocusable = true
            minimumHeight = dp(40)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            visibility = View.GONE
            setOnClickListener { seekBackNow(it) }
        }
        val row = LinearLayout(ctx).apply {
            id = View.generateViewId()
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.END
            visibility = View.GONE
            addView(line, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        parent.addView(row, ConstraintLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT))
        chapterLine = line
        seekBackChip = back
        infoRow = row
        return row
    }

    private fun connectChapterLine(parent: ConstraintLayout, set: ConstraintSet, row: LinearLayout) {
        val artist = parent.findViewById<View>(R.id.player_artist_name_label)
        val bar = parent.findViewById<View>(R.id.exo_progress)
        val favorite = parent.findViewById<View>(R.id.button_favorite)
        set.connect(row.id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, dp(24))
        if (favorite != null) set.connect(row.id, ConstraintSet.END, favorite.id, ConstraintSet.START, dp(8))
        else set.connect(row.id, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, dp(24))
        set.connect(row.id, ConstraintSet.TOP, artist.id, ConstraintSet.BOTTOM)
        set.connect(bar.id, ConstraintSet.TOP, row.id, ConstraintSet.BOTTOM)
    }

    companion object {
        private const val MENU_ADD = 0x70D0001
        private const val MENU_ADD_NEXT = 0x70D0002
        private const val MENU_OPEN = 0x70D0003
        private const val MENU_ADS = 0x70D0004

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

        /** Pozycje menu odtwarzacza (przy odcinku podcastu), w tym „Nie pomijaj reklam w tym podcaście” / „Pomijaj reklamy w tym podcaście”. */
        @JvmStatic
        fun addMenuItems(menu: Menu, current: Child?) {
            menu.add(Menu.NONE, MENU_ADD, Menu.NONE, R.string.podcast_listen_later_add)
            menu.add(Menu.NONE, MENU_ADD_NEXT, Menu.NONE, R.string.podcast_listen_later_add_next)
            menu.add(Menu.NONE, MENU_OPEN, Menu.NONE, R.string.podcast_listen_later)
            val key = PiterfyPodcastStore.keyFor(current)
            if (key != null) {
                val skipping = PiterfyPodcastStore.adSkipEnabled(key)
                menu.add(Menu.NONE, MENU_ADS, Menu.NONE, if (skipping) R.string.piterfy_adskip_show_off else R.string.piterfy_adskip_show_on)
            }
        }

        /** Obsługa pozycji z [addMenuItems]; zwraca true, gdy kliknięcie było nasze. [current] to odcinek, który teraz gra. */
        @JvmStatic
        fun handleMenu(fragment: Fragment, host: View, item: MenuItem, current: Child?): Boolean {
            when (item.itemId) {
                MENU_ADD -> if (current != null) addToList(host, current, false)
                MENU_ADD_NEXT -> if (current != null) addToList(host, current, true)
                MENU_OPEN -> PiterfyListenLaterSheet.show(fragment.parentFragmentManager)
                MENU_ADS -> toggleShowAdSkip(host, current)
                else -> return false
            }
            return true
        }

        /** Przełącza pomijanie reklam dla audycji bieżącego odcinka i mówi, co się zmieniło. */
        private fun toggleShowAdSkip(host: View, current: Child?) {
            val key = PiterfyPodcastStore.keyFor(current) ?: return
            val on = !PiterfyPodcastStore.adSkipEnabled(key)
            PiterfyPodcastStore.setAdSkipEnabled(key, on)
            val show = current?.album ?: current?.artist ?: ""
            PiterfyHaptics.confirm(host)
            PiterfyUndo.info(host, host.context.getString(if (on) R.string.piterfy_adskip_show_on_done else R.string.piterfy_adskip_show_off_done, show))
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
                maxLines = 1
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
