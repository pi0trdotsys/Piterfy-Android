/* Piterfy — transkrypcje podcastów (strona): okno „Transkrypcja” przy odcinku, który ją ma, i „Szukaj w transkrypcjach” na stronie „Podcasty”.
 *
 * Serwer (GET /piterfy-api/transcript/{id}) oddaje {v:1, language, timed, segments:[{s, e, t, who}]} albo 404 (brak) / 202 (liczy się).
 * Okno działa jak teksty piosenek: aktywny segment wg pozycji odtwarzania (wyszukiwanie binarne), automatyczne przewijanie, które
 * zatrzymuje się, gdy użytkownik sam przewija, i przycisk „Wróć do bieżącego”; stuknięcie segmentu przewija odtwarzanie do jego początku.
 * Tekst bez czasów (zwykły) pokazuje się jako akapity bez śledzenia. Szukanie w tekście ignoruje wielkość liter i znaki diakrytyczne,
 * ma podświetlenia i przyciski „poprzednie / następne”. Globalna wyszukiwarka: GET /piterfy-api/transcript/search?q=…&limit=30 →
 * {results:[{id, title, show, s, snippet}]}; wynik otwiera odcinek w zaznaczonym miejscu przez PiterfyLibrary.play(songs, index, sekundy).
 * Logika bez DOM: transcript-core.js (testy: transcript-core.test.cjs). W trybie Lite wszystko jest prostsze (bez płynnego przewijania). */
(() => {
  'use strict';
  if (window.PiterfyTranscript) return;
  const core = window.PiterfyTranscriptCore;
  if (!core) return;
  const root = document.documentElement;
  const lite = root.hasAttribute('data-pf-lite');
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];

  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const failText = (e, what, own) => (window.PiterfyStatus ? window.PiterfyStatus.failLine(e, what, own) : ((own !== false && e && e.message) || what + '. Spróbuj ponownie.'));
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
        cache: 'no-store', signal: AbortSignal.timeout(12000), headers: { 'X-ND-Authorization': 'Bearer ' + token() },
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
  let dialog, titleNode, statusNode, content, followButton, searchInput, countNode, launcher;
  let shown = { id: '', data: null }, rows = [], active = -2, follow = true, flat = [], cur = -1, marked = new Set(), timer = 0, searchTimer = 0;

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
    countNode.textContent = !core.validQuery(q) ? '' : flat.length ? (cur + 1) + ' / ' + flat.length : 'brak trafień';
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
    content.replaceChildren();
    titleNode.textContent = title || 'Transkrypcja';
    const lang = data.language ? data.language.toUpperCase() + ' · ' : '';
    statusNode.textContent = lang + (data.timed ? 'Transkrypcja z kanału RSS — stuknij fragment, aby przewinąć' : 'Transkrypcja z kanału RSS (bez znaczników czasu)');
    data.segments.forEach((seg, i) => {
      const row = el(data.timed ? 'button' : 'p', '', content, 'pf-tr-seg');
      if (core.showSpeaker(data.segments, i)) el('span', seg.who, row, 'pf-tr-who');   // mówca nad linią z czasem i tekstem
      if (data.timed) {
        row.type = 'button';
        el('span', core.clock(seg.s), row, 'pf-tr-time');
        row.addEventListener('click', () => { seekTo(seg.s); follow = true; controls(); paintActive(true); });
      }
      el('span', seg.t, row, 'pf-tr-text');
      rows.push(row);
    });
    searchInput.value = ''; countNode.textContent = '';
    controls(); paintActive(true);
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
    dialog = el('dialog', '', document.body); dialog.id = 'pf-transcript-dialog'; dialog.setAttribute('aria-label', 'Transkrypcja odcinka');
    const header = el('header', '', dialog);
    titleNode = el('h2', 'Transkrypcja', header);
    button('Zamknij', header, () => dialog.close());
    statusNode = el('p', '', dialog, 'pf-tr-source'); statusNode.setAttribute('role', 'status');
    const bar = el('div', '', dialog, 'pf-tr-search-bar');
    searchInput = el('input', '', bar); searchInput.type = 'search'; searchInput.placeholder = 'Szukaj w transkrypcji'; searchInput.setAttribute('aria-label', 'Szukaj w transkrypcji');
    searchInput.autocomplete = 'off'; searchInput.spellcheck = false;
    searchInput.addEventListener('input', () => { clearTimeout(searchTimer); searchTimer = setTimeout(() => runSearch(false), 150); });
    searchInput.addEventListener('keydown', (event) => { if (event.key === 'Enter') { event.preventDefault(); clearTimeout(searchTimer); step(event.shiftKey ? -1 : 1); } });
    button('↑', bar, () => step(-1), 'pf-tr-nav').setAttribute('aria-label', 'Poprzednie trafienie');
    button('↓', bar, () => step(1), 'pf-tr-nav').setAttribute('aria-label', 'Następne trafienie');
    countNode = el('span', '', bar, 'pf-tr-count'); countNode.setAttribute('aria-live', 'polite');
    content = el('div', '', dialog, 'pf-tr-content');
    ['wheel', 'touchmove'].forEach((type) => content.addEventListener(type, () => { follow = false; controls(); }, { passive: true }));
    content.addEventListener('keydown', (event) => { if (['ArrowDown', 'ArrowUp', 'PageDown', 'PageUp', 'Home', 'End'].includes(event.key)) { follow = false; controls(); } });
    const footer = el('footer', '', dialog);
    followButton = button('Wróć do bieżącego', footer, () => { follow = true; controls(); paintActive(true); });
    followButton.hidden = true;
    dialog.addEventListener('close', () => { clearTimeout(timer); timer = 0; clearTimeout(searchTimer); });
  }
  async function openFor(id) {
    build();
    const entry = await fetchTranscript(id);
    if (entry.state !== 'ready') {
      titleNode.textContent = 'Transkrypcja'; content.replaceChildren(); shown = { id, data: null };
      statusNode.textContent = 'Dla tego odcinka nie ma transkrypcji.'; controls();
      return;
    }
    const song = currentSong();
    render(id, entry.data, (song && song.title) || (now() && now().title) || 'Transkrypcja');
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
      launcher = button('☰ Transkrypcja', document.body, open); launcher.id = 'pf-transcript-button';
      launcher.setAttribute('aria-label', 'Otwórz transkrypcję odcinka');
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
    el('h2', 'Szukaj w transkrypcjach', card);
    el('p', 'Wpisz słowo lub zdanie — znajdziemy odcinki, w których padło, i otworzymy je w tym miejscu.', card, 'pf-tr-note');
    const form = el('form', '', card, 'pf-tr-form');
    const input = el('input', '', form); input.type = 'search'; input.placeholder = 'np. subjuntivo, Weltschmerz, déjà vu'; input.setAttribute('aria-label', 'Szukaj w transkrypcjach');
    input.autocomplete = 'off'; input.spellcheck = false;
    const submit = el('button', 'Szukaj', form); submit.type = 'submit';
    const status = el('p', '', card, 'pf-tr-note'); status.setAttribute('role', 'status');
    const list = el('ul', '', card, 'pf-tr-results');
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      const q = input.value.trim();
      list.replaceChildren();
      if (!core.validQuery(q)) { status.textContent = 'Wpisz co najmniej 2 znaki.'; return; }
      if (searchAbort) searchAbort.abort();
      searchAbort = new AbortController();
      const mine = ++searchRequest;
      status.textContent = 'Szukam…'; submit.disabled = true;
      try {
        const response = await fetch(core.searchUrl(q), { cache: 'no-store', signal: searchAbort.signal, headers: { 'X-ND-Authorization': 'Bearer ' + token() } });
        if (mine !== searchRequest) return;
        if (response.status === 404 || response.status === 501) { status.textContent = 'Transkrypcje nie są jeszcze dostępne na serwerze.'; return; }
        if (!response.ok) throw new Error('http');
        const results = core.normalizeResults(await response.json());
        if (mine !== searchRequest) return;
        status.textContent = results.length ? 'Znaleziono: ' + results.length + (results.length === 30 ? '+' : '') : 'Brak wyników dla „' + q + '”.';
        results.forEach((r) => {
          const li = el('li', '', list);
          const head = el('div', '', li, 'pf-tr-result-head');
          el('strong', r.title, head);
          if (r.show) el('em', r.show, head);
          if (r.s !== null) el('span', core.clock(r.s), head, 'pf-tr-time');
          highlight(el('p', '', li, 'pf-tr-snippet'), r.snippet, q);
          button('▶ Od tego miejsca', li, () => {
            const lib = window.PiterfyLibrary, args = core.playArgs(r);
            if (!lib || !lib.play) { status.textContent = 'Odtwarzacz nie jest jeszcze gotowy — spróbuj za chwilę.'; return; }
            Promise.resolve(lib.play(args.songs, args.index, args.position)).then(() => { status.textContent = 'Odtwarzam: ' + r.title; })
              .catch((e) => { status.textContent = failText(e, 'Nie udało się odtworzyć'); });
          }, 'pf-tr-play');
        });
      } catch (e) {
        if (mine === searchRequest && !(e && e.name === 'AbortError')) status.textContent = failText(e, 'Nie udało się wyszukać', false);
      } finally { if (mine === searchRequest) submit.disabled = false; }
    });
    slot.parentNode.insertBefore(card, slot);
  }
  function mountSearchCards() {
    document.querySelectorAll('.pf-listen-slot[data-mounted]').forEach(mountSearch);
  }

  setInterval(() => { try { tick(); mountSearchCards(); } catch (_) { /* dodatek nigdy nie psuje strony */ } }, 1500);
  document.addEventListener('loadedmetadata', () => { try { tick(); } catch (_) { /* jw. */ } }, true);
  window.PiterfyTranscript = { open, core, state: () => ({ shown: shown.id, cached: cache.size }) };
})();
