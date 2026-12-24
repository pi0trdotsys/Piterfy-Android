/* Piterfy — czysta logika „Statystyk dla nerdów” (bez DOM, testowana w Node: stats-core.test.cjs).
 * Serwer (connect/stack/discover/stats.py) liczy wszystko; tutaj tylko formatujemy liczby i układamy dane
 * pod wykresy oraz kartę Wrapped, żeby sam ekran (stats.js) zajmował się wyłącznie rysowaniem. */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.PiterfyStatsCore = api;
})(typeof window !== "undefined" ? window : globalThis, () => {
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const POLISH = tr("pl", "en") === "pl";
  const NBSP = " ";
  const MONTHS = tr("sty lut mar kwi maj cze lip sie wrz paź lis gru", "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec").split(" ");
  const MONTH_NAMES = "January February March April May June July August September October November December".split(" ");

  const num = (value) => (Number.isFinite(Number(value)) ? Number(value) : 0);

  /** 12 345 (twarda spacja jako separator tysięcy, zawsze tak samo — niezależnie od ICU przeglądarki). */
  function fmtNum(value) {
    return String(Math.round(num(value))).replace(/\B(?=(\d{3})+(?!\d))/g, POLISH ? NBSP : ",");
  }

  /** Liczba z przecinkiem dziesiętnym po polsku, bez zbędnego „,0”. */
  function fmtDec(value, digits) {
    const text = num(value).toFixed(digits == null ? 1 : digits);
    return (text.includes(".") ? text.replace(/\.?0+$/, "") : text).replace(".", tr(",", "."));
  }

  function fmtBytes(bytes) {
    let value = num(bytes);
    const units = ["B", "KB", "MB", "GB", "TB", "PB"];
    let i = 0;
    while (value >= 1024 && i < units.length - 1) { value /= 1024; i++; }
    const digits = i === 0 ? 0 : value >= 100 ? 0 : value >= 10 ? 1 : 2;
    return fmtDec(value, digits) + NBSP + units[i];
  }

  /** „12 d 5 h”, „5 h 12 min”, „12 min”. */
  function fmtDuration(seconds) {
    const total = Math.max(0, Math.round(num(seconds)));
    const d = Math.floor(total / 86400);
    const h = Math.floor((total % 86400) / 3600);
    const m = Math.floor((total % 3600) / 60);
    if (d) return d + NBSP + "d" + NBSP + h + NBSP + "h";
    if (h) return h + NBSP + "h" + NBSP + m + NBSP + "min";
    return m + NBSP + "min";
  }

  /** Minuty słuchania: „412 godz.” od 10 godzin, inaczej „95 min”. */
  function fmtListening(minutes) {
    const m = num(minutes);
    return m >= 600 ? fmtNum(m / 60) + NBSP + tr("godz.", "h") : fmtNum(m) + NBSP + "min";
  }

  function fmtPercent(part, total, digits) {
    return total > 0 ? fmtDec((num(part) / num(total)) * 100, digits == null ? 0 : digits) + "%" : "—";
  }

  /** „▲ 18%” / „▼ 7%” / „bez zmian” / „” (brak porównania). */
  function deltaText(pct) {
    if (pct == null || !Number.isFinite(pct)) return "";
    if (pct === 0) return tr("bez zmian", "no change");
    return (pct > 0 ? "▲ " : "▼ ") + Math.abs(pct) + "%";
  }

  /** „5 lis 2026” z „2026-11-05” (bez przesunięć strefy czasowej). */
  function fmtDay(iso) {
    const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(String(iso || ""));
    return m ? Number(m[3]) + NBSP + MONTHS[Number(m[2]) - 1] + NBSP + m[1] : "—";
  }

  /** „16.11” z „2026-11-16”. */
  function fmtShortDay(iso) {
    const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(String(iso || ""));
    return m ? Number(m[3]) + tr(".", "/") + m[2] : "";
  }

  /** Czas ISO (np. z ułamkami sekund) → „16 lis 2026, 14:05” w czasie lokalnym przeglądarki. */
  function fmtStamp(value) {
    const t = Date.parse(value);
    if (!Number.isFinite(t)) return "—";
    const d = new Date(t);
    const pad = (n) => String(n).padStart(2, "0");
    return d.getDate() + NBSP + MONTHS[d.getMonth()] + NBSP + d.getFullYear() + ", " + pad(d.getHours()) + ":" + pad(d.getMinutes());
  }

  /** Poziom z serwera („ok” | „warn” | „crit”; cokolwiek innego → „ok”) → klasa CSS i tekst plakietki. */
  /** Nazwa okresu Wrapped: po polsku gotowa z serwera, po angielsku z klucza („2026-12” → „December 2026”, „2026” bez zmian). */
  function periodLabel(period) {
    const label = String((period && period.label) || "");
    const m = /^(\d{4})-(\d{2})$/.exec(String((period && period.key) || ""));
    return !POLISH && m && MONTH_NAMES[Number(m[2]) - 1] ? MONTH_NAMES[Number(m[2]) - 1] + " " + m[1] : label;
  }

  const HEALTH_LEVELS = { ok: ["ok", tr("Wszystko w porządku", "All good")], warn: ["warn", tr("Wymaga uwagi", "Needs attention")], crit: ["crit", tr("Awaria", "Outage")] };
  function healthLevel(level) {
    const found = HEALTH_LEVELS[level] || HEALTH_LEVELS.ok;
    return { cls: found[0], text: found[1] };
  }

  /**
   * Karta „Stan serwera” z pola server.health: { status, level (klasa, tekst), alerts[], items[] } albo null, gdy serwer
   * nie policzył jeszcze stanu (starsza wersja stosu). Alarmy: najpierw awarie, potem ostrzeżenia (kolejność serwera zostaje).
   */
  function healthModel(health) {
    if (!health || typeof health !== "object") return null;
    const rank = { crit: 0, warn: 1, ok: 2 };
    const level = (v) => (rank[v] == null ? "ok" : v);
    const alerts = (Array.isArray(health.alerts) ? health.alerts : [])
      .filter((a) => a && a.title)
      .map((a, i) => ({ level: level(a.level), code: String(a.code || ""), title: String(a.title), detail: String(a.detail || ""), i }))
      .sort((a, b) => rank[a.level] - rank[b.level] || a.i - b.i)
      .map(({ i, ...rest }) => rest);
    const items = (Array.isArray(health.items) ? health.items : [])
      .filter((x) => x && x.label)
      .map((x) => ({ label: String(x.label), value: String(x.value == null ? "—" : x.value), level: level(x.level) }));
    const status = level(health.status || (alerts[0] && alerts[0].level));
    const crit = alerts.filter((a) => a.level === "crit").length;
    const warn = alerts.filter((a) => a.level === "warn").length;
    const summary = status === "ok" ? tr("Nic nie wymaga uwagi.", "Nothing needs attention.")
      : [crit ? crit + NBSP + tr(crit === 1 ? "awaria" : crit < 5 ? "awarie" : "awarii", crit === 1 ? "outage" : "outages") : "",
        warn ? warn + NBSP + tr(warn === 1 ? "ostrzeżenie" : warn < 5 ? "ostrzeżenia" : "ostrzeżeń", warn === 1 ? "warning" : "warnings") : ""].filter(Boolean).join(", ");
    return Object.assign({ status, summary, alerts, items }, { level: healthLevel(status) });
  }

  /**
   * Sekcja „Usługi zewnętrzne” karty „Stan serwera” z health.services (ta sama lista co GET /piterfy-api/services): każda usługa ma nazwę,
   * rolę, stan (ok / warn / crit / unknown), „ostatnio OK”, ostatni błąd, serię błędów, zamiennik i podpowiedź. Problemy idą na górę
   * (awaria, ostrzeżenie, bez danych, działa; kolejność serwera zostaje w obrębie stanu). Zwraca null bez listy (starszy stos).
   */
  const SERVICE_STATE_TEXT = { ok: tr("działa", "working"), warn: tr("wymaga uwagi", "needs attention"), crit: tr("awaria", "outage"), unknown: tr("bez danych", "no data") };
  function servicesModel(list, now) {
    if (!Array.isArray(list)) return null;
    const rank = { crit: 0, warn: 1, unknown: 2, ok: 3 };
    const nowMs = now == null ? Date.now() : now;
    const ago = (epoch) => {
      const n = Number(epoch);
      return Number.isFinite(n) && n > 0 ? fmtAgo(new Date(n * 1000).toISOString(), nowMs) : "";
    };
    const rows = list.filter((x) => x && x.name).map((x, i) => {
      const state = rank[x.state] == null ? "unknown" : x.state;
      const okAgo = ago(x.last_ok);
      const streak = Number(x.streak) || 0;
      const code = x.error_code != null && x.error_code !== "" ? String(x.error_code) : "";
      let error = x.last_error ? String(x.last_error) : "";
      if (error && code && error.indexOf(code) < 0) error = "HTTP " + code + ": " + error;
      return {
        id: String(x.id || ""), name: String(x.name), role: String(x.role || ""), state, stateText: SERVICE_STATE_TEXT[state],
        lastOk: okAgo ? tr("ostatnio OK: ", "last OK: ") + okAgo : (state === "unknown" ? tr("jeszcze bez wywołań", "not called yet") : tr("bez sukcesu od startu", "no success since the start")),
        error: state === "ok" ? "" : error,
        streak: state === "ok" || !streak ? "" : tr(streak + NBSP + (streak === 1 ? "błąd" : streak % 10 >= 2 && streak % 10 <= 4 && (streak % 100 < 10 || streak % 100 >= 20) ? "błędy" : "błędów") + " z rzędu", streak + NBSP + (streak === 1 ? "error" : "errors") + " in a row"),
        fallback: x.fallback ? (x.using_fallback ? tr("Używam zamiennika: ", "Using a fallback: ") : tr("Zamiennik: ", "Fallback: ")) + String(x.fallback) : "",
        usingFallback: !!x.using_fallback, hint: x.hint ? String(x.hint) : "", i,
      };
    }).sort((a, b) => rank[a.state] - rank[b.state] || a.i - b.i).map(({ i, ...rest }) => rest);
    return rows.length ? { rows, problems: rows.filter((r) => r.state === "warn" || r.state === "crit").length } : null;
  }

  /** „×1,23” z czynnika (liczba > 0); „—” dla reszty. */
  function fmtFactor(value) {
    const n = Number(value);
    if (!Number.isFinite(n) || n <= 0) return "—";
    return "×" + n.toFixed(2).replace(/0$/, "").replace(/\.0$/, "").replace(".", ",");
  }

  const TRIAL_STATUS = { trial: tr("na próbie", "on trial"), kept: tr("zostaje", "staying"), dropped: tr("usunięty", "removed"), disliked: tr("usunięty", "removed") };

  /**
   * Karta „Tydzień” z pola server.weekly (S4): odkrycia z ostatnich 7 dni, czego uczy się dobór, podcasty na próbie, postęp listy
   * przebojów i miejsce na dysku. Wszystkie pola są opcjonalne; zwraca null, gdy nie ma nic do pokazania (starszy stos).
   */
  function weeklyModel(weekly) {
    if (!weekly || typeof weekly !== "object") return null;
    const num = (v) => { if (v == null || v === "") return null; const n = Number(v); return Number.isFinite(n) ? n : null; };
    const obj = (v) => (v && typeof v === "object" && !Array.isArray(v) ? v : null);
    const days = num(weekly.period_days) || 7;
    const tiles = [];
    const d = obj(weekly.discoveries);
    if (d) {
      const added = num(d.added), liked = num(d.liked), trashed = num(d.trashed), pending = num(d.pending);
      if (added != null) tiles.push({ label: tr("Nowe odkrycia", "New discoveries"), value: "+" + fmtNum(added), sub: pending ? fmtNum(pending) + NBSP + tr("w kolejce pobierania", "waiting to download") : tr("w ostatnich " + days + NBSP + "dniach", "in the last " + days + NBSP + (days === 1 ? "day" : "days")) });
      if (liked != null) tiles.push({ label: tr("Polubione", "Liked"), value: fmtNum(liked), sub: added ? fmtPercent(liked, added) + NBSP + tr("nowych", "of the new ones") : "" });
      if (trashed != null) tiles.push({ label: tr("Do kosza", "Binned"), value: fmtNum(trashed), sub: tr("nieodsłuchane lub 1★", "not played or 1★") });
    }
    const rows = (list) => (Array.isArray(list) ? list : []).filter((x) => x && x.name)
      .map((x) => ({ name: String(x.name), factor: fmtFactor(x.factor), n: num(x.n), up: Number(x.factor) >= 1 })).slice(0, 3);
    const l = obj(weekly.learned);
    let learned = null;
    if (l) {
      const model = { topSources: rows(l.top_sources), weakSources: rows(l.weak_sources), topTags: rows(l.top_tags), weakTags: rows(l.weak_tags),
        familiar: num(l.familiar_share) == null ? "" : Math.round(num(l.familiar_share) * 100) + "%", mature: num(l.mature) };
      if (model.topSources.length || model.weakSources.length || model.topTags.length || model.weakTags.length || model.familiar || model.mature) learned = model;
    }
    const p = obj(weekly.podcasts);
    let podcasts = null;
    if (p) {
      const trials = (Array.isArray(p.trials) ? p.trials : []).filter((x) => x && x.name).map((x) => {
        const left = num(x.days_left), status = String(x.status || "trial").toLowerCase();
        return { name: String(x.name), label: (TRIAL_STATUS[status] || status) + (status === "trial" && left != null ? tr(", zostało " + left + NBSP + (left === 1 ? "dzień" : "dni"), ", " + left + NBSP + (left === 1 ? "day" : "days") + " left") : "") };
      }).slice(0, 5);
      const kept = num(p.kept), dropped = num(p.dropped);
      if (trials.length || kept || dropped) podcasts = { trials, kept: kept || 0, dropped: dropped || 0 };
    }
    const c = obj(weekly.chart);
    let chart = null;
    if (c && num(c.total) > 0) {
      const matched = num(c.matched) || 0, total = num(c.total), week = num(c.added_week);
      chart = { name: String(c.name || tr("Lista przebojów", "Charts")), percent: Math.max(0, Math.min(100, Math.round(matched / total * 100))),
        text: fmtNum(matched) + NBSP + tr("z ", "of ") + fmtNum(total) + (week ? " (+" + fmtNum(week) + NBSP + tr("w tym tygodniu)", "this week)") : "") };
    }
    const k = obj(weekly.disk);
    let disk = null;
    if (k && (num(k.free_gb) != null || num(k.forecast_days) != null)) {
      const free = num(k.free_gb), forecast = num(k.forecast_days);
      disk = { text: (free != null ? fmtDec(free, 0) + NBSP + tr("GB wolne", "GB free") : "") + (free != null ? " · " : "") + (forecast != null ? tr("pełny za ~" + forecast + NBSP + "dni", "full in ~" + forecast + NBSP + (forecast === 1 ? "day" : "days")) : tr("przyrost stabilny", "steady growth")) };
    }
    if (!tiles.length && !learned && !podcasts && !chart && !disk) return null;
    return { days, generated: weekly.generated ? String(weekly.generated) : "", tiles, learned, podcasts, chart, disk };
  }

  /** „5 minut temu” / „2 dni temu” z czasu ISO (now — milisekundy, do testów); „—” dla niepoprawnych dat, „przed chwilą” dla przyszłych. */
  function fmtAgo(value, now) {
    const t = Date.parse(value);
    if (!Number.isFinite(t)) return "—";
    const s = Math.max(0, Math.round(((now == null ? Date.now() : now) - t) / 1000));
    if (s < 60) return tr("przed chwilą", "just now");
    const unit = (n, one, few, many, english) => tr(n + NBSP + (n === 1 ? one : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 10 || n % 100 >= 20) ? few : many) + " temu", n + NBSP + english + (n === 1 ? "" : "s") + " ago");
    const m = Math.round(s / 60);
    if (m < 60) return unit(m, /* i18n:ok (polska odmiana, angielski obok) */ "minutę", "minuty", "minut", "minute");
    const h = Math.round(m / 60);
    if (h < 24) return unit(h, /* i18n:ok (polska odmiana, angielski obok) */ "godzinę", "godziny", "godzin", "hour");
    return unit(Math.round(h / 24), /* i18n:ok (polska odmiana, angielski obok) */ "dzień", "dni", "dni", "day");
  }

  /** Szerokość słupka w procentach względem największej wartości (najmniejszy widoczny: 2%, zero zostaje zerem). */
  function barPercent(value, max) {
    if (!(num(value) > 0) || !(num(max) > 0)) return 0;
    return Math.max(2, Math.round((num(value) / num(max)) * 100));
  }

  /** Wiersze wykresu słupkowego z par [etykieta, liczba]. */
  function bars(pairs) {
    const rows = (pairs || []).map((p) => ({ label: String(p[0]), n: num(p[1]) }));
    const max = rows.reduce((m, r) => Math.max(m, r.n), 0);
    return rows.map((r) => Object.assign({ pct: barPercent(r.n, max) }, r));
  }

  /** Struktura jakości plików: segmenty do paska skumulowanego (kolejność = kolejność na pasku). */
  function qualityBreakdown(q) {
    q = q || {};
    const segments = [
      { key: "ok", label: tr("Bez zastrzeżeń", "No concerns"), n: num(q.ok), tone: "good" },
      { key: "suspect", label: tr("Podejrzane", "Suspicious"), n: num(q.suspect) + num(q.upsampled), tone: "warn" },
      { key: "fake", label: tr("Udawane", "Fake"), n: num(q.fake) + num(q.transcoded), tone: "bad" },
      { key: "pending", label: tr("Jeszcze nie zbadane", "Not checked yet"), n: num(q.pending) + num(q.unknown), tone: "muted" },
    ];
    const total = segments.reduce((s, x) => s + x.n, 0);
    return { total, segments: segments.map((s) => Object.assign({ pct: total ? (s.n / total) * 100 : 0 }, s)) };
  }

  /** Oś czasu przyrostu biblioteki: [{label, n, bytes, pct}] z par [poniedziałek, liczba, bajty]. */
  function growthSeries(weeks) {
    const rows = (weeks || []).map((w) => ({ label: fmtShortDay(w[0]), n: num(w[1]), bytes: num(w[2]) }));
    const max = rows.reduce((m, r) => Math.max(m, r.n), 0);
    return rows.map((r) => Object.assign({ pct: barPercent(r.n, max) }, r));
  }

  /** Zajęcie dysku: części paska (biblioteka, reszta zajęta, wolne) i procent zajętego miejsca. */
  function diskBreakdown(disk, libraryBytes, trashBytes) {
    if (!disk || !(num(disk.total) > 0)) return null;
    const total = num(disk.total);
    const library = Math.min(num(libraryBytes), num(disk.used));
    const trash = Math.min(num(trashBytes), Math.max(0, num(disk.used) - library));
    const other = Math.max(0, num(disk.used) - library - trash);
    return {
      total, free: num(disk.free), usedPct: Math.round((num(disk.used) / total) * 100),
      parts: [
        { key: "library", label: tr("Biblioteka", "Library"), bytes: library, tone: "accent" },
        { key: "trash", label: tr("Kosz discovera", "Discover bin"), bytes: trash, tone: "warn" },
        { key: "other", label: tr("Pozostałe", "Other"), bytes: other, tone: "muted" },
        { key: "free", label: tr("Wolne", "Free"), bytes: num(disk.free), tone: "free" },
      ].map((p) => Object.assign({ pct: (p.bytes / total) * 100 }, p)),
    };
  }

  const OUTCOME_LABELS = {
    done: tr("Pobrane i w bibliotece", "Downloaded and in the library"), pending: tr("W trakcie", "In progress"), trashed: tr("Pobrane, potem wyrzucone", "Downloaded, then removed"),
    notfound: tr("Nie ma w Soulseek", "Not on Soulseek"), failed: tr("Pobieranie nie ruszyło", "Download did not start"), fake: tr("Fałszywa jakość", "Fake quality"),
  };

  function outcomeRows(outcomes) {
    return Object.keys(OUTCOME_LABELS).filter((k) => num((outcomes || {})[k]) > 0)
      .map((k) => ({ key: k, label: OUTCOME_LABELS[k], n: num(outcomes[k]) }));
  }

  /** Model karty Wrapped: wszystko, co rysujemy na obrazku, jako gotowe napisy. */
  function cardModel(period) {
    if (!period) return null;
    const compare = period.compare;
    const delta = compare && compare.plays != null
      ? { text: deltaText(compare.plays) + tr(" odsłuchów", " plays"), up: compare.plays > 0, flat: compare.plays === 0 }
      : null;
    const facts = [];
    facts.push(fmtNum(period.tracks) + NBSP + tr("różnych utworów od ", "different songs by ") + fmtNum(period.artists) + NBSP + tr("wykonawców", "artists"));
    facts.push(fmtNum(period.active_days) + NBSP + tr("dni z muzyką", "days with music") + (period.longest_streak > 1
      ? tr(", seria " + period.longest_streak + NBSP + "dni", ", a " + period.longest_streak + "-day streak") : ""));
    if (period.new_artists) facts.push(fmtNum(period.new_artists) + NBSP + tr("nowych wykonawców", "new artists"));
    if (period.busiest_day) facts.push(tr("Rekord: ", "Record: ") + fmtDay(period.busiest_day.day) + " (" + fmtNum(period.busiest_day.plays) + NBSP + tr("odsłuchów)", "plays)"));
    return {
      kicker: "PITERFY WRAPPED",
      title: periodLabel(period) + (period.partial ? tr(" · do dziś", " · so far") : ""),
      big: fmtListening(period.minutes),
      bigCaption: tr("słuchania · ", "of listening · ") + fmtNum(period.plays) + NBSP + tr("odsłuchów", "plays"),
      listener: period.listener ? { name: period.listener.name, blurb: period.listener.blurb, why: (period.listener.why || []).slice(0, 2) } : null,
      artists: (period.top_artists || []).slice(0, 3).map((a) => ({ name: a.name, plays: a.plays })),
      track: period.top_tracks && period.top_tracks[0]
        ? { title: period.top_tracks[0].title, artist: period.top_tracks[0].artist, plays: period.top_tracks[0].plays } : null,
      facts: facts.slice(0, 4),
      delta,
      fileName: "piterfy-wrapped-" + String(period.key || /* i18n:ok (nazwa pliku) */ "okres") + ".png",
    };
  }

  /** Zawija napis do szerokości (mierzonej przez measure(tekst) → piksele), najwyżej maxLines linii (ostatnia ze „…”). */
  function wrapText(text, maxWidth, measure, maxLines) {
    const words = String(text || "").split(/\s+/).filter(Boolean);
    const lines = [];
    let line = "";
    for (const word of words) {
      const next = line ? line + " " + word : word;
      if (measure(next) <= maxWidth || !line) line = next;
      else { lines.push(line); line = word; }
    }
    if (line) lines.push(line);
    if (maxLines && lines.length > maxLines) {
      const kept = lines.slice(0, maxLines);
      let last = kept[maxLines - 1];
      while (last.length > 1 && measure(last + "…") > maxWidth) last = last.slice(0, -1);
      kept[maxLines - 1] = last.replace(/[\s,.;:–-]+$/, "") + "…";
      return kept;
    }
    return lines;
  }

  // ── „story”: slajdy Wrapped w pionie (9:16) ──
  const SLIDE_MS = 7000, TRACK_SLIDE_MS = 12000;
  const PREVIEW_SECONDS = 25, PREVIEW_FADE_IN = 0.8, PREVIEW_FADE_OUT = 0.6;
  const SOUNDTRACK_TRACKS = 5, SOUNDTRACK_SEGMENT = 45;

  /** Lista slajdów dla okresu; slajdy bez danych (gatunki, typ słuchacza, porównanie) są pomijane. */
  function storySlides(period) {
    if (!period) return [];
    const slides = [{ id: "intro", ms: SLIDE_MS }, { id: "time", ms: SLIDE_MS }];
    if ((period.top_artists || []).length) slides.push({ id: "artist", ms: SLIDE_MS });
    if ((period.top_tracks || []).length) slides.push({ id: "tracks", ms: TRACK_SLIDE_MS });
    if ((period.top_genres || []).length) slides.push({ id: "genres", ms: SLIDE_MS });
    if (period.listener) slides.push({ id: "listener", ms: SLIDE_MS });
    if (period.compare && (period.compare.plays != null || period.compare.minutes != null || period.compare.artists != null)) {
      slides.push({ id: "compare", ms: SLIDE_MS });
    }
    slides.push({ id: "finale", ms: 0 }); // finał zostaje na ekranie (bez automatycznego przejścia)
    return slides;
  }

  /** Okno podglądu utworu: od 35% długości (od początku przy krótkich), najwyżej maxLength s (domyślnie 25) i nie dalej niż koniec. */
  function previewWindow(seconds, maxLength) {
    const total = Math.max(0, num(seconds));
    const max = maxLength > 0 ? maxLength : PREVIEW_SECONDS;
    const start = total >= 60 ? Math.floor(total * 0.35) : 0;
    const length = total > 0 ? Math.min(max, total - start) : max;
    return { start, length: Math.max(1, length) };
  }

  /**
   * Ścieżka dźwiękowa dopasowana do slajdów: każdy slajd dostaje utwór o swoim temacie (z top 5 utworów okresu):
   * intro, czas i lista utworów – hit okresu; slajd wykonawcy – najczęściej słuchany utwór top wykonawcy (jeśli jest
   * w top 5, inaczej hit); gatunki, typ słuchacza i porównanie – kolejne pozostałe utwory z listy; finał – znów hit.
   * Kolejne slajdy z tym samym utworem tworzą jeden segment (muzyka nie restartuje się przy zmianie slajdu).
   * Zwraca { segments: [{id,title,artist,start,length}], bySlide: { id slajdu: indeks segmentu } }.
   */
  function soundtrackPlan(period) {
    const tracks = ((period && period.top_tracks) || []).filter((t) => t && t.id).slice(0, SOUNDTRACK_TRACKS);
    const plan = { segments: [], bySlide: {} };
    if (!tracks.length) return plan;
    const anthem = tracks[0];
    const topArtist = String((((period.top_artists || [])[0]) || {}).name || "").trim().toLowerCase();
    const artistTrack = (topArtist && tracks.find((t) => String(t.artist || "").trim().toLowerCase() === topArtist)) || anthem;
    const rest = tracks.filter((t) => t !== anthem && t !== artistTrack);
    const spare = rest.length ? rest : tracks.filter((t) => t !== anthem);
    let k = 0;
    const nextSpare = () => (spare.length ? spare[k++ % spare.length] : anthem);
    const chosen = storySlides(period).map((sl) => {
      if (sl.id === "artist") return [sl.id, artistTrack];
      if (sl.id === "genres" || sl.id === "listener" || sl.id === "compare") return [sl.id, nextSpare()];
      return [sl.id, anthem];
    });
    let last = null;
    chosen.forEach(([slideId, t]) => {
      if (!last || last.id !== String(t.id)) {
        const w = previewWindow(t.seconds, SOUNDTRACK_SEGMENT);
        last = { id: String(t.id), title: String(t.title || ""), artist: String(t.artist || ""), start: w.start, length: w.length };
        plan.segments.push(last);
      }
      plan.bySlide[slideId] = plan.segments.length - 1;
    });
    return plan;
  }

  /** Głośność podglądu (0–1) po t sekundach od startu: wejście 0,8 s, wyjście 0,6 s przed końcem okna. */
  function previewGain(t, length) {
    const fadeIn = Math.min(1, Math.max(0, t / PREVIEW_FADE_IN));
    const fadeOut = Math.min(1, Math.max(0, (length - t) / PREVIEW_FADE_OUT));
    return Math.min(fadeIn, fadeOut);
  }

  /** Średni kolor nasyconych pikseli (RGBA z miniatury okładki) jako „#rrggbb”; null, gdy obraz jest szary/pusty. */
  function dominantColor(rgba) {
    let r = 0, g = 0, b = 0, weight = 0;
    for (let i = 0; i + 3 < rgba.length; i += 4) {
      if (rgba[i + 3] < 200) continue;
      const max = Math.max(rgba[i], rgba[i + 1], rgba[i + 2]), min = Math.min(rgba[i], rgba[i + 1], rgba[i + 2]);
      const sat = max ? (max - min) / max : 0;
      const light = max / 255;
      const w = sat * sat * (light > 0.15 && light < 0.98 ? 1 : 0.1);
      r += rgba[i] * w; g += rgba[i + 1] * w; b += rgba[i + 2] * w; weight += w;
    }
    if (weight < 0.5) return null;
    const hex = (v) => Math.round(Math.min(255, v / weight)).toString(16).padStart(2, "0");
    return "#" + hex(r) + hex(g) + hex(b);
  }

  /** Jasność akcentu do tekstu: rozjaśnia za ciemne kolory (min. luminancja ~0,45), żeby napisy były czytelne. */
  function readableAccent(hex, fallback) {
    const m = /^#?([0-9a-f]{6})$/i.exec(String(hex || ""));
    if (!m) return fallback;
    let [r, g, b] = [0, 2, 4].map((i) => parseInt(m[1].slice(i, i + 2), 16));
    for (let k = 0; k < 6 && 0.299 * r + 0.587 * g + 0.114 * b < 115; k++) { r += (255 - r) * 0.2; g += (255 - g) * 0.2; b += (255 - b) * 0.2; }
    return "#" + [r, g, b].map((v) => Math.round(v).toString(16).padStart(2, "0")).join("");
  }

  return {
    fmtNum, fmtDec, fmtBytes, fmtDuration, fmtListening, fmtPercent, deltaText, fmtDay, fmtShortDay, periodLabel, fmtStamp,
    healthLevel, healthModel, servicesModel, fmtFactor, weeklyModel, fmtAgo,
    barPercent, bars, qualityBreakdown, growthSeries, diskBreakdown, outcomeRows, cardModel, wrapText,
    storySlides, previewWindow, soundtrackPlan, previewGain, dominantColor, readableAccent, SLIDE_MS, TRACK_SLIDE_MS,
  };
});
