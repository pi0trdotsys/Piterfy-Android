/* Piterfy — „Dlaczego to polecone?” w „Teraz gra”: krótki powód przy poleconym utworze i przyciski „Mniej takich” / „Więcej takich”.
 * Logika: why-core.js (testy: why-core.test.cjs). Powód pochodzi z dwóch miejsc:
 *   • PiterfySmart.reason(id) — rekomendacje inteligentnego odtwarzania (piterfy.js zapamiętuje, od którego wzoru utwór pochodzi);
 *   • GET /piterfy-api/why/{id} — odkrycia z serwera (discover): 200 {reason, source, tags, actions…}, 404/błąd = bez powodu.
 *
 *   Więcej takich → gwiazdka (Subsonic star) + zapis reakcji w „Odkrywaj” (PiterfyLibrary.feedback), z „Cofnij”.
 *   Mniej takich  → odkrycie zarządzane przez serwer dostaje ocenę 1★ (serwer wyrzuca utwór i rzadziej poleca wykonawcę);
 *                   każdy inny utwór dostaje tylko lokalny, odwracalny sygnał (wykonawca ×0,15 przez 14 dni, utwór ukryty na 30 dni).
 *                   Potem odtwarzacz przechodzi do następnego utworu.
 * Chip pojawia się w trzech miejscach (o ile istnieją): pełny odtwarzacz na telefonie (nad paskiem postępu), panel na komputerze
 * (pod wykonawcą) i duży odtwarzacz trybu Lite (zwykły tekst i duże przyciski). Wszystko jest ciche przy błędach. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyWhy) return;
  const core = window.PiterfyWhyCore;
  if (!core) return;
  const root = document.documentElement;
  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const failText = (e, what, own) => (window.PiterfyStatus ? window.PiterfyStatus.failLine(e, what, own) : ((own !== false && e && e.message) || what + tr('. Spróbuj ponownie.', '. Try again.')));
  const audio = () => document.querySelector('audio.music-player-audio, .react-jinke-music-player-main audio');
  const store = () => { try { return window.PiterfyLibrary && window.PiterfyLibrary.store && window.PiterfyLibrary.store(); } catch (_) { return null; } };
  const currentSong = () => { try { const s = store(); const p = s && s.getState().player; return (p && p.current && p.current.song) || null; } catch (_) { return null; } };
  const feel = () => window.PiterfyFeel;
  const smart = () => window.PiterfySmart;
  const isPodcast = (song) => !!(song && window.PiterfyMediaKinds && window.PiterfyMediaKinds.isPodcast(song));

  function trackId() {
    const el = audio(), src = el && el.getAttribute('src');
    if (!src) return '';
    try { const url = new URL(src, location.href); return url.searchParams.get('id') || url.searchParams.get('mediaId') || ''; } catch (_) { return ''; }
  }

  // ── serwer: GET /piterfy-api/why/{id} ───────────────────────────────────────
  const cache = new Map();     // id → { state:'ready', … } | { state:'none', until }
  const inflight = new Set();
  function fetchWhy(id) {
    const known = cache.get(id);
    if ((known && (known.state === 'ready' || known.until > Date.now())) || inflight.has(id)) return;
    inflight.add(id);
    let failed = false;
    fetch('/piterfy-api/why/' + encodeURIComponent(id), {
      headers: { 'X-ND-Authorization': 'Bearer ' + read('token') }, cache: 'no-store', signal: AbortSignal.timeout(8000),
    })
      .then((response) => response.json().catch(() => null).then((body) => core.classify(response.status, body)))
      .catch(() => { failed = true; return { state: 'none' }; })
      .then((entry) => {
        inflight.delete(id);
        cache.set(id, entry.state === 'ready' ? entry : { state: 'none', until: Date.now() + (failed ? 30000 : 10 * 60000) });
        while (cache.size > 60) cache.delete(cache.keys().next().value);
        schedule();
      });
  }

  // ── Subsonic (gwiazdka, ocena) ─────────────────────────────────────────────
  function subsonic(command, extra) {
    const params = new URLSearchParams(Object.assign({
      u: read('username'), t: read('subsonic-token'), s: read('subsonic-salt'), v: '1.16.1', c: 'PiterfyWhy', f: 'json',
    }, extra));
    return fetch('/rest/' + command + '?' + params, { cache: 'no-store', signal: AbortSignal.timeout(10000) })
      .then((response) => response.json())
      .then((json) => { const res = json['subsonic-response']; if (!res || res.status !== 'ok') throw Object.assign(new Error('subsonic'), { subsonic: res && res.error }); return res; });
  }

  // ── komunikat „Cofnij”: toast z feel.js, a w Lite (bez feel.js) prosty zamiennik ──
  let plainToast = null, plainTimer = 0;
  function notify(options) {
    const f = feel();
    if (f && typeof f.toast === 'function') return f.toast(options);
    if (plainToast) { plainToast.remove(); clearTimeout(plainTimer); }
    const node = document.createElement('div');
    node.className = 'pf-why-toast';
    node.setAttribute('role', 'status');
    const label = document.createElement('span');
    label.textContent = options.text || '';
    node.append(label);
    const dismiss = () => { clearTimeout(plainTimer); node.remove(); if (plainToast === node) plainToast = null; };
    if (options.action) {
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = options.action;
      button.addEventListener('click', () => { dismiss(); try { options.onAction && options.onAction(); } catch (_) { /* akcja nie psuje strony */ } });
      node.append(button);
    }
    document.body.append(node);
    plainToast = node;
    plainTimer = setTimeout(dismiss, options.ms || 7000);
    return { dismiss };
  }
  const buzz = (kind) => { const f = feel(); try { if (f && typeof f[kind] === 'function') f[kind](); } catch (_) { /* bez haptyki */ } };

  // ── akcje ────────────────────────────────────────────────────────────────────
  const state = { busy: false, doneId: '', doneText: '' };
  const nativeControl = (selector) => document.querySelector('.react-jinke-music-player-main ' + selector + ', .react-jinke-music-player-mobile ' + selector);
  const songInfo = (id, song) => ({ id, artist: (song && song.artist) || '', genre: (song && song.genre) || '', title: (song && song.title) || '' });
  const library = () => window.PiterfyLibrary;

  function entryFor(id) {
    const server = cache.get(id);
    if (server && server.state === 'ready') return server;
    const text = smart() && smart().reason(id);
    return text ? { state: 'ready', reason: text, source: 'smart', less: 'local', tags: [] } : null;
  }

  function finish(id, text) { state.doneId = id; state.doneText = text; state.busy = false; schedule(); }

  async function more() {
    const id = trackId(), song = currentSong();
    if (!id || state.busy) return;
    state.busy = true;
    try {
      await subsonic('star', { id });
      try { const lib = library(); lib && lib.feedback && lib.feedback(songInfo(id, song), 1).catch(() => {}); } catch (_) { /* zapis reakcji jest dodatkiem */ }
      buzz('success');
      finish(id, tr('Dodano do ulubionych — będzie więcej takich.', 'Added to Liked songs — more like this to come.'));
      notify({ text: tr('Dodano do ulubionych — będzie więcej takich.', 'Added to Liked songs — more like this to come.'), action: tr('Cofnij', 'Undo'), onAction: () => { subsonic('unstar', { id }).catch(() => {}); state.doneId = ''; schedule(); } });
    } catch (e) {
      state.busy = false;
      notify({ text: failText(e, tr('Nie udało się zapisać', 'Could not save this'), false), ms: 4000 });
    }
  }

  async function less() {
    const id = trackId(), song = currentSong();
    if (!id || state.busy) return;
    const entry = entryFor(id);
    state.busy = true;
    let undo = null, text = '';
    try {
      if (core.lessPlan(entry) === 'rate1') {
        await subsonic('setRating', { id, rating: 1 });
        undo = () => subsonic('setRating', { id, rating: 0 }).catch(() => {});
        text = tr('Oznaczono 1★ — serwer usunie ten utwór i rzadziej poleci wykonawcę.', 'Rated 1★ — the server will remove this song and recommend the artist less often.');
      } else {
        const revert = smart() && smart().dislike(id, song && song.artist);
        if (!revert) throw new Error('dislike');
        try { const lib = library(); lib && lib.feedback && lib.feedback(songInfo(id, song), -1, 'track').catch(() => {}); } catch (_) { /* jw. */ }
        undo = revert;
        text = tr('Rzadziej takie: ten utwór i wykonawca znikną z propozycji.', 'Less like this: this song and artist will disappear from your suggestions.');
      }
    } catch (e) {
      state.busy = false;
      notify({ text: failText(e, tr('Nie udało się zapisać', 'Could not save this'), false), ms: 4000 });
      return;
    }
    buzz('warn');
    finish(id, text);
    notify({ text, action: tr('Cofnij', 'Undo'), onAction: () => { try { undo(); } catch (_) { /* brak cofnięcia */ } state.doneId = ''; schedule(); } });
    setTimeout(() => { const next = nativeControl('.next-audio'); if (next) next.click(); }, 180);   // „Mniej takich” przechodzi do następnego utworu
  }

  document.addEventListener('click', (event) => {
    const button = event.target && event.target.closest ? event.target.closest('.pf-why-btn') : null;
    if (!button) return;
    event.preventDefault();
    event.stopPropagation();
    if (button.getAttribute('data-act') === 'more') more(); else less();
  }, true);

  // ── widok ────────────────────────────────────────────────────────────────────
  // Miejsca, gdzie chip może stać; każde istnieje tylko wtedy, gdy dany odtwarzacz jest na stronie.
  const HOSTS = [
    { key: 'lite', find: () => document.querySelector('.pf-lite-sheet .pf-lite-info'), place: (host, node) => host.after(node) },
    { key: 'mobile', find: () => document.querySelector('.react-jinke-music-player-mobile .react-jinke-music-player-mobile-progress'), place: (host, node) => host.before(node) },
    { key: 'desktop', find: () => document.querySelector('.react-jinke-music-player-main .songArtist'), place: (host, node) => host.after(node) },
  ];

  function build(key) {
    const node = document.createElement('div');
    node.className = 'pf-why';
    node.setAttribute('data-host', key);
    node.setAttribute('role', 'group');
    node.setAttribute('aria-label', tr('Dlaczego to polecone', 'Why was this recommended'));
    const text = document.createElement('span');
    text.className = 'pf-why-text';
    const actions = document.createElement('span');
    actions.className = 'pf-why-actions';
    for (const [act, label] of [['less', tr('Mniej takich', 'Less like this')], ['more', tr('Więcej takich', 'More like this')]]) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'pf-why-btn';
      button.setAttribute('data-act', act);
      button.textContent = label;
      actions.append(button);
    }
    node.append(text, actions);
    return node;
  }

  function clear() { document.querySelectorAll('.pf-why').forEach((node) => node.remove()); }

  function render() {
    scheduled = 0;
    try {
      const id = trackId(), song = currentSong();
      if (!id || isPodcast(song)) { clear(); return; }
      const local = smart() && smart().reason(id);
      if (!local) fetchWhy(id);
      const entry = entryFor(id);
      if (!entry) { clear(); return; }
      const done = state.doneId === id ? state.doneText : '';
      const sig = id + '|' + core.chipText(entry) + '|' + done + '|' + (state.busy ? 1 : 0);
      for (const host of HOSTS) {
        const anchor = host.find();
        let node = document.querySelector('.pf-why[data-host="' + host.key + '"]');
        if (!anchor) { if (node) node.remove(); continue; }
        if (!node) node = build(host.key);
        const placed = host.key === 'mobile' ? node.nextElementSibling === anchor : node.previousElementSibling === anchor;
        if (!placed || !node.isConnected) host.place(anchor, node);
        if (node.getAttribute('data-sig') !== sig) {
          node.setAttribute('data-sig', sig);
          node.querySelector('.pf-why-text').textContent = (done ? '✓ ' + done : '✦ ' + core.chipText(entry));
          node.toggleAttribute('data-done', !!done);
          node.querySelectorAll('.pf-why-btn').forEach((button) => { button.disabled = state.busy; });
        }
      }
    } catch (_) { /* chip nigdy nie psuje strony */ }
  }

  let scheduled = 0;
  function schedule() { if (!scheduled) scheduled = setTimeout(render, 60); }

  document.addEventListener('loadedmetadata', schedule, true);   // nowy utwór: pokaż powód od razu, bez czekania na zegar
  document.addEventListener('emptied', schedule, true);
  setInterval(schedule, 1500);
  window.PiterfyWhy = { refresh: render, core, notify, entry:() => { const id = trackId(); return id ? entryFor(id) : null; } };
  schedule();
})();
