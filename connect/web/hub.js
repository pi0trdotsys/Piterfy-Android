/* Piterfy — „Teraz dla Ciebie”, podcasty jak w aplikacji i „Poranny przegląd” (strona). Logika: hub-core.js (testy: hub-core.test.cjs).
 *
 *  • Strona startowa (#/start): po narysowaniu przez piterfy.js (hak window.PiterfyHomeExtras) układa istniejące półki w jedną listę o stałej
 *    kolejności: Kontynuuj (wyróżniona karta wznowienia z paskiem postępu + mniejsza drugiego rodzaju), Nowe odcinki ulubionych audycji
 *    (z „Porannym przeglądem”), Miks dnia (wg pory dnia, reszta jako chipy), Odkrycia i zwijane „Więcej” (wszystko inne). Puste sekcje się
 *    chowają; przycisk „Układ” włącza sekcje i zmienia ich kolejność (localStorage `pf-hub-layout:<login>`). Półki nie są kopiowane, tylko
 *    przenoszone, więc ich przyciski i moduły dokładające własne półki (window.PiterfyHomeExtras) działają jak dotąd.
 *  • Podcasty (#/podcasty): siatka audycji ze znaczkiem liczby nieodsłuchanych oraz karta „Poranny przegląd”.
 *  • Audycja (#/audycja/<id>): filtry (nieodsłuchane, z rozdziałami, z transkrypcją) i sortowanie zapamiętane per audycja, lista odcinków
 *    z paskiem postępu (ukończone przygaszone), a po wybraniu odcinka szczegóły: opis (tylko tekst i linki), spis treści z rozdziałów,
 *    podgląd transkrypcji. Od 900 px dwa panele (lista i szczegóły), poniżej szczegóły w oknie.
 *  • „Poranny przegląd”: kolejka z nieodsłuchanych odcinków ULUBIONYCH audycji z ostatnich 3 dni (po jednym na audycję), od najkrótszych,
 *    do limitu czasu (20/30/45/60 min albo bez limitu). Gra przez PiterfyLibrary.play; reklamy pomija podcast-ux.js jak zawsze.
 * Stan odsłuchania: POST /piterfy-api/connect/library {action:'get'} (wspólny z Androidem). Dane odcinków: window.PiterfyPodcastData (piterfy.js).
 * Wszystko jest ciche przy błędach, bez nowszych API niż Safari 15, a w trybie Lite krótsze listy i bez animacji (hub.css). */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyHub) return;
  const core = window.PiterfyHubCore;
  if (!core) return;
  const root = document.documentElement;
  const lite = () => root.hasAttribute('data-pf-lite');
  const m = document.currentScript && document.currentScript.src && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const VERSION = m ? m[1] : '';
  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const write = (key, value) => { try { if (value == null) localStorage.removeItem(key); else localStorage.setItem(key, value); } catch (_) { /* bez zapisu działa do odświeżenia */ } };
  const user = () => read('username');
  const token = () => read('token');
  const failText = (e, what, own) => (window.PiterfyStatus ? window.PiterfyStatus.failLine(e, what, own) : ((own !== false && e && e.message) || what + tr('. Spróbuj ponownie.', '. Try again.')));
  const nowMs = () => Date.now();

  // ── małe pomocniki DOM (tylko createElement i textContent: dane z serwera nigdy nie są wstawiane jako HTML) ──
  function el(tag, text, parent, cls) {
    const node = document.createElement(tag);
    if (text) node.textContent = text;
    if (cls) node.className = cls;
    if (parent) parent.appendChild(node);
    return node;
  }
  function btn(label, parent, cls, attrs) {
    const b = el('button', label, parent, cls);
    b.type = 'button';
    Object.keys(attrs || {}).forEach((k) => b.setAttribute(k, attrs[k]));
    return b;
  }
  function bar(progress, cls) {
    const wrap = el('span', '', null, 'pf-hub-bar' + (cls ? ' ' + cls : ''));
    wrap.setAttribute('aria-hidden', 'true');
    const fill = el('span', '', wrap, 'pf-hub-bar-fill');
    fill.style.width = Math.round(Math.min(1, Math.max(0, progress)) * 100) + '%';
    return wrap;
  }
  function ensureStyles() {
    if (document.getElementById('pf-hub-css')) return;
    const link = document.createElement('link');
    link.id = 'pf-hub-css'; link.rel = 'stylesheet'; link.href = '/piterfy-ui/hub.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(link);
  }
  ensureStyles();

  // pusty panel: wspólny stan z status.js (PiterfyStatus.stateNode), a bez niego zwykły akapit
  function emptyState(parent, title, hint) {
    const s = window.PiterfyStatus;
    if (s && typeof s.stateNode === 'function') parent.appendChild(s.stateNode('empty', { title, hint }));
    else el('p', title + (hint ? ' ' + hint : ''), parent, 'pf-empty');
  }

  function toast(text, extra) {   // jedno wspólne miejsce komunikatów: status.js → PiterfyStatus.toast
    const s = window.PiterfyStatus;
    return s && typeof s.toast === 'function' ? s.toast(Object.assign({ text, ms: 4000 }, extra || {})) : null;
  }

  const podData = () => window.PiterfyPodcastData || null;
  function coverUrl(id, size) {
    const pd = podData();
    if (pd && pd.cover && id) return pd.cover(id, size);
    if (!id) return '';
    const params = new URLSearchParams({ u: user(), t: read('subsonic-token'), s: read('subsonic-salt'), v: '1.16.1', c: 'PiterfyHub', f: 'json', id: String(id), size: String(size || 300) });
    return '/rest/getCoverArt?' + params;
  }
  function img(id, size, cls) {
    const url = coverUrl(id, size);
    const node = el('span', '', null, 'pf-hub-art' + (cls ? ' ' + cls : ''));
    node.setAttribute('data-pf-kind', 'podcast');
    if (url) {
      const i = document.createElement('img');
      i.src = url; i.alt = ''; i.loading = 'lazy'; i.decoding = 'async';
      i.addEventListener('error', () => i.remove());
      node.appendChild(i);
    }
    return node;
  }

  // ── dane: odcinki (katalog Navidrome) + stan odsłuchania (biblioteka na serwerze) ──────────────────────────────────────────────
  const cache = { data: null, at: 0, owner: '', loading: null };
  const CACHE_MS = 60000;
  async function libraryState() {
    try {
      const response = await fetch('/piterfy-api/connect/library', {
        method: 'POST', cache: 'no-store', headers: { 'Content-Type': 'application/json', 'X-ND-Authorization': 'Bearer ' + token() },
        body: JSON.stringify({ action: 'get' }), signal: AbortSignal.timeout(12000),
      });
      if (!response.ok) throw new Error('library ' + response.status);
      const state = await response.json();
      return { episodes: (state && state.episodes) || {}, subscriptions: Array.isArray(state && state.subscriptions) ? state.subscriptions : [] };
    } catch (_) {
      return cache.data ? cache.data.state : { episodes: {}, subscriptions: [] };   // bez serwera: poprzedni stan albo „nic nie wiadomo”
    }
  }
  function loadData(force) {
    if (!force && cache.data && cache.owner === user() && nowMs() - cache.at < CACHE_MS) return Promise.resolve(cache.data);
    if (cache.loading) return cache.loading;
    const pd = podData();
    if (!pd) return Promise.reject(new Error(tr('Katalog podcastów nie jest jeszcze gotowy.', 'The podcast catalogue is not ready yet.')));
    cache.loading = Promise.all([pd.songs(), libraryState()]).then(([songs, state]) => {
      const byShow = new Map();
      songs.forEach((s) => { const k = String(s.albumId || ''); if (!k) return; if (!byShow.has(k)) byShow.set(k, []); byShow.get(k).push(s); });
      const data = { songs, state, byShow, favorites: core.favoriteShows(songs, state), at: nowMs() };
      cache.data = data; cache.at = nowMs(); cache.owner = user();
      return data;
    }).finally(() => { cache.loading = null; });
    return cache.loading;
  }
  const ctxOf = (data) => ({ now: nowMs(), state: data.state, favorites: data.favorites });

  // ── odtwarzanie ─────────────────────────────────────────────────────────────────────────────────────────────────────────────
  async function playSongs(ids, index, position) {
    const lib = window.PiterfyLibrary;
    if (!lib || !lib.play) throw new Error(tr('Odtwarzacz nie jest jeszcze gotowy — spróbuj za chwilę.', 'The player is not ready yet — try again in a moment.'));
    await lib.play(ids.map((id) => ({ id })), index || 0, position || 0);
    if (window.PiterfyFeel && window.PiterfyFeel.tap) { try { window.PiterfyFeel.tap(); } catch (_) { /* bez haptyki */ } }
  }
  const safely = (promise, what) => promise.catch((e) => toast(failText(e, what)));
  function resumeEntry(entry) {
    const index = Math.min(Math.max(0, entry.index || 0), entry.items.length - 1);
    return safely(playSongs(entry.items, index, entry.position || 0), tr('Nie udało się wznowić odtwarzania', 'Could not resume playback'));
  }
  function playEpisode(song, data) {
    const st = core.episodeState(song, data && data.state);
    return safely(playSongs([String(song.id)], 0, st.started ? st.position : 0), tr('Nie udało się odtworzyć', 'Could not play this'));
  }
  function queueEpisode(song) {
    const q = window.PiterfyListen;
    if (!q || !q.add) { toast(tr('Lista „Do posłuchania” nie jest jeszcze gotowa.', 'The “Listen later” list is not ready yet.')); return; }
    const added = q.add([song]);
    toast(added ? tr('Dodano do „Do posłuchania”: ', 'Added to “Listen later”: ') + (song.title || tr('odcinek', 'episode')) : tr('Ten odcinek jest już na liście.', 'This episode is already on the list.'));
  }

  // ── „Poranny przegląd” ──────────────────────────────────────────────────────────────────────────────────────────────────────
  const readLimit = () => core.normalizeDigestLimit(read(core.DIGEST_KEY));
  function digestOf(data) { return core.morningDigest(data.songs, ctxOf(data), { limitMin: readLimit() }); }
  function fillDigest(card, data) {
    const d = digestOf(data);
    card.hidden = !d.count;
    const summary = card.querySelector('.pf-digest-summary');
    if (summary) summary.textContent = d.count ? core.digestSummary(d) + (d.cut ? tr(' (limit: pominięto ' + d.cut + ')', ' (limit: ' + d.cut + ' skipped)') : '') : '';
    const note = card.querySelector('.pf-digest-note');
    if (note) note.textContent = d.count ? (d.fallback ? tr('Nie znam jeszcze Twoich ulubionych audycji, więc biorę wszystkie z ostatnich 3 dni.', 'I do not know your favourite shows yet, so this includes all shows from the last 3 days.') : tr('Nieodsłuchane odcinki ulubionych audycji z 3 dni, od najkrótszych.', 'Unplayed episodes of your favourite shows from the last 3 days, shortest first.')) : '';
    return d;
  }
  function digestCard(data) {
    const card = el('div', '', null, 'pf-digest');
    card.hidden = true;
    const head = el('div', '', card, 'pf-digest-head');
    const text = el('div', '', head, 'pf-digest-text');
    el('strong', tr('Poranny przegląd', 'Morning briefing'), text, 'pf-digest-title');
    el('span', '', text, 'pf-digest-summary');
    const controls = el('div', '', head, 'pf-digest-controls');
    const select = el('select', '', controls, 'pf-digest-limit');
    select.setAttribute('aria-label', tr('Limit czasu przeglądu', 'Briefing time limit'));
    core.DIGEST_LIMITS.forEach((n) => { const o = el('option', core.digestLimitLabel(n), select); o.value = String(n); });
    select.value = String(readLimit());
    select.addEventListener('change', () => { write(core.DIGEST_KEY, select.value); if (cache.data) fillDigest(card, cache.data); });
    const play = btn(tr('▶ Zagraj', '▶ Play'), controls, 'pf-hub-btn pf-hub-btn-main pf-digest-play');
    play.addEventListener('click', () => {
      play.disabled = true;
      loadData().then((fresh) => {
        const d = digestOf(fresh);
        if (!d.count) { toast(tr('Brak nieodsłuchanych odcinków ulubionych audycji z ostatnich 3 dni.', 'No unplayed episodes of your favourite shows from the last 3 days.')); return null; }
        toast(core.digestSummary(d) + tr(' · reklamy są pomijane automatycznie', ' · ads are skipped automatically'));
        return playSongs(d.items.map((x) => x.id), 0, d.items[0].position || 0);
      }).catch((e) => toast(failText(e, tr('Nie udało się zbudować przeglądu', 'Could not build the briefing')))).finally(() => { play.disabled = false; });
    });
    el('p', '', card, 'pf-digest-note');
    if (data) fillDigest(card, data);
    return card;
  }

  // ── wiersz odcinka ──────────────────────────────────────────────────────────────────────────────────────────────────────────
  function episodeRow(song, data, opts) {
    const o = opts || {};
    const st = core.episodeState(song, data.state);
    const row = el('article', '', null, 'pf-hub-ep' + (st.played ? ' pf-hub-ep-done' : '') + (o.selected ? ' pf-hub-ep-selected' : ''));
    row.setAttribute('data-ep', String(song.id));
    if (o.art) row.appendChild(img(song.coverArt || song.id, 96, 'pf-hub-ep-art'));
    const main = el(o.detail ? 'button' : 'a', '', row, 'pf-hub-ep-main');
    if (o.detail) { main.type = 'button'; main.setAttribute('data-hub-act', 'detail'); main.setAttribute('data-ep', String(song.id)); }
    else main.href = '#/audycja/' + encodeURIComponent(String(song.albumId || ''));
    el('span', (st.played ? '✓ ' : '') + (song.title || tr('Odcinek', 'Episode')), main, 'pf-hub-ep-title');
    const subs = [o.showName ? (song.artist || song.album || '') : '', core.dayLabel(core.createdMs(song), nowMs()), core.durationLabel(st.duration || song.duration), core.remainingLabel(st)].filter(Boolean);
    el('span', subs.join(' · '), main, 'pf-hub-ep-sub');
    if (st.started) main.appendChild(bar(st.progress));
    const actions = el('span', '', row, 'pf-hub-ep-actions');
    const play = btn('▶', actions, 'pf-hub-btn pf-hub-btn-round', { 'data-hub-act': 'play', 'data-ep': String(song.id), 'aria-label': (st.started ? tr('Wznów: ', 'Resume: ') : tr('Odtwórz: ', 'Play: ')) + (song.title || tr('odcinek', 'episode')) });
    play.title = st.started ? tr('Wznów', 'Resume') : tr('Odtwórz', 'Play');
    if (!lite()) btn('＋', actions, 'pf-hub-btn pf-hub-btn-round', { 'data-hub-act': 'queue', 'data-ep': String(song.id), 'aria-label': tr('Dodaj do „Do posłuchania”: ', 'Add to “Listen later”: ') + (song.title || tr('odcinek', 'episode')), title: tr('Do posłuchania', 'Listen later') });
    return row;
  }
  const songById = (data, id) => (data && data.songs ? data.songs.find((s) => String(s.id) === String(id)) : null);

  // ── strona startowa: „Teraz dla Ciebie” ───────────────────────────────────────────────────────────────────────────────────────
  const KINDS = { episode: tr('Odcinek', 'Episode'), album: 'Album', queue: tr('Kolejka', 'Queue') };
  function continueSection() {
    const entries = window.PiterfyContinue && window.PiterfyContinue.entries ? window.PiterfyContinue.entries() : [];
    const pick = core.pickContinue(entries);
    if (!pick.featured) return null;
    const sec = el('section', '', null, 'pf-hub-sec pf-hub-continue');
    sec.setAttribute('data-hub', 'continue');
    sectionHead(sec, tr('Kontynuuj', 'Continue'), tr('Tam, gdzie skończyłeś', 'Pick up where you left off'));
    const grid = el('div', '', sec, 'pf-hub-continue-grid');
    const card = (entry, big) => {
      const progress = core.entryProgress(entry);
      const left = entry.kind === 'episode' && window.PiterfyContinueCore ? window.PiterfyContinueCore.remainingLabel(entry) : '';
      const c = el('div', '', grid, 'pf-hub-cont' + (big ? ' pf-hub-cont-big' : ''));
      c.setAttribute('role', 'button'); c.tabIndex = 0; c.setAttribute('data-hub-resume', entry.key);
      c.setAttribute('aria-label', tr('Kontynuuj: ', 'Continue: ') + entry.title);
      c.appendChild(img(entry.coverId, big ? 300 : 160));
      const text = el('span', '', c, 'pf-hub-cont-text');
      el('span', KINDS[entry.kind] || '', text, 'pf-hub-kicker');
      el('strong', entry.title, text, 'pf-hub-cont-title');
      el('span', [entry.sub, left].filter(Boolean).join(' · '), text, 'pf-hub-cont-sub');
      if (progress > 0) text.appendChild(bar(progress));
      if (big) btn(tr('▶ Kontynuuj', '▶ Continue'), text, 'pf-hub-btn pf-hub-btn-main', { tabindex: '-1', 'aria-hidden': 'true' });
    };
    card(pick.featured, true);
    if (pick.secondary) card(pick.secondary, false);
    sec._entries = [pick.featured, pick.secondary].filter(Boolean);
    return sec;
  }
  function sectionHead(sec, title, kicker, more) {
    const head = el('div', '', sec, 'pf-sec-head');
    const left = el('div', '', head);
    if (kicker) el('span', kicker, left, 'pf-sec-kicker');
    el('h2', title, left);
    if (more) { const a = el('a', tr('Pokaż wszystko', 'Show all'), head); a.href = more; }
    return head;
  }

  /** Sekcja „Nowe odcinki”: szkielet od razu, treść po wczytaniu danych (znika, gdy nie ma czego pokazać). */
  function episodesSection() {
    const sec = el('section', '', null, 'pf-hub-sec pf-hub-episodes');
    sec.setAttribute('data-hub', 'episodes');
    sec.hidden = true;
    return sec;
  }
  function fillEpisodes(sec) {
    if (!podData()) return Promise.resolve();
    return loadData().then((data) => {
      const limit = lite() ? 4 : 6;
      const eps = core.newEpisodes(data.songs, ctxOf(data), { limit });
      const sig = eps.map((s) => s.id + ':' + core.episodeState(s, data.state).played).join(',') + '|' + readLimit() + '|' + core.digestSummary(digestOf(data));
      if (sec.getAttribute('data-sig') === sig) return;
      sec.setAttribute('data-sig', sig);
      sec.replaceChildren();
      const digest = digestOf(data);
      if (!eps.length && !digest.count) { sec.hidden = true; return; }
      sec.hidden = false;
      sectionHead(sec, tr('Nowe odcinki', 'New episodes'), tr('Z Twoich audycji', 'From your shows'), '#/podcasty');
      sec.appendChild(digestCard(data));
      const list = el('div', '', sec, 'pf-hub-eplist');
      eps.forEach((s) => list.appendChild(episodeRow(s, data, { art: !lite(), showName: true })));
    }).catch(() => { sec.hidden = true; });
  }

  /** Miks dnia: „Twoje miksy” → wyróżniona karta wg pory dnia i chipy z pozostałych. */
  function mixSection(source) {
    const cards = source ? Array.from(source.querySelectorAll('a.pf-card')) : [];
    if (!cards.length) return null;
    const titleOf = (c) => ((c.querySelector('.pf-card-title') || {}).textContent || '').trim();
    const names = cards.map(titleOf);
    const hour = typeof window.__pfHour === 'number' ? window.__pfHour : new Date().getHours();
    const cc = window.PiterfyContinueCore;
    const period = cc ? cc.period(hour) : 'afternoon';
    const split = core.splitMixes(names, period, cc ? cc.orderMixes : null);
    const used = new Set();
    const take = (name) => { const i = names.findIndex((n, idx) => n === name && !used.has(idx)); used.add(i); return cards[i]; };
    const sec = el('section', '', null, 'pf-hub-sec pf-hub-mix');
    sec.setAttribute('data-hub', 'mix');
    sectionHead(sec, tr('Miks dnia', 'Mix of the day'), { morning: tr('Na spokojny początek dnia', 'For a calm start to the day'), afternoon: tr('Na resztę dnia', 'For the rest of the day'), evening: tr('Na wieczór', 'For the evening'), night: tr('Na wyciszenie', 'To wind down') }[period] || '', '#/playlist');
    const main = take(split.main);
    if (main) { main.classList.add('pf-hub-mix-feature'); sec.appendChild(main); }
    const chips = el('div', '', sec, 'pf-hub-chips');
    split.others.forEach((name) => {
      const card = take(name);
      const a = el('a', name.replace(/\s*Mix$/i, '') || name, chips, 'pf-hub-chip');
      a.href = card ? card.getAttribute('href') : '#/playlist';
    });
    if (!split.others.length) chips.remove();
    return sec;
  }

  const hubState = { layout: null, timers: new Map(), observers: new Map() };
  const titleOfSection = (node) => ((node.querySelector && node.querySelector('h2') ? node.querySelector('h2').textContent : '') || '').trim();
  const isLoose = (node) => node && node.nodeType === 1 && !node.classList.contains('pf-home-head') && !node.classList.contains('pf-hub') && !node.classList.contains('pf-stale-note') && !node.classList.contains('pf-status-error');
  const looseNodes = (box) => Array.from(box.children).filter(isLoose);
  const childrenOf = (parent, cls) => { const holder = parent.querySelector('.' + cls); return holder ? Array.from(holder.children).filter((n) => n.nodeType === 1) : []; };

  function paintHome(box) {
    if (!box || !box.isConnected) return;
    if (box.querySelector('.pf-skeleton') || box.querySelector('.pf-status-error')) return;      // dane jeszcze nie doszły
    const old = Array.from(box.children).find((n) => n.classList && n.classList.contains('pf-hub')) || null;
    const loose = looseNodes(box);
    if (!loose.length && old && old.getAttribute('data-sig') === layoutSig()) { refreshContinue(old); return; }
    if (!old && !loose.length) return;
    // 1) półki, które przyszły z piterfy.js / continue.js / innych modułów: rozdziel do sekcji
    const bucket = { mix: null, discover: [], more: [] };
    loose.forEach((node) => {
      const section = node.classList.contains('pf-sec') ? core.sectionOfTitle(titleOfSection(node)) : 'more';
      if (section === 'mix') bucket.mix = node;
      else if (section === 'discover') bucket.discover.push(node);
      else bucket.more.push(node);
    });
    // 2) wrapper od nowa, z przeniesieniem tego, co już leżało w poprzednim (półki nie są kopiowane)
    const prev = {
      mix: old ? old.querySelector('.pf-hub-mix') : null,
      episodes: old ? old.querySelector('.pf-hub-episodes') : null,
      discover: old ? childrenOf(old, 'pf-hub-discover') : [],
      more: old ? childrenOf(old, 'pf-hub-morebody') : [],
    };
    const wrap = el('div', '', null, 'pf-hub');
    wrap.setAttribute('data-sig', layoutSig());
    const sections = {};
    sections.continue = continueSection();
    sections.episodes = prev.episodes || episodesSection();
    sections.mix = bucket.mix ? (mixSection(bucket.mix) || prev.mix) : prev.mix;
    if (bucket.mix) bucket.mix.remove();             // karty miksów przeniesiono do „Miksu dnia”, sam pusty szkielet półki zostaje do usunięcia
    const discover = el('section', '', null, 'pf-hub-sec pf-hub-discover');
    discover.setAttribute('data-hub', 'discover');
    prev.discover.concat(bucket.discover).forEach((n) => discover.appendChild(n));
    sections.discover = discover.children.length ? discover : null;
    const more = el('details', '', null, 'pf-hub-sec pf-hub-more');
    more.setAttribute('data-hub', 'more');
    if (read('pf-hub-more-open') === '1' && !lite()) more.open = true;
    el('summary', tr('Więcej', 'More'), more, 'pf-hub-more-summary');
    const moreBody = el('div', '', more, 'pf-hub-morebody');
    const isTiles = (n) => n.classList && n.classList.contains('pf-tiles');
    bucket.more.filter(isTiles).concat(prev.more, bucket.more.filter((n) => !isTiles(n))).forEach((n) => moreBody.appendChild(n));
    sections.more = moreBody.children.length ? more : null;
    more.addEventListener('toggle', () => write('pf-hub-more-open', more.open ? '1' : null));
    const layout = readLayout();
    layout.forEach((item) => {
      const sec = sections[item.id];
      if (!sec) return;
      if (!item.on) { sec.setAttribute('data-off', '1'); sec.hidden = true; }
      else {
        if (sec.getAttribute('data-off')) { sec.removeAttribute('data-off'); sec.removeAttribute('data-sig'); if (item.id !== 'episodes') sec.hidden = false; }
        else if (item.id !== 'episodes') sec.hidden = false;
      }
      wrap.appendChild(sec);
    });
    if (!wrap.children.length) emptyState(wrap, tr('Strona główna jest pusta.', 'Your home page is empty.'), tr('Włącz sekcje przyciskiem „Układ”.', 'Turn sections on with the “Layout” button.'));
    if (old) old.replaceWith(wrap); else box.appendChild(wrap);
    ensureLayoutButton(box);
    if (layout.some((s) => s.id === 'episodes' && s.on)) fillEpisodes(sections.episodes);
    attachHome(box);
  }
  function refreshContinue(wrap) {
    const old = wrap.querySelector('.pf-hub-continue');
    const fresh = continueSection();
    if (!old && !fresh) return;
    const sig = (n) => (n && n._entries ? n._entries.map((e) => e.key + ':' + Math.round(e.position || 0)).join('|') : '');
    if (old && fresh && sig(old) === sig(fresh)) return;
    const layout = readLayout();
    const item = layout.find((s) => s.id === 'continue');
    if (fresh && item && !item.on) fresh.hidden = true;
    if (old && fresh) old.replaceWith(fresh);
    else if (old) old.remove();
    else if (fresh) {
      const order = layout.map((s) => s.id);
      const before = Array.from(wrap.children).find((n) => order.indexOf(n.getAttribute('data-hub')) > order.indexOf('continue'));
      if (before) wrap.insertBefore(fresh, before); else wrap.appendChild(fresh);
    }
  }
  function readLayout() { return core.parseLayout(read(core.layoutKey(user()))); }
  function layoutSig() { return read(core.layoutKey(user())) || 'default'; }
  function saveLayout(layout) { write(core.layoutKey(user()), JSON.stringify(layout)); }

  function ensureLayoutButton(box) {
    const head = Array.from(box.children).find((n) => n.classList && n.classList.contains('pf-home-head'));
    if (!head || head.querySelector('.pf-hub-layout-btn')) return;
    const b = btn(tr('Układ', 'Layout'), head, 'pf-hub-btn pf-hub-layout-btn', { 'aria-haspopup': 'dialog' });
    b.addEventListener('click', () => openLayoutDialog(box));
  }
  let layoutDialog = null;
  function openLayoutDialog(box) {
    if (layoutDialog && layoutDialog.open) return;
    if (layoutDialog) layoutDialog.remove();
    const dialog = el('dialog', '', document.body, 'pf-library-dialog pf-hub-dialog');
    layoutDialog = dialog;
    dialog.setAttribute('aria-label', tr('Układ strony głównej', 'Home page layout'));
    const head = el('header', '', dialog, 'pf-library-heading');
    el('h2', tr('Układ strony głównej', 'Home page layout'), head);
    btn(tr('Gotowe', 'Done'), head, 'pf-hub-btn', { 'data-layout': 'close' }).addEventListener('click', () => dialog.close());
    el('p', tr('Włączaj sekcje i zmieniaj ich kolejność. Puste sekcje i tak się chowają.', 'Turn sections on or off and change their order. Empty sections hide themselves anyway.'), dialog, 'pf-hub-note');
    const list = el('div', '', dialog, 'pf-hub-layout-list');
    const repaint = () => {
      const layout = readLayout();
      list.replaceChildren();
      layout.forEach((item, i) => {
        const row = el('div', '', list, 'pf-hub-layout-row');
        const label = el('label', '', row, 'pf-hub-layout-label');
        const box2 = document.createElement('input');
        box2.type = 'checkbox'; box2.checked = item.on; box2.setAttribute('data-layout-toggle', item.id);
        box2.addEventListener('change', () => { saveLayout(core.toggleSection(readLayout(), item.id)); apply(); repaint(); });
        label.appendChild(box2);
        el('span', ' ' + core.SECTION_LABELS[item.id], label);
        const up = btn('↑', row, 'pf-hub-btn pf-hub-btn-round', { 'aria-label': tr('Przesuń wyżej: ', 'Move up: ') + core.SECTION_LABELS[item.id], 'data-layout-up': item.id });
        up.disabled = i === 0;
        up.addEventListener('click', () => { saveLayout(core.moveSection(readLayout(), item.id, -1)); apply(); repaint(); });
        const down = btn('↓', row, 'pf-hub-btn pf-hub-btn-round', { 'aria-label': tr('Przesuń niżej: ', 'Move down: ') + core.SECTION_LABELS[item.id], 'data-layout-down': item.id });
        down.disabled = i === layout.length - 1;
        down.addEventListener('click', () => { saveLayout(core.moveSection(readLayout(), item.id, 1)); apply(); repaint(); });
      });
    };
    const apply = () => {
      const wrap = Array.from(box.children).find((n) => n.classList && n.classList.contains('pf-hub'));
      if (wrap) wrap.setAttribute('data-sig', 'stale');
      paintHome(box);
    };
    btn(tr('Domyślne', 'Reset to default'), dialog, 'pf-hub-btn', { 'data-layout': 'reset' }).addEventListener('click', () => { write(core.layoutKey(user()), null); apply(); repaint(); });
    dialog.addEventListener('close', () => { dialog.remove(); layoutDialog = null; });
    repaint();
    try { dialog.showModal(); } catch (_) { dialog.setAttribute('open', ''); }
  }

  function attachHome(box) {
    if (box._hubHome) return;
    box._hubHome = true;
    box.addEventListener('click', (event) => {
      const target = event.target && event.target.closest ? event.target : null;
      if (!target) return;
      const resume = target.closest('[data-hub-resume]');
      if (resume) {
        const wrap = box.querySelector('.pf-hub-continue');
        const entry = wrap && wrap._entries ? wrap._entries.find((e) => e.key === resume.getAttribute('data-hub-resume')) : null;
        if (entry) { event.preventDefault(); resumeEntry(entry); }
        return;
      }
      rowAction(target, event);
    });
    box.addEventListener('keydown', (event) => {
      if (event.key !== 'Enter' && event.key !== ' ') return;
      const card = event.target && event.target.closest ? event.target.closest('[data-hub-resume]') : null;
      if (card && event.target === card) { event.preventDefault(); card.click(); }
    });
    if (typeof MutationObserver === 'function') {
      let pending = 0;
      new MutationObserver(() => {
        if (pending) return;
        pending = setTimeout(() => { pending = 0; if (box.isConnected && looseNodes(box).length) paintHome(box); }, 80);
      }).observe(box, { childList: true });
    }
  }

  /** Wspólna obsługa przycisków wiersza odcinka (strona startowa i strona audycji). */
  function rowAction(target, event) {
    const act = target.closest ? target.closest('[data-hub-act]') : null;
    if (!act) return false;
    const kind = act.getAttribute('data-hub-act');
    const id = act.getAttribute('data-ep');
    if (kind === 'play' || kind === 'queue') {
      event.preventDefault();
      loadData().then((data) => {
        const song = songById(data, id);
        if (!song) return;
        if (kind === 'play') playEpisode(song, data); else queueEpisode(song);
      }).catch((e) => toast(failText(e, tr('Nie udało się wczytać odcinka', 'Could not load the episode'))));
      return true;
    }
    return false;
  }

  // ── Podcasty (#/podcasty) ─────────────────────────────────────────────────────────────────────────────────────────────────
  function renderPodcasts(box, d) {
    box.replaceChildren();
    const head = el('header', '', box, 'pf-home-head');
    el('h1', tr('Podcasty', 'Podcasts'), head, 'pf-hello');
    el('span', tr('Audycje osobno od muzyki — nie trafiają do Ulubionych, Odkrywaj ani poleceń', 'Shows, kept apart from music — they never go to Liked songs, Discover or recommendations'), head, 'pf-page-meta');
    el('div', '', box, 'pf-listen-slot');
    const digestHost = el('div', '', box, 'pf-digest-host');
    const shows = (d && d.shows) || [];
    if (!shows.length) {
      emptyState(box, tr('Brak podcastów.', 'No podcasts.'), tr('Dodaj audycję w pliku podcasts.txt na serwerze — pojawi się tutaj po pobraniu pierwszych odcinków.', 'Add a show to podcasts.txt on the server — it will appear here once its first episodes are downloaded.'));
      return;
    }
    const grid = el('div', '', box, 'pf-grid');
    const subs = new Map();
    shows.forEach((show) => {
      const a = el('a', '', grid, 'pf-card');
      a.href = '#/audycja/' + encodeURIComponent(String(show.id));
      const art = el('span', '', a, 'pf-card-art');
      art.setAttribute('data-pf-kind', 'podcast');
      const url = coverUrl(show.coverArt, 300);
      if (url) { const i = document.createElement('img'); i.src = url; i.alt = ''; i.loading = 'lazy'; i.decoding = 'async'; i.addEventListener('error', () => i.remove()); art.appendChild(i); }
      const badge = el('span', '', art, 'pf-hub-badge');
      badge.hidden = true; badge.setAttribute('data-badge', String(show.id));
      el('span', show.name, a, 'pf-card-title');
      const sub = el('span', core.countLabel(show.songCount || 0), a, 'pf-card-sub');
      subs.set(String(show.id), { badge, sub, total: show.songCount || 0 });
    });
    loadData().then((data) => {
      if (!box.isConnected) return;
      const card = digestCard(data);
      digestHost.appendChild(card);
      subs.forEach((ref, id) => {
        const eps = data.byShow.get(id) || [];
        const unplayed = core.unplayedCount(eps, data.state);
        const fresh = core.newCount(eps, data.state, nowMs(), 7);
        const label = core.badgeLabel(unplayed);
        ref.badge.textContent = label; ref.badge.hidden = !label;
        ref.badge.setAttribute('aria-label', unplayed + tr(' nieodsłuchanych', ' unplayed'));
        ref.sub.textContent = core.showSubtitle(eps.length || ref.total, fresh);
      });
    }).catch(() => { /* bez danych zostaje siatka z liczbą odcinków */ });
  }

  // ── Audycja (#/audycja/<id>) ──────────────────────────────────────────────────────────────────────────────────────────────
  const known = { chapters: {}, transcript: {} };
  const showUi = { id: '', selected: '', visible: 40 };
  const showIdOf = (hash) => { const m2 = /#\/audycja\/([^/?#]+)/.exec(String(hash || '')); return m2 ? decodeURIComponent(m2[1]) : ''; };

  async function loadShow(hash) {
    const id = showIdOf(hash);
    if (!id) throw new Error(tr('Nie znaleziono audycji.', 'Show not found.'));
    const data = await loadData(true);
    const songs = data.byShow.get(id) || [];
    const pd = podData();
    const show = (pd && pd.shows().find((s) => String(s.id) === id)) || (songs[0] ? { id, name: songs[0].album || songs[0].artist || tr('Audycja', 'Show'), coverArt: songs[0].coverArt || 'al-' + id } : null);
    if (!show) throw new Error(tr('Nie znaleziono audycji.', 'Show not found.'));
    const sig = [id, songs.length, core.unplayedCount(songs, data.state), songs.slice(0, 5).map((s) => s.id + ':' + Math.round(core.episodeState(s, data.state).progress * 20)).join(',')].join('|');
    return { show, songs, data, sig };
  }

  const prefsOf = (id) => core.normalizeShowPrefs(read(core.showPrefsKey(id)));
  const savePrefs = (id, prefs) => write(core.showPrefsKey(id), JSON.stringify(prefs));

  function renderShow(box, d) {
    const { show, songs, data } = d;
    const id = String(show.id);
    if (showUi.id !== id) { showUi.id = id; showUi.selected = ''; showUi.visible = lite() ? 20 : 40; }
    const prefs = prefsOf(id);
    box.replaceChildren();
    box._show = { id, show, songs, data, prefs };
    const wide = core.isWide(window.innerWidth || 0) && !lite();
    const head = el('header', '', box, 'pf-hub-show-head');
    const back = el('a', tr('‹ Podcasty', '‹ Podcasts'), head, 'pf-hub-back'); back.href = '#/podcasty';
    const top = el('div', '', head, 'pf-hub-show-top');
    top.appendChild(img(show.coverArt, 300, 'pf-hub-show-art'));
    const info = el('div', '', top, 'pf-hub-show-info');
    el('h1', show.name, info, 'pf-hello pf-hub-show-title');
    const unplayed = core.unplayedCount(songs, data.state);
    el('span', core.countLabel(songs.length) + (unplayed ? ' · ' + unplayed + tr(' nieodsłuchanych', ' unplayed') : tr(' · wszystko odsłuchane', ' · all played')), info, 'pf-page-meta');
    const actions = el('div', '', info, 'pf-hub-show-actions');
    const target = core.playTarget(songs, data.state);
    if (target) {
      const st = core.episodeState(target, data.state);
      const play = btn(st.started ? tr('▶ Wznów', '▶ Resume') : tr('▶ Odtwórz', '▶ Play'), actions, 'pf-hub-btn pf-hub-btn-main', { 'data-hub-act': 'play', 'data-ep': String(target.id) });
      play.title = target.title || '';
    }
    const nd = el('a', tr('Pokaż w Navidrome', 'Show in Navidrome'), actions, 'pf-hub-btn'); nd.href = '#/album/' + encodeURIComponent(id) + '/show';

    // filtry i sortowanie
    const filters = el('div', '', box, 'pf-hub-filters');
    filters.setAttribute('role', 'group'); filters.setAttribute('aria-label', tr('Filtr odcinków', 'Filter episodes'));
    core.FILTERS.forEach((f) => {
      const subset = core.filterEpisodes(songs, f, data.state, known);
      const label = core.FILTER_LABELS[f] + ((f === 'all' || f === 'unplayed' || subset.length) ? ' (' + subset.length + ')' : '');
      const chip = btn(label, filters, 'pf-hub-chip pf-hub-chip-btn', { 'data-hub-act': 'filter', 'data-filter': f, 'aria-pressed': String(prefs.filter === f) });
      if (prefs.filter === f) chip.classList.add('pf-hub-chip-on');
    });
    const sortSel = el('select', '', filters, 'pf-hub-sort');
    sortSel.setAttribute('aria-label', tr('Sortowanie', 'Sort order'));
    [['new', tr('Najnowsze', 'Newest')], ['old', tr('Najstarsze', 'Oldest')]].forEach(([v, l]) => { const o = el('option', l, sortSel); o.value = v; });
    sortSel.value = prefs.order;
    sortSel.addEventListener('change', () => { savePrefs(id, Object.assign({}, prefsOf(id), { order: sortSel.value })); renderShow(box, { show, songs, data }); });

    const grid = el('div', '', box, 'pf-hub-show-grid' + (wide ? ' pf-hub-show-wide' : ''));
    const listHost = el('div', '', grid, 'pf-hub-show-list');
    const detailHost = el('div', '', grid, 'pf-hub-show-detail');
    detailHost.hidden = !wide;
    box._show.detailHost = detailHost; box._show.wide = wide;

    const probeKind = prefs.filter === 'chapters' ? 'chapters' : prefs.filter === 'transcript' ? 'transcript' : '';
    const rows = core.sortEpisodes(core.filterEpisodes(songs, prefs.filter, data.state, known), prefs.order);
    if (!rows.length) {
      const msg = probeKind ? tr('Sprawdzam odcinki… Jeśli nic się nie pojawia, serwer nie ma jeszcze ' + (probeKind === 'chapters' ? 'rozdziałów' : 'transkrypcji') + ' dla najnowszych odcinków.',
        'Checking episodes… If nothing appears, the server has no ' + (probeKind === 'chapters' ? 'chapters' : 'transcripts') + ' for the latest episodes yet.') :
        prefs.filter === 'unplayed' ? tr('Wszystko odsłuchane.', 'All played.') : tr('Brak odcinków.', 'No episodes.');
      const empty = el('div', '', listHost, 'pf-hub-empty');
      el('p', msg, empty);
      if (prefs.filter !== 'all') btn(tr('Wyczyść filtry', 'Clear filters'), empty, 'pf-hub-btn', { 'data-hub-act': 'filter', 'data-filter': 'all' });
    }
    rows.slice(0, showUi.visible).forEach((s) => listHost.appendChild(episodeRow(s, data, { detail: true, selected: String(s.id) === showUi.selected })));
    if (rows.length > showUi.visible) btn(tr('Pokaż kolejne ' + Math.min(40, rows.length - showUi.visible), 'Show ' + Math.min(40, rows.length - showUi.visible) + ' more'), listHost, 'pf-hub-btn pf-hub-more-btn', { 'data-hub-act': 'more' });
    if (probeKind) probeKnown(box, d, probeKind);
    if (wide && showUi.selected) {
      const song = songById(data, showUi.selected);
      if (song) renderDetail(detailHost, song, data);
    } else if (wide) {
      el('p', tr('Wybierz odcinek, żeby zobaczyć opis, spis treści i podgląd transkrypcji.', 'Choose an episode to see its description, chapters and a transcript preview.'), detailHost, 'pf-hub-note');
    }
    attachShow(box);
  }

  /** Sprawdza w partiach, które najnowsze odcinki mają rozdziały/transkrypcję (serwer nie podaje listy), i odświeża stronę po każdej partii. */
  async function probeKnown(box, d, kind) {
    const ids = core.probeCandidates(d.songs, known, kind, 25);
    if (!ids.length || box._probing) return;
    box._probing = true;
    try {
      for (let i = 0; i < ids.length && box.isConnected; i += 4) {
        await Promise.all(ids.slice(i, i + 4).map((id) => probeOne(kind, id)));
        if (box.isConnected && box._show && box._show.id === String(d.show.id) && prefsOf(String(d.show.id)).filter === kind) renderShow(box, d);
      }
    } finally { box._probing = false; }
  }
  async function probeOne(kind, id) {
    const controller = typeof AbortController === 'function' ? new AbortController() : null;
    const timer = setTimeout(() => { if (controller) controller.abort(); }, 8000);
    try {
      const url = kind === 'chapters' ? '/piterfy-api/podcast/' + encodeURIComponent(id) + '/chapters' : '/piterfy-api/transcript/' + encodeURIComponent(id);
      const response = await fetch(url, { cache: 'no-store', signal: controller ? controller.signal : undefined, headers: { 'X-ND-Authorization': 'Bearer ' + token() } });
      if (kind === 'chapters') {
        const body = response.ok ? await response.json().catch(() => null) : null;
        known.chapters[id] = !!(body && Array.isArray(body.chapters) && body.chapters.length);
      } else {
        if (response.status === 202) return;                          // jeszcze się liczy: sprawdzimy przy następnym otwarciu
        known.transcript[id] = response.ok;
        if (controller && response.ok) controller.abort();            // sam fakt istnienia wystarczy, nie pobieramy całej transkrypcji
      }
    } catch (_) { if (!(id in known[kind])) known[kind][id] = false; } finally { clearTimeout(timer); }
  }

  function attachShow(box) {
    if (box._hubShow) return;
    box._hubShow = true;
    box.addEventListener('click', (event) => {
      const target = event.target && event.target.closest ? event.target : null;
      if (!target) return;
      const s = box._show;
      if (!s) return;
      if (rowAction(target, event)) return;
      const act = target.closest('[data-hub-act]');
      if (!act) return;
      const kind = act.getAttribute('data-hub-act');
      if (kind === 'filter') {
        savePrefs(s.id, Object.assign({}, prefsOf(s.id), { filter: act.getAttribute('data-filter') }));
        showUi.visible = lite() ? 20 : 40;
        renderShow(box, { show: s.show, songs: s.songs, data: s.data });
      } else if (kind === 'more') {
        showUi.visible += 40;
        renderShow(box, { show: s.show, songs: s.songs, data: s.data });
      } else if (kind === 'detail') {
        const song = songById(s.data, act.getAttribute('data-ep'));
        if (!song) return;
        showUi.selected = String(song.id);
        box.querySelectorAll('.pf-hub-ep-selected').forEach((n) => n.classList.remove('pf-hub-ep-selected'));
        const row = act.closest('.pf-hub-ep');
        if (row) row.classList.add('pf-hub-ep-selected');
        if (s.wide && s.detailHost) renderDetail(s.detailHost, song, s.data);
        else openDetailDialog(song, s.data);
      }
    });
  }

  // ── szczegóły odcinka ──────────────────────────────────────────────────────────────────────────────────────────────────────
  let detailDialog = null;
  function openDetailDialog(song, data) {
    if (detailDialog) detailDialog.remove();
    const dialog = el('dialog', '', document.body, 'pf-library-dialog pf-hub-dialog pf-hub-detail-dialog');
    detailDialog = dialog;
    dialog.setAttribute('aria-label', song.title || tr('Odcinek', 'Episode'));
    const host = el('div', '', dialog, 'pf-hub-detail');
    renderDetail(host, song, data);
    btn(tr('Zamknij', 'Close'), dialog, 'pf-hub-btn pf-hub-close', { 'data-hub-act': 'close' }).addEventListener('click', () => dialog.close());
    dialog.addEventListener('close', () => { dialog.remove(); if (detailDialog === dialog) detailDialog = null; });
    try { dialog.showModal(); } catch (_) { dialog.setAttribute('open', ''); }
  }

  async function markPlayed(song, played, host) {
    const st0 = core.episodeState(song, cache.data && cache.data.state);
    const duration = (st0.duration || Number(song.duration) || 0) * 1000;
    const rec = cache.data && cache.data.state.episodes[String(song.id)];
    try {
      const response = await fetch('/piterfy-api/connect/library', {
        method: 'POST', cache: 'no-store', headers: { 'Content-Type': 'application/json', 'X-ND-Authorization': 'Bearer ' + token() },
        body: JSON.stringify({ action: 'progress', id: String(song.id), position: played ? duration : 0, duration, revision: (rec && rec.revision) || 0 }), signal: AbortSignal.timeout(12000),
      });
      if (!response.ok) throw new Error('library ' + response.status);
      const data = await loadData(true);
      const now = core.episodeState(song, data.state);
      if (now.played !== played) { toast(played ? tr('Serwer nie oznaczył odcinka jako odsłuchanego.', 'The server did not mark the episode as played.') : tr('Serwer nie cofnął oznaczenia odcinka.', 'The server did not mark the episode as unplayed.')); return; }
      toast(played ? tr('Oznaczono jako odsłuchany.', 'Marked as played.') : tr('Oznaczono jako nieodsłuchany.', 'Marked as unplayed.'));
      if (host && host.isConnected) renderDetail(host, song, data);
    } catch (e) { toast(failText(e, tr('Nie udało się zapisać stanu odcinka', 'Could not save the episode status'))); }
  }

  function renderDetail(host, song, data) {
    host.replaceChildren();
    const st = core.episodeState(song, data.state);
    const box = el('article', '', host, 'pf-hub-detail-card');
    el('h3', song.title || tr('Odcinek', 'Episode'), box, 'pf-hub-detail-title');
    el('p', [song.artist || song.album, core.dayLabel(core.createdMs(song), nowMs()), core.durationLabel(st.duration || song.duration), core.remainingLabel(st)].filter(Boolean).join(' · '), box, 'pf-hub-note');
    if (st.started) box.appendChild(bar(st.progress));
    const actions = el('div', '', box, 'pf-hub-show-actions');
    btn(st.started ? tr('▶ Wznów', '▶ Resume') : tr('▶ Odtwórz', '▶ Play'), actions, 'pf-hub-btn pf-hub-btn-main', { 'data-detail': 'play' }).addEventListener('click', () => playEpisode(song, data));
    if (!lite()) btn(tr('＋ Do posłuchania', '＋ Listen later'), actions, 'pf-hub-btn', { 'data-detail': 'queue' }).addEventListener('click', () => queueEpisode(song));
    btn(st.played ? tr('Oznacz jako nieodsłuchany', 'Mark as unplayed') : tr('Oznacz jako odsłuchany', 'Mark as played'), actions, 'pf-hub-btn', { 'data-detail': 'mark' }).addEventListener('click', () => markPlayed(song, !st.played, host));
    // opis: tylko tekst i linki (descriptionParts), bez HTML
    const paragraphs = core.descriptionParts(song.comment || song.description || '');
    if (paragraphs.length) {
      const desc = el('section', '', box, 'pf-hub-desc');
      el('h4', tr('Opis', 'Description'), desc);
      const shown = paragraphs.slice(0, 6);
      const draw = (list) => list.forEach((parts) => {
        const p = el('p', '', desc);
        parts.forEach((part) => {
          if (part.t === 'link') {
            const href = core.safeHref(part.href);
            if (!href) { p.appendChild(document.createTextNode(part.v)); return; }
            const a = el('a', part.v, p); a.href = href; a.target = '_blank'; a.rel = 'noopener noreferrer';
          } else p.appendChild(document.createTextNode(part.v));
        });
      });
      draw(shown);
      if (paragraphs.length > shown.length) {
        const more = btn(tr('Więcej', 'More'), desc, 'pf-hub-btn pf-hub-btn-text', { 'data-detail': 'desc-more' });
        more.addEventListener('click', () => { more.remove(); draw(paragraphs.slice(shown.length)); });
      }
    }
    const chaptersBox = el('section', '', box, 'pf-hub-chapters'); chaptersBox.hidden = true;
    const transcriptBox = el('section', '', box, 'pf-hub-transcript'); transcriptBox.hidden = true;
    loadChapters(song, chaptersBox, st.duration);
    loadTranscriptPreview(song, transcriptBox, data);
  }

  async function getJson(url) {
    const response = await fetch(url, { cache: 'no-store', signal: AbortSignal.timeout(12000), headers: { 'X-ND-Authorization': 'Bearer ' + token() } });
    if (!response.ok) { const err = new Error('http'); err.status = response.status; throw err; }
    return response.json();
  }
  async function loadChapters(song, boxNode, duration) {
    try {
      const ux = window.PiterfyPodcastUxCore;
      const body = await getJson('/piterfy-api/podcast/' + encodeURIComponent(String(song.id)) + '/chapters');
      const list = ux && ux.normalizeChapters ? ux.normalizeChapters(body, duration || null) : [];
      known.chapters[String(song.id)] = list.length > 0;
      if (!list.length || !boxNode.isConnected) return;
      boxNode.hidden = false;
      el('h4', tr('Spis treści', 'Chapters'), boxNode);
      const ul = el('ul', '', boxNode, 'pf-hub-chlist');
      list.forEach((c) => {
        const li = el('li', '', ul);
        const b = btn('', li, 'pf-hub-chapter', { 'data-start': String(c.start) });
        el('span', ux.clock ? ux.clock(c.start) : String(Math.round(c.start)), b, 'pf-hub-chapter-time');
        el('span', c.title || tr('Rozdział', 'Chapter'), b, 'pf-hub-chapter-title');
        if (c.auto) el('span', tr('automatyczny', 'automatic'), b, 'pf-hub-chapter-auto');
        b.addEventListener('click', () => safely(playSongs([String(song.id)], 0, c.start), tr('Nie udało się przewinąć do rozdziału', 'Could not skip to the chapter')));
      });
    } catch (_) { /* bez rozdziałów nie ma spisu treści */ }
  }
  async function loadTranscriptPreview(song, boxNode, data) {
    try {
      const tc = window.PiterfyTranscriptCore;
      if (!tc || !tc.normalize) return;
      const response = await fetch('/piterfy-api/transcript/' + encodeURIComponent(String(song.id)), { cache: 'no-store', signal: AbortSignal.timeout(12000), headers: { 'X-ND-Authorization': 'Bearer ' + token() } });
      if (!response.ok) { if (response.status === 404) known.transcript[String(song.id)] = false; return; }
      const transcript = tc.normalize(await response.json().catch(() => null));
      known.transcript[String(song.id)] = !!(transcript && transcript.segments && transcript.segments.length);
      if (!transcript || !transcript.segments || !transcript.segments.length || !boxNode.isConnected) return;
      boxNode.hidden = false;
      el('h4', tr('Transkrypcja', 'Transcript'), boxNode);
      transcript.segments.slice(0, 6).forEach((seg) => {
        const p = el('p', '', boxNode, 'pf-hub-tr-line');
        if (seg.s != null && tc.clock) el('span', tc.clock(seg.s) + ' ', p, 'pf-hub-chapter-time');
        p.appendChild(document.createTextNode(seg.t));
      });
      btn(tr('Otwórz pełną', 'Open in full'), boxNode, 'pf-hub-btn', { 'data-detail': 'transcript' }).addEventListener('click', () => openFullTranscript(song, data));
    } catch (_) { /* bez transkrypcji nie ma podglądu */ }
  }
  /** Transkrypcja otwiera się dla odtwarzanego odcinka, więc włączamy odcinek i czekamy, aż stanie się bieżący. */
  async function openFullTranscript(song, data) {
    try {
      const transcript = window.PiterfyTranscript;
      if (!transcript || !transcript.open) throw new Error(tr('Transkrypcja nie jest jeszcze gotowa — spróbuj za chwilę.', 'The transcript is not ready yet — try again in a moment.'));
      const playing = () => { const p = window.PiterfyPlayback && window.PiterfyPlayback.current && window.PiterfyPlayback.current(); return p && String(p.id) === String(song.id); };
      if (!playing()) {
        await playEpisode(song, data);
        for (let i = 0; i < 30 && !playing(); i++) await new Promise((r) => setTimeout(r, 250));
      }
      transcript.open();
    } catch (e) { toast(failText(e, tr('Nie udało się otworzyć transkrypcji', 'Could not open the transcript'))); }
  }

  // ── hak strony startowej ───────────────────────────────────────────────────────────────────────────────────────────────────
  window.PiterfyHomeExtras = window.PiterfyHomeExtras || [];
  window.PiterfyHomeExtras.push((box) => paintHome(box));
  const home = document.querySelector && document.querySelector('.pf-home[data-pf-page="start"]');      // strona mogła się narysować przed załadowaniem skryptu
  if (home && home.querySelector('.pf-sec')) paintHome(home);
  // „Kontynuuj” zmienia się podczas słuchania (continue.js rysuje co kilka sekund): odśwież kartę wznowienia bez przebudowy reszty
  setInterval(() => { try { const box = document.querySelector('.pf-home[data-pf-page="start"]'); const wrap = box && Array.from(box.children).find((n) => n.classList && n.classList.contains('pf-hub')); if (wrap) refreshContinue(wrap); } catch (_) { /* odświeżanie nigdy nie psuje strony */ } }, 15000);

  window.PiterfyHub = { renderPodcasts, loadShow, renderShow, paintHome, digestCard, loadData, core, state: () => ({ cached: !!cache.data, known }) };
})();
