package com.eddyizm.tempus.ui.components

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.eddyizm.tempus.R
import com.eddyizm.tempus.util.PiterfyHaptics
import com.eddyizm.tempus.util.PiterfyLibraryPlan
import com.eddyizm.tempus.util.PiterfyLibraryPlan.Filters
import com.eddyizm.tempus.util.PiterfyLibraryPlan.Layout
import com.eddyizm.tempus.util.PiterfyTokens
import com.eddyizm.tempus.util.PiterfyTokens.Space
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Piterfy: pasek nad listą w Bibliotece: przełącznik siatka/lista, chipy filtrów łączonych (Pobrane, Z gwiazdką, Gatunek, Ostatnio
 * dodane), liczba wyników z opisem sortowania i przycisk „Wyczyść”. Filtruje i sortuje ekran ([onFiltersChanged]); tu jest tylko
 * stan i rysowanie, a reguły filtrów mieszczą się w [PiterfyLibraryPlan]. Budowany w kodzie, żeby dopiąć go do istniejących
 * układów bez zmian w XML. Odstępy, cel dotyku, tekst i kolory z tokenów ([PiterfyTokens]), więc wygląda tak samo w trybie jasnym, ciemnym
 * i OLED. Gdy filtry nic nie zostawiły, wyjaśnia to wspólny stan ekranu (PiterfyStateView), a tu zostaje licznik i „Wyczyść”.
 */
class PiterfyLibraryBar(context: Context, private val features: Features) : LinearLayout(context) {
    /** Które chipy ma ekran (np. wykonawcy nie mają „Pobrane” ani gatunku). */
    data class Features(
        val downloaded: Boolean = false,
        val starred: Boolean = false,
        val genre: Boolean = false,
        val recent: Boolean = false,
        val layoutToggle: Boolean = true,
    )

    var onFiltersChanged: ((Filters) -> Unit)? = null
    var onToggleLayout: (() -> Unit)? = null

    /** Wołane przy stuknięciu chipa „Gatunek”: lista gatunków obecnych w danych ekranu. */
    var genreProvider: (() -> List<PiterfyLibraryPlan.Genre>)? = null

    private var filters = Filters()
    private var silent = false                      // zmiany chipów robione przez kod nie przeliczają listy
    private var layout = Layout.GRID

    private val toggleButton = ImageButton(context)
    private val chipsRow = LinearLayout(context)
    private val countView = TextView(context)
    private val clearView = TextView(context)
    private var downloadedChip: Chip? = null
    private var starredChip: Chip? = null
    private var genreChip: Chip? = null
    private var recentChip: Chip? = null

    init {
        orientation = VERTICAL
        setPadding(space(Space.M), space(Space.XS), space(Space.M), space(Space.XS))
        setBackgroundColor(PiterfyTokens.surface(context))

        val top = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (features.layoutToggle) {
            toggleButton.apply {
                val outValue = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                setBackgroundResource(outValue.resourceId)
                setColorFilter(PiterfyTokens.onSurface(context))
                scaleType = android.widget.ImageView.ScaleType.CENTER
                setOnClickListener {
                    PiterfyHaptics.tick(it)
                    onToggleLayout?.invoke()
                }
            }
            val touch = PiterfyTokens.dimen(context, R.dimen.piterfy_touch_min)
            top.addView(toggleButton, LayoutParams(touch, touch))
        }

        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            addView(chipsRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        chipsRow.apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(scroll, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(top, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        if (features.downloaded) downloadedChip = addToggleChip(R.string.library_filter_downloaded) { filters = filters.copy(downloaded = it) }
        if (features.starred) starredChip = addToggleChip(R.string.library_filter_starred) { filters = filters.copy(starred = it) }
        if (features.recent) recentChip = addToggleChip(R.string.library_filter_recent) { filters = filters.copy(recentlyAdded = it) }
        if (features.genre) addGenreChip()

        val bottom = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        countView.apply {
            setTextAppearance(R.style.TextAppearance_Piterfy_Caption)
            setTextColor(PiterfyTokens.muted(context))
            setPadding(space(Space.XS), space(Space.XS), space(Space.XS), space(Space.XS))
            maxLines = 2
        }
        clearView.apply {
            setTextAppearance(R.style.TextAppearance_Piterfy_Label)
            text = context.getString(R.string.library_filter_clear)
            contentDescription = context.getString(R.string.library_filter_clear_cd)
            setTextColor(PiterfyTokens.accent(context))
            minHeight = PiterfyTokens.dimen(context, R.dimen.piterfy_touch_min)
            minWidth = PiterfyTokens.dimen(context, R.dimen.piterfy_touch_min)
            gravity = Gravity.CENTER
            setPadding(space(Space.M), 0, space(Space.M), 0)
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener {
                PiterfyHaptics.tick(it)
                clearFilters(notify = true)
            }
        }
        bottom.addView(countView, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bottom.addView(clearView, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(bottom, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        setLayout(Layout.GRID)
    }

    private fun space(step: Space) = PiterfyTokens.space(context, step)

    private fun newChip(textRes: Int): Chip = Chip(context).apply {
        setChipDrawable(ChipDrawable.createFromAttributes(context, null, 0, R.style.Widget_Piterfy_Chip_Filter))
        setText(textRes)
        isCheckable = true
        isCheckedIconVisible = true
        // cel dotyku co najmniej 48 dp (token piterfy_touch_min), także w trybie TV
        ensureAccessibleTouchTarget(PiterfyTokens.dimen(context, R.dimen.piterfy_touch_min))
        chipsRow.addView(this, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = space(Space.S) })
    }

    private fun addToggleChip(textRes: Int, apply: (Boolean) -> Unit): Chip = newChip(textRes).also { chip ->
        chip.setOnCheckedChangeListener { _, checked ->
            if (silent) return@setOnCheckedChangeListener
            apply(checked)
            PiterfyHaptics.tick(chip)
            changed()
        }
    }

    private fun addGenreChip() {
        val chip = newChip(R.string.library_filter_genre)
        chip.isCheckable = false                                    // stan wyznacza wybrany gatunek, a stuknięcie otwiera wybór
        chip.setOnClickListener { pickGenre() }
        chip.setOnCloseIconClickListener {
            filters = filters.copy(genre = null)
            refreshGenreChip()
            changed()
        }
        genreChip = chip
    }

    private fun pickGenre() {
        val genres = genreProvider?.invoke().orEmpty()
        val builder = MaterialAlertDialogBuilder(context).setTitle(R.string.library_genre_pick_title)
        if (genres.isEmpty()) {
            builder.setMessage(R.string.library_genre_none).setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val labels = genres.map { context.getString(R.string.library_genre_item, it.name, it.count) }.toTypedArray()
        builder.setItems(labels) { _, which ->
            filters = filters.copy(genre = genres[which].name)
            refreshGenreChip()
            PiterfyHaptics.tick(this)
            changed()
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun refreshGenreChip() {
        val chip = genreChip ?: return
        val genre = filters.genre
        if (genre == null) {
            chip.setText(R.string.library_filter_genre)
            chip.isCloseIconVisible = false
            chip.isChecked = false
        } else {
            chip.text = context.getString(R.string.library_filter_genre_value, genre)
            chip.isCloseIconVisible = true
            chip.isChecked = true
        }
    }

    private fun changed() {
        updateClearVisibility()
        onFiltersChanged?.invoke(filters)
    }

    private fun updateClearVisibility() {
        clearView.visibility = if (filters.active) View.VISIBLE else View.GONE
    }

    // ── stan z zewnątrz ──

    fun filters(): Filters = filters

    /** Zdejmuje wszystkie filtry; `notify` = czy ekran ma przeliczyć listę. */
    fun clearFilters(notify: Boolean) {
        filters = Filters()
        silent = true
        for (chip in listOfNotNull(downloadedChip, starredChip, recentChip)) chip.isChecked = false
        silent = false
        refreshGenreChip()
        updateClearVisibility()
        if (notify) onFiltersChanged?.invoke(filters)
    }

    fun setLayout(newLayout: Layout) {
        layout = newLayout
        if (!features.layoutToggle) return
        // ikona pokazuje tryb, na który przełączy stuknięcie
        val icon = if (newLayout == Layout.GRID) R.drawable.ic_view_list else R.drawable.ic_view_grid
        toggleButton.setImageDrawable(ContextCompat.getDrawable(context, icon))
        toggleButton.contentDescription = context.getString(
            if (newLayout == Layout.GRID) R.string.library_layout_to_list else R.string.library_layout_to_grid)
    }

    /** „Pokazano 12 z 345 · Nazwa”; bez filtrów i bez opisu sortowania sam licznik. */
    fun setCount(shown: Int, total: Int, sortLabel: String?) {
        countView.text = when {
            sortLabel.isNullOrBlank() -> context.getString(R.string.library_count, shown, total)
            else -> context.getString(R.string.library_count_sorted, shown, total, sortLabel)
        }
        updateClearVisibility()
    }
}
