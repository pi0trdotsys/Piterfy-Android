/* Piterfy — napisy w trybie Lite: tekst piosenki albo transkrypcja podcastu na dużych wierszach, ze śledzeniem bieżącej linii i przygaszonym
 * tłumaczeniem PL pod spodem. Ładowany dopiero przy pierwszym otwarciu napisów (lite.js), razem z lyrics-core.js i lite-captions-core.js.
 *
 * Co robi inaczej niż okna „Tekst” (lyrics.js) i „Transkrypcja” (transcript.js) w pełnej wersji:
 *  • rysuje tylko okno ±8 wierszy wokół bieżącego, a resztę zastępują przekładki (iPad mini 4 ma 2 GB RAM; transkrypt ma tysiące wierszy),
 *  • jeden licznik czasu (setTimeout) tylko wtedy, gdy napisy są na ekranie; poza nimi nic nie działa,
 *  • bez rozmyć, cieni i animacji CSS; płynne podążanie to krótkie (≈0,25 s) przewijanie JS tylko przy zmianie linii,
 *  • ręczne przewinięcie wstrzymuje śledzenie, które wraca po kilku sekundach spokoju albo przyciskiem „Śledź”.
 * Źródła: tekst piosenki (pamięć `pf-lyrics:<konto>:<id>` wspólna z oknem tekstów, potem /api/song/<id>, potem lrclib.net) i transkrypcja
 * (GET /piterfy-api/transcript/<id>). Tłumaczenie: POST /piterfy-api/translate (piosenki) i GET /piterfy-api/transcript/<id>/translate?lang=pl
 * (podcasty; stany ready/pending/unavailable). Logika bez DOM: lite-captions-core.js (testy: lite-captions-core.test.cjs). */
(() => {
  "use strict";
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyLiteCaptions) return;
  const core = window.PiterfyLiteCaptionsCore, tcore = window.PiterfyTranscriptCore, timing = window.PiterfyLyricsTiming;
  if (!core || !tcore || !timing) return;

  const read = (key) => { try { return localStorage.getItem(key); } catch (e) { return null; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (e) { /* bez zapisu działa do odświeżenia */ } };
  const token = () => read("token") || "";
  const account = () => read("username") || "";
  const calm = () => read("pf-calm") === "1";
  const audio = () => document.querySelector("audio.music-player-audio, .react-jinke-music-player-main audio");
  const store = () => { try { return window.PiterfyLibrary && window.PiterfyLibrary.store && window.PiterfyLibrary.store(); } catch (e) { return null; } };
  const storeSong = () => { try { const s = store(), p = s && s.getState().player; return (p && p.current && p.current.song) || null; } catch (e) { return null; } };
  const FALLBACK_PODCAST = /(^|\/)(podcasts?|podcasty)(\/|$)/i;
  function isPodcast(song) {
    if (!song) return null;
    if (window.PiterfyMediaKinds) return !!window.PiterfyMediaKinds.isPodcast(song);
    return String(song.type || "").toLowerCase() === "podcast" || /(^|[;,/])\s*(podcasts?|podcasty)\s*($|[;,/])/i.test(song.genre || "") || FALLBACK_PODCAST.test(String(song.path || "").replace(/\\/g, "/"));
  }
  const withTimeout = (ms) => { const controller = new AbortController(); const timer = setTimeout(() => controller.abort(), ms); return { signal: controller.signal, abort: () => controller.abort(), done: () => clearTimeout(timer) }; };   // AbortSignal.timeout dopiero od Safari 16

  /** Bieżący utwór: id, pozycja w sekundach, czy gra (też przy odtwarzaniu na innym urządzeniu w Connect) i rekord utworu, jeśli znany. */
  function nowPlaying() {
    const pb = window.PiterfyPlayback;
    let bridged = null;
    try { bridged = pb && pb.current && pb.current(); } catch (e) { bridged = null; }
    if (bridged && bridged.id) return { id: String(bridged.id), position: (Number(bridged.position) || 0) / 1000, playing: bridged.playing !== false, song: storeSong() || bridged };
    const element = audio();
    const src = element && element.getAttribute("src");
    if (!src) return null;
    let id = "";
    try { const url = new URL(src, location.href); id = url.searchParams.get("id") || url.searchParams.get("mediaId") || ""; } catch (e) { id = ""; }
    return id ? { id, position: element.currentTime || 0, playing: !element.paused && !element.ended, song: storeSong() } : null;
  }
  function seekTo(seconds) {
    const pb = window.PiterfyPlayback;
    try {
      if (pb && pb.seek && pb.current && pb.current()) { pb.seek(seconds * 1000); return; }
    } catch (e) { /* zwykłe przewinięcie elementu */ }
    const element = audio();
    if (element) element.currentTime = seconds;
  }

  // ── stan ──
  const ui = {};
  let rows = [], kind = "none", songId = "", loadState = "idle", baseStatus = "";
  let active = -1, follow = true, held = false, lastTouch = 0, shown = false, timer = 0, generation = 0;   // held: widok ustawiony na rozdział, wraca dopiero „Śledź” albo stuknięcie
  let sizeLevel = core.clampSize(read(core.SIZE_KEY)), trOn = read(core.TRANSLATE_KEY) === "1";
  let heights = [], avg = 0, from = 0, to = 0, nodes = {}, spacerTop = 0, spacerBottom = 0;
  let lastProg = 0, lastProgAt = 0, easeRaf = 0, scrollTimer = 0, lastScrollWork = 0, pendingFocus = null;
  let translation = { id: "", state: "idle", note: "", timer: 0, abort: null, attempt: 0 };
  const transcripts = new Map();   // id → { state: "ready", data } | { state: "none", until } | { state: "loading" }
  const lyricsMemory = new Map();  // id → wynik tekstu (kilka ostatnich utworów)
  const translations = new Map();  // id → tablica tłumaczeń piosenki albo { same: true }
  const remember = (map, key, value, limit) => { map.delete(key); map.set(key, value); while (map.size > limit) map.delete(map.keys().next().value); };

  const el = (tag, cls, parent, text) => {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text != null) node.textContent = text;
    if (parent) parent.appendChild(node);
    return node;
  };
  const tool = (label, parent, click, cls) => { const b = el("button", "pf-lite-cap-btn" + (cls ? " " + cls : ""), parent, label); b.type = "button"; b.addEventListener("click", click); return b; };

  // ── pobieranie: transkrypcje ──
  async function fetchTranscript(id, again) {
    const known = transcripts.get(id);
    if (known && (known.state === "ready" || known.state === "loading" || (known.state === "none" && known.until > Date.now()))) return known;
    remember(transcripts, id, { state: "loading" }, 8);
    const guard = withTimeout(12000);
    try {
      const response = await fetch("/piterfy-api/transcript/" + encodeURIComponent(id), { cache: "no-store", signal: guard.signal, headers: { "X-ND-Authorization": "Bearer " + token() } });
      if (response.status === 202 && again !== false) {   // serwer jeszcze liczy: jedna ponowna próba po chwili
        transcripts.delete(id);
        await new Promise((resolve) => setTimeout(resolve, 4000));
        return fetchTranscript(id, false);
      }
      let entry = { state: "none", until: Date.now() + (response.status === 404 ? 15 * 60000 : 3 * 60000) };
      if (response.ok) {
        const data = tcore.normalize(await response.json().catch(() => null));
        if (data) entry = { state: "ready", data };
      }
      remember(transcripts, id, entry, 8);
      return entry;
    } catch (e) {
      const entry = { state: "none", until: Date.now() + 60000 };
      remember(transcripts, id, entry, 8);
      return entry;
    } finally { guard.done(); }
  }
  /** Czy odcinek ma transkrypcję: true / false, a null, gdy jeszcze nie wiadomo (dla przycisków „Tekst” w rozdziałach). */
  function transcriptHas(id) {
    const known = transcripts.get(String(id));
    return known ? (known.state === "ready" ? true : (known.state === "none" ? false : null)) : null;
  }
  async function transcriptAvailable(id) {
    for (let i = 0; i < 20; i++) {
      const entry = await fetchTranscript(String(id));
      if (entry.state !== "loading") return entry.state === "ready";
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    return false;
  }

  // ── pobieranie: teksty piosenek ──
  async function json(url, signal, local) {
    const response = await fetch(url, { signal, credentials: local ? "same-origin" : "omit", headers: local ? { "X-ND-Authorization": "Bearer " + token() } : {} });
    if (response.status === 404 && !local) return null;
    if (!response.ok) throw new Error("http");
    const text = await response.text();
    if (text.length > 500000) throw new Error("size");
    return JSON.parse(text);
  }
  /** Tekst piosenki → { lines, offset, synced, status } albo { podcast: true } / { none: true } / { instrumental: true }. */
  async function fetchLyrics(id, signal) {
    const user = account(), cacheKey = "pf-lyrics:" + user + ":" + id;
    const memory = lyricsMemory.get(id);
    if (memory) return memory;
    let cached = null;
    try { cached = JSON.parse(read(cacheKey) || "null"); } catch (e) { cached = null; }
    if (cached && cached.lines && Date.now() - cached.at < 7 * 86400000) { const hit = Object.assign({}, cached, { status: cached.status || /* i18n:ok (stan zapisany w pamięci tekstów, napis: timing.statusLabel) */ "Tekst z pamięci" }); remember(lyricsMemory, id, hit, 6); return hit; }
    const record = await json("/api/song/" + encodeURIComponent(id), signal, true);
    if (/podcasts?/i.test(record.genre || "") || /(^|\/)Podcasty\//.test(record.path || "")) return { podcast: true };
    let embedded;
    try { embedded = typeof record.lyrics === "string" ? JSON.parse(record.lyrics) : record.lyrics; } catch (e) { embedded = null; }
    let result = timing.structured(embedded);
    if (result) result.status = /* i18n:ok (stan zapisany w pamięci tekstów, napis: timing.statusLabel) */ "Tekst z Twojej biblioteki";
    if (!result) {
      if (!record.title || !record.artist || !record.duration || record.duration > 3600) return { none: true };
      const params = new URLSearchParams({ track_name: record.title, artist_name: record.artist, album_name: record.album || "", duration: record.duration });
      const found = await json("https://lrclib.net/api/get?" + params, signal, false);
      if (!found || !Number.isFinite(found.duration) || Math.abs(found.duration - record.duration) > 2) return { none: true };
      if (found.instrumental) return { instrumental: true };
      result = found.syncedLyrics ? timing.parse(found.syncedLyrics) : null;
      if (!result || !result.lines.length) {
        if (!found.plainLyrics || !found.plainLyrics.trim()) return { none: true };
        result = { synced: false, offset: 0, lines: found.plainLyrics.split("\n").map((value) => ({ value })) };
      }
      result.status = result.synced ? /* i18n:ok (stan zapisany w pamięci tekstów, napis: timing.statusLabel) */ "Tekst synchronizowany · LRCLIB" : /* i18n:ok (stan zapisany w pamięci tekstów, napis: timing.statusLabel) */ "Tekst bez synchronizacji · LRCLIB";
    }
    remember(lyricsMemory, id, result, 6);
    try {   // pamięć wspólna z oknem tekstów (pełna wersja); najwyżej 30 wpisów
      const keys = Object.keys(localStorage).filter((k) => k.indexOf("pf-lyrics:") === 0 && !/:offset$/.test(k));
      if (keys.length >= 30) localStorage.removeItem(keys[0]);
      localStorage.setItem(cacheKey, JSON.stringify(Object.assign({}, result, { at: Date.now() })));
    } catch (e) { /* pełna pamięć albo jej brak: tekst i tak działa */ }
    return result;
  }

  // ── ładowanie napisów bieżącego utworu ──
  function resetTrack() {
    generation += 1;
    if (translation.timer) clearTimeout(translation.timer);
    if (translation.abort) translation.abort();
    translation = { id: "", state: "idle", note: "", timer: 0, abort: null, attempt: 0 };
    rows = []; kind = "none"; loadState = "idle"; baseStatus = ""; active = -1; follow = true; held = false; lastTouch = 0;
    heights = []; avg = 0; from = 0; to = 0;
    clearList();
  }
  /** Usuwa wiersze, zostawiając obie przekładki. */
  function clearList() {
    nodes = {};
    if (!ui.list) return;
    ui.list.replaceChildren(ui.top, ui.bottom);
    ui.top.style.height = "0px"; ui.bottom.style.height = "0px";
    setScroll(0);
  }

  function syncTrack(now) {
    if (!now) return;
    songId = now.id;
    resetTrack();
    const mine = generation;
    const podcast = isPodcast(now.song);
    loadState = "loading"; paintStatus();
    const guard = withTimeout(20000);
    const finish = () => guard.done();
    const stale = () => mine !== generation;
    const useTranscript = async () => {
      const entry = await fetchTranscript(now.id);
      if (stale()) return false;
      if (entry.state !== "ready") return false;
      kind = "podcast";
      rows = core.transcriptRows(entry.data, null);
      baseStatus = (entry.data.timed ? tr("Transkrypcja", "Transcript") : tr("Transkrypcja bez znaczników czasu · bez śledzenia", "Transcript without timestamps · no auto-scroll")) + (entry.data.language ? " · " + entry.data.language : "");
      return true;
    };
    const useLyrics = async () => {
      const result = await fetchLyrics(now.id, guard.signal);
      if (stale()) return "stale";
      if (result.podcast) return "podcast";
      if (result.none || result.instrumental || !result.lines) { loadState = "none"; baseStatus = result.instrumental ? tr("Utwór instrumentalny.", "Instrumental song.") : ""; return "none"; }
      kind = "song";
      const correction = Number(read("pf-lyrics:" + account() + ":" + now.id + ":offset")) || 0;   // poprawka synchronizacji z okna tekstów
      rows = core.lyricRows(Object.assign({}, result, { offset: (result.offset || 0) + correction }), null);
      baseStatus = (timing.statusLabel(result.status) || tr("Tekst", "Lyrics")) + (result.synced ? "" : tr(" · bez śledzenia", " · no auto-scroll"));
      return "ok";
    };
    (async () => {
      let ok = false;
      if (podcast === true) ok = await useTranscript();
      else if (podcast === false) { const r = await useLyrics(); if (r === "stale") return; if (r === "podcast") ok = await useTranscript(); else ok = r === "ok"; }
      else { ok = await useTranscript(); if (!ok && !stale()) { const r = await useLyrics(); if (r === "stale") return; ok = r === "ok"; } }
      if (stale()) return;
      loadState = ok && rows.length ? "ready" : "none";
      if (loadState === "none") { kind = podcast ? "podcast" : kind; if (!baseStatus) baseStatus = ""; }
      afterLoad();
    })().catch((e) => {
      if (stale()) return;
      if (window.console && !(e && e.name === "AbortError")) console.warn(/* i18n:ok (konsola) */ "Piterfy Lite: napisy", e);
      loadState = "error"; baseStatus = e && e.name === "AbortError" ? tr("Pobieranie trwało za długo. Spróbuj ponownie.", "Loading took too long. Try again.") : "";
      paintStatus(); paintTools();
    }).then(finish, finish);
  }

  function afterLoad() {
    paintStatus(); paintTools();
    if (loadState !== "ready") { clearList(); return; }
    const focusAt = pendingFocus; pendingFocus = null;
    let center = 0;
    if (focusAt && focusAt.id === songId && core.hasTiming(rows)) { center = Math.max(0, core.activeIndex(rows, focusAt.at, 0)); follow = false; held = true; lastTouch = Date.now(); }
    else {
      const now = nowPlaying();
      center = now && core.hasTiming(rows) ? Math.max(0, core.activeIndex(rows, now.position)) : 0;
      if (!core.hasTiming(rows)) follow = false;
    }
    active = -1;
    renderWindow(center, false);
    applyActive(core.hasTiming(rows) ? currentIndex() : -1, true);
    if (trOn) ensureTranslation();
    if (focusAt && focusAt.id === songId) scrollToIndex(center, true);
    schedule(0);
  }

  // ── rysowanie okna wierszy ──
  function makeRow(i) {
    const row = rows[i];
    const node = el("div", "pf-lite-cap-row" + (row.at != null ? " pf-seek" : ""));
    node.setAttribute("data-i", String(i));
    if (row.at != null) { node.setAttribute("role", "button"); node.tabIndex = 0; }
    if (row.who && (i === 0 || rows[i - 1].who !== row.who)) el("span", "pf-lite-cap-who", node, row.who);
    el("span", "pf-lite-cap-t", node, row.t);
    if (row.tr) el("span", "pf-lite-cap-tr", node, row.tr);
    paintRowClass(node, i);
    return node;
  }
  function paintRowClass(node, i) {
    const on = i === active;
    node.classList.toggle("pf-on", on);
    node.classList.toggle("pf-past", active >= 0 && i < active);
    if (on) node.setAttribute("aria-current", "true"); else node.removeAttribute("aria-current");
  }
  function applySpacers() {
    spacerTop = core.offsetOf(heights, avg, from);
    spacerBottom = Math.max(0, core.offsetOf(heights, avg, rows.length) - core.offsetOf(heights, avg, to));
    ui.top.style.height = spacerTop + "px";
    ui.bottom.style.height = spacerBottom + "px";
  }
  function measure() {   // jeden odczyt układu dla całego okna
    let sum = 0, count = 0;
    for (let i = from; i < to; i++) {
      const node = nodes[i];
      if (!node) continue;
      const h = node.offsetHeight;
      if (h > 0) { heights[i] = h; sum += h; count += 1; }
    }
    if (count) avg = core.nextAverage(avg, Math.round(sum / count));
  }
  /** Ustawia okno wierszy [newFrom, newTo): dokłada brakujące, usuwa zbędne, zachowuje wiersz, który leży u góry widoku. */
  function setRange(newFrom, newTo, keepAnchor) {
    if (!ui.list) return;
    const list = ui.list;
    let anchor = 0, delta = 0;
    if (keepAnchor) { anchor = core.indexAtOffset(heights, avg, list.scrollTop, rows.length); delta = list.scrollTop - core.offsetOf(heights, avg, anchor); }
    Object.keys(nodes).forEach((key) => {
      const i = Number(key);
      if (i < newFrom || i >= newTo) { if (nodes[key].parentNode) nodes[key].parentNode.removeChild(nodes[key]); delete nodes[key]; }
    });
    let before = ui.bottom;   // nowe wiersze od końca do początku, każdy wstawiony przed następnym
    for (let i = newTo - 1; i >= newFrom; i--) {
      if (nodes[i]) { before = nodes[i]; continue; }
      const node = makeRow(i);
      nodes[i] = node;
      list.insertBefore(node, before);
      before = node;
    }
    from = newFrom; to = newTo;
    applySpacers();
    measure();
    applySpacers();
    if (keepAnchor) {
      const wanted = Math.round(core.offsetOf(heights, avg, anchor) + delta);
      if (Math.abs(list.scrollTop - wanted) > 1) setScroll(wanted);
    }
    noteProgrammatic();
  }
  function renderWindow(center, keepAnchor) {
    const range = core.windowRange(rows.length, center);
    setRange(range.from, range.to, keepAnchor);
  }
  /** Zmiana rozmiaru tekstu albo tłumaczenia zmienia wysokości wierszy: rysujemy okno od nowa, ale zostajemy przy tym samym miejscu. */
  function rebuild() {
    if (!ui.list || !rows.length) return;
    const centerIndex = core.indexAtOffset(heights, avg, ui.list.scrollTop + ui.list.clientHeight / 2, rows.length);
    const anchor = core.indexAtOffset(heights, avg, ui.list.scrollTop, rows.length);
    const delta = ui.list.scrollTop - core.offsetOf(heights, avg, anchor);
    Object.keys(nodes).forEach((key) => { if (nodes[key].parentNode) nodes[key].parentNode.removeChild(nodes[key]); });
    nodes = {}; heights = [];
    const range = core.windowRange(rows.length, follow && active >= 0 ? active : centerIndex);
    from = range.from; to = range.to;
    let before = ui.bottom;
    for (let i = to - 1; i >= from; i--) { const node = makeRow(i); nodes[i] = node; ui.list.insertBefore(node, before); before = node; }
    applySpacers(); measure(); applySpacers();
    if (follow && active >= 0) scrollToIndex(active, true);
    else setScroll(Math.round(core.offsetOf(heights, avg, anchor) + delta));
    noteProgrammatic();
  }

  function setScroll(y) {
    ui.list.scrollTop = Math.max(0, y);
    noteProgrammatic();
  }
  /** Zapamiętuje, że to my ruszyliśmy listę (też gdy przeglądarka sama przycięła przewinięcie po zmianie zawartości), żeby nie brać tego za palec. */
  function noteProgrammatic() { lastProg = ui.list.scrollTop; lastProgAt = Date.now(); }
  function stopEase() { if (easeRaf) { cancelAnimationFrame(easeRaf); easeRaf = 0; } }
  function easeTo(target, ms) {
    stopEase();
    const list = ui.list, start = list.scrollTop, delta = target - start;
    if (Math.abs(delta) < 2) return;
    if (ms <= 0 || calm() || Math.abs(delta) > list.clientHeight * 1.5) { setScroll(target); return; }   // daleki skok bez przewijania
    const t0 = performance.now();
    const step = (now) => {
      const p = Math.min(1, (now - t0) / ms);
      setScroll(start + delta * (1 - Math.pow(1 - p, 3)));
      easeRaf = p < 1 ? requestAnimationFrame(step) : 0;
    };
    easeRaf = requestAnimationFrame(step);
  }
  /** Ustawia widok tak, żeby wiersz `index` stał w górnej trzeciej części listy. */
  function scrollToIndex(index, instant) {
    if (!rows.length || !ui.list) return;
    if (index < from || index >= to) renderWindow(index, false);
    const node = nodes[index];
    if (!node) return;
    const target = core.scrollTarget(ui.list.clientHeight, node.offsetTop, node.offsetHeight);
    if (core.nearTarget(ui.list.scrollTop, target)) return;
    easeTo(target, instant ? 0 : 260);
  }

  // ── bieżąca linia ──
  function currentIndex() {
    const now = nowPlaying();
    return now ? core.activeIndex(rows, now.position) : -1;
  }
  function applyActive(index, force) {
    if (!force && index === active) return;
    const previous = active;
    active = index;
    [previous, index].forEach((i) => { if (i >= 0 && nodes[i]) paintRowClass(nodes[i], i); });
    Object.keys(nodes).forEach((key) => paintRowClass(nodes[key], Number(key)));   // „minione” zmieniają się dla całego okna (≤17 wierszy)
    if (follow && index >= 0) {
      const wanted = core.windowRange(rows.length, index);
      if (wanted.from !== from || wanted.to !== to) setRange(wanted.from, wanted.to, true);   // zwykle jeden wiersz wychodzi, jeden wchodzi
      scrollToIndex(index, false);
    }
    paintTools();
  }

  function schedule(ms) {
    if (timer) clearTimeout(timer);
    timer = shown ? setTimeout(tick, ms) : 0;
  }
  function tick() {
    timer = 0;
    if (!shown) return;
    const now = nowPlaying();
    if (!now) { schedule(1200); return; }
    if (now.id !== songId) { syncTrack(now); schedule(400); return; }
    if (loadState === "ready" && core.hasTiming(rows)) {
      applyActive(core.activeIndex(rows, now.position), false);
      if (!follow && !held && core.followAllowed(follow, lastTouch, Date.now())) { follow = true; paintTools(); if (active >= 0) { renderWindow(active, false); scrollToIndex(active, false); } }
    }
    schedule(document.hidden ? 2000 : now.playing ? 250 : 800);
  }

  // ── ręczne przewijanie, stuknięcie linii ──
  function userScrolling() {
    const was = follow;
    follow = false; held = false; lastTouch = Date.now(); stopEase();
    if (was) paintTools();
  }
  function onScroll() {
    if (Date.now() - lastProgAt < 220 && Math.abs(ui.list.scrollTop - lastProg) < 3) return;   // to my przewinęliśmy
    userScrolling();
    const now = Date.now();
    if (now - lastScrollWork < 90) { if (!scrollTimer) scrollTimer = setTimeout(() => { scrollTimer = 0; rewindow(); }, 120); return; }
    lastScrollWork = now;
    rewindow();
  }
  function rewindow() {   // okno wierszy podąża za ręcznym przewijaniem
    if (!rows.length) return;
    const list = ui.list;
    const center = core.indexAtOffset(heights, avg, list.scrollTop + list.clientHeight / 2, rows.length);
    const range = core.windowRange(rows.length, center);
    if (Math.abs(range.from - from) >= 3 || (center < from + 2 && from > 0) || (center >= to - 2 && to < rows.length)) setRange(range.from, range.to, true);
  }
  function onTap(event) {
    const target = event.target && event.target.closest ? event.target.closest(".pf-lite-cap-row") : null;
    if (!target) return;
    const i = Number(target.getAttribute("data-i"));
    const row = rows[i];
    if (!row || row.at == null) return;
    seekTo(row.at);
    follow = true; held = false; lastTouch = 0;
    applyActive(i, true);
    schedule(300);
  }

  // ── tłumaczenie ──
  function setTrState(state) { translation.state = state; translation.note = core.translationText(state); paintStatus(); paintTools(); }
  function applyTranslationRows(list) {
    rows = core.withTranslation(rows, list);
    rebuild();
  }
  async function lyricsTranslation(mine) {
    const known = translations.get(songId);
    if (known) { if (known.same) setTrState("same"); else { setTrState("ready"); applyTranslationRows(known); } return; }
    setTrState("loading");
    const guard = withTimeout(45000);
    translation.abort = guard.abort;
    try {
      const response = await fetch("/piterfy-api/translate", { method: "POST", signal: guard.signal, headers: { "Content-Type": "application/json", "X-ND-Authorization": "Bearer " + token() }, body: JSON.stringify(core.lyricsTranslateBody(songId, rows)) });
      if (mine !== generation) return;
      if (response.status === 503) { setTrState("off"); return; }
      if (!response.ok) throw new Error("http");
      const result = core.normalizeLyricsTranslation(await response.json(), rows.length);
      if (mine !== generation) return;
      if (!result) throw new Error("format");
      if (result.skipped) { remember(translations, songId, { same: true }, 6); setTrState("same"); return; }
      remember(translations, songId, result.lines, 6);
      setTrState("ready");
      applyTranslationRows(result.lines);
    } catch (e) {
      if (mine !== generation || !trOn) return;
      setTrState("error");
    } finally { guard.done(); }
  }
  async function transcriptTranslation(mine) {
    const entry = transcripts.get(songId);
    const data = entry && entry.data;
    if (!data) return;
    if (!tcore.needsTranslation(data.language)) { setTrState("same"); return; }
    setTrState(translation.attempt ? "pending" : "loading");
    const guard = withTimeout(30000);
    translation.abort = guard.abort;
    try {
      const response = await fetch(tcore.translateUrl(songId, "pl"), { cache: "no-store", signal: guard.signal, headers: { "X-ND-Authorization": "Bearer " + token() } });
      if (mine !== generation || !trOn) return;
      if (response.status === 404 || response.status === 501) { setTrState("unavailable"); return; }
      if (response.status === 503) { setTrState("off"); return; }
      if (!response.ok) throw new Error("http");
      const result = tcore.normalizeTranslation(await response.json().catch(() => null), data.segments.length);
      if (mine !== generation || !trOn) return;
      if (!result) throw new Error("format");
      if (result.status === "ready") {
        setTrState("ready");
        rows = core.transcriptRows(data, result.map);
        rebuild();
      } else if (result.status === "pending") {
        setTrState("pending");
        const wait = tcore.nextPollMs(translation.attempt);
        translation.attempt += 1;
        if (wait === null) { setTrState("unavailable"); return; }
        translation.timer = setTimeout(() => { translation.timer = 0; if (mine === generation && trOn && shown) transcriptTranslation(mine); }, wait);
      } else setTrState("unavailable");
    } catch (e) {
      if (mine !== generation || !trOn) return;
      setTrState("error");
    } finally { guard.done(); }
  }
  function ensureTranslation() {
    if (translation.timer) { clearTimeout(translation.timer); translation.timer = 0; }
    if (translation.abort) { translation.abort(); translation.abort = null; }
    if (!trOn || loadState !== "ready") { translation.state = "idle"; translation.note = ""; paintStatus(); paintTools(); return; }
    translation.attempt = 0;
    if (kind === "song") lyricsTranslation(generation); else transcriptTranslation(generation);
  }

  // ── pasek narzędzi i stan ──
  function paintStatus() {
    if (!ui.status) return;
    const base = loadState === "ready" ? baseStatus : core.statusText(kind === "none" ? "song" : kind, loadState, baseStatus);
    const note = trOn && translation.note ? translation.note : "";
    ui.status.textContent = base && note ? base + " · " + note : base || note;
  }
  function paintTools() {
    if (!ui.tools) return;
    const ready = loadState === "ready";
    ui.sizeDown.disabled = sizeLevel <= 0;
    ui.sizeUp.disabled = sizeLevel >= core.SIZES.length - 1;
    ui.tr.hidden = !ready;
    ui.tr.setAttribute("aria-pressed", trOn ? "true" : "false");
    ui.tr.classList.toggle("pf-on", trOn);
    ui.tr.disabled = translation.state === "same" || translation.state === "off" || translation.state === "unavailable";
    ui.follow.hidden = !(ready && core.hasTiming(rows) && !follow);
    ui.retry.hidden = loadState !== "error" && loadState !== "none";
    ui.list.setAttribute("data-tr", trOn ? "1" : "0");
  }
  function setSize(level) {
    sizeLevel = core.clampSize(level);
    write(core.SIZE_KEY, String(sizeLevel));
    ui.list.style.fontSize = core.sizePx(sizeLevel) + "px";
    paintTools();
    rebuild();   // przelicza wysokości od nowa, ale zostaje przy tym samym miejscu listy
  }

  function mount(container, options) {
    if (ui.root) return;
    container.textContent = "";
    ui.root = container;
    ui.tools = el("div", "pf-lite-cap-tools", container);
    ui.sizeDown = tool("A−", ui.tools, () => setSize(sizeLevel - 1), "pf-lite-cap-size");
    ui.sizeDown.setAttribute("aria-label", tr("Mniejszy tekst", "Smaller text"));
    ui.sizeUp = tool("A+", ui.tools, () => setSize(sizeLevel + 1), "pf-lite-cap-size");
    ui.sizeUp.setAttribute("aria-label", tr("Większy tekst", "Larger text"));
    ui.tr = tool(tr("Tłumaczenie PL", "Polish translation"), ui.tools, () => { trOn = !trOn; write(core.TRANSLATE_KEY, trOn ? "1" : "0"); if (!trOn) { translation.state = "idle"; translation.note = ""; } ensureTranslation(); rebuild(); paintTools(); });
    ui.follow = tool(tr("Śledź", "Follow"), ui.tools, () => { follow = true; held = false; lastTouch = 0; paintTools(); if (active >= 0) { renderWindow(active, false); scrollToIndex(active, false); } });
    ui.follow.hidden = true;
    ui.retry = tool(tr("Spróbuj ponownie", "Try again"), ui.tools, () => { transcripts.delete(songId); lyricsMemory.delete(songId); songId = ""; schedule(0); });
    ui.retry.hidden = true;
    const back = tool(tr("Okładka", "Cover"), ui.tools, () => { if (options && options.onClose) options.onClose(); }, "pf-lite-cap-back");
    back.setAttribute("aria-label", tr("Wróć do okładki", "Back to the cover"));
    ui.status = el("p", "pf-lite-cap-status", container);
    ui.status.setAttribute("role", "status");
    ui.list = el("div", "pf-lite-cap-list", container);
    ui.list.style.fontSize = core.sizePx(sizeLevel) + "px";
    ui.top = el("div", "pf-lite-cap-spacer", ui.list);
    ui.bottom = el("div", "pf-lite-cap-spacer", ui.list);
    ui.list.addEventListener("scroll", onScroll);
    ui.list.addEventListener("touchstart", () => { stopEase(); lastTouch = Date.now(); }, { passive: true });
    ui.list.addEventListener("wheel", () => { userScrolling(); }, { passive: true });
    ui.list.addEventListener("click", onTap);
    ui.list.addEventListener("keydown", (event) => { if (event.key === "Enter" || event.key === " ") { onTap(event); event.preventDefault(); } });
    paintTools(); paintStatus();
  }

  function show(options) {
    shown = true;
    if (loadState === "ready") rebuild();   // lista mogła być schowana, gdy wiersze się rysowały: mierzymy je od nowa
    if (options && Number.isFinite(options.at)) {
      const now = nowPlaying();
      pendingFocus = now ? { id: now.id, at: options.at } : null;
      if (now && now.id === songId && loadState === "ready" && core.hasTiming(rows)) {
        const index = Math.max(0, core.activeIndex(rows, options.at, 0));
        follow = false; held = true; lastTouch = Date.now(); pendingFocus = null;
        renderWindow(index, false); scrollToIndex(index, true); paintTools();
      }
    }
    schedule(0);
  }
  function hide() {
    shown = false;
    if (timer) { clearTimeout(timer); timer = 0; }
    if (scrollTimer) { clearTimeout(scrollTimer); scrollTimer = 0; }
    stopEase();
    if (translation.timer) { clearTimeout(translation.timer); translation.timer = 0; }
  }
  /** Utwór mógł się zmienić poza napisami (następny, kolejka): sprawdzamy od razu. */
  function refresh() { if (shown) schedule(0); }

  window.PiterfyLiteCaptions = { mount, show, hide, refresh, transcriptHas, transcriptAvailable, state: () => ({ rows: rows.length, rendered: to - from, kind, loadState, follow, timer: !!timer }) };
})();
