/* Piterfy — tryb nauki języków w transkrypcie podcastów (strona): dwie kolumny, słowo → tłumaczenie → powtórki, pętla zdania i rozdziału.
 * Logika bez DOM: lang-core.js (testy: lang-core.test.cjs, lang.test.cjs). Serwer (osobny fork):
 *   GET  /piterfy-api/lang/lookup?word=&sentence=&from=&to=pl → {word, from, to, translation, alternatives, status: ready|unavailable}
 *   GET  /piterfy-api/vocab → {items:[{id, word, translation, sentence, lang, episode, startMs, added, due, interval, ease, reps}], due:N}
 *   POST /piterfy-api/vocab {action: add|remove|review, …}
 *
 * Okno transkrypcji (transcript.js) wywołuje tu `mount` (po zbudowaniu), `rendered` (po narysowaniu odcinka) i `closed`, podając `api`:
 * {dialog, footer, content, rows, shown, active, now, seekTo, ensureTranslation, translateOn, pauseFollow}. Ten plik niczego tam nie zmienia sam:
 *  • „Tryb nauki” (zapamiętany: `pf-lang-mode`, domyślnie wyłączony) włącza tłumaczenie PL i na szerokim oknie układa oryginał po lewej,
 *    tłumaczenie po prawej, zdanie przy zdaniu; na wąskim oryginał, a pod nim tłumaczenie.
 *  • Stuknięcie SŁOWA w oryginale (miejsce wyznacza caretRangeFromPoint, więc podświetlenia szukania zostają) otwiera arkusz: słowo,
 *    tłumaczenie z serwera, alternatywy, zdanie, „Dodaj do powtórek”, „Odtwórz zdanie”, „Powtarzaj zdanie” i strzałki do sąsiednich słów
 *    (także z klawiatury: strzałka w prawo na zdaniu). Stuknięcie poza słowem i znacznik czasu przewijają jak dotąd.
 *  • Pętla A–B: „Powtarzaj zdanie” i „Powtarzaj rozdział” (rozdziały z podcast-ux.js) ze wskaźnikiem „Pętla: zdanie 3 ×2”; ręczne
 *    przewinięcie poza pętlę albo zamknięcie okna ją kończy. Skoki pętli nie wywołują „Wróć do…” ani pomijania reklam (seekQuiet).
 *  • „Powtórki”: okno z kartami do powtórki (odsłoń tłumaczenie, Znów/Trudne/Dobrze/Łatwe → ocena 0/3/4/5) i listą wszystkich słówek;
 *    wejście też z okna transkrypcji i z karty „Nauka języków” na stronie „Podcasty”.
 * Wszystko jest ciche przy błędach (starszy serwer = 404 = „niedostępne”), działa w trybie Lite (duże przyciski, bez animacji) i w Safari 15. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyLang) return;
  const core = window.PiterfyLangCore;
  if (!core) return;
  const root = document.documentElement;
  const lite = root.hasAttribute('data-pf-lite');
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];

  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (_) { /* bez zapisu działa do odświeżenia */ } };
  const token = () => read('token');
  const timeoutSignal = (ms) => { const c = new AbortController(); setTimeout(() => c.abort(), ms); return c.signal; };   // AbortSignal.timeout dopiero od Safari 16
  const failText = (e, what) => (window.PiterfyStatus ? window.PiterfyStatus.failLine(e, what, false) : what + tr('. Spróbuj ponownie.', '. Try again.'));
  const audio = () => document.querySelector('audio.music-player-audio, .react-jinke-music-player-main audio');
  const mode = () => core.modeOn(read(core.MODE_KEY));
  const el = (tag, text, parent, cls) => {
    const node = document.createElement(tag);
    if (text) node.textContent = text;
    if (cls) node.className = cls;
    if (parent) parent.appendChild(node);
    return node;
  };
  const button = (label, parent, click, cls) => { const b = el('button', label, parent, cls); b.type = 'button'; b.addEventListener('click', click); return b; };
  const notify = (options) => {
    const f = window.PiterfyFeel;
    if (f && typeof f.toast === 'function') return f.toast(options);
    const w = window.PiterfyWhy;
    if (w && typeof w.notify === 'function') return w.notify(options);
    return null;
  };

  function ensureStyles() {
    if (document.getElementById('pf-lang-css')) return;
    const link = document.createElement('link');
    link.id = 'pf-lang-css'; link.rel = 'stylesheet'; link.href = '/piterfy-ui/lang.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(link);
  }

  // ── odtwarzacz (jak w transcript.js i podcast-ux.js: mostek PiterfyPlayback albo element audio) ──
  function idOf(node) {
    const src = node && node.getAttribute && node.getAttribute('src');
    if (!src) return '';
    try { const url = new URL(src, location.href); return url.searchParams.get('id') || url.searchParams.get('mediaId') || ''; } catch (_) { return ''; }
  }
  function now() {
    const bridged = window.PiterfyPlayback && window.PiterfyPlayback.current && window.PiterfyPlayback.current();
    const node = audio();
    const d = node && node.duration > 0 && isFinite(node.duration) ? node.duration : NaN;
    if (bridged && bridged.id) return { id: String(bridged.id), position: (Number(bridged.position) || 0) / 1000, playing: bridged.playing !== false, duration: d };
    const id = idOf(node);
    return id ? { id, position: node.currentTime || 0, playing: !node.paused && !node.ended, duration: d } : null;
  }
  function seekTo(seconds) {
    if (window.PiterfyPlayback && window.PiterfyPlayback.seek && window.PiterfyPlayback.current && window.PiterfyPlayback.current()) window.PiterfyPlayback.seek(seconds * 1000);
    else if (audio()) audio().currentTime = seconds;
  }
  /** Skok pętli: bez „Wróć do 12:03” i bez pomijania reklamy w miejscu docelowym (podcast-ux.js), a bez niego zwykłe przewinięcie. */
  function seekQuiet(seconds) {
    const ux = window.PiterfyPodcastUx;
    if (ux && typeof ux.seekQuiet === 'function') ux.seekQuiet(seconds); else seekTo(seconds);
  }
  function playFrom(seconds, quiet) {
    if (quiet) seekQuiet(seconds); else seekTo(seconds);
    const current = now();
    if (current && current.playing) return;
    const done = (result) => { if (result && typeof result.catch === 'function') result.catch(() => {}); };
    try {
      const p = window.PiterfyPlayback;
      if (p && p.control && p.current && p.current()) done(p.control('play'));
      else if (audio() && audio().play) done(audio().play());
    } catch (_) { /* odtwarzacz sam zdecyduje */ }
  }

  // ── sieć ──
  function request(url, init) {
    const options = Object.assign({ cache: 'no-store', signal: timeoutSignal(15000) }, init || {});
    options.headers = Object.assign({ 'X-ND-Authorization': 'Bearer ' + token() }, options.headers || {});
    return fetch(url, options).then((response) => {
      if (!response.ok) { const err = new Error('http'); err.status = response.status; throw err; }
      return response.json().catch(() => ({}));
    });
  }
  const postJson = (url, body) => request(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

  // ── słówka (pamięć karty; serwer jest źródłem prawdy) ──
  const vocab = { items: [], due: 0, loaded: false, loading: null, error: null };
  const listeners = [];
  const changed = () => listeners.slice().forEach((fn) => { try { fn(); } catch (_) { /* słuchacz nie psuje reszty */ } });
  function loadVocab(force) {
    if (vocab.loading) return vocab.loading;
    if (vocab.loaded && !force) return Promise.resolve(vocab);
    vocab.loading = request(core.vocabUrl()).then((body) => {
      const v = core.normalizeVocab(body, Date.now());
      vocab.items = v.items; vocab.due = v.due; vocab.loaded = true; vocab.error = null;
    }).catch((e) => { vocab.error = e; }).then(() => { vocab.loading = null; changed(); return vocab; });
    return vocab.loading;
  }
  const dueNow = () => core.dueItems(vocab.items, Date.now());

  // ── pętla A–B ──
  let loop = null, loopEpisode = '', loopTimer = 0, loopApi = null;
  function paintLoop() {
    const api = loopApi;
    if (!api) return;
    (api.rows || []).forEach((row) => row && row.classList.remove('pf-tr-loop'));
    if (loop && loop.region.kind === 'sentence') {
      const row = (api.rows || [])[loop.region.n - 1];
      if (row) row.classList.add('pf-tr-loop');
    }
    const ui = api.dialog && api.dialog.__pfLang;
    if (!ui) return;
    ui.loopInfo.hidden = !loop;
    ui.loopText.textContent = core.loopLabel(loop);
    if (ui.sentenceBtn) ui.sentenceBtn.setAttribute('aria-pressed', String(!!loop && loop.region.kind === 'sentence'));
    if (ui.chapterBtn) ui.chapterBtn.setAttribute('aria-pressed', String(!!loop && loop.region.kind === 'chapter'));
  }
  function stopLoop(reason) {
    if (loopTimer) { clearInterval(loopTimer); loopTimer = 0; }
    const had = !!loop;
    loop = null; loopEpisode = '';
    paintLoop();
    if (had && reason === 'outside') notify({ text: tr('Pętla zakończona: przewinięto poza nią', 'Loop ended: you skipped outside it'), ms: 4000 });
    if (had && reason === 'episode') notify({ text: tr('Pętla zakończona: zmienił się odcinek', 'Loop ended: the episode changed'), ms: 4000 });
  }
  function loopTick() {
    try {
      const playing = now();
      if (!loop) { stopLoop(); return; }
      if (!playing || playing.id !== loopEpisode) { stopLoop('episode'); return; }
      const result = core.loopStep(loop, playing.position, Date.now(), playing.playing);
      loop = result.state;
      if (result.action && result.action.type === 'seek') seekQuiet(result.action.to);
      else if (result.action && result.action.type === 'exit') { stopLoop('outside'); return; }
      paintLoop();
    } catch (_) { /* dodatek nigdy nie psuje strony */ }
  }
  function beginLoop(api, region) {
    const playing = now();
    if (!region || !playing) { notify({ text: tr('Tej części nie da się powtarzać', 'This part cannot be repeated'), ms: 3500 }); return; }
    loopApi = api; loop = core.startLoop(region, Date.now()); loopEpisode = playing.id;
    playFrom(region.start, true);
    if (!loopTimer) loopTimer = setInterval(loopTick, 250);
    paintLoop();
  }
  function toggleSentenceLoop(api, index) {
    if (loop && loop.region.kind === 'sentence' && loop.region.n === index + 1) { stopLoop(); return; }
    const data = api.shown && api.shown.data;
    if (!data || !data.timed) { notify({ text: tr('Bez znaczników czasu nie da się powtarzać zdań', 'Sentences cannot be repeated without timestamps'), ms: 3500 }); return; }
    const playing = now();
    beginLoop(api, core.sentenceRegion(data.segments, index, playing ? playing.duration : NaN));
  }
  function currentSentenceIndex(api) {
    const data = api.shown && api.shown.data;
    if (!data || !data.timed) return -1;
    const playing = now();
    if (!playing || playing.id !== api.shown.id) return -1;
    return window.PiterfyTranscriptCore ? window.PiterfyTranscriptCore.activeIndex(data.segments, playing.position) : -1;
  }
  function chaptersOf(id) {
    const ux = window.PiterfyPodcastUx;
    try { return ux && typeof ux.chapters === 'function' ? ux.chapters(id) : []; } catch (_) { return []; }
  }
  function toggleChapterLoop(api) {
    if (loop && loop.region.kind === 'chapter') { stopLoop(); return; }
    const playing = now();
    if (!playing || playing.id !== api.shown.id) return;
    const region = core.chapterRegion(chaptersOf(playing.id), playing.position, playing.duration);
    if (!region) { notify({ text: tr('Ten odcinek nie ma rozdziałów do powtarzania', 'This episode has no chapters to repeat'), ms: 3500 }); return; }
    beginLoop(api, region);
  }

  // ── słowo pod palcem ──
  const textLength = (node) => {
    if (!node) return 0;
    if (node.nodeType === 3) return (node.nodeValue || '').length;
    let total = 0;
    const kids = node.childNodes || [];
    for (let i = 0; i < kids.length; i++) total += textLength(kids[i]);
    return total;
  };
  /** Odległość (w znakach) od początku `container` do miejsca `offset` wewnątrz `node`. */
  function offsetWithin(container, node, offset) {
    let total = 0;
    if (node.nodeType === 3) total = offset;
    else { const kids = node.childNodes || []; for (let i = 0; i < offset && i < kids.length; i++) total += textLength(kids[i]); }
    let cur = node;
    while (cur && cur !== container) {
      let sib = cur.previousSibling;
      while (sib) { total += textLength(sib); sib = sib.previousSibling; }
      cur = cur.parentNode;
    }
    return total;
  }
  function caretOffset(container, x, y) {
    let node = null, offset = 0;
    if (typeof document.caretRangeFromPoint === 'function') { const r = document.caretRangeFromPoint(x, y); if (r) { node = r.startContainer; offset = r.startOffset; } }
    else if (typeof document.caretPositionFromPoint === 'function') { const p = document.caretPositionFromPoint(x, y); if (p) { node = p.offsetNode; offset = p.offset; } }
    if (!node || !container.contains(node)) return null;
    return offsetWithin(container, node, offset);
  }

  // ── arkusz słowa ──
  const lookups = new Map();           // język|słowo → {translation, alternatives, status}
  let sheetState = null, lookupRun = 0;
  const closest = (node, selector) => (node && node.closest ? node.closest(selector) : null);

  function sheetNode(api) {
    const ui = api.dialog && api.dialog.__pfLang;
    return ui ? ui.sheet : null;
  }
  function closeSheet(api) {
    const sheet = sheetNode(api);
    sheetState = null; lookupRun++;
    if (sheet) { sheet.hidden = true; sheet.replaceChildren(); }
  }
  function lookupKey(lang, word) { return core.langCode(lang, '') + '|' + word.toLowerCase(); }
  function fillLookup(api) {
    const st = sheetState;
    if (!st) return;
    const key = lookupKey(st.lang, st.found.word);
    const known = lookups.get(key);
    if (known) { st.lookup = known; renderSheet(api); return; }
    const run = ++lookupRun;
    st.lookup = { status: 'loading' };
    renderSheet(api);
    request(core.lookupUrl(st.found.word, st.seg.t, st.lang, 'pl')).then((body) => {
      if (run !== lookupRun || !sheetState) return;
      const result = core.normalizeLookup(body) || { status: 'unavailable', translation: '', alternatives: [] };
      if (result.status === 'ready') lookups.set(key, result);
      if (lookups.size > 200) lookups.delete(lookups.keys().next().value);
      sheetState.lookup = result; renderSheet(api);
    }).catch((e) => {
      if (run !== lookupRun || !sheetState) return;
      sheetState.lookup = { status: 'error', note: e && (e.status === 404 || e.status === 501) ? tr('Słownik nie jest jeszcze dostępny na serwerze.', 'The dictionary is not available on the server yet.') : failText(e, tr('Nie udało się sprawdzić słowa', 'Could not look up the word')) };
      renderSheet(api);
    });
  }
  function addToVocab(api) {
    const st = sheetState;
    if (!st || st.adding) return;
    const lookup = st.lookup || {};
    const translation = (lookup.status === 'ready' ? lookup.translation : '') || (st.own || '').trim();
    if (!translation) { st.note = tr('Wpisz tłumaczenie, żeby dodać słowo.', 'Enter a translation to add the word.'); renderSheet(api); return; }
    st.adding = true; st.note = ''; renderSheet(api);
    const playing = now();
    const entry = { word: st.found.word, translation, sentence: st.seg.t, lang: st.lang, episode: api.shown.id || (playing && playing.id) || '', startMs: Math.round((Number(st.seg.s) || 0) * 1000) };
    postJson(core.vocabUrl(), core.addBody(entry)).then(() => {
      vocab.items.push({ id: 'local-' + Date.now(), word: entry.word, translation, sentence: entry.sentence, lang: core.langCode(entry.lang, ''), episode: entry.episode, startMs: entry.startMs, added: Date.now(), due: null, interval: 0, ease: 0, reps: 0 });
      vocab.due += 1;
      if (sheetState === st) { st.adding = false; st.note = ''; renderSheet(api); }
      notify({ text: tr('Dodano do powtórek: ', 'Added to review: ') + entry.word, ms: 3000 });
      changed();
      loadVocab(true);                                         // prawdziwe id i terminy z serwera
    }).catch((e) => {
      if (sheetState === st) { st.adding = false; st.note = failText(e, tr('Nie udało się dodać słowa', 'Could not add the word')); renderSheet(api); }
    });
  }
  function openSheet(api, index, found) {
    const data = api.shown && api.shown.data;
    const ui = api.dialog && api.dialog.__pfLang;
    if (!data || !ui) return;
    const seg = data.segments[index];
    if (!seg) return;
    sheetState = { index, found, seg, lang: core.langCode(data.language, ''), lookup: null, own: '', adding: false, note: '' };
    if (typeof api.pauseFollow === 'function') api.pauseFollow();            // okno nie przewija się za odtwarzaniem, gdy ktoś czyta słowo
    loadVocab(false).then(() => { if (sheetState && sheetState.seg === seg) renderSheet(api); });
    fillLookup(api);
  }
  function stepWord(api, dir) {
    const st = sheetState;
    if (!st) return;
    const next = core.neighbourWord(st.seg.t, st.found, dir, st.lang);
    if (!next) return;
    sheetState = Object.assign({}, st, { found: next, lookup: null, own: '', adding: false, note: '' });
    fillLookup(api);
  }
  function renderSheet(api) {
    const sheet = sheetNode(api), st = sheetState;
    if (!sheet || !st) return;
    const focused = sheet.contains && document.activeElement && sheet.contains(document.activeElement) ? document.activeElement.getAttribute('data-act') : '';
    sheet.hidden = false; sheet.replaceChildren();
    sheet.setAttribute('aria-label', tr('Słowo: ', 'Word: ') + st.found.word);
    const head = el('div', '', sheet, 'pf-lang-head');
    el('strong', st.found.word, head, 'pf-lang-word');
    if (st.lang) el('span', st.lang.toUpperCase(), head, 'pf-lang-tag');
    const prev = button('◀', head, () => stepWord(api, -1), 'pf-lang-step'); prev.setAttribute('aria-label', tr('Poprzednie słowo', 'Previous word')); prev.setAttribute('data-act', 'prev');
    const next = button('▶', head, () => stepWord(api, 1), 'pf-lang-step'); next.setAttribute('aria-label', tr('Następne słowo', 'Next word')); next.setAttribute('data-act', 'next');
    prev.disabled = !core.neighbourWord(st.seg.t, st.found, -1, st.lang);
    next.disabled = !core.neighbourWord(st.seg.t, st.found, 1, st.lang);
    const close = button('✕', head, () => closeSheet(api), 'pf-lang-close'); close.setAttribute('aria-label', tr('Zamknij słowo', 'Close word')); close.setAttribute('data-act', 'close');

    const lookup = st.lookup || { status: 'loading' };
    const meaning = el('div', '', sheet, 'pf-lang-meaning');
    meaning.setAttribute('aria-live', 'polite');
    if (lookup.status === 'loading') el('span', tr('Szukam tłumaczenia…', 'Looking for a translation…'), meaning, 'pf-lang-note');
    else if (lookup.status === 'ready') {
      el('span', lookup.translation, meaning, 'pf-lang-translation');
      if (lookup.alternatives && lookup.alternatives.length) {
        const alt = el('span', '', meaning, 'pf-lang-alts');
        lookup.alternatives.forEach((a) => el('span', a, alt, 'pf-lang-alt'));
      }
    } else {
      el('span', lookup.note || tr('Brak tłumaczenia tego słowa na serwerze. Możesz wpisać własne.', 'The server has no translation for this word. You can enter your own.'), meaning, 'pf-lang-note');
      const own = el('input', '', meaning, 'pf-lang-own');
      own.type = 'text'; own.placeholder = tr('Własne tłumaczenie', 'Your translation'); own.value = st.own || ''; own.autocomplete = 'off'; own.maxLength = 120;
      own.setAttribute('aria-label', tr('Własne tłumaczenie słowa', 'Your translation of the word'));
      own.addEventListener('input', () => { st.own = own.value; });
      own.addEventListener('keydown', (event) => { event.stopPropagation(); if (event.key === 'Enter') { event.preventDefault(); st.own = own.value; addToVocab(api); } });
    }
    const context = el('p', '', sheet, 'pf-lang-context');
    core.highlightWord(st.seg.t, st.found.word, st.found.start).forEach((part) => {
      if (part.hit) el('mark', part.text, context, 'pf-lang-hit'); else context.appendChild(document.createTextNode(part.text));
    });
    const actions = el('div', '', sheet, 'pf-lang-actions');
    const owned = core.hasWord(vocab.items, st.found.word, st.lang);
    const add = button(owned ? tr('✓ Na liście powtórek', '✓ In your review list') : (st.adding ? tr('Dodaję…', 'Adding…') : tr('Dodaj do powtórek', 'Add to review')), actions, () => addToVocab(api), 'pf-lang-add');
    add.disabled = owned || st.adding; add.setAttribute('data-act', 'add');
    const timed = !!(api.shown.data && api.shown.data.timed) && st.seg.s !== null;
    if (timed) {
      const play = button(tr('▶ Odtwórz zdanie', '▶ Play sentence'), actions, () => playFrom(st.seg.s, false), 'pf-lang-play'); play.setAttribute('data-act', 'play');
      const looping = !!loop && loop.region.kind === 'sentence' && loop.region.n === st.index + 1;
      const rep = button(looping ? tr('■ Przerwij pętlę', '■ Stop loop') : tr('↻ Powtarzaj zdanie', '↻ Repeat sentence'), actions, () => { toggleSentenceLoop(api, st.index); renderSheet(api); }, 'pf-lang-loop-btn');
      rep.setAttribute('data-act', 'loop'); rep.setAttribute('aria-pressed', String(looping));
    }
    const note = el('p', st.note || '', sheet, 'pf-lang-error'); note.setAttribute('role', 'status');
    if (focused) { const again = sheet.querySelector('[data-act="' + focused + '"]'); if (again && !again.disabled && again.focus) again.focus(); }
  }

  // ── okno transkrypcji: podłączenie ──
  function onContentClick(event, api) {
    if (!mode() || !api.shown || !api.shown.data) return;
    const textEl = closest(event.target, '.pf-tr-text');
    if (!textEl) return;
    const row = closest(textEl, '.pf-tr-seg');
    const index = (api.rows || []).indexOf(row);
    if (index < 0) return;
    const seg = api.shown.data.segments[index];
    const offset = caretOffset(textEl, event.clientX, event.clientY);
    if (offset === null) return;
    const found = core.wordAt(seg.t, offset, api.shown.data.language);
    if (!found) return;                                      // poza słowem: zwykłe przewinięcie do zdania
    event.stopPropagation(); event.preventDefault();
    openSheet(api, index, found);
  }
  function onContentKey(event, api) {
    if (!mode() || event.key !== 'ArrowRight' || !api.shown || !api.shown.data) return;
    const row = closest(event.target, '.pf-tr-seg');
    const index = (api.rows || []).indexOf(row);
    if (index < 0 || event.target !== row) return;
    const seg = api.shown.data.segments[index];
    const first = core.neighbourWord(seg.t, null, 1, core.langCode(api.shown.data.language, ''));
    if (!first) return;
    event.preventDefault(); event.stopPropagation();
    openSheet(api, index, first);
    const sheet = sheetNode(api);
    const target = sheet && sheet.querySelector('[data-act="add"]');
    if (target && target.focus) target.focus();
  }

  function applyMode(api) {
    const on = mode();
    const ui = api.dialog && api.dialog.__pfLang;
    if (api.dialog) api.dialog.classList.toggle('pf-learn', on);
    if (!ui) return;
    const data = api.shown && api.shown.data;
    const polish = !!data && window.PiterfyTranscriptCore && !window.PiterfyTranscriptCore.needsTranslation(data.language);
    ui.learnBtn.hidden = !data || polish;                    // po polsku nie ma czego się uczyć
    ui.learnBtn.setAttribute('aria-pressed', String(on));
    ui.sentenceBtn.hidden = ui.chapterBtn.hidden = !on || !data || !data.timed;
    ui.reviewBtn.hidden = false;
    paintReviewCount(ui);
    if (!on) closeSheet(api);
  }
  function paintReviewCount(ui) {
    const due = vocab.loaded ? Math.max(0, vocab.due) : 0;
    ui.reviewBtn.textContent = due > 0 ? tr('Powtórki (', 'Review (') + due + ')' : tr('Powtórki', 'Review');
  }
  function toggleMode(api) {
    const next = !mode();
    write(core.MODE_KEY, next ? '1' : '0');
    if (next && api.translateOn && !api.translateOn()) write('pf-transcript-translate', '1');
    if (!next) stopLoop();
    if (typeof api.ensureTranslation === 'function') api.ensureTranslation();
    applyMode(api);
  }

  function mount(api) {
    if (!api || !api.dialog || !api.footer) return;
    if (api.dialog.__pfLang) { api.dialog.__pfLang.api = api; return; }
    ensureStyles();
    const footer = api.footer;
    const ui = { api };
    ui.learnBtn = button(tr('Tryb nauki', 'Learning mode'), footer, () => toggleMode(ui.api), 'pf-lang-btn'); ui.learnBtn.hidden = true; ui.learnBtn.setAttribute('aria-pressed', 'false');
    ui.sentenceBtn = button(tr('Powtarzaj zdanie', 'Repeat sentence'), footer, () => { const i = currentSentenceIndex(ui.api); if (i >= 0) toggleSentenceLoop(ui.api, i); else notify({ text: tr('Włącz odtwarzanie tego odcinka, żeby powtarzać zdanie', 'Play this episode to repeat a sentence'), ms: 3500 }); }, 'pf-lang-btn');
    ui.chapterBtn = button(tr('Powtarzaj rozdział', 'Repeat chapter'), footer, () => toggleChapterLoop(ui.api), 'pf-lang-btn');
    ui.sentenceBtn.hidden = ui.chapterBtn.hidden = true;
    ui.sentenceBtn.setAttribute('aria-pressed', 'false'); ui.chapterBtn.setAttribute('aria-pressed', 'false');
    ui.loopInfo = el('span', '', footer, 'pf-lang-loopinfo'); ui.loopInfo.hidden = true;
    ui.loopText = el('span', '', ui.loopInfo); ui.loopText.setAttribute('role', 'status');
    const stop = button('✕', ui.loopInfo, () => stopLoop(), 'pf-lang-loopstop'); stop.setAttribute('aria-label', tr('Zakończ pętlę', 'End loop'));
    ui.reviewBtn = button(tr('Powtórki', 'Review'), footer, () => openReview(), 'pf-lang-btn');
    ui.sheet = el('div', '', api.dialog, 'pf-lang-sheet'); ui.sheet.hidden = true; ui.sheet.setAttribute('role', 'group');
    api.dialog.__pfLang = ui;
    api.content.addEventListener('click', (event) => onContentClick(event, ui.api), true);
    api.content.addEventListener('keydown', (event) => onContentKey(event, ui.api), true);
    api.dialog.addEventListener('keydown', (event) => { if (event.key === 'Escape' && !ui.sheet.hidden) { event.preventDefault(); event.stopPropagation(); closeSheet(ui.api); } }, true);
    listeners.push(() => { if (ui.api && ui.api.dialog && ui.api.dialog.isConnected !== false) paintReviewCount(ui); });
    loadVocab(false);
  }
  function rendered(api) {
    mount(api);
    const ui = api.dialog && api.dialog.__pfLang;
    if (ui) ui.api = api;
    closeSheet(api);
    if (loop && loopEpisode && api.shown && api.shown.id !== loopEpisode) stopLoop('episode');
    applyMode(api);
    if (mode() && api.shown && api.shown.data && api.translateOn && !api.translateOn() && window.PiterfyTranscriptCore && window.PiterfyTranscriptCore.needsTranslation(api.shown.data.language)) {
      write('pf-transcript-translate', '1');
      if (typeof api.ensureTranslation === 'function') api.ensureTranslation();
    }
    loopApi = api;
    paintLoop();
  }
  function closed(api) { closeSheet(api); stopLoop(); }

  // ── okno „Powtórki” ──
  let review = null;           // {dialog, body, tab, revealed, pending, error, session}
  function playItem(item) {
    const lib = window.PiterfyLibrary;
    if (!item.episode || !lib || !lib.play) return;
    const args = core.playArgs(item.episode, item.startMs);
    Promise.resolve(lib.play(args.songs, args.index, args.position)).catch((e) => { if (review) { review.error = failText(e, tr('Nie udało się odtworzyć', 'Could not play this')); renderReview(); } });
  }
  function highlightInto(parent, sentence, word) {
    core.highlightWord(sentence, word).forEach((part) => {
      if (part.hit) el('mark', part.text, parent, 'pf-lang-hit'); else parent.appendChild(document.createTextNode(part.text));
    });
  }
  function gradeCard(item, grade) {
    if (!review || review.pending) return;
    review.pending = true; review.error = ''; renderReview();
    const real = String(item.id).indexOf('local-') !== 0;
    const send = real ? postJson(core.vocabUrl(), core.reviewBody(item.id, grade)) : loadVocab(true);
    send.then(() => {
      review.pending = false; review.revealed = false; review.session += 1;
      const at = vocab.items.indexOf(item);
      if (real && at >= 0) { item.due = Date.now() + (grade >= 4 ? 86400000 : 600000); item.reps += 1; }   // do czasu odświeżenia: karta znika z dzisiejszej kolejki
      vocab.due = Math.max(0, vocab.due - 1);
      renderReview(); changed();
      loadVocab(true).then(() => { if (review) renderReview(); });
    }).catch((e) => { if (review) { review.pending = false; review.error = failText(e, tr('Nie udało się zapisać oceny', 'Could not save the rating')); renderReview(); } });
  }
  function removeItem(item) {
    if (!review || review.pending) return;
    review.pending = true; review.error = ''; renderReview();
    postJson(core.vocabUrl(), core.removeBody(item.id)).then(() => {
      review.pending = false;
      vocab.items = vocab.items.filter((i) => i !== item);
      renderReview(); changed(); loadVocab(true);
    }).catch((e) => { if (review) { review.pending = false; review.error = failText(e, tr('Nie udało się usunąć słowa', 'Could not remove the word')); renderReview(); } });
  }
  function renderReview() {
    if (!review) return;
    const body = review.body;
    body.replaceChildren();
    const due = dueNow();
    const tabs = el('div', '', body, 'pf-lang-tabs'); tabs.setAttribute('role', 'tablist');
    [['cards', tr('Karty (', 'Cards (') + due.length + ')'], ['list', tr('Moja lista (', 'My list (') + vocab.items.length + ')']].forEach(([key, label]) => {
      const tab = button(label, tabs, () => { review.tab = key; review.revealed = false; renderReview(); }, 'pf-lang-tab');
      tab.setAttribute('role', 'tab'); tab.setAttribute('aria-selected', String(review.tab === key));
    });
    if (!vocab.loaded && vocab.loading) { el('p', tr('Wczytuję słówka…', 'Loading words…'), body, 'pf-lang-note'); return; }
    if (!vocab.loaded && vocab.error) {
      const err = el('p', (vocab.error.status === 404 || vocab.error.status === 501) ? tr('Słówka nie są jeszcze dostępne na serwerze.', 'Words are not available on the server yet.') : failText(vocab.error, tr('Nie udało się wczytać słówek', 'Could not load your words')), body, 'pf-lang-error');
      err.setAttribute('role', 'alert');
      button(tr('Spróbuj ponownie', 'Try again'), body, () => { loadVocab(true); renderReview(); }, 'pf-lang-btn');
      return;
    }
    if (review.tab === 'list') {
      if (!vocab.items.length) el('p', tr('Lista jest pusta. Włącz „Tryb nauki” w transkrypcie, stuknij słowo i dodaj je do powtórek.', 'Your list is empty. Turn on “Learning mode” in a transcript, tap a word and add it to review.'), body, 'pf-lang-note');
      const list = el('ul', '', body, 'pf-lang-list');
      vocab.items.forEach((item) => {
        const li = el('li', '', list);
        const text = el('span', '', li, 'pf-lang-list-text');
        el('strong', item.word, text);
        el('span', item.translation ? ' — ' + item.translation : '', text);
        const rm = button(tr('Usuń', 'Remove'), li, () => removeItem(item), 'pf-lang-remove'); rm.setAttribute('aria-label', tr('Usuń słowo ', 'Remove word ') + item.word); rm.disabled = !!review.pending;
      });
    } else if (!due.length) {
      const box = el('div', '', body, 'pf-lang-empty');
      el('strong', review.session ? tr('Gotowe! To wszystkie powtórki na dziś.', 'Done! That is all for today.') : tr('Na dziś nie ma powtórek.', 'Nothing to review today.'), box);
      el('p', vocab.items.length ? tr('Wróć jutro albo przejrzyj całą listę.', 'Come back tomorrow or browse the whole list.') : tr('Włącz „Tryb nauki” w transkrypcie, stuknij słowo i dodaj je do powtórek.', 'Turn on “Learning mode” in a transcript, tap a word and add it to review.'), box, 'pf-lang-note');
      if (review.session) el('p', tr('W tej sesji: ' + review.session + (review.session === 1 ? ' karta' : ' kart') + '.', 'This session: ' + review.session + (review.session === 1 ? ' card' : ' cards') + '.'), box, 'pf-lang-note');
    } else {
      const item = due[0];
      const card = el('div', '', body, 'pf-lang-card-front');
      el('p', tr('Karta ' + (review.session + 1) + ' z ' + (review.session + due.length), 'Card ' + (review.session + 1) + ' of ' + (review.session + due.length)), card, 'pf-lang-counter');
      const top = el('div', '', card, 'pf-lang-cardhead');
      el('strong', item.word, top, 'pf-lang-word');
      if (item.lang) el('span', item.lang.toUpperCase(), top, 'pf-lang-tag');
      if (item.sentence) highlightInto(el('p', '', card, 'pf-lang-context'), item.sentence, item.word);
      if (review.revealed) {
        el('p', item.translation || '—', card, 'pf-lang-translation').setAttribute('aria-live', 'polite');
        const grades = el('div', '', card, 'pf-lang-grades'); grades.setAttribute('role', 'group'); grades.setAttribute('aria-label', tr('Jak poszło?', 'How did it go?'));
        core.GRADES.forEach((g, i) => {
          const b = button(g.label, grades, () => gradeCard(item, g.grade), 'pf-lang-grade pf-lang-grade-' + g.key);
          b.disabled = !!review.pending; b.setAttribute('aria-keyshortcuts', String(i + 1)); b.setAttribute('title', (i + 1) + ' — ' + g.label);
        });
      } else {
        const show = button(tr('Pokaż tłumaczenie', 'Show translation'), card, () => { review.revealed = true; renderReview(); const b = review.body.querySelector('.pf-lang-grade-good'); if (b && b.focus) b.focus(); }, 'pf-lang-reveal');
        show.setAttribute('aria-keyshortcuts', 'Space');
      }
      if (item.episode) button(tr('▶ Zdanie z odcinka', '▶ Sentence from the episode'), card, () => playItem(item), 'pf-lang-play');
    }
    if (review.error) { const err = el('p', review.error, body, 'pf-lang-error'); err.setAttribute('role', 'alert'); }
  }
  function openReview() {
    if (review && review.dialog.open) return;
    ensureStyles();
    const dialog = el('dialog', '', document.body, 'pf-lang-review'); dialog.id = 'pf-lang-review'; dialog.setAttribute('aria-label', tr('Powtórki słówek', 'Word review'));
    const header = el('header', '', dialog);
    el('h2', tr('Powtórki', 'Review'), header);
    button(tr('Zamknij', 'Close'), header, () => dialog.close(), 'pf-lang-btn');
    const body = el('div', '', dialog, 'pf-lang-review-body');
    review = { dialog, body, tab: 'cards', revealed: false, pending: false, error: '', session: 0 };
    dialog.addEventListener('close', () => { dialog.remove(); review = null; });
    dialog.addEventListener('keydown', (event) => {
      if (!review || event.target.tagName === 'INPUT') return;
      const due = dueNow();
      if (review.tab !== 'cards' || !due.length) return;
      if (!review.revealed && (event.key === ' ' || event.key === 'Enter') && event.target.tagName !== 'BUTTON') { event.preventDefault(); review.revealed = true; renderReview(); return; }
      if (review.revealed && /^[1-4]$/.test(event.key)) { event.preventDefault(); gradeCard(due[0], core.GRADES[Number(event.key) - 1].grade); }
    });
    try { dialog.showModal(); } catch (_) { dialog.setAttribute('open', ''); }
    renderReview();
    loadVocab(true).then(() => { if (review) renderReview(); });
  }

  // ── karta „Nauka języków” na stronie „Podcasty” (nad kartą „Szukaj w transkrypcjach”, żeby jej nie zakłócać) ──
  function mountCard(slot) {
    const search = slot.previousElementSibling;
    if (!search || !search.classList || !search.classList.contains('pf-tr-search')) return;       // transcript.js dokłada swoją kartę pierwszy
    if (search.previousElementSibling && search.previousElementSibling.classList && search.previousElementSibling.classList.contains('pf-lang-card')) return;
    ensureStyles();
    const card = document.createElement('section');
    card.className = 'pf-lang-card';
    el('h2', tr('Nauka języków', 'Language learning'), card);
    el('p', tr('Włącz „Tryb nauki” w transkrypcie, stuknij słowo, żeby je sprawdzić, i dodaj do powtórek. Zdania i rozdziały można powtarzać w pętli.', 'Turn on “Learning mode” in a transcript, tap a word to look it up and add it to review. You can loop sentences and chapters.'), card, 'pf-lang-note');
    const open = button(tr('Powtórki', 'Review'), card, () => openReview(), 'pf-lang-btn');
    const sync = () => { open.textContent = vocab.loaded && vocab.due > 0 ? tr('Powtórki (', 'Review (') + vocab.due + ')' : tr('Powtórki', 'Review'); };
    listeners.push(() => { if (card.isConnected !== false) sync(); });
    sync();
    search.parentNode.insertBefore(card, search);
    loadVocab(false);
  }
  function mountCards() {
    if (!token()) return;
    document.querySelectorAll('.pf-listen-slot[data-mounted]').forEach(mountCard);
  }
  setInterval(() => { try { mountCards(); } catch (_) { /* dodatek nigdy nie psuje strony */ } }, 1500);

  window.PiterfyLang = { mount, rendered, closed, openReview, loadVocab, core, mode, state: () => ({ loop: !!loop, due: vocab.due, items: vocab.items.length, loaded: vocab.loaded }),
    _test: { offsetWithin, caretOffset, stopLoop, beginLoop, vocab, tickLoop: loopTick } };
})();
