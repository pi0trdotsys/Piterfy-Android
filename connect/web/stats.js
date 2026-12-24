/* Piterfy — „Statystyki dla nerdów” (#/statystyki): anatomia biblioteki, stan serwera i Wrapped.
 * Dane liczy serwer (stats.py) i oddaje je pod GET /piterfy-api/stats; ten plik tylko je rysuje (HTML/CSS bez
 * bibliotek, a karta Wrapped to <canvas> zapisywany jako PNG). Podłączenie do routera strony jest w piterfy.js
 * (PAGES.statystyki → PiterfyStats.load / render). Czysta logika: stats-core.js. */
(function () {
  "use strict";
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const core = window.PiterfyStatsCore;
  if (!core || window.PiterfyStats) return;
  const UI = "/piterfy-ui/";
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];
  const reduced = () => (() => { try { return localStorage.getItem("pf-calm") === "1"; } catch (e) { return false; } })();
  const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g,
    (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const NBSP = " ";
  const TABS = [["library", tr("Biblioteka", "Library")], ["server", tr("Serwer", "Server")]];
  // dwie strony z jednych danych: #/statystyki (biblioteka, serwer) i #/wrapped (podsumowania okresów)
  const view = { tab: "library", period: null, page: "stats" };
  let current = null;

  function addStyles() {
    if (document.getElementById("pf-stats-css")) return;
    const link = document.createElement("link");
    link.id = "pf-stats-css";
    link.rel = "stylesheet";
    link.href = UI + "stats.css" + (VERSION ? "?v=" + VERSION : "");
    document.head.appendChild(link);
  }

  // Błędy po ludzku: PiterfyStatus.describe (status.js) tłumaczy status HTTP / błąd sieci na tytuł i podpowiedź; bez modułu zostają krótkie napisy.
  const status = () => window.PiterfyStatus || null;
  function failure(input, fallback) {
    const info = status() ? status().describe(input) : null;
    return info ? { error: info.title, info } : { error: fallback };
  }

  function load() {
    addStyles();
    return fetch("/piterfy-api/stats", {
      cache: "no-cache",
      headers: { "X-ND-Authorization": "Bearer " + (localStorage.getItem("token") || "") },
    }).then((r) => {
      if (r.ok) return r.json();
      return failure({ status: r.status, source: "piterfy-api" }, r.status === 401 ? tr("Zaloguj się ponownie w Piterfy.", "Sign in to Piterfy again.") :
        r.status === 404 ? tr("Statystyki jeszcze się liczą — odśwież stronę za kilka minut.", "The statistics are still being counted. Refresh the page in a few minutes.") : tr("Serwer nie odpowiada (", "The server is not responding (") + r.status + ").");
    }).catch((e) => failure(e, tr("Brak połączenia z serwerem.", "No connection to the server.")));
  }

  // ── klocki ──
  const tile = (label, value, sub, count) =>
    '<div class="pf-st-tile"><span class="pf-st-label">' + esc(label) + '</span><b class="pf-st-value"' +
    (count != null ? ' data-count="' + esc(count) + '"' : "") + ">" + value + "</b>" +
    (sub ? '<span class="pf-st-sub">' + sub + "</span>" : "") + "</div>";

  const section = (title, body, note) =>
    '<section class="pf-sec pf-st-sec"><div class="pf-sec-head"><h2>' + esc(title) + "</h2></div>" +
    (note ? '<p class="pf-st-note">' + note + "</p>" : "") + body + "</section>";

  function barRows(rows, opts) {
    opts = opts || {};
    return '<div class="pf-st-bars">' + rows.map((r, i) =>
      '<div class="pf-st-barrow"><span class="pf-st-barlabel">' + esc(opts.label ? opts.label(r) : r.label) + "</span>" +
      '<span class="pf-st-bar"><i style="--w:' + r.pct + "%;--i:" + i + '"></i></span>' +
      '<span class="pf-st-barval">' + (opts.value ? opts.value(r) : core.fmtNum(r.n)) + "</span></div>").join("") + "</div>";
  }

  function stacked(parts, className) {
    return '<div class="pf-st-stack ' + (className || "") + '">' + parts.filter((p) => p.pct > 0).map((p, i) =>
      '<i class="pf-st-tone-' + p.tone + '" style="--w:' + p.pct.toFixed(2) + "%;--i:" + i + '" title="' + esc(p.label) + '"></i>').join("") + "</div>";
  }

  function legend(parts, fmt) {
    return '<ul class="pf-st-legend">' + parts.map((p) =>
      '<li><i class="pf-st-tone-' + p.tone + '"></i><span>' + esc(p.label) + "</span><b>" + fmt(p) + "</b></li>").join("") + "</ul>";
  }

  function columns(rows, valueFmt) {
    return '<div class="pf-st-cols">' + rows.map((r, i) =>
      '<div class="pf-st-col"><span class="pf-st-colval">' + (r.n ? valueFmt(r) : "") + '</span><span class="pf-st-colbar"><i style="--h:' + r.pct +
      "%;--i:" + i + '"></i></span><span class="pf-st-collabel">' + esc(r.label) + "</span></div>").join("") + "</div>";
  }

  function record(label, song, detail) {
    if (!song) return "";
    return '<div class="pf-st-rec"><span class="pf-st-label">' + esc(label) + "</span><b>" + esc(song.title || "—") + "</b><span>" +
      esc(song.artist || "") + (detail ? " · " + detail : "") + "</span></div>";
  }

  const mmss = (s) => Math.floor(s / 60) + ":" + String(Math.round(s % 60)).padStart(2, "0");
  const decadeLabel = (d) => d + "s";

  // ── Biblioteka ──
  function libraryHtml(l) {
    const q = core.qualityBreakdown(l.quality);
    const quality = l.quality || {};
    const lossyShare = l.tracks ? core.fmtPercent(l.lossless, l.tracks) : "—";
    const checked = quality.checked ? Math.round((quality.checked / Math.max(1, l.tracks)) * 100) : 0;
    const fmtRows = core.bars((l.formats || []).map((f) => [f[0].toUpperCase(), f[1]]));
    const sizeOf = {};
    (l.formats || []).forEach((f) => { sizeOf[f[0].toUpperCase()] = f[2]; });
    const replace = quality.replace || [];
    return '<div class="pf-st-tiles">' +
      tile(tr("Utworów", "Songs"), core.fmtNum(l.tracks), core.fmtNum(l.albums) + NBSP + tr("albumów · ", "albums · ") + core.fmtNum(l.artists) + NBSP + tr("wykonawców", "artists"), l.tracks) +
      tile(tr("Czas muzyki", "Music time"), core.fmtDuration(l.seconds), core.fmtDec(l.seconds / 86400, 1) + NBSP + tr("doby nieprzerwanego grania", "days of non-stop music")) +
      tile(tr("Rozmiar", "Size"), core.fmtBytes(l.bytes), l.tracks ? tr("średnio ", "on average ") + core.fmtBytes(l.bytes / l.tracks) + tr(" na utwór", " per song") : "") +
      tile(tr("Bezstratne", "Lossless"), lossyShare, core.fmtNum(l.lossless) + NBSP + tr("plików · hi-res: ", "files · hi-res: ") + core.fmtNum(l.hires)) +
      tile(tr("Nieodsłuchane", "Not played"), core.fmtPercent(l.unplayed, l.tracks), core.fmtNum(l.unplayed) + NBSP + tr("utworów czeka", "songs are waiting")) +
      tile(tr("Ulubione", "Liked songs"), core.fmtNum(l.starred), l.tracks ? core.fmtPercent(l.starred, l.tracks, 1) + tr(" biblioteki", " of the library") : "") + "</div>" +

      section(tr("Rachunek jakości", "Quality check"),
        stacked(q.segments, "pf-st-stack-lg") +
        legend(q.segments, (s) => core.fmtNum(s.n) + ' <small>' + core.fmtPercent(s.n, q.total, 1) + "</small>") +
        '<p class="pf-st-fact">' + tr('Prawdziwie bezstratnych plików: <b>', 'Genuinely lossless files: <b>') + core.fmtNum(quality.genuine_lossless) + tr("</b> z ", "</b> of ") + core.fmtNum(l.lossless) +
        NBSP + tr("bezstratnych. Hi-res: <b>", "lossless. Hi-res: <b>") + core.fmtNum(l.hires) + "</b>" +
        (l.hires_upsampled ? tr(", w tym ", ", including ") + core.fmtNum(l.hires_upsampled) + NBSP + tr("to płyta CD przeskalowana wyżej", "that are upscaled CD audio") : "") + ".</p>" +
        (replace.length ? '<details class="pf-st-replace"><summary>' + tr("Do wymiany: ", "To replace: ") + core.fmtNum(quality.replace_total) + " " +
          tr((quality.replace_total === 1 ? "plik" : "plików") + " z podrobioną jakością", (quality.replace_total === 1 ? "file" : "files") + " with fake quality") + "</summary><ul>" +
          replace.slice(0, 15).map((r) => '<li><a href="#/song/' + encodeURIComponent(r.id) + '/show"><b>' + esc(r.title) + "</b><span>" + esc(r.artist) +
            "</span></a><em>" + esc(String(r.format).toUpperCase()) + (r.source_kbps ? " ≈ MP3 " + esc(r.source_kbps) + NBSP + "kb/s" : "") +
            "</em></li>").join("") + "</ul></details>" : ""),
        tr("Analiza widma pliku wykrywa „udawany” FLAC i przekodowane MP3. Zbadano " + checked + "% biblioteki.", "Spectrum analysis finds “fake” FLACs and re-encoded MP3s. " + checked + "% of the library checked.")) +

      section(tr("Formaty", "Formats"),
        barRows(fmtRows, { value: (r) => core.fmtNum(r.n) + " <small>" + core.fmtBytes(sizeOf[r.label] || 0) + "</small>" })) +

      '<div class="pf-st-two">' +
      section(tr("Bitrate plików stratnych", "Bitrate of lossy files"), barRows(core.bars(l.lossy_bitrates || []), { label: (r) => r.label + NBSP + "kb/s" })) +
      section(tr("Próbkowanie", "Sample rate"), barRows(core.bars(l.sample_rates || []), { label: (r) => r.label + NBSP + "kHz" }) +
        ((l.bit_depths || []).length ? '<p class="pf-st-fact">' + tr("Głębia bitowa plików bezstratnych: ", "Bit depth of lossless files: ") +
          l.bit_depths.map((d) => "<b>" + d[0] + NBSP + "bit</b> × " + core.fmtNum(d[1])).join(" · ") + "</p>" : "")) +
      "</div>" +

      section(tr("Dekady", "Decades"), columns(core.bars((l.decades || []).map((d) => [decadeLabel(d[0]), d[1]])), (r) => core.fmtNum(r.n)),
        l.years && l.years.average ? tr("Średni rok wydania: ", "Average release year: ") + "<b>" + l.years.average + "</b>" : "") +

      section(tr("Gatunki", "Genres"), barRows(core.bars(l.top_genres || []))) +

      section(tr("Rekordy", "Records"),
        '<div class="pf-st-recs">' +
        record(tr("Najstarszy", "Oldest"), l.years && l.years.oldest, l.years && l.years.oldest && l.years.oldest.year) +
        record(tr("Najnowszy", "Newest"), l.years && l.years.newest, l.years && l.years.newest && l.years.newest.year) +
        record(tr("Najdłuższy", "Longest"), l.records && l.records.longest, l.records && l.records.longest && mmss(l.records.longest.seconds)) +
        record(tr("Najkrótszy", "Shortest"), l.records && l.records.shortest, l.records && l.records.shortest && mmss(l.records.shortest.seconds)) +
        record(tr("Największy plik", "Largest file"), l.records && l.records.biggest, l.records && l.records.biggest && core.fmtBytes(l.records.biggest.bytes)) + "</div>");
  }

  // ── Serwer ──
  const ENGINE_NAMES = { new: tr("Nowi wykonawcy", "New artists"), familiar: tr("Znani wykonawcy", "Familiar artists") };

  function rateTable(rows, nameOf) {
    const keys = Object.keys(rows || {});
    if (!keys.length) return "";
    return '<table class="pf-st-table"><thead><tr><th></th><th>' + tr("Próby", "Attempts") + "</th><th>" + tr("Udane", "Successful") + "</th><th>" + tr("Skuteczność", "Success rate") + '</th></tr></thead><tbody>' +
      keys.map((k) => "<tr><th>" + esc(nameOf(k)) + "</th><td>" + core.fmtNum(rows[k].tried) + "</td><td>" + core.fmtNum(rows[k].got) +
        "</td><td>" + core.fmtPercent(rows[k].got, rows[k].tried) + "</td></tr>").join("") + "</tbody></table>";
  }

  function ring(fraction, text, label) {
    const deg = Math.round(Math.max(0, Math.min(1, fraction || 0)) * 360);
    return '<div class="pf-st-ring" style="--deg:' + deg + 'deg"><b>' + esc(text) + "</b><span>" + esc(label) + "</span></div>";
  }

  /** Karta „Stan serwera”: plakietka statusu, alarmy (awarie przed ostrzeżeniami) i lista pozycji. Bez danych → pusta (starszy stos). */
  function healthHtml(health) {
    const m = core.healthModel(health);
    if (!m) return "";
    const ICON = { ok: "✓", warn: "!", crit: "✕" };
    const alerts = m.alerts.length
      ? '<ul class="pf-st-alerts" role="list">' + m.alerts.map((a) =>
        '<li class="pf-st-alert ' + a.level + '"><span class="pf-st-alert-icon" aria-hidden="true">' + ICON[a.level] + "</span><div><b>" +
        esc(a.title) + "</b>" + (a.detail ? "<span>" + esc(a.detail) + "</span>" : "") + "</div></li>").join("") + "</ul>"
      : '<p class="pf-st-note pf-st-allgood">' + tr('Dysk, odkrywanie, Last.fm, Deezer i Soulseek działają bez zastrzeżeń.', 'The disk, discovery, Last.fm, Deezer and Soulseek are all working fine.') + '</p>';
    const items = m.items.length
      ? '<dl class="pf-st-health-items">' + m.items.map((x) =>
        '<div class="pf-st-health-item ' + x.level + '"><dt>' + esc(x.label) + "</dt><dd>" + esc(x.value) + "</dd></div>").join("") + "</dl>"
      : "";
    return '<section class="pf-sec pf-st-sec pf-st-health ' + m.level.cls + '" aria-label="' + tr('Stan serwera', 'Server health') + '"><div class="pf-sec-head"><h2>' + tr('Stan serwera', 'Server health') + '</h2>' +
      '<span class="pf-st-badge ' + m.level.cls + '" role="status">' + esc(m.level.text) + "</span></div>" +
      '<p class="pf-st-note">' + esc(m.summary) + "</p>" + alerts + items + servicesHtml(health && health.services) + "</section>";
  }

  /** Sekcja „Usługi zewnętrzne” (health.services): kropka stanu, nazwa, rola, „ostatnio OK”, błąd, zamiennik i podpowiedź. Bez listy → pusta. */
  function servicesHtml(list) {
    const m = core.servicesModel(list);
    if (!m) return "";
    return '<div class="pf-st-services"><h3>' + tr('Usługi zewnętrzne', 'External services') + (m.problems ? ' <span class="pf-st-svc-count">' + m.problems + tr(" wymaga uwagi", m.problems === 1 ? " needs attention" : " need attention") + "</span>" : "") +
      '</h3><ul class="pf-st-svc-list" role="list">' + m.rows.map((r) =>
        '<li class="pf-st-svc ' + r.state + '"><span class="pf-st-svc-dot" aria-hidden="true"></span><div class="pf-st-svc-body"><div class="pf-st-svc-head"><b>' +
        esc(r.name) + '</b><span class="pf-st-svc-state">' + esc(r.stateText) + "</span></div>" +
        '<span class="pf-st-svc-role">' + esc(r.role) + " · " + esc(r.lastOk) + "</span>" +
        (r.error ? '<span class="pf-st-svc-error">' + esc(r.error) + (r.streak ? " (" + esc(r.streak) + ")" : "") + "</span>" : "") +
        (r.fallback ? '<span class="pf-st-svc-fallback' + (r.usingFallback ? " on" : "") + '">' + esc(r.fallback) + "</span>" : "") +
        (r.hint ? '<span class="pf-st-svc-hint">' + esc(r.hint) + "</span>" : "") + "</div></li>").join("") + "</ul></div>";
  }

  /** Karta „Tydzień” (server.weekly): odkrycia, czego uczy się dobór, podcasty na próbie, lista przebojów i dysk. Bez danych → pusta. */
  function weeklyHtml(weekly) {
    const m = core.weeklyModel(weekly);
    if (!m) return "";
    const list = (title, rows, cls) => rows.length
      ? '<div class="pf-st-weekly-col"><h3>' + esc(title) + '</h3><ul class="pf-st-weekly-list" role="list">' + rows.map((r) =>
        '<li><span>' + esc(r.name) + '</span><b class="' + cls + '">' + esc(r.factor) + "</b></li>").join("") + "</ul></div>"
      : "";
    const l = m.learned;
    const learnedHtml = l
      ? '<div class="pf-st-weekly-grid">' + list(tr("Źródła, które się sprawdzają", "Sources that work"), l.topSources, "up") + list(tr("Źródła do ograniczenia", "Sources to cut back"), l.weakSources, "down") +
        list(tr("Gatunki, które lubisz", "Genres you like"), l.topTags, "up") + list(tr("Gatunki rzadziej", "Genres to play less"), l.weakTags, "down") + "</div>" +
        '<p class="pf-st-note">' + (l.familiar ? tr("Znani wykonawcy w doborze: ", "Familiar artists in the selection: ") + "<b>" + esc(l.familiar) + "</b>. " : "") +
        (l.mature ? tr("Oceniono " + core.fmtNum(l.mature) + NBSP + "odkryć.", core.fmtNum(l.mature) + NBSP + (l.mature === 1 ? "discovery" : "discoveries") + " rated.") : "") + "</p>"
      : "";
    const podcastsHtml = m.podcasts
      ? '<div class="pf-st-weekly-col"><h3>' + tr('Podcasty na próbie', 'Podcasts on trial') + '</h3>' + (m.podcasts.trials.length
        ? '<ul class="pf-st-weekly-list" role="list">' + m.podcasts.trials.map((t) => "<li><span>" + esc(t.name) + "</span><em>" + esc(t.label) + "</em></li>").join("") + "</ul>"
        : '<p class="pf-st-note">' + tr('Nic na próbie.', 'Nothing on trial.') + '</p>') +
        '<p class="pf-st-note">' + tr('W tym tygodniu: zostało ', 'This week: kept ') + core.fmtNum(m.podcasts.kept) + tr(", usunięto ", ", removed ") + core.fmtNum(m.podcasts.dropped) + ".</p></div>"
      : "";
    const chartHtml = m.chart
      ? '<div class="pf-st-weekly-col"><h3>' + esc(m.chart.name) + '</h3><div class="pf-st-weekly-bar" role="img" aria-label="' + esc(m.chart.percent + "%") +
        '"><i style="width:' + m.chart.percent + '%"></i></div><p class="pf-st-note">' + esc(m.chart.text) + "</p></div>"
      : "";
    const diskHtml = m.disk ? '<p class="pf-st-note pf-st-weekly-disk">' + tr('Dysk: ', 'Disk: ') + esc(m.disk.text) + "</p>" : "";
    const tiles = m.tiles.length ? '<div class="pf-st-tiles">' + m.tiles.map((t) => tile(t.label, t.value, t.sub)).join("") + "</div>" : "";
    return '<section class="pf-sec pf-st-sec pf-st-weekly" aria-label="' + tr('Tydzień', 'This week') + '"><div class="pf-sec-head"><h2>' + tr('Tydzień', 'This week') + '</h2>' +
      (m.generated ? '<span class="pf-st-badge ok">' + esc(core.fmtStamp(m.generated)) + "</span>" : "") + "</div>" +
      tiles + learnedHtml + (podcastsHtml || chartHtml ? '<div class="pf-st-weekly-grid">' + podcastsHtml + chartHtml + "</div>" : "") + diskHtml + "</section>";
  }

  function serverHtml(s, l) {
    const acq = s.acquisition || {};
    const growth = core.growthSeries((s.growth || {}).weeks);
    const disk = core.diskBreakdown(s.disk, l && l.bytes, s.trash && s.trash.bytes);
    const outcomes = core.outcomeRows(acq.outcomes);
    const discover = s.discover || {};
    const engines = rateTable(acq.engines, (k) => k);
    const pools = rateTable(acq.pools, (k) => ENGINE_NAMES[k] || k);
    return healthHtml(s.health) + weeklyHtml(s.weekly) + '<div class="pf-st-tiles">' +
      tile(tr("Nowe w 7 dni", "New in 7 days"), "+" + core.fmtNum((s.growth || {}).added_7), core.fmtNum((s.growth || {}).added_30) + NBSP + tr("w ostatnich 30 dniach", "in the last 30 days")) +
      tile("Soulseek", core.fmtPercent(acq.got, acq.tried), core.fmtNum(acq.got) + NBSP + tr("z ", "of ") + core.fmtNum(acq.tried) + NBSP + tr("prób zakończyło się plikiem", "attempts ended with a file")) +
      tile(tr("Trafność odkryć", "Discovery hit rate"), discover.hit_rate == null ? "—" : Math.round(discover.hit_rate * 100) + "%",
        core.fmtNum(discover.liked) + NBSP + "polubionych, " + core.fmtNum(discover.trashed) + NBSP + "wyrzuconych") +
      tile(tr("Ostatni skan", "Last scan"), s.scanning ? tr("trwa…", "in progress…") : core.fmtStamp(s.last_scan), tr("biblioteki w Navidrome", "of the Navidrome library")) +
      tile(tr("Ostatnie odkrywanie", "Last discovery run"), core.fmtStamp(s.last_run), acq.pending ? core.fmtNum(acq.pending) + NBSP + tr("w kolejce pobierania", "waiting to download") : tr("kolejka pusta", "queue is empty")) + "</div>" +

      section(tr("Przyrost biblioteki", "Library growth"), columns(growth, (r) => core.fmtNum(r.n)),
        tr("Utworów dodanych w kolejnych tygodniach (od poniedziałku)", "Songs added week by week (from Monday)") + ((s.growth || {}).first ? tr(". Najstarszy wpis: ", ". Oldest entry: ") + "<b>" + core.fmtDay(s.growth.first) + "</b>" : "")) +

      section(tr("Dysk", "Disk"),
        disk ? stacked(disk.parts, "pf-st-stack-lg") + legend(disk.parts, (p) => core.fmtBytes(p.bytes)) +
          '<p class="pf-st-fact">' + tr('Zajęte <b>', 'Used <b>') + disk.usedPct + tr("%</b>, wolne <b>", "%</b>, free <b>") + core.fmtBytes(disk.free) + tr("</b> z ", "</b> of ") + core.fmtBytes(disk.total) + ".</p>"
          : '<p class="pf-st-empty">' + tr('Serwer nie podał jeszcze danych o dysku.', 'The server has not reported any disk data yet.') + '</p>') +

      section(tr("Pobieranie nowej muzyki", "Downloading new music"),
        (outcomes.length ? barRows(core.bars(outcomes.map((o) => [o.label, o.n])), { label: (r) => r.label }) : '<p class="pf-st-empty">' + tr('Brak historii pobierania.', 'No download history.') + '</p>') +
        '<div class="pf-st-two">' +
        (engines ? "<div><h3>" + tr("Silnik rekomendacji", "Recommendation engine") + "</h3>" + engines + "</div>" : "") +
        (pools ? "<div><h3>" + tr("Pula kandydatów", "Candidate pool") + "</h3>" + pools + "</div>" : "") + "</div>" +
        (!engines && !pools ? '<p class="pf-st-note">' + tr('Skuteczność według silnika i puli liczy się od najbliższego przebiegu discovera.', 'The success rate by engine and pool counts from the next discover run.') + '</p>' : "") +
        '<div class="pf-st-rings">' + ring(discover.hit_rate, discover.hit_rate == null ? "—" : Math.round(discover.hit_rate * 100) + "%", tr("polubione z ocenionych", "liked of those rated")) +
        ring(acq.soulseek_rate, acq.soulseek_rate == null ? "—" : Math.round(acq.soulseek_rate * 100) + "%", tr("znalezione w Soulseek", "found on Soulseek")) + "</div>",
        tr("Ile propozycji z odkrywania dotarło do biblioteki, a ile z nich zostało.", "How many discovery suggestions reached the library, and how many of them stayed."));
  }

  // ── Wrapped ──
  function currentPeriod(w) {
    const periods = (w && w.periods) || [];
    return periods.find((p) => p.key === view.period) || periods[0] || null;
  }

  function deltaLine(label, pct) {
    if (pct == null) return "";
    return '<li class="' + (pct > 0 ? "up" : pct < 0 ? "down" : "flat") + '"><span>' + esc(label) + "</span><b>" + esc(core.deltaText(pct)) + "</b></li>";
  }

  function wrappedHtml(w) {
    const periods = (w && w.periods) || [];
    if (!periods.length) {
      return section("Wrapped", '<p class="pf-st-empty">' + tr('Historia odsłuchów dopiero się zbiera', 'Your play history has only just started') +
        (w && w.history_since ? tr(" (od ", " (since ") + core.fmtDay(w.history_since) + ")" : "") +
        tr(". Wrapped pojawi się po pierwszych dniach słuchania.", ". Wrapped will appear after the first few days of listening.") + "</p>");
    }
    const p = currentPeriod(w);
    const m = core.cardModel(p);
    const compare = p.compare;
    return '<div class="pf-st-periods" role="tablist">' + periods.map((x) =>
      '<button type="button" role="tab" data-st-period="' + esc(x.key) + '"' + (x.key === p.key ? ' aria-selected="true"' : "") + ">" + esc(core.periodLabel(x)) + "</button>").join("") + "</div>" +
      '<div class="pf-st-wrapped"><div class="pf-st-card-wrap"><canvas class="pf-st-card" width="1080" height="1350" aria-label="' + tr('Karta Wrapped: ', 'Wrapped card: ') + esc(m.title) + '"></canvas>' +
      '<div class="pf-st-actions"><button type="button" class="pf-st-btn" data-st-act="story">' + tr('▶ Odtwórz story', '▶ Play the story') + '</button>' +
      '<button type="button" class="pf-st-btn pf-st-btn-ghost" data-st-act="share">' + tr('Udostępnij', 'Share') + '</button>' +
      '<button type="button" class="pf-st-btn pf-st-btn-ghost" data-st-act="download">' + tr('Pobierz obrazek', 'Download the image') + '</button></div></div>' +
      '<div class="pf-st-wdetails">' +
      (p.listener ? '<div class="pf-st-listener"><span class="pf-st-label">' + tr('Twój typ słuchacza', 'Your listener type') + '</span><b>' + esc(p.listener.name) + "</b><p>" + esc(p.listener.blurb) + "</p><ul>" +
        p.listener.why.map((x) => "<li>" + esc(x) + "</li>").join("") + "</ul></div>" :
        '<div class="pf-st-listener"><span class="pf-st-label">' + tr('Twój typ słuchacza', 'Your listener type') + '</span><p>' + tr('Za mało odsłuchów w tym okresie (potrzeba co najmniej 15).', 'Not enough plays in this period (at least 15 are needed).') + '</p></div>') +
      (compare ? '<div class="pf-st-compare"><span class="pf-st-label">' + tr('W porównaniu z ', 'Compared with ') + (p.kind === "month" ? tr("poprzednim miesiącem", "the previous month") : tr("poprzednim rokiem", "the previous year")) +
        '</span><ul>' + deltaLine(tr("Odsłuchy (", "Plays (") + core.fmtNum(compare.prev_plays) + " → " + core.fmtNum(p.plays) + ")", compare.plays) +
        deltaLine(tr("Czas słuchania", "Listening time"), compare.minutes) + deltaLine(tr("Różni wykonawcy", "Different artists"), compare.artists) + "</ul></div>" : "") +
      '<div class="pf-st-top"><span class="pf-st-label">' + tr('Najczęściej', 'Most played') + '</span>' +
      barRows(core.bars((p.top_artists || []).map((a) => [a.name, a.plays]))) + "</div>" +
      ((p.top_tracks || []).length ? '<ol class="pf-st-tracks">' + p.top_tracks.map((t) =>
        "<li><b>" + esc(t.title) + "</b><span>" + esc(t.artist) + "</span><em>" + core.fmtNum(t.plays) + "×</em></li>").join("") + "</ol>" : "") +
      '<ul class="pf-st-facts">' + m.facts.map((f) => "<li>" + esc(f) + "</li>").join("") + "</ul>" +
      (p.partial ? '<p class="pf-st-note">' + tr('Okres trwa — liczby rosną z każdym dniem.', 'The period is still running, so the numbers grow every day.') + '</p>' : "") + "</div></div>";
  }

  // ── karta Wrapped (canvas) ──
  function themeColors() {
    const cs = getComputedStyle(document.documentElement);
    const get = (name, fallback) => (cs.getPropertyValue(name) || "").trim() || fallback;
    return { bg: get("--pf-bg", "#000000"), deep: get("--pf-deep", "#0e612b"), accent: get("--pf-accent", "#1db954"),
      accent2: get("--pf-accent-2", "#a4edc2"), text: get("--pf-text", "#ffffff"), muted: get("--pf-muted", "#b3b3b3") };
  }

  function roundRect(ctx, x, y, w, h, r) {
    ctx.beginPath();
    ctx.moveTo(x + r, y);
    ctx.arcTo(x + w, y, x + w, y + h, r);
    ctx.arcTo(x + w, y + h, x, y + h, r);
    ctx.arcTo(x, y + h, x, y, r);
    ctx.arcTo(x, y, x + w, y, r);
    ctx.closePath();
  }

  function drawCard(canvas, model) {
    const ctx = canvas.getContext("2d");
    if (!ctx || !model) return;
    const W = canvas.width, H = canvas.height, P = 84, c = themeColors();
    const FONT = "Figtree, system-ui, -apple-system, Segoe UI, Roboto, sans-serif";
    const font = (weight, size) => weight + " " + size + "px " + FONT;
    const measure = (s) => ctx.measureText(s).width;

    const bg = ctx.createLinearGradient(0, 0, W, H);
    bg.addColorStop(0, c.deep);
    bg.addColorStop(0.55, c.bg);
    bg.addColorStop(1, c.bg);
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);
    // miękkie plamy koloru motywu
    [[W * 0.92, 90, 420, c.accent, 0.35], [-40, H * 0.62, 380, c.accent2, 0.16]].forEach((s) => {
      const g = ctx.createRadialGradient(s[0], s[1], 0, s[0], s[1], s[2]);
      g.addColorStop(0, s[3]); g.addColorStop(1, "transparent");
      ctx.globalAlpha = s[4]; ctx.fillStyle = g; ctx.fillRect(0, 0, W, H); ctx.globalAlpha = 1;
    });
    // znak Piterfy: cztery słupki
    ctx.fillStyle = c.accent;
    [[0, 46], [26, 80], [52, 56], [78, 34]].forEach((b) => { roundRect(ctx, W - P - 104 + b[0], P + 4 + (80 - b[1]), 14, b[1], 7); ctx.fill(); });

    ctx.textBaseline = "alphabetic";
    ctx.fillStyle = c.accent; ctx.font = font(700, 28);
    if ("letterSpacing" in ctx) ctx.letterSpacing = "6px";
    ctx.fillText(model.kicker, P, P + 28);
    if ("letterSpacing" in ctx) ctx.letterSpacing = "0px";
    ctx.fillStyle = c.text; ctx.font = font(800, 68);
    ctx.fillText(model.title, P, P + 112);

    // duża liczba zawsze mieści się w szerokości karty (np. „412 godz.” przy 210 px byłoby za szerokie)
    let bigSize = 210;
    while (bigSize > 90) { ctx.font = font(800, bigSize); if (measure(model.big) <= W - P * 2) break; bigSize -= 10; }
    ctx.fillStyle = c.accent;
    ctx.fillText(model.big, P - 6, 112 + 84 + bigSize * 0.92 + 40);
    ctx.fillStyle = c.muted; ctx.font = font(600, 38);
    ctx.fillText(model.bigCaption, P, 112 + 84 + bigSize * 0.92 + 112);
    let y = 112 + 84 + bigSize * 0.92 + 112;
    if (model.delta) {
      ctx.font = font(700, 30);
      const w = measure(model.delta.text) + 52;
      ctx.fillStyle = model.delta.flat ? "rgba(255,255,255,0.14)" : model.delta.up ? "rgba(61,220,132,0.22)" : "rgba(255,120,120,0.22)";
      roundRect(ctx, P, y + 28, w, 58, 29); ctx.fill();
      ctx.fillStyle = model.delta.flat ? c.text : model.delta.up ? "#5ff0a3" : "#ff9a9a";
      ctx.fillText(model.delta.text, P + 26, y + 68);
      y += 86;
    }

    const label = (text, ly) => {
      ctx.fillStyle = c.muted; ctx.font = font(700, 24);
      if ("letterSpacing" in ctx) ctx.letterSpacing = "5px";
      ctx.fillText(text, P, ly);
      if ("letterSpacing" in ctx) ctx.letterSpacing = "0px";
    };
    y += 78;
    if (model.listener) {
      label(tr("TWÓJ TYP SŁUCHACZA", "YOUR LISTENER TYPE"), y);
      ctx.fillStyle = c.text; ctx.font = font(800, 78);
      ctx.fillText(model.listener.name, P, y + 80);
      ctx.fillStyle = c.muted; ctx.font = font(500, 33);
      const lines = core.wrapText(model.listener.blurb, W - P * 2, measure, 2);
      lines.forEach((line, i) => ctx.fillText(line, P, y + 132 + i * 44));
      y += 132 + (lines.length - 1) * 44 + 70;
    }

    label(tr("TOP WYKONAWCY", "TOP ARTISTS"), y);
    model.artists.forEach((a, i) => {
      const ry = y + 62 + i * 56;
      ctx.fillStyle = c.accent; ctx.font = font(800, 38);
      ctx.fillText(String(i + 1), P, ry);
      ctx.fillStyle = c.text; ctx.font = font(700, 40);
      let name = a.name;
      const room = W - P * 2 - 62 - 150;
      while (name.length > 1 && measure(name) > room) name = name.slice(0, -1);
      ctx.fillText(name === a.name ? name : name.trimEnd() + "…", P + 56, ry);
      ctx.fillStyle = c.muted; ctx.font = font(600, 32);
      ctx.textAlign = "right"; ctx.fillText(a.plays + "×", W - P, ry); ctx.textAlign = "left";
    });
    y += 62 + Math.max(0, model.artists.length - 1) * 56 + 70;

    if (model.track && y < H - 190) {
      label(tr("UTWÓR OKRESU", "SONG OF THE PERIOD"), y);
      ctx.fillStyle = c.text; ctx.font = font(800, 42);
      ctx.fillText(core.wrapText(model.track.title, W - P * 2, measure, 1)[0] || "", P, y + 54);
      ctx.fillStyle = c.muted; ctx.font = font(500, 32);
      ctx.fillText(core.wrapText(model.track.artist + " · " + model.track.plays + "×", W - P * 2, measure, 1)[0] || "", P, y + 98);
    }
    ctx.fillStyle = c.muted; ctx.globalAlpha = 0.8; ctx.font = font(600, 28);
    ctx.fillText("piterfy", P, H - 50);
    ctx.globalAlpha = 1;
  }

  function paintCard(box) {
    const canvas = box.querySelector(".pf-st-card");
    const p = current && currentPeriod(current.wrapped);
    if (!canvas || !p) return;
    drawCard(canvas, core.cardModel(p));
    // krój Figtree może dojechać po pierwszym rysunku — rysujemy raz jeszcze, gdy fonty są gotowe
    if (document.fonts && document.fonts.ready) document.fonts.ready.then(() => { if (canvas.isConnected) drawCard(canvas, core.cardModel(p)); });
  }

  function saveCard(box, share) {
    const canvas = box.querySelector(".pf-st-card");
    const p = current && currentPeriod(current.wrapped);
    if (!canvas || !p) return;
    const model = core.cardModel(p);
    canvas.toBlob((blob) => {
      if (!blob) return;
      const file = new File([blob], model.fileName, { type: "image/png" });
      if (share && navigator.canShare && navigator.canShare({ files: [file] })) {
        navigator.share({ files: [file], title: "Piterfy Wrapped · " + model.title }).catch(() => {});
        return;
      }
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url; a.download = model.fileName;
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 4000);
    }, "image/png");
  }

  // ── story (osobny plik, ładowany przy pierwszym użyciu) ──
  let storyLoading = null;
  function ensureStory() {
    if (window.PiterfyStory) return Promise.resolve();
    if (!storyLoading) {
      storyLoading = new Promise((resolve, reject) => {
        const s = document.createElement("script");
        s.src = UI + "stats-story.js" + (VERSION ? "?v=" + VERSION : "");
        s.onload = resolve;
        s.onerror = () => { storyLoading = null; reject(new Error("stats-story.js")); };
        document.head.appendChild(s);
      });
    }
    return storyLoading;
  }

  function playStory() {
    const p = current && currentPeriod(current.wrapped);
    if (!p) return;
    ensureStory().then(() => window.PiterfyStory.open(p)).catch(() => {});
  }

  // ── ekran ──
  function animateCounts(root) {
    root.querySelectorAll("[data-count]").forEach((el) => {
      const target = Number(el.dataset.count);
      if (!Number.isFinite(target) || reduced() || target < 20) return;
      const start = performance.now(), dur = 900;
      const tick = (now) => {
        const t = Math.min(1, (now - start) / dur);
        el.textContent = core.fmtNum(target * (1 - Math.pow(1 - t, 3)));
        if (t < 1 && el.isConnected) requestAnimationFrame(tick); else el.textContent = core.fmtNum(target);
      };
      requestAnimationFrame(tick);
    });
  }

  function bodyHtml(d) {
    if (view.page === "wrapped") return wrappedHtml(d.wrapped);
    if (view.tab === "server") return serverHtml(d.server || {}, d.library || {});
    return libraryHtml(d.library || {});
  }

  function paintBody(box) {
    const body = box.querySelector(".pf-st-body");
    if (!body || !current) return;
    body.innerHTML = bodyHtml(current);
    body.dataset.tab = view.page === "wrapped" ? "wrapped" : view.tab;
    box.querySelectorAll("[data-st-tab]").forEach((b) => b.setAttribute("aria-selected", b.dataset.stTab === view.tab ? "true" : "false"));
    animateCounts(body);
    if (view.page === "wrapped") paintCard(box);
  }

  function bind(box) {
    if (box.dataset.stBound) return;
    box.dataset.stBound = "1";
    box.addEventListener("keydown", (e) => {
      const tab = e.target.closest && e.target.closest("[data-st-tab]");
      if (tab && (e.key === "Enter" || e.key === " ")) { e.preventDefault(); tab.click(); }
    });
    box.addEventListener("click", (e) => {
      const t = e.target.closest("[data-st-tab], [data-st-period], [data-st-act], [data-st-retry]");
      if (!t) return;
      if (t.dataset.stRetry !== undefined) { box.innerHTML = skeleton(); load().then((d) => render(box, d)); return; }
      if (t.dataset.stTab) { e.preventDefault(); view.tab = t.dataset.stTab; paintBody(box); return; }
      if (t.dataset.stPeriod) { view.period = t.dataset.stPeriod; paintBody(box); return; }
      if (t.dataset.stAct === "story") { playStory(); return; }
      if (t.dataset.stAct) saveCard(box, t.dataset.stAct === "share");
    });
  }

  const titleOf = (page) => (page === "wrapped" ? "Wrapped" : tr("Statystyki", "Statistics"));

  function skeleton(page) {
    return '<header class="pf-home-head"><h1 class="pf-hello">' + titleOf(page) + '</h1><span class="pf-page-meta">' + tr('Liczę…', 'Counting…') + '</span></header>' +
      '<div class="pf-st-tiles">' + Array.from({ length: 6 }, () => '<div class="pf-st-tile pf-skeleton"></div>').join("") + "</div>";
  }

  function render(box, data, page) {
    addStyles();
    bind(box);
    view.page = page === "wrapped" ? "wrapped" : "stats";
    if (view.page === "stats" && view.tab === "wrapped") view.tab = "library";
    if (!data || data.error) {
      current = null;
      box.innerHTML = '<header class="pf-home-head"><h1 class="pf-hello">' + titleOf(view.page) + '</h1></header>' +
        (status() && data && data.info ? status().errorHtml(data.info, { retryAttr: "data-st-retry" }) :
          '<p class="pf-st-empty">' + esc((data && data.error) || tr("Nie udało się pobrać statystyk.", "Could not load the statistics.")) +
          '</p><button type="button" class="pf-st-btn" data-st-retry>' + tr('Spróbuj ponownie', 'Try again') + '</button>');
      return;
    }
    current = data;
    const wrapped = view.page === "wrapped";
    box.innerHTML = '<header class="pf-home-head"><h1 class="pf-hello">' + titleOf(view.page) + '</h1>' +
      '<span class="pf-page-meta">' + (wrapped ? tr("Twoje podsumowania", "Your summaries") : tr("Dla nerdów", "For nerds")) + tr(" · policzone ", " · counted ") + esc(core.fmtStamp(data.generated)) + "</span>" +
      (wrapped ? "" : '<nav class="pf-st-tabs" aria-label="' + tr('Rodzaj statystyk', 'Type of statistics') + '">' + TABS.map((t) =>
        '<a role="tab" tabindex="0" data-st-tab="' + t[0] + '">' + t[1] + "</a>").join("") + "</nav>") + "</header>" +
      '<div class="pf-st-body"></div>';
    paintBody(box);
  }

  window.PiterfyStats = { load, render, skeleton, core };
})();
