/* Piterfy — „Nowości” (strona): dzwonek ze znacznikiem nieprzeczytanych, okno z listą (odcinki, albumy, odkrycia), wyciszanie audycji i wykonawców
 * oraz przełączniki grup. Bez web push i bez service workera: zwykłe odpytywanie, tylko gdy karta jest widoczna.
 * Logika bez DOM: notify-core.js (testy: notify-core.test.cjs, notify.test.cjs). Serwer (osobny fork):
 *   GET  /piterfy-api/notify/feed?since=<epoch s>&limit=<=50 → {now, items:[{id, group, title, text, at, target:{type, id, show?, artist?}}]}
 *   GET  /piterfy-api/notify/settings → {groups:{episode, album, discovery}, muted:{shows, artists}}
 *   POST /piterfy-api/notify/settings  {groups:{album:false}} albo {mute:{type:"show"|"artist", name, on}}
 *
 *  • Dzwonek (przycisk „Nowości” w pasku u góry, tuż przed menu użytkownika; `ensureBell` woła też pętla piterfy.js) pokazuje liczbę
 *    nieprzeczytanych (znacznik „9+” powyżej dziewięciu). Odpytywanie co 5 minut (w Lite co 10) i przy powrocie na kartę, gdy ostatnie
 *    zapytanie było dawniej niż minutę temu; gdy karta jest ukryta, nic nie leci. Zakładka „since”, lista i przeczytane są w localStorage
 *    osobno dla każdego konta (try/catch: bez zapisu działa do odświeżenia strony).
 *  • Okno: pozycje w grupach z ikonami, czas względny, kropka nieprzeczytanych; kliknięcie oznacza jako przeczytane i prowadzi do celu (album i
 *    playlista: trasa Navidrome; odcinek: odtwarzanie i strona „Podcasty”). „Oznacz wszystkie jako przeczytane”, „Wycisz tę audycję/wykonawcę”
 *    (z „Cofnij”), a w „Ustawieniach” przełączniki trzech grup i lista wyciszonych z odwołaniem (zmiany od razu, serwer jest źródłem prawdy).
 *  • Błędy po polsku przez PiterfyStatus (belka „brak połączenia” już istnieje i nie jest tu dublowana); starszy serwer (404) = „niedostępne”.
 * Tryb Lite (html[data-pf-lite]): duże przyciski, bez animacji, rzadsze odpytywanie. Bez składni i API nowszych niż Safari 15. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyNotify) return;
  const core = window.PiterfyNotifyCore;
  if (!core) return;
  const root = document.documentElement;
  const lite = root.hasAttribute('data-pf-lite');
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];

  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (_) { /* bez zapisu działa do odświeżenia */ } };
  const token = () => read('token');
  const login = () => read('username');
  const nowSec = () => Math.floor(Date.now() / 1000);
  const timeoutSignal = (ms) => { const c = new AbortController(); setTimeout(() => c.abort(), ms); return c.signal; };   // AbortSignal.timeout dopiero od Safari 16
  const failText = (e, what) => (window.PiterfyStatus ? window.PiterfyStatus.failLine(e, what, false) : what + tr('. Spróbuj ponownie.', '. Try again.'));
  const el = (tag, text, parent, cls) => {
    const node = document.createElement(tag);
    if (text) node.textContent = text;
    if (cls) node.className = cls;
    if (parent) parent.appendChild(node);
    return node;
  };
  const button = (label, parent, click, cls) => { const b = el('button', label, parent, cls); b.type = 'button'; b.addEventListener('click', click); return b; };
  const toast = (options) => {
    const s = window.PiterfyStatus;   // jedno wspólne miejsce komunikatów: status.js → PiterfyStatus.toast
    return s && typeof s.toast === 'function' ? s.toast(options) : null;
  };

  function ensureStyles() {
    if (document.getElementById('pf-nf-css')) return;
    const link = document.createElement('link');
    link.id = 'pf-nf-css'; link.rel = 'stylesheet'; link.href = '/piterfy-ui/notify.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(link);
  }

  // ── ikony (Safari 15: zwykłe SVG) ──
  const svg = (inner) => '<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">' + inner + '</svg>';
  const ICONS = {
    bell: svg('<path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9"/><path d="M13.7 21a2 2 0 0 1-3.4 0"/>'),
    episode: svg('<rect x="9" y="2" width="6" height="11" rx="3"/><path d="M5 10v1a7 7 0 0 0 14 0v-1M12 18v4"/>'),
    album: svg('<circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="2.5"/>'),
    discovery: svg('<path d="M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z"/><path d="M19 16l.8 2.2L22 19l-2.2.8L19 22l-.8-2.2L16 19l2.2-.8z"/>'),
    gear: svg('<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/>'),
  };
  const iconNode = (name, parent, cls) => { const s = el('span', '', parent, cls || 'pf-nf-ico'); s.innerHTML = ICONS[name] || ''; return s; };

  // ── stan (osobno dla każdego konta; przy zmianie loginu ładuje się od nowa) ──
  const state = { started: false, login: null, items: [], read: {}, since: 0, settings: null, settingsError: '', lastAtMs: 0, loading: null, error: '', waiting: false, timer: 0, view: 'list' };
  let bell = null, badge = null, dialog = null, listHost = null, headHost = null;

  function loadLocal() {
    const who = login();
    if (state.login === who) return;
    state.login = who;
    state.items = core.parseCache(read(core.cacheKey(who)));
    state.read = core.pruneRead(core.parseRead(read(core.readKey(who))), nowSec());
    state.since = core.sinceFor(read(core.sinceKey(who)), nowSec());
    state.settings = null; state.settingsError = ''; state.error = ''; state.lastAtMs = 0;
  }
  function persist() {
    write(core.cacheKey(state.login), core.serializeCache(state.items));
    write(core.readKey(state.login), JSON.stringify(state.read));
    write(core.sinceKey(state.login), String(state.since));
  }
  const settingsNow = () => state.settings || core.normalizeSettings(null);
  const unread = () => core.unreadItems(state.items, state.read, settingsNow());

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

  // ── dzwonek ──
  function paintBell() {
    const n = unread().length;
    if (badge) { badge.textContent = core.badgeText(n); badge.hidden = n === 0; }
    if (bell) {
      bell.setAttribute('aria-label', n ? tr('Nowości: ', "What's new: ") + n + tr(n === 1 ? ' nieprzeczytana' : ' nieprzeczytanych', ' unread') : tr('Nowości', "What's new"));
      bell.title = n ? tr('Nowości (', "What's new (") + n + ')' : tr('Nowości', "What's new");
    }
  }
  /** Dokłada dzwonek do paska u góry (tuż przed menu użytkownika); bezpieczne do wołania często: nic nie robi, gdy dzwonek już jest. */
  function ensureBell() {
    const toolbar = document.querySelector('header.MuiAppBar-root .MuiToolbar-root');
    if (!toolbar || !token()) return false;
    if (bell && bell.parentNode === toolbar) return true;
    ensureStyles();
    if (!bell) {
      bell = el('button', '', null, 'pf-nf-bell');
      bell.type = 'button';
      bell.innerHTML = ICONS.bell;
      badge = el('span', '', bell, 'pf-nf-badge'); badge.hidden = true;
      bell.addEventListener('click', () => open());
    }
    const userMenu = Array.from(toolbar.children).find((node) => node !== bell && node.querySelector && node.querySelector('button[aria-haspopup="true"]'));
    toolbar.insertBefore(bell, userMenu || null);
    loadLocal();
    paintBell();
    if (!state.started) { state.started = true; schedule(true); }      // pierwsze zapytanie dopiero po starcie strony; potem co 5 min (w Lite 10)
    return true;
  }

  // ── odpytywanie ──
  function refresh() {
    if (state.loading) return state.loading;
    if (!token()) return Promise.resolve(false);
    loadLocal();
    const since = state.since;
    state.lastAtMs = Date.now();
    state.loading = request(core.feedUrl(since, core.FEED_LIMIT)).then((body) => {
      const feed = core.normalizeFeed(body);
      state.items = core.mergeItems(state.items, feed.items, core.MAX_ITEMS);
      state.since = core.nextSince(since, feed, nowSec());
      state.error = '';
      persist();
      return true;
    }).catch((e) => {
      state.error = e && e.status === 404 ? tr('Serwer nie ma jeszcze Nowości (zaktualizuj serwer Piterfy).', "The server does not have What's new yet (update the Piterfy server).") : failText(e, tr('Nie udało się pobrać Nowości', "Could not load What's new"));
      return false;
    }).then((ok) => { state.loading = null; paintBell(); render(); return ok; });
    return state.loading;
  }
  function schedule(first) {
    clearTimeout(state.timer);
    state.timer = setTimeout(tick, first ? core.firstDelay(lite) : core.pollInterval(lite));
  }
  /** Zegar: gdy karta jest ukryta, nie pytamy; wznowimy po powrocie (visibilitychange). */
  function tick() {
    if (document.hidden) { state.waiting = true; return; }
    refresh().then(() => schedule(false));
  }
  function onVisibility() {
    if (document.hidden) return;
    if (state.waiting || core.shouldRefreshOnFocus(state.lastAtMs, Date.now())) {
      state.waiting = false;
      refresh().then(() => schedule(false));
    }
  }

  // ── okno ──
  function go(item) {
    markRead([item.id]);
    const route = core.routeFor(item.target);
    close();
    if (!route) return;
    if (route.play) {
      const lib = window.PiterfyLibrary;
      if (lib && typeof lib.play === 'function') {
        try { Promise.resolve(lib.play([{ id: route.play }], 0)).catch((e) => toast({ text: failText(e, tr('Nie udało się odtworzyć odcinka', 'Could not play the episode')), ms: 5000 })); }
        catch (e) { toast({ text: failText(e, tr('Nie udało się odtworzyć odcinka', 'Could not play the episode')), ms: 5000 }); }
      }
    }
    if (route.hash && location.hash !== route.hash) location.hash = route.hash;
  }
  function markRead(ids) {
    state.read = core.markRead(state.read, ids, nowSec());
    persist(); paintBell(); render();
  }
  function markAll() { markRead(core.visibleItems(state.items, settingsNow()).map((i) => i.id)); }

  function loadSettings(force) {
    if (state.settings && !force) return Promise.resolve(state.settings);
    return request(core.settingsUrl()).then((body) => {
      state.settings = core.normalizeSettings(body); state.settingsError = '';
    }).catch((e) => {
      state.settingsError = e && e.status === 404 ? tr('Serwer nie ma jeszcze ustawień Nowości.', "The server does not have What's new settings yet.") : failText(e, tr('Nie udało się wczytać ustawień', 'Could not load the settings'));
    }).then(() => { paintBell(); render(); return state.settings; });
  }
  /** Zmiana ustawień: od razu w oknie, potem na serwerze; przy błędzie wraca poprzedni stan. */
  function change(patch, doneText, undoPatch) {
    if (!patch) return;
    const before = state.settings || core.normalizeSettings(null);
    state.settings = core.applyPatch(before, patch);
    state.settingsError = '';
    paintBell(); render();
    postJson(core.settingsUrl(), patch).then((body) => {
      if (body && body.groups && body.muted) state.settings = core.normalizeSettings(body);
      paintBell(); render();
      if (doneText) toast({ text: doneText, action: undoPatch ? tr('Cofnij', 'Undo') : undefined, onAction: undoPatch ? () => change(undoPatch, '') : undefined, ms: 6000 });
    }).catch((e) => {
      state.settings = before; state.settingsError = failText(e, tr('Nie udało się zapisać ustawień', 'Could not save the settings'));
      paintBell(); render();
    });
  }
  function mute(item) {
    const info = core.muteInfo(item);
    if (!info) return;
    change(core.mutePatch(info.type, info.name, true), tr((info.type === 'show' ? 'Wyciszono audycję „' : 'Wyciszono wykonawcę „') + info.name + '”', (info.type === 'show' ? 'Show muted: “' : 'Artist muted: “') + info.name + '”'), core.mutePatch(info.type, info.name, false));
  }

  const GROUP_HELP = { episode: tr('Nowy odcinek ulubionej audycji', 'A new episode of a favourite show'), album: tr('Nowy album ulubionego wykonawcy', 'A new album by a favourite artist'), discovery: tr('Odkrycie gotowe', 'Discoveries are ready') };

  function renderItem(item, parent, now) {
    const li = el('li', '', parent, 'pf-nf-item' + (core.isRead(state.read, item.id) ? '' : ' pf-nf-new'));
    const main = button('', li, () => go(item), 'pf-nf-main');
    iconNode(item.group, main);
    const body = el('span', '', main, 'pf-nf-body');
    el('span', item.title, body, 'pf-nf-title');
    if (item.text) el('span', item.text, body, 'pf-nf-text');
    el('span', core.relativeTime(item.at, now), body, 'pf-nf-time');
    if (!core.isRead(state.read, item.id)) { const dot = el('span', '', main, 'pf-nf-dot'); dot.setAttribute('aria-label', tr('Nieprzeczytane', 'Unread')); }
    const info = core.muteInfo(item);
    if (info) {
      const label = info.type === 'show' ? tr('Wycisz tę audycję', 'Mute this show') : tr('Wycisz tego wykonawcę', 'Mute this artist');
      const m = button(label, li, () => mute(item), 'pf-nf-mute');
      m.setAttribute('aria-label', label + ': ' + info.name);
    }
  }

  function renderList(host) {
    const now = nowSec();
    const visible = core.visibleItems(state.items, settingsNow());
    if (state.error) { const err = el('p', state.error, host, 'pf-nf-error'); err.setAttribute('role', 'alert'); button(tr('Spróbuj ponownie', 'Try again'), host, () => refresh(), 'pf-nf-btn'); }
    if (!visible.length) {
      if (!state.error) el('p', state.loading ? tr('Sprawdzam nowości…', "Checking what's new…") : tr('Brak nowości. Gdy pojawi się nowy odcinek, album lub odkrycie, zobaczysz je tutaj.', 'Nothing new. New episodes, albums and discoveries will show up here.'), host, 'pf-nf-empty');
      return;
    }
    core.groupItems(visible).forEach((section) => {
      const block = el('section', '', host, 'pf-nf-section');
      const head = el('h3', '', block, 'pf-nf-group');
      iconNode(section.group, head);
      el('span', section.label, head);
      const list = el('ul', '', block, 'pf-nf-list');
      section.items.forEach((item) => renderItem(item, list, now));
    });
  }

  function renderSettings(host) {
    if (state.settingsError) { const err = el('p', state.settingsError, host, 'pf-nf-error'); err.setAttribute('role', 'alert'); }
    const s = state.settings;
    const groups = el('div', '', host, 'pf-nf-switches');
    core.GROUPS.forEach((g) => {
      const on = s ? s.groups[g] !== false : true;
      const row = el('label', '', groups, 'pf-nf-switch');
      const box = el('input', '', row); box.type = 'checkbox'; box.checked = on; box.disabled = !s;
      box.setAttribute('role', 'switch');
      box.addEventListener('change', () => change(core.togglePatch(g, box.checked)));
      const text = el('span', '', row, 'pf-nf-switch-text');
      el('span', core.LABELS[g], text, 'pf-nf-switch-title');
      el('span', GROUP_HELP[g], text, 'pf-nf-switch-help');
    });
    const muted = core.mutedEntries(s);
    el('h3', tr('Wyciszone', 'Muted'), host, 'pf-nf-group');
    if (!muted.length) { el('p', s ? tr('Nic nie jest wyciszone. Wyciszysz audycję albo wykonawcę przyciskiem przy powiadomieniu.', 'Nothing is muted. To mute a show or an artist, use the button next to a notification.') : '…', host, 'pf-nf-empty'); return; }
    const list = el('ul', '', host, 'pf-nf-list');
    muted.forEach((entry) => {
      const li = el('li', '', list, 'pf-nf-item');
      el('span', entry.label, li, 'pf-nf-muted-name');
      const b = button(tr('Odwołaj', 'Unmute'), li, () => change(core.mutePatch(entry.type, entry.name, false), ''), 'pf-nf-mute');
      b.setAttribute('aria-label', tr('Odwołaj wyciszenie: ', 'Unmute: ') + entry.name);
    });
  }

  function render() {
    if (!dialog || !dialog.open || !listHost) return;
    listHost.replaceChildren();
    if (state.view === 'settings') renderSettings(listHost); else renderList(listHost);
    paintHead();
  }
  function paintHead() {
    if (!headHost) return;
    headHost.replaceChildren();
    const n = unread().length;
    if (state.view === 'list') {
      const all = button(tr('Oznacz wszystkie jako przeczytane', 'Mark all as read'), headHost, markAll, 'pf-nf-btn'); all.disabled = n === 0;
    }
    const toggle = button(state.view === 'settings' ? tr('Wróć do listy', 'Back to the list') : tr('Ustawienia', 'Settings'), headHost, () => { state.view = state.view === 'settings' ? 'list' : 'settings'; if (state.view === 'settings') loadSettings(false); render(); }, 'pf-nf-btn');
    if (state.view !== 'settings') { const g = el('span', '', null, 'pf-nf-gear'); g.innerHTML = ICONS.gear; toggle.insertBefore(g, toggle.firstChild); }
  }

  function open() {
    if (!token()) return;
    loadLocal(); ensureStyles();
    state.view = 'list';
    if (!dialog) {
      dialog = el('dialog', '', document.body, 'pf-nf-dialog'); dialog.id = 'pf-nf-dialog'; dialog.setAttribute('aria-label', tr('Nowości', "What's new"));
      const header = el('header', '', dialog);
      const title = el('h2', '', header); iconNode('bell', title); el('span', tr('Nowości', "What's new"), title);
      button(tr('Zamknij', 'Close'), header, close, 'pf-nf-close');
      headHost = el('div', '', dialog, 'pf-nf-tools');
      listHost = el('div', '', dialog, 'pf-nf-content');
      dialog.addEventListener('click', (event) => { if (event.target === dialog) close(); });   // kliknięcie w tło
    }
    if (!dialog.open && typeof dialog.showModal === 'function') dialog.showModal();
    else if (!dialog.open) dialog.setAttribute('open', '');
    render();
    refresh();
  }
  function close() { if (dialog && dialog.open) dialog.close(); }

  window.PiterfyNotify = { open, close, refresh, ensureBell, unread: () => unread().length, state: () => state };

  // start: zegar, powrót na kartę, wylogowanie nie zostawia cudzych danych (klucze są per konto)
  document.addEventListener('visibilitychange', onVisibility);
  ensureBell();
  window.addEventListener('pf-status-up', () => { if (token() && !document.hidden) refresh(); });   // serwer wrócił: odśwież od razu
})();
