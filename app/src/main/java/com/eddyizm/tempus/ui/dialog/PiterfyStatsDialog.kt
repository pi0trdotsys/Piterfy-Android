package com.eddyizm.tempus.ui.dialog

import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.eddyizm.tempus.R
import com.eddyizm.tempus.ui.components.ColumnsView
import com.eddyizm.tempus.ui.components.RingView
import com.eddyizm.tempus.ui.components.StackView
import com.eddyizm.tempus.util.PiterfyLibrary
import com.eddyizm.tempus.util.PiterfyMotion
import com.eddyizm.tempus.util.PiterfyStatsFormat as F
import com.eddyizm.tempus.util.PiterfyStatsModel
import com.eddyizm.tempus.util.PiterfyStatsModel.Tone
import com.google.android.material.color.MaterialColors

/**
 * Piterfy: „Statystyki dla nerdów” na pełnym ekranie, dwie zakładki: Biblioteka (anatomia biblioteki i rachunek jakości)
 * i Serwer (przyrost, dysk, skuteczność pobierania). Wrapped ma własny ekran obok ([PiterfyWrappedDialog]).
 * Liczy je serwer (stats.py); ekran pokazuje ostatnią zapamiętaną odpowiedź od razu i odświeża ją w tle.
 */
class PiterfyStatsDialog : PiterfyPageDialog() {
    private var stats: PiterfyStatsModel.Stats? = null
    private var tab = 0
    private var message: String? = null
    private lateinit var tabViews: List<TextView>

    private fun toneColor(tone: Tone) = when (tone) {
        Tone.GOOD, Tone.ACCENT -> accent
        Tone.WARN -> 0xFFF2C94C.toInt()
        Tone.BAD -> 0xFFFF6B6B.toInt()
        Tone.MUTED -> ColorUtils.setAlphaComponent(ink, 90)
        Tone.FREE -> track
    }

    override fun pageTitle() = s(R.string.stats_title)

    override fun addHeaderExtras(root: LinearLayout) {
        val ctx = requireContext()
        val tabRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf(R.string.stats_tab_library, R.string.stats_tab_server)
        tabViews = names.mapIndexed { i, id ->
            TextView(ctx).apply {
                text = s(id); textSize = 14f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
                setPadding(dp(18), 0, dp(18), 0); minHeight = dp(44)
                setOnClickListener { tab = i; scroll.scrollTo(0, 0); render() }
                PiterfyMotion.pressable(this)
            }.also { tabRow.addView(it, LinearLayout.LayoutParams(-2, dp(44)).apply { rightMargin = dp(8) }) }
        }
        root.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(tabRow) })
    }

    override fun startLoading() = load()

    /** Przełącza zakładkę (0 biblioteka, 1 serwer); używa tego test na urządzeniu. */
    fun showTab(index: Int) {
        tab = index.coerceIn(0, 1)
        if (viewsReady) scroll.scrollTo(0, 0)
        render()
    }

    // ── dane ──
    private fun load() {
        stats = PiterfyStatsModel.parse(PiterfyLibrary.cachedStats())
        message = if (stats == null) s(R.string.stats_loading) else null
        render()
        PiterfyLibrary.stats({ json ->
            if (!isAdded) return@stats
            PiterfyStatsModel.parse(json)?.let { stats = it; message = null; render() }
        }, { reason ->
            if (!isAdded || stats != null) return@stats
            message = s(when (reason) { "https" -> R.string.stats_error_https; "not_ready" -> R.string.stats_error_not_ready; else -> R.string.stats_error_generic })
            render()
        })
    }

    // ── render ──
    private fun render() {
        if (!isAdded) return
        val data = stats
        tabViews.forEachIndexed { i, view ->
            val on = i == tab
            view.background = rounded(if (on) accent else cardBackground, 22)
            view.setTextColor(if (on) MaterialColors.getColor(view, com.google.android.material.R.attr.colorOnPrimary, Color.BLACK) else ink)
            view.isSelected = on
        }
        subtitle.text = if (data?.generated != null) s(R.string.stats_updated, stamp(data.generated)) else ""
        body.removeAllViews()
        if (data == null) {
            showMessage(message ?: "", if (message != null && message != s(R.string.stats_loading)) ({ load() }) else null)
            return
        }
        if (tab == 0) library(data.library) else server(data)
        animateBody()
    }

    // ── Biblioteka ──
    private fun library(l: PiterfyStatsModel.Library) {
        tiles(listOf(
            Triple(s(R.string.stats_tracks), F.num(l.tracks), s(R.string.stats_albums_artists, F.num(l.albums), F.num(l.artists))),
            Triple(s(R.string.stats_time), F.duration(l.seconds), s(R.string.stats_time_sub, F.dec(l.seconds / 86400.0, 1))),
            Triple(s(R.string.stats_size), F.bytes(l.bytes), s(R.string.stats_size_sub, F.bytes(l.bytes / maxOf(l.tracks, 1)))),
            Triple(s(R.string.stats_lossless), F.percent(l.lossless.toDouble(), l.tracks.toDouble()), s(R.string.stats_lossless_sub, F.num(l.lossless), F.num(l.hires))),
            Triple(s(R.string.stats_unplayed), F.percent(l.unplayed.toDouble(), l.tracks.toDouble()), s(R.string.stats_unplayed_sub, F.num(l.unplayed))),
            Triple(s(R.string.stats_starred), F.num(l.starred), s(R.string.stats_starred_sub, F.percent(l.starred.toDouble(), l.tracks.toDouble(), 1))),
        ))

        val q = l.quality
        val segments = PiterfyStatsModel.qualitySegments(q)
        val checked = if (l.tracks > 0) Math.round(q.checked * 100.0 / l.tracks).toInt() else 0
        section(s(R.string.stats_quality), s(R.string.stats_quality_note, checked))
        add(StackView(requireContext(), segments.map { it.fraction to toneColor(it.tone) }, track), 0, dp(22))
        val names = mapOf("ok" to R.string.stats_q_ok, "suspect" to R.string.stats_q_suspect, "fake" to R.string.stats_q_fake, "pending" to R.string.stats_q_pending)
        val totalSegments = segments.sumOf { it.n }
        legend(segments.map { Triple(toneColor(it.tone), s(names.getValue(it.key)), F.num(it.n) + "  " + F.percent(it.n, totalSegments, 1)) })
        fact(s(R.string.stats_genuine, F.num(q.genuineLossless), F.num(l.lossless), F.num(l.hires)) +
            if (l.hiresUpsampled > 0) " " + s(R.string.stats_hires_fake, F.num(l.hiresUpsampled)) else "")
        if (q.replace.isNotEmpty()) {
            val list = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(4), 0, dp(4), dp(6)) }
            q.replace.take(15).forEach { r ->
                val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
                row.addView(text(r.title, 14f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                val kbps = r.sourceKbps?.let { " · ≈ MP3 $it kb/s" }.orEmpty()
                row.addView(text("${r.artist} · ${r.format.uppercase()}$kbps", 12f, false, muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                list.addView(row)
            }
            val holder = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; background = rounded(cardBackground, 14) }
            val toggle = text("▸ " + s(R.string.stats_replace, F.num(q.replaceTotal)), 14f, true).apply { setPadding(dp(14), dp(14), dp(14), dp(14)) }
            toggle.setOnClickListener {
                val open = list.visibility != View.VISIBLE
                list.visibility = if (open) View.VISIBLE else View.GONE
                toggle.text = (if (open) "▾ " else "▸ ") + s(R.string.stats_replace, F.num(q.replaceTotal))
            }
            holder.addView(toggle); holder.addView(list)
            add(holder, 12)
        }

        section(s(R.string.stats_formats))
        barRows(l.formats.map { Triple(it.label.uppercase(), it.n.toDouble(), F.num(it.n) + "  " + F.bytes(l.formatBytes[it.label] ?: 0)) })
        section(s(R.string.stats_bitrate))
        barRows(l.lossyBitrates.map { Triple(it.label, it.n.toDouble(), F.num(it.n)) })
        section(s(R.string.stats_samplerate))
        barRows(l.sampleRates.map { Triple(it.label, it.n.toDouble(), F.num(it.n)) })
        if (l.bitDepths.isNotEmpty()) fact(s(R.string.stats_bitdepth, l.bitDepths.joinToString(" · ") { "${it.label} bit × ${F.num(it.n)}" }))

        section(s(R.string.stats_decades), l.averageYear?.let { s(R.string.stats_avg_year, it) })
        val maxDecade = l.decades.maxOfOrNull { it.n } ?: 0
        add(HorizontalScrollView(requireContext()).apply {
            isHorizontalScrollBarEnabled = false
            addView(ColumnsView(requireContext(), l.decades.map { Triple(it.label + "s", F.num(it.n), F.fraction(it.n.toDouble(), maxDecade.toDouble())) }, accent, track, ink, muted))
        })

        section(s(R.string.stats_genres))
        barRows(l.topGenres.map { Triple(it.label, it.n.toDouble(), F.num(it.n)) })

        section(s(R.string.stats_records))
        val records = listOfNotNull(
            l.oldest?.let { Triple(s(R.string.stats_rec_oldest), it, it.year?.toString().orEmpty()) },
            l.newest?.let { Triple(s(R.string.stats_rec_newest), it, it.year?.toString().orEmpty()) },
            l.longest?.let { Triple(s(R.string.stats_rec_longest), it, mmss(it.seconds ?: 0)) },
            l.shortest?.let { Triple(s(R.string.stats_rec_shortest), it, mmss(it.seconds ?: 0)) },
            l.biggest?.let { Triple(s(R.string.stats_rec_biggest), it, F.bytes(it.bytes ?: 0)) },
        )
        records.forEach { (label, rec, detail) ->
            val card = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; background = rounded(cardBackground, 14); setPadding(dp(14), dp(10), dp(14), dp(10)) }
            card.addView(text(label.uppercase(), 10.5f, true, muted).apply { letterSpacing = 0.08f })
            card.addView(text(rec.title, 15f, true))
            card.addView(text(listOf(rec.artist, detail).filter { it.isNotEmpty() }.joinToString(" · "), 12.5f, false, muted))
            add(card, 8)
        }
    }

    private fun mmss(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

    // ── Serwer ──
    private fun server(data: PiterfyStatsModel.Stats) {
        val sv = data.server
        val acq = sv.acquisition
        sv.health?.let { health(it) }
        sv.weekly?.let { weekly(it) }
        tiles(listOf(
            Triple(s(R.string.stats_new7), "+" + F.num(sv.added7), s(R.string.stats_new_sub, F.num(sv.added30))),
            Triple(s(R.string.stats_soulseek), F.percent(acq.got.toDouble(), acq.tried.toDouble()), s(R.string.stats_soulseek_sub, F.num(acq.got), F.num(acq.tried))),
            Triple(s(R.string.stats_hit), sv.hitRate?.let { "${Math.round(it * 100)}%" } ?: "—", s(R.string.stats_hit_sub, F.num(sv.liked), F.num(sv.trashed))),
            Triple(s(R.string.stats_scan), if (sv.scanning) s(R.string.stats_scanning) else stamp(sv.lastScan), s(R.string.stats_scan_sub)),
            Triple(s(R.string.stats_run), stamp(sv.lastRun), if (acq.pending > 0) s(R.string.stats_run_queue, F.num(acq.pending)) else s(R.string.stats_run_empty)),
        ))

        section(s(R.string.stats_growth), s(R.string.stats_growth_note) + (sv.firstAdded?.let { " · " + s(R.string.stats_growth_first, F.day(it)) } ?: ""))
        val maxWeek = sv.weeks.maxOfOrNull { it.n } ?: 0
        add(HorizontalScrollView(requireContext()).apply {
            isHorizontalScrollBarEnabled = false
            addView(ColumnsView(requireContext(), sv.weeks.map { Triple(F.shortDay(it.day), if (it.n > 0) F.num(it.n) else "", F.fraction(it.n.toDouble(), maxWeek.toDouble())) }, accent, track, ink, muted))
        })

        section(s(R.string.stats_disk))
        val disk = PiterfyStatsModel.diskSegments(sv.disk, data.library.bytes, sv.trashBytes)
        if (disk == null) {
            add(text(s(R.string.stats_disk_none), 14f, false, muted))
        } else {
            val (parts, usedPct) = disk
            add(StackView(requireContext(), parts.map { it.fraction to toneColor(it.tone) }, track), 0, dp(22))
            val names = mapOf("library" to R.string.stats_disk_library, "trash" to R.string.stats_disk_trash, "other" to R.string.stats_disk_other, "free" to R.string.stats_disk_free)
            legend(parts.map { Triple(toneColor(it.tone), s(names.getValue(it.key)), F.bytes(it.n.toLong())) })
            fact(s(R.string.stats_disk_fact, usedPct, F.bytes(sv.disk!!.free), F.bytes(sv.disk.total)))
        }

        section(s(R.string.stats_acq), s(R.string.stats_acq_note))
        if (acq.outcomes.isEmpty()) add(text(s(R.string.stats_acq_none), 14f, false, muted))
        val outcomeNames = linkedMapOf("done" to R.string.stats_o_done, "pending" to R.string.stats_o_pending, "trashed" to R.string.stats_o_trashed,
            "notfound" to R.string.stats_o_notfound, "failed" to R.string.stats_o_failed, "fake" to R.string.stats_o_fake)
        barRows(outcomeNames.mapNotNull { (key, id) -> acq.outcomes[key]?.takeIf { it > 0 }?.let { Triple(s(id), it.toDouble(), F.num(it)) } })
        if (acq.engines.isNotEmpty()) rateTable(s(R.string.stats_engines), acq.engines.toSortedMap(), null)
        if (acq.pools.isNotEmpty()) rateTable(s(R.string.stats_pools), acq.pools.toSortedMap(), mapOf("new" to s(R.string.stats_pool_new), "familiar" to s(R.string.stats_pool_familiar)))
        if (acq.engines.isEmpty() && acq.pools.isEmpty()) fact(s(R.string.stats_acq_hint))

        val rings = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        fun ring(fraction: Double?, caption: String) = RingView(requireContext(), (fraction ?: 0.0).toFloat(), fraction?.let { "${Math.round(it * 100)}%" } ?: "—", caption, accent, track, ink, muted)
        rings.addView(ring(sv.hitRate, s(R.string.stats_ring_kept)), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(24) })
        rings.addView(ring(acq.soulseekRate, s(R.string.stats_ring_found)))
        add(rings, 22)
    }

    // ── Stan serwera ──
    private fun levelColor(level: PiterfyStatsModel.Level) = when (level) {
        PiterfyStatsModel.Level.OK -> 0xFF4ADE80.toInt()
        PiterfyStatsModel.Level.WARN -> 0xFFFBBF24.toInt()
        PiterfyStatsModel.Level.CRIT -> 0xFFFF6B6B.toInt()
    }

    /** Karta na górze zakładki Serwer: plakietka statusu, alarmy (awarie najpierw) i pozycje; teksty alarmów podaje serwer. */
    private fun health(h: PiterfyStatsModel.Health) {
        val res = requireContext().resources
        val badge = when (h.status) {
            PiterfyStatsModel.Level.OK -> R.string.stats_health_ok
            PiterfyStatsModel.Level.WARN -> R.string.stats_health_warn
            PiterfyStatsModel.Level.CRIT -> R.string.stats_health_crit
        }
        val summary = if (h.status == PiterfyStatsModel.Level.OK) s(R.string.stats_health_none)
        else listOfNotNull(
            h.crit.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.stats_health_crit_count, it, it) },
            h.warn.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.stats_health_warn_count, it, it) },
        ).joinToString(", ")
        val head = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(s(R.string.stats_health), 19f, true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(text(s(badge).uppercase(), 11f, true, 0xFF0B1A10.toInt()).apply {
            letterSpacing = 0.06f; setPadding(dp(12), dp(6), dp(12), dp(6)); background = rounded(levelColor(h.status), 20)
            contentDescription = s(R.string.stats_health) + ": " + s(badge)
        })
        add(head, 4)
        if (summary.isNotEmpty()) add(text(summary, 13f, false, muted).apply { setPadding(dp(2), dp(4), 0, dp(4)) })
        if (h.alerts.isEmpty()) add(text(s(R.string.stats_health_all_good), 13.5f, false, muted).apply { setPadding(dp(2), 0, 0, 0) }, 6)
        h.alerts.forEach { a ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10))
                background = rounded(if (a.level == PiterfyStatsModel.Level.CRIT) ColorUtils.setAlphaComponent(levelColor(a.level), 36) else cardBackground, 12)
            }
            row.addView(text(a.title, 14.5f, true, levelColor(a.level)))
            if (a.detail.isNotEmpty()) row.addView(text(a.detail, 12.5f, false, muted).apply { setPadding(0, dp(2), 0, 0) })
            add(row, 8)
        }
        h.items.forEach { item ->
            val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(View(requireContext()).apply { background = rounded(levelColor(item.level), 4) }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) })
            row.addView(text(item.label, 13f, false, muted), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(text(item.value, 13f, true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, 1.3f))
            add(row, 8)
        }
        if (h.services.isNotEmpty()) services(h.services)
    }

    private fun serviceColor(state: PiterfyStatsModel.ServiceState) = when (state) {
        PiterfyStatsModel.ServiceState.OK -> levelColor(PiterfyStatsModel.Level.OK)
        PiterfyStatsModel.ServiceState.WARN -> levelColor(PiterfyStatsModel.Level.WARN)
        PiterfyStatsModel.ServiceState.CRIT -> levelColor(PiterfyStatsModel.Level.CRIT)
        PiterfyStatsModel.ServiceState.UNKNOWN -> muted
    }

    private fun serviceStateText(state: PiterfyStatsModel.ServiceState) = s(when (state) {
        PiterfyStatsModel.ServiceState.OK -> R.string.stats_service_ok
        PiterfyStatsModel.ServiceState.WARN -> R.string.stats_service_warn
        PiterfyStatsModel.ServiceState.CRIT -> R.string.stats_service_crit
        PiterfyStatsModel.ServiceState.UNKNOWN -> R.string.stats_service_unknown
    })

    /**
     * Sekcja „Usługi zewnętrzne” pod pozycjami karty zdrowia: kropka stanu (stan jest też podany słowem), nazwa, rola, „ostatnio OK”,
     * ostatni błąd z kodem i serią, zamiennik (z zaznaczeniem, że z niego korzystamy) i podpowiedź. Awarie i ostrzeżenia są na górze.
     */
    private fun services(rows: List<PiterfyStatsModel.ServiceRow>) {
        val res = requireContext().resources
        val problems = rows.count { it.needsAttention }
        val title = text(s(R.string.stats_services).uppercase(), 11.5f, true, muted).apply { letterSpacing = 0.06f }
        val head = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(title)
        if (problems > 0) {
            head.addView(text(s(R.string.stats_services_attention, problems), 12f, true, levelColor(PiterfyStatsModel.Level.WARN)).apply { setPadding(dp(8), 0, 0, 0) })
        }
        add(head, 18)
        val now = System.currentTimeMillis()
        rows.forEach { r ->
            val card = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(dp(14), dp(10), dp(14), dp(10)); background = rounded(cardBackground, 12)
                contentDescription = r.name + ": " + serviceStateText(r.state)
            }
            card.addView(View(requireContext()).apply { background = rounded(serviceColor(r.state), 5) },
                LinearLayout.LayoutParams(dp(10), dp(10)).apply { topMargin = dp(5); rightMargin = dp(10) })
            val body = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            val line = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            line.addView(text(r.name, 14f, true), LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(text(serviceStateText(r.state).uppercase(), 10.5f, true, serviceColor(r.state)).apply { letterSpacing = 0.05f; gravity = Gravity.END })
            body.addView(line)
            val last = when {
                r.lastOkEpoch != null -> s(R.string.stats_service_last_ok,
                    android.text.format.DateUtils.getRelativeTimeSpanString((r.lastOkEpoch * 1000).toLong(), now, android.text.format.DateUtils.MINUTE_IN_MILLIS))
                r.state == PiterfyStatsModel.ServiceState.UNKNOWN -> s(R.string.stats_service_no_calls)
                else -> s(R.string.stats_service_never_ok)
            }
            body.addView(text(listOf(r.role, last).filter { it.isNotBlank() }.joinToString(" · "), 12f, false, muted).apply { setPadding(0, dp(2), 0, 0) })
            if (r.needsAttention) {
                r.error?.let { e ->
                    val shown = if (r.errorCode != null && !e.contains(r.errorCode.toString())) s(R.string.stats_service_error_code, r.errorCode, e) else e
                    val streak = if (r.streak > 0) " (" + res.getQuantityString(R.plurals.stats_service_streak, r.streak, r.streak) + ")" else ""
                    body.addView(text(shown + streak, 12f, false).apply { setPadding(0, dp(2), 0, 0) })
                }
            }
            r.fallback?.let { f ->
                val using = r.usingFallback && r.needsAttention
                body.addView(text(s(if (using) R.string.stats_service_fallback_using else R.string.stats_service_fallback, f), 12f, false,
                    if (using) levelColor(PiterfyStatsModel.Level.WARN) else muted).apply { setPadding(0, dp(2), 0, 0) })
            }
            r.hint?.let { body.addView(text(it, 12f, false).apply { setPadding(0, dp(2), 0, 0) }) }
            card.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
            add(card, 8)
        }
    }

    // ── Tydzień ──
    /** Karta pod kartą stanu: odkrycia, czego algorytm się nauczył, podcasty na próbie, postęp listy przebojów i dysk. Wszystko opcjonalne. */
    private fun weekly(w: PiterfyStatsModel.Weekly) {
        val head = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        head.addView(text(s(R.string.stats_weekly), 19f, true))
        head.addView(text(s(R.string.stats_weekly_sub, w.periodDays), 12.5f, false, muted).apply { setPadding(dp(2), dp(2), 0, 0) })
        add(head, 22)

        w.discoveries?.let { d ->
            weeklyBlock(s(R.string.stats_weekly_discoveries)) {
                addView(text(s(R.string.stats_weekly_discoveries_value, F.num(d.added), F.num(d.liked), F.num(d.trashed)), 15f, true))
                val extra = listOfNotNull(
                    PiterfyStatsModel.discoveryRate(d)?.let { "${Math.round(it * 100)}%" },
                    d.pending.takeIf { it > 0 }?.let { s(R.string.stats_weekly_discoveries_pending, F.num(it)) },
                )
                if (extra.isNotEmpty()) addView(text(extra.joinToString(" · "), 12.5f, false, muted).apply { setPadding(0, dp(2), 0, 0) })
            }
        }
        w.learned?.let { l ->
            weeklyBlock(s(R.string.stats_weekly_learned)) {
                factorLines(s(R.string.stats_weekly_top_sources), l.topSources)
                factorLines(s(R.string.stats_weekly_weak_sources), l.weakSources)
                factorLines(s(R.string.stats_weekly_top_tags), l.topTags)
                factorLines(s(R.string.stats_weekly_weak_tags), l.weakTags)
                val notes = listOfNotNull(
                    l.familiarShare?.let { s(R.string.stats_weekly_share, Math.round(it * 100).toInt()) },
                    l.mature.takeIf { it > 0 }?.let { s(R.string.stats_weekly_mature, F.num(it)) },
                )
                if (notes.isNotEmpty()) addView(text(notes.joinToString(" · "), 12f, false, muted).apply { setPadding(0, dp(8), 0, 0) })
            }
        }
        w.podcasts?.takeIf { it.trials.isNotEmpty() || it.kept > 0 || it.dropped > 0 }?.let { p ->
            weeklyBlock(s(R.string.stats_weekly_podcasts)) {
                p.trials.forEach { t ->
                    val status = when (t.status) {
                        "kept" -> s(R.string.stats_weekly_trial_kept)
                        "dropped" -> s(R.string.stats_weekly_trial_dropped)
                        "trial" -> t.daysLeft?.takeIf { it > 0 }?.let { s(R.string.stats_weekly_trial_days, it) } ?: s(R.string.stats_weekly_trial_running)
                        else -> t.status
                    }
                    addView(weeklyPair(t.name, status))
                }
                if (p.kept > 0 || p.dropped > 0) addView(text(s(R.string.stats_weekly_podcast_counts, p.kept, p.dropped), 12f, false, muted).apply { setPadding(0, dp(6), 0, 0) })
            }
        }
        w.chart?.let { c ->
            weeklyBlock(s(R.string.stats_weekly_chart, c.name)) {
                val fraction = PiterfyStatsModel.chartFraction(c)
                addView(text(s(R.string.stats_weekly_chart_value, F.num(c.matched), F.num(c.total), F.percent(c.matched.toDouble(), c.total.toDouble()), F.num(c.addedWeek)), 14.5f, true))
                if (c.total > 0) addView(StackView(requireContext(), listOf(fraction.toFloat() to accent, (1.0 - fraction).toFloat() to track), track),
                    LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(8) })
            }
        }
        w.disk?.takeIf { it.freeGb != null || it.forecastDays != null }?.let { d ->
            weeklyBlock(s(R.string.stats_weekly_disk)) {
                val free = d.freeGb?.let { F.bytes((it * 1024.0 * 1024.0 * 1024.0).toLong()) }
                val value = when {
                    free != null && d.forecastDays != null -> s(R.string.stats_weekly_disk_full_in, free, d.forecastDays)
                    free != null -> s(R.string.stats_weekly_disk_stable, free)
                    else -> s(R.string.stats_weekly_disk_free, "—")
                }
                addView(text(value, 14.5f, true, toneColor(PiterfyStatsModel.forecastTone(d.forecastDays)).takeIf { d.forecastDays != null } ?: ink))
            }
        }
    }

    /** Karta tygodnia: nagłówek małymi literami i treść; wysokość i odstępy jak karty rekordów. */
    private fun weeklyBlock(title: String, fill: LinearLayout.() -> Unit) {
        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(cardBackground, 12); setPadding(dp(14), dp(10), dp(14), dp(12))
        }
        card.addView(text(title.uppercase(), 10.5f, true, muted).apply { letterSpacing = 0.08f; setPadding(0, 0, 0, dp(4)) })
        card.fill()
        add(card, 8)
    }

    private fun weeklyPair(left: String, right: String) = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(2), 0, dp(2))
        addView(text(left, 13.5f, true), LinearLayout.LayoutParams(0, -2, 1.6f))
        addView(text(right, 13f, false, muted).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    /** Podtytuł grupy i wiersze „×1,23 nazwa (19)”; kolor zależy od tego, czy czynnik wzmacnia, czy osłabia. */
    private fun LinearLayout.factorLines(title: String, rows: List<PiterfyStatsModel.Factor>) {
        if (rows.isEmpty()) return
        addView(text(title, 12f, true, muted).apply { setPadding(0, dp(6), 0, dp(2)) })
        rows.forEach { f ->
            val factor = f.factor?.let { "×" + F.dec(it, 2) } ?: "—"
            addView(weeklyPair("${f.name} (${F.num(f.n)})", factor).apply {
                (getChildAt(1) as? TextView)?.setTextColor(toneColor(PiterfyStatsModel.factorTone(f)))
            })
        }
    }

    private fun rateTable(title: String, rows: Map<String, PiterfyStatsModel.Rate>, names: Map<String, String>?) {
        add(text(title, 14f, true, muted).apply { setPadding(dp(2), 0, 0, 0) }, 18)
        val head = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1.4f))
        listOf(s(R.string.stats_tried), s(R.string.stats_got), "%").forEach { head.addView(text(it, 11.5f, true, muted).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, 1f)) }
        add(head, 6)
        rows.forEach { (key, rate) ->
            val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(5), 0, dp(5)) }
            row.addView(text(names?.get(key) ?: key, 13.5f, true), LinearLayout.LayoutParams(0, -2, 1.4f))
            listOf(F.num(rate.tried), F.num(rate.got), F.percent(rate.got.toDouble(), rate.tried.toDouble())).forEach {
                row.addView(text(it, 13.5f).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            add(row)
        }
    }

    companion object {
        const val TAG = "piterfy_stats"
    }
}
