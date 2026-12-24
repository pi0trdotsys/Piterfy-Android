/* Piterfy — transkrypcje podcastów (strona): okno „Transkrypcja” przy odcinku, który ją ma, i „Szukaj w transkrypcjach” na stronie „Podcasty”.
 *
 * Serwer (GET /piterfy-api/transcript/{id}) oddaje {v:1, language, timed, segments:[{s, e, t, who}]} albo 404 (brak) / 202 (liczy się).
 * Okno działa jak teksty piosenek: aktywny segment wg pozycji odtwarzania (wyszukiwanie binarne), automatyczne przewijanie, które
 * zatrzymuje się, gdy użytkownik sam przewija, i przycisk „Wróć do bieżącego”; stuknięcie segmentu przewija odtwarzanie do jego początku.
 * Tekst bez czasów (zwykły) pokazuje się jako akapity bez śledzenia. Szukanie w tekście ignoruje wielkość liter i znaki diakrytyczne,
 * ma podświetlenia i przyciski „poprzednie / następne”. Globalna wyszukiwarka: GET /piterfy-api/transcript/search?q=…&limit=30 →
 * {results:[{id, title, show, s, snippet}]}; wynik otwiera odcinek w zaznaczonym miejscu przez PiterfyLibrary.play(songs, index, sekundy).
 *
 * Układ: wypowiedzi są zebrane w akapity (zmiana mówcy albo pauza zaczyna nowy), każdy ze znacznikiem czasu; stuknięcie zdania przewija
 * odtwarzanie. A− / A+ zmieniają rozmiar tekstu (zapamiętany: `pf-transcript-size`). „Tłumaczenie PL” (zapamiętane: `pf-transcript-translate`)
 * pokazuje pod każdym zdaniem przygaszoną linię po polsku — tak jak w tekstach piosenek. Tłumaczenie liczy serwer:
 * GET /piterfy-api/transcript/{id}/translate?lang=pl → {lang, status: ready|pending|unavailable, lines:[{i, text}]} (`i` to indeks segmentu
 * z odpowiedzi transcript/{id}); gdy jeszcze się liczy (pending), okno dopytuje samo z rosnącym odstępem.
 * Logika bez DOM: transcript-core.js (testy: transcript-core.test.cjs, transcript-layout.test.cjs). W trybie Lite wszystko jest prostsze
 * (bez płynnego przewijania i przejść, większe przyciski). */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyTranscript) return;
  const core = window.PiterfyTranscriptCore;
  if (!core) return;
  const root = document.documentElement;
  const lite = root.hasAttribute('data-pf-lite');
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];

  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (_) { /* bez zapisu działa do zamknięcia okna */ } };
  const timeoutSignal = (ms) => { const c = new AbortController(); setTimeout(() => c.abort(), ms); return c.signal; };   // AbortSignal.timeout dopiero od Safari 16
  const failText = (e, what, own) => (window.PiterfyStatus ? window.PiterfyStatus.failLine(e, what, own) : ((own !== false && e && e.message) || what + tr('. Spróbuj ponownie.', '. Try again.')));
  const reduced = () => lite || read('pf-calm') === '1' || root.getAttribute('data-pf-motion') === 'reduced';
  const audio = () => document.querySelector('audio.music-player-audio, .react-jinke-music-player-main audio');
  const token = () => read('token');
  const store = () => { try { return window.PiterfyLibrary && window.PiterfyLibrary.store && window.PiterfyLibrary.store(); } catch (_) { return null; } };
  const currentSong = () => { try { const s = store(), p = s && s.getState().player; return (p && p.current && p.current.song) || null; } catch (_) { return null; } };
  const FALLBACK_PODCAST = /(^|\/)(podcasts?|podcasty)(\/|$)/i;
  const isPodcast = (song) => {
    if (!song) return false;
    if (window.PiterfyMediaKinds) return window.PiterfyMediaKinds.isPodcast(song);
    return String(song.type || '').toLowerCase() === 'podcast' || /(^|[;,/])\s*(podcasts?|podcasty)\s*($|[;,/])/i.test(song.genre || '') || FALLBACK_PODCAST.test(String(song.path || '').replace(/\\/g, '/'));
  };
  function idOf(el) {
    const src = el && el.getAttribute && el.getAttribute('src');
    if (!src) return '';
    try { const url = new URL(src, location.href); return url.searchParams.get('id') || url.searchParams.get('mediaId') || ''; } catch (_) { return ''; }
  }
  /** Bieżący odcinek: id, pozycja w sekundach i tytuł (też przy zdalnym odtwarzaniu w Connect, jak w tekstach piosenek). */
  function now() {
    const bridged = window.PiterfyPlayback && window.PiterfyPlayback.current && window.PiterfyPlayback.current();
    if (bridged && bridged.id) return { id: bridged.id, position: (Number(bridged.position) || 0) / 1000, playing: bridged.playing !== false, title: bridged.title || '' };
    const el = audio(), id = idOf(el);
    return id ? { id, position: el.currentTime || 0, playing: !el.paused && !el.ended, title: '' } : null;
  }
  function seekTo(seconds) {
    if (window.PiterfyPlayback && window.PiterfyPlayback.seek && window.PiterfyPlayback.current && window.PiterfyPlayback.current()) window.PiterfyPlayback.seek(seconds * 1000);
    else if (audio()) audio().currentTime = seconds;
  }
  const el = (tag, text, parent, cls) => {
    const node = document.createElement(tag);
    if (text) node.textContent = text;
    if (cls) node.className = cls;
    if (parent) parent.appendChild(node);
    return node;
  };
  const button = (label, parent, click, cls) => { const b = el('button', label, parent, cls); b.type = 'button'; b.addEventListener('click', click); return b; };

  function ensureStyles() {
    if (document.getElementById('pf-transcript-css')) return;
    const link = document.createElement('link');
    link.id = 'pf-transcript-css'; link.rel = 'stylesheet'; link.href = '/piterfy-ui/transcript.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(link);
  }

  // ── pobieranie transkrypcji (pamięć karty; brak = ponowna próba po kilkunastu minutach, bo serwer dociąga zaległe w tle) ──
  const cache = new Map();            // id → { state: 'ready', data } | { state: 'none', until } | { state: 'loading' }
  const remember = (id, entry) => { cache.delete(id); cache.set(id, entry); while (cache.size > 12) cache.delete(cache.keys().next().value); };
  async function fetchTranscript(id, again = true) {
    const known = cache.get(id);
    if (known && (known.state === 'ready' || known.state === 'loading' || (known.state === 'none' && known.until > Date.now()))) return known;
    remember(id, { state: 'loading' });
    try {
      const response = await fetch('/piterfy-api/transcript/' + encodeURIComponent(id), {
        cache: 'no-store', signal: timeoutSignal(12000), headers: { 'X-ND-Authorization': 'Bearer ' + token() },
      });
      if (response.status === 202 && again) {
        cache.delete(id);
        await new Promise((r) => setTimeout(r, 4000));
        return fetchTranscript(id, false);
      }
      let entry = { state: 'none', until: Date.now() + (response.status === 404 ? 15 * 60000 : 3 * 60000) };
      if (response.ok) {
        const data = core.normalize(await response.json().catch(() => null));
        if (data) entry = { state: 'ready', data };
      }
      remember(id, entry);
      return entry;
    } catch (_) {
      const entry = { state: 'none', until: Date.now() + 60000 };
      remember(id, entry);
      return entry;
    }
  }

  // ── okno „Transkrypcja” ──
  let dialog, titleNode, statusNode, content, followButton, searchInput, countNode, launcher, trButton, sizeDown, sizeUp, footerNode;
  let shown = { id: '', data: null }, rows = [], active = -2, follow = true, flat = [], cur = -1, marked = new Set(), timer = 0, searchTimer = 0;
  let baseStatus = '', sizeLevel = core.clampSize(read('pf-transcript-size') || null);
  // tłumaczenie bieżącego odcinka: idle | loading | pending | ready | unavailable | stalled | error
  let translation = { id: '', state: 'idle', map: null, note: '', timer: 0, req: 0, abort: null };
  const trCache = new Map();           // id → { id segmentu → tekst PL } (gotowe tłumaczenia; kilka ostatnich odcinków)
  const translateOn = () => read('pf-transcript-translate') === '1';
  let pendingFocus = null;             // { id, at } — „Tekst” przy rozdziale w Spisie treści: otwórz transkrypt przewinięty do tego miejsca

  // Tryb nauki języków (lang.js, ładowany zaraz po tym pliku): dostaje dostęp do okna i bieżącego odcinka, a sam niczego tu nie zmienia.
  // Wołany po zbudowaniu okna (`mount`), po narysowaniu odcinka albo komunikatu o braku transkrypcji (`rendered`) i po zamknięciu (`closed`).
  const langApi = {
    get dialog() { return dialog; }, get footer() { return footerNode; }, get content() { return content; }, get rows() { return rows; },
    get shown() { return shown; }, get active() { return active; },
    now, seekTo, translateOn, ensureTranslation: () => ensureTranslation(),
    pauseFollow: () => { follow = false; controls(); },     // czytane słowo nie ucieka za odtwarzaniem; „Wróć do bieżącego” włącza śledzenie
  };
  function langHook(name) { try { const lang = window.PiterfyLang; if (lang && typeof lang[name] === 'function') lang[name](langApi); } catch (_) { /* dodatek nigdy nie psuje okna */ } }

  function paintText(i) {                                  // tekst segmentu z podświetleniami szukanego tekstu
    const row = rows[i], seg = shown.data.segments[i];
    if (!row) return;
    const hit = flat.length ? marked.has(i) : false;
    const text = row.querySelector('.pf-tr-text');
    text.replaceChildren();
    if (!hit) { text.textContent = seg.t; return; }
    const ranges = flat.filter((m) => m.index === i).map((m) => m.range);
    const chunks = core.parts(seg.t, ranges);
    let k = 0;
    for (const part of chunks) {
      if (!part.hit) { text.appendChild(document.createTextNode(part.text)); continue; }
      const mark = el('mark', part.text, text, 'pf-tr-hit');
      const global = flat.findIndex((m, n) => m.index === i && m.k === k);
      if (global === cur) mark.classList.add('pf-tr-cur');
      k++;
    }
  }
  function paintMarks() {
    const previous = [...marked];
    marked = new Set(flat.map((m) => m.index));
    previous.forEach((i) => { if (!marked.has(i)) paintText(i); });
    marked.forEach(paintText);
    const q = searchInput.value;
    countNode.textContent = !core.validQuery(q) ? '' : flat.length ? (cur + 1) + ' / ' + flat.length : tr('brak trafień', 'no matches');
  }
  function focusHit() {
    const m = flat[cur];
    if (!m) return;
    follow = false; controls();
    const row = rows[m.index];
    if (row) row.scrollIntoView({ block: 'center', behavior: reduced() ? 'auto' : 'smooth' });
  }
  function runSearch(keepPosition) {
    if (!shown.data) return;
    const q = searchInput.value;
    if (!core.validQuery(q)) { flat = []; cur = -1; paintMarks(); return; }
    flat = core.flatten(core.findMatches(shown.data.segments, q));
    const playing = now();
    cur = keepPosition && cur >= 0 && cur < flat.length ? cur : core.firstFrom(shown.data.segments, flat, playing ? playing.position : NaN);
    paintMarks();
    if (!keepPosition) focusHit();
  }
  function step(dir) {
    if (!flat.length) { runSearch(false); return; }
    cur = core.stepMatch(flat.length, cur, dir);
    paintMarks(); focusHit();
  }
  function controls() {
    followButton.hidden = !shown.data || !shown.data.timed || follow;
  }
  function setStatus() { statusNode.textContent = baseStatus + (translation.note ? ' · ' + translation.note : ''); }

  // ── rozmiar tekstu ──
  function applySize() {
    dialog.style.setProperty('--pf-tr-scale', String(core.sizeScale(sizeLevel)));
    sizeDown.disabled = sizeLevel <= 0;
    sizeUp.disabled = sizeLevel >= core.SIZE_STEPS.length - 1;
  }
  function changeSize(delta) {
    const next = core.clampSize(sizeLevel + delta);
    if (next === sizeLevel) return;
    sizeLevel = next; write('pf-transcript-size', String(next));
    applySize();
    if (follow) paintActive(true);
  }

  // ── tłumaczenie obok oryginału ──
  function cancelTranslation() {
    clearTimeout(translation.timer); translation.timer = 0; translation.req++;
    if (translation.abort) { try { translation.abort.abort(); } catch (_) { /* już przerwane */ } translation.abort = null; }
    if (translation.state === 'loading' || translation.state === 'pending') translation.state = 'stalled';
  }
  function translationControls() {
    const can = !!shown.data && core.needsTranslation(shown.data.language);
    trButton.hidden = !can;
    trButton.setAttribute('aria-pressed', translateOn() ? 'true' : 'false');
    trButton.textContent = translateOn() && translation.state === 'loading' ? tr('Tłumaczę…', 'Translating…') : tr('Tłumaczenie PL', 'Polish translation');
    trButton.disabled = translation.state === 'unavailable';
    trButton.title = translation.state === 'unavailable' ? translation.note : '';
  }
  function applyTranslation() {
    if (!shown.data) return;
    const on = translateOn() && translation.id === shown.id && !!translation.map;
    let any = false;
    rows.forEach((row, index) => {
      const old = row.querySelector('.pf-tr-pl');
      if (old) old.remove();
      const value = on && translation.map[shown.data.segments[index].i];
      if (value) { any = true; el('span', value, row, 'pf-tr-pl'); }
    });
    content.classList.toggle('pf-tr-bi', any);       // z tłumaczeniem każde zdanie w osobnej linii, bez: płynny akapit
    if (any && follow) paintActive(true);
  }
  function scheduleTranslation(id, attempt) {
    const ms = core.nextPollMs(attempt);
    if (ms === null) {
      translation.state = 'stalled'; translation.note = tr('Tłumaczenie jeszcze się nie skończyło — spróbuj ponownie później', 'The translation is not finished yet — try again later');
      setStatus(); translationControls(); return;
    }
    translation.timer = setTimeout(() => { translation.timer = 0; if (dialog && dialog.open && shown.id === id && translateOn()) fetchTranslation(id, attempt + 1); }, ms);
  }
  async function fetchTranslation(id, attempt) {
    cancelTranslation();
    const mine = translation.req, controller = new AbortController();
    translation.abort = controller; translation.id = id; translation.state = 'loading';
    if (!attempt) translation.note = tr('Tłumaczę na polski…', 'Translating into Polish…');
    setStatus(); translationControls();
    let timedOut = false;
    const timeout = setTimeout(() => { timedOut = true; controller.abort(); }, 20000);
    const stale = () => mine !== translation.req || translation.id !== id || shown.id !== id;
    const finish = (state, note) => { translation.state = state; translation.note = note; setStatus(); translationControls(); };
    try {
      const response = await fetch(core.translateUrl(id, 'pl'), { cache: 'no-store', signal: controller.signal, headers: { 'X-ND-Authorization': 'Bearer ' + token() } });
      if (stale()) return;
      if (response.status === 404 || response.status === 501) { finish('unavailable', tr('Tłumaczenie nie jest jeszcze dostępne na serwerze', 'Translation is not available on the server yet')); return; }
      if (response.status === 503) { finish('unavailable', tr('Tłumaczenia nie są skonfigurowane na serwerze', 'Translations are not set up on the server')); return; }
      if (!response.ok) { const err = new Error('http'); err.status = response.status; throw err; }
      const result = core.normalizeTranslation(await response.json().catch(() => null));
      if (stale()) return;
      if (!result) throw new Error('format');
      if (result.status === 'ready') {
        translation.map = result.map;
        trCache.delete(id); trCache.set(id, result.map); while (trCache.size > 6) trCache.delete(trCache.keys().next().value);
        finish('ready', ''); applyTranslation();
      } else if (result.status === 'pending') {
        finish('pending', tr('Tłumaczenie się przygotowuje — to może potrwać kilka minut, sprawdzę sam', 'The translation is being prepared — it may take a few minutes and will appear on its own'));
        scheduleTranslation(id, attempt);
      } else finish('unavailable', tr('Tłumaczenie niedostępne dla tego odcinka', 'No translation available for this episode'));
    } catch (e) {
      if (stale() || (e && e.name === 'AbortError' && !timedOut)) return;
      finish('error', timedOut ? tr('Tłumaczenie trwa za długo — spróbuj ponownie', 'The translation is taking too long — try again') : failText(e, tr('Nie udało się pobrać tłumaczenia', 'Could not load the translation'), false));
    } finally { clearTimeout(timeout); }
  }
  /** Dopasowuje tłumaczenie do przełącznika i bieżącego odcinka (po otwarciu okna, zmianie odcinka i kliknięciu przełącznika). */
  function ensureTranslation() {
    const data = shown.data;
    if (!data || !core.needsTranslation(data.language)) { cancelTranslation(); translation = Object.assign(translation, { id: shown.id, state: 'idle', map: null, note: '' }); setStatus(); translationControls(); applyTranslation(); return; }
    if (translation.id !== shown.id) {                         // inny odcinek: zaczynamy od zera (gotowe tłumaczenie z pamięci wraca od razu)
      cancelTranslation();
      const known = trCache.get(shown.id);
      translation = Object.assign(translation, { id: shown.id, state: known ? 'ready' : 'idle', map: known || null, note: '' });
    }
    if (!translateOn()) { cancelTranslation(); if (translation.state !== 'ready') translation.state = translation.state === 'unavailable' ? 'unavailable' : 'idle'; translation.note = translation.state === 'unavailable' ? translation.note : ''; setStatus(); translationControls(); applyTranslation(); return; }
    if (translation.state === 'ready') { translation.note = ''; setStatus(); translationControls(); applyTranslation(); return; }
    if (translation.state === 'loading' || translation.state === 'pending' || translation.state === 'unavailable') { setStatus(); translationControls(); return; }
    fetchTranslation(shown.id, 0);
  }
  function paintActive(force) {
    if (!shown.data || !shown.data.timed) return;
    const playing = now();
    if (!playing || playing.id !== shown.id) return;
    const idx = core.activeIndex(shown.data.segments, playing.position);
    if (!force && idx === active) return;
    if (rows[active]) { rows[active].classList.remove('pf-tr-active'); rows[active].removeAttribute('aria-current'); }
    active = idx;
    if (rows[idx]) {
      rows[idx].classList.add('pf-tr-active'); rows[idx].setAttribute('aria-current', 'true');
      if (follow) rows[idx].scrollIntoView({ block: 'center', behavior: reduced() ? 'auto' : 'smooth' });
    }
  }
  function render(id, data, title) {
    shown = { id, data };
    active = -2; follow = true; flat = []; cur = -1; marked = new Set(); rows = [];
    const focus = pendingFocus && pendingFocus.id === id && data.timed ? pendingFocus : null;
    pendingFocus = null;
    if (focus) follow = false;                                      // okno ma stać w miejscu rozdziału, nie uciekać za odtwarzaniem
    content.replaceChildren(); content.classList.remove('pf-tr-bi');
    titleNode.textContent = title || tr('Transkrypcja', 'Transcript');
    const lang = data.language ? data.language.toUpperCase() + ' · ' : '';
    baseStatus = lang + (data.timed ? tr('Transkrypcja z kanału RSS — stuknij zdanie, aby przewinąć', 'Transcript from the RSS feed — tap a sentence to jump to it') : tr('Transkrypcja z kanału RSS (bez znaczników czasu)', 'Transcript from the RSS feed (no timestamps)'));
    let lastWho = null;
    core.paragraphs(data.segments).forEach((para) => {
      const block = el('div', '', content, 'pf-tr-para');
      if ((para.who && para.who !== lastWho) || data.timed) {         // nagłówek akapitu: mówca (gdy się zmienił) i znacznik czasu
        const head = el('div', '', block, 'pf-tr-head');
        if (para.who && para.who !== lastWho) el('span', para.who, head, 'pf-tr-who');
        if (data.timed) {
          const stamp = button(core.clock(para.s), head, () => { seekTo(para.s); follow = true; controls(); paintActive(true); }, 'pf-tr-time');
          stamp.setAttribute('aria-label', tr('Przewiń do ', 'Jump to ') + core.clock(para.s));
        }
      }
      lastWho = para.who || lastWho;
      for (let i = para.from; i <= para.to; i++) {
        const seg = data.segments[i];
        const row = el('span', '', block, 'pf-tr-seg');
        if (data.timed) {                                              // span z rolą przycisku: zwykły <button> nie zawija się w linii akapitu
          row.setAttribute('role', 'button'); row.tabIndex = 0;
          const go = () => { seekTo(seg.s); follow = true; controls(); paintActive(true); };
          row.addEventListener('click', go);
          row.addEventListener('keydown', (event) => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); go(); } });
        }
        el('span', seg.t, row, 'pf-tr-text');
        block.appendChild(document.createTextNode(' '));
        rows[i] = row;
      }
    });
    searchInput.value = ''; countNode.textContent = '';
    setStatus(); controls(); paintActive(true); ensureTranslation();
    if (focus) focusAt(focus.at);
    langHook('mount'); langHook('rendered');
  }
  /** Pokazuje miejsce odcinka (np. początek rozdziału): przewija okno i podświetla zdanie, bez ruszania odtwarzania. */
  function focusAt(seconds) {
    if (!shown.data || !shown.data.timed) return;
    const segments = shown.data.segments;
    let index = segments.findIndex((seg) => seg.s >= seconds - 0.5);
    if (index < 0) index = segments.length - 1;
    follow = false; controls();
    rows.forEach((row) => row.classList.remove('pf-tr-flash'));
    const row = rows[index];
    if (!row) return;
    row.classList.add('pf-tr-flash');
    row.scrollIntoView({ block: 'start', behavior: 'auto' });
    setTimeout(() => row.classList.remove('pf-tr-flash'), 8000);
  }
  function tickOpen() {
    timer = 0;
    if (!dialog || !dialog.open) return;
    const playing = now();
    if (playing && playing.id !== shown.id) openFor(playing.id);               // odcinek się zmienił, gdy okno było otwarte
    else paintActive(false);
    timer = setTimeout(tickOpen, lite ? 1000 : 300);
  }
  function build() {
    if (dialog) return;
    ensureStyles();
    dialog = el('dialog', '', document.body); dialog.id = 'pf-transcript-dialog'; dialog.setAttribute('aria-label', tr('Transkrypcja odcinka', 'Episode transcript'));
    const header = el('header', '', dialog);
    titleNode = el('h2', tr('Transkrypcja', 'Transcript'), header);
    button(tr('Zamknij', 'Close'), header, () => dialog.close());
    statusNode = el('p', '', dialog, 'pf-tr-source'); statusNode.setAttribute('role', 'status');
    const bar = el('div', '', dialog, 'pf-tr-search-bar');
    searchInput = el('input', '', bar); searchInput.type = 'search'; searchInput.placeholder = tr('Szukaj w transkrypcji', 'Search the transcript'); searchInput.setAttribute('aria-label', tr('Szukaj w transkrypcji', 'Search the transcript'));
    searchInput.autocomplete = 'off'; searchInput.spellcheck = false;
    searchInput.addEventListener('input', () => { clearTimeout(searchTimer); searchTimer = setTimeout(() => runSearch(false), 150); });
    searchInput.addEventListener('keydown', (event) => { if (event.key === 'Enter') { event.preventDefault(); clearTimeout(searchTimer); step(event.shiftKey ? -1 : 1); } });
    button('↑', bar, () => step(-1), 'pf-tr-nav').setAttribute('aria-label', tr('Poprzednie trafienie', 'Previous match'));
    button('↓', bar, () => step(1), 'pf-tr-nav').setAttribute('aria-label', tr('Następne trafienie', 'Next match'));
    countNode = el('span', '', bar, 'pf-tr-count'); countNode.setAttribute('aria-live', 'polite');
    content = el('div', '', dialog, 'pf-tr-content');
    ['wheel', 'touchmove'].forEach((type) => content.addEventListener(type, () => { follow = false; controls(); }, { passive: true }));
    content.addEventListener('keydown', (event) => { if (['ArrowDown', 'ArrowUp', 'PageDown', 'PageUp', 'Home', 'End'].includes(event.key)) { follow = false; controls(); } });
    const footer = el('footer', '', dialog); footerNode = footer;
    followButton = button(tr('Wróć do bieżącego', 'Back to current'), footer, () => { follow = true; controls(); paintActive(true); });
    followButton.hidden = true;
    const sizes = el('span', '', footer, 'pf-tr-sizes'); sizes.setAttribute('role', 'group'); sizes.setAttribute('aria-label', tr('Rozmiar tekstu', 'Text size'));
    sizeDown = button('A−', sizes, () => changeSize(-1), 'pf-tr-size'); sizeDown.setAttribute('aria-label', tr('Mniejszy tekst', 'Smaller text'));
    sizeUp = button('A+', sizes, () => changeSize(1), 'pf-tr-size'); sizeUp.setAttribute('aria-label', tr('Większy tekst', 'Larger text'));
    trButton = button(tr('Tłumaczenie PL', 'Polish translation'), footer, () => { write('pf-transcript-translate', translateOn() ? '0' : '1'); ensureTranslation(); });
    trButton.hidden = true; trButton.setAttribute('aria-pressed', 'false');
    applySize();
    langHook('mount');
    dialog.addEventListener('close', () => { clearTimeout(timer); timer = 0; clearTimeout(searchTimer); cancelTranslation(); langHook('closed'); });
  }
  async function openFor(id) {
    build();
    const entry = await fetchTranscript(id);
    if (entry.state !== 'ready') {
      titleNode.textContent = tr('Transkrypcja', 'Transcript'); content.replaceChildren(); content.classList.remove('pf-tr-bi'); shown = { id, data: null };
      pendingFocus = null; cancelTranslation(); baseStatus = tr('Dla tego odcinka nie ma transkrypcji.', 'There is no transcript for this episode.'); translation.note = ''; setStatus(); controls(); translationControls();
      langHook('rendered');
      return;
    }
    const song = currentSong();
    render(id, entry.data, (song && song.title) || (now() && now().title) || tr('Transkrypcja', 'Transcript'));
  }
  /** Otwiera transkrypcję bieżącego odcinka przewiniętą do `seconds` (podświetlenie bez przewijania odtwarzania). */
  function openAt(seconds) {
    const playing = now();
    if (!playing) return;
    if (dialog && dialog.open && shown.id === playing.id && shown.data) { focusAt(Number(seconds) || 0); return; }
    pendingFocus = { id: playing.id, at: Number(seconds) || 0 };
    open();
  }
  /** Czy odcinek ma transkrypcję: true / false, a null, gdy jeszcze nie wiadomo (pobieranie trwa albo nie pytano). */
  function has(id) {
    const known = cache.get(id);
    return known ? (known.state === 'ready' ? true : (known.state === 'none' ? false : null)) : null;
  }
  /** To samo co `has`, ale czeka na wynik (najwyżej ~10 s). */
  async function available(id) {
    for (let i = 0; i < 20; i++) {
      const entry = await fetchTranscript(id);
      if (entry.state !== 'loading') return entry.state === 'ready';
      await new Promise((r) => setTimeout(r, 500));
    }
    return false;
  }
  function open() {
    const playing = now();
    if (!playing) return;
    build();
    if (!dialog.open) dialog.showModal();
    openFor(playing.id).then(() => { if (!timer) timer = setTimeout(tickOpen, 300); });
  }

  // ── przycisk „☰ Transkrypcja” (tylko gdy bieżący odcinek ją ma) ──
  function mountLauncher(visible) {
    if (!visible) { if (launcher) launcher.hidden = true; return; }
    if (!launcher) {
      ensureStyles();
      launcher = button('', document.getElementById('pf-dock-tools') || document.body, open); launcher.id = 'pf-transcript-button';
      launcher.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 5h14M5 10h14M5 15h9M5 20h6"/></svg><span>' + tr('Transkrypcja', 'Transcript') + '</span>';
      launcher.setAttribute('aria-label', tr('Otwórz transkrypcję odcinka', 'Open the episode transcript'));
    }
    launcher.hidden = false;
  }
  let lastId = '';
  async function tick() {
    if (document.hidden || !token()) return;
    const playing = now();
    if (!playing) { mountLauncher(false); lastId = ''; return; }
    const song = currentSong();
    // czy to odcinek: przy znanym utworze sprawdzamy rodzaj; bez niego (np. zdalne odtwarzanie) pytamy serwer o transkrypcję i tak
    if (song && !isPodcast(song)) { mountLauncher(false); lastId = playing.id; return; }
    if (playing.id !== lastId) { lastId = playing.id; mountLauncher(false); }
    const entry = await fetchTranscript(playing.id);
    const still = now();
    mountLauncher(!!(still && still.id === playing.id && entry.state === 'ready'));
  }

  // ── globalne wyszukiwanie na stronie „Podcasty” ──
  let searchRequest = 0, searchAbort;
  function highlight(parent, text, query) {
    for (const part of core.parts(text, core.findInText(text, query))) {
      if (part.hit) el('mark', part.text, parent, 'pf-tr-hit'); else parent.appendChild(document.createTextNode(part.text));
    }
  }
  function mountSearch(slot) {
    if (slot.previousElementSibling && slot.previousElementSibling.classList && slot.previousElementSibling.classList.contains('pf-tr-search')) return;
    ensureStyles();
    const card = document.createElement('section');
    card.className = 'pf-tr-search';
    el('h2', tr('Szukaj w transkrypcjach', 'Search transcripts'), card);
    el('p', tr('Wpisz słowo lub zdanie — znajdziemy odcinki, w których padło, i otworzymy je w tym miejscu.', 'Enter a word or phrase — we will find the episodes where it was said and open them at that point.'), card, 'pf-tr-note');
    const form = el('form', '', card, 'pf-tr-form');
    const input = el('input', '', form); input.type = 'search'; input.placeholder = tr('np. subjuntivo, Weltschmerz, déjà vu', 'e.g. subjuntivo, Weltschmerz, déjà vu'); input.setAttribute('aria-label', tr('Szukaj w transkrypcjach', 'Search transcripts'));
    input.autocomplete = 'off'; input.spellcheck = false;
    const submit = el('button', tr('Szukaj', 'Search'), form); submit.type = 'submit';
    const status = el('p', '', card, 'pf-tr-note'); status.setAttribute('role', 'status');
    const list = el('ul', '', card, 'pf-tr-results');
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      const q = input.value.trim();
      list.replaceChildren();
      if (!core.validQuery(q)) { status.textContent = tr('Wpisz co najmniej 2 znaki.', 'Enter at least 2 characters.'); return; }
      if (searchAbort) searchAbort.abort();
      searchAbort = new AbortController();
      const mine = ++searchRequest;
      status.textContent = tr('Szukam…', 'Searching…'); submit.disabled = true;
      try {
        const response = await fetch(core.searchUrl(q), { cache: 'no-store', signal: searchAbort.signal, headers: { 'X-ND-Authorization': 'Bearer ' + token() } });
        if (mine !== searchRequest) return;
        if (response.status === 404 || response.status === 501) { status.textContent = tr('Transkrypcje nie są jeszcze dostępne na serwerze.', 'Transcripts are not available on the server yet.'); return; }
        if (!response.ok) throw new Error('http');
        const results = core.normalizeResults(await response.json());
        if (mine !== searchRequest) return;
        status.textContent = results.length ? tr('Znaleziono: ', 'Found: ') + results.length + (results.length === 30 ? '+' : '') : tr('Brak wyników dla „' + q + '”.', 'No results for “' + q + '”.');
        results.forEach((r) => {
          const li = el('li', '', list);
          const head = el('div', '', li, 'pf-tr-result-head');
          el('strong', r.title, head);
          if (r.show) el('em', r.show, head);
          if (r.s !== null) el('span', core.clock(r.s), head, 'pf-tr-time');
          highlight(el('p', '', li, 'pf-tr-snippet'), r.snippet, q);
          button(tr('▶ Od tego miejsca', '▶ Play from here'), li, () => {
            const lib = window.PiterfyLibrary, args = core.playArgs(r);
            if (!lib || !lib.play) { status.textContent = tr('Odtwarzacz nie jest jeszcze gotowy — spróbuj za chwilę.', 'The player is not ready yet — try again in a moment.'); return; }
            Promise.resolve(lib.play(args.songs, args.index, args.position)).then(() => { status.textContent = tr('Odtwarzam: ', 'Playing: ') + r.title; })
              .catch((e) => { status.textContent = failText(e, tr('Nie udało się odtworzyć', 'Could not play this')); });
          }, 'pf-tr-play');
        });
      } catch (e) {
        if (mine === searchRequest && !(e && e.name === 'AbortError')) status.textContent = failText(e, tr('Nie udało się wyszukać', 'Could not search'), false);
      } finally { if (mine === searchRequest) submit.disabled = false; }
    });
    slot.parentNode.insertBefore(card, slot);
  }
  function mountSearchCards() {
    document.querySelectorAll('.pf-listen-slot[data-mounted]').forEach(mountSearch);
  }

  setInterval(() => { try { tick(); mountSearchCards(); } catch (_) { /* dodatek nigdy nie psuje strony */ } }, 1500);
  document.addEventListener('loadedmetadata', () => { try { tick(); } catch (_) { /* jw. */ } }, true);
  window.PiterfyTranscript = { open, openAt, has, available, core, state: () => ({ shown: shown.id, cached: cache.size }) };
})();
