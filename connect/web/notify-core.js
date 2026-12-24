/* Piterfy — „Nowości” (dzwonek, lista, ustawienia grup i wyciszeń): czysta logika bez DOM i sieci, testy: notify-core.test.cjs.
 *
 * Serwer (osobny fork, kontrakt dosłownie):
 *   GET  /piterfy-api/notify/feed?since=<epoch s>&limit=<=50
 *        → {now, items:[{id, group: "episode"|"album"|"discovery", title, text, at, target:{type: "episode"|"album"|"playlist", id, show?, artist?}}]}
 *   GET  /piterfy-api/notify/settings → {groups:{episode, album, discovery}, muted:{shows:[…], artists:[…]}}
 *   POST /piterfy-api/notify/settings  częściowy kształt (np. {groups:{album:false}}) albo {mute:{type:"show"|"artist", name, on}}
 *
 * Tu: normalizacja odpowiedzi, okno „since” (zapamiętany czas serwera z zakładką, dedupe po id), lista przeczytanych z przycinaniem,
 * liczba nieprzeczytanych, czas względny po polsku, grupowanie, trasy celów, łatki ustawień i interwały odpytywania.
 * Bez lookbehind i bez API nowszych niż Safari 15 (iPad mini 4). */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyNotifyCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const GROUPS = ['episode', 'album', 'discovery'];
  const LABELS = { episode: tr('Nowe odcinki', 'New episodes'), album: tr('Nowe albumy', 'New albums'), discovery: tr('Odkrycia', 'Discoveries') };
  const SINGULAR = { episode: tr('odcinek', 'episode'), album: 'album', discovery: tr('odkrycie', 'discovery') };
  const TARGET_TYPES = ['episode', 'album', 'playlist'];
  const FEED_LIMIT = 50;                         // tyle najwyżej zwraca serwer w jednym zapytaniu
  const MAX_ITEMS = 100;                         // tyle pamiętamy lokalnie
  const MAX_TITLE = 160, MAX_TEXT = 400, MAX_ID = 200, MAX_NAME = 120, MAX_MUTED = 300;
  const POLL_MS = 5 * 60 * 1000;                 // odpytywanie, gdy karta jest widoczna
  const POLL_LITE_MS = 10 * 60 * 1000;           // tryb Lite: rzadziej (słabe urządzenie, mniej pracy w tle)
  const FOCUS_REFRESH_MS = 60 * 1000;            // powrót na kartę odświeża, jeśli ostatnie zapytanie było dawniej niż minutę temu
  const FIRST_DELAY_MS = 3000;                   // pierwsze zapytanie dopiero po starcie strony
  const FIRST_DELAY_LITE_MS = 12000;
  const INITIAL_WINDOW_S = 3 * 86400;            // przy pierwszym użyciu pokazujemy nowości z ostatnich 3 dni
  const OVERLAP_S = 120;                         // zakładka: kolejne zapytanie zaczyna się odrobinę wcześniej (dedupe po id)
  const READ_KEEP_S = 30 * 86400;                // zapis „przeczytane” starszy niż to znika
  const CACHE_BYTES = 120 * 1024;                // limit zapamiętanej listy w localStorage

  const clampText = (value, max) => String(value == null ? '' : value).replace(/\s+/g, ' ').trim().slice(0, max);
  const num = (value) => { const n = Number(value); return isFinite(n) ? n : NaN; };

  // ── klucze w localStorage (osobno dla każdego konta, jak pf-listen:<login>) ──
  const keyFor = (name, login) => 'pf-nf-' + name + ':' + (String(login || '').trim() || '_');
  const sinceKey = (login) => keyFor('since', login);
  const readKey = (login) => keyFor('read', login);
  const cacheKey = (login) => keyFor('cache', login);

  // ── odpowiedzi serwera ──
  /** Jedna pozycja albo null, gdy nie nadaje się do pokazania (brak id, nieznana grupa, brak tytułu i tekstu). */
  function normalizeItem(raw) {
    if (!raw || typeof raw !== 'object') return null;
    const id = clampText(raw.id, MAX_ID);
    const group = String(raw.group || '').toLowerCase();
    if (!id || GROUPS.indexOf(group) < 0) return null;
    const title = clampText(raw.title, MAX_TITLE), text = clampText(raw.text, MAX_TEXT);
    if (!title && !text) return null;
    const at = num(raw.at);
    const item = { id, group, title: title || text, text: title ? text : '', at: at > 0 ? Math.floor(at) : 0, target: null };
    const t = raw.target;
    if (t && typeof t === 'object' && TARGET_TYPES.indexOf(String(t.type)) >= 0 && clampText(t.id, MAX_ID)) {
      item.target = { type: String(t.type), id: clampText(t.id, MAX_ID) };
      const show = clampText(t.show, MAX_NAME), artist = clampText(t.artist, MAX_NAME);
      if (show) item.target.show = show;
      if (artist) item.target.artist = artist;
    }
    return item;
  }

  /** Lista od najnowszej, bez powtórzeń po id; `now` z serwera albo null. */
  function normalizeFeed(body) {
    const out = { now: null, items: [] };
    if (!body || typeof body !== 'object') return out;
    const now = num(body.now);
    if (now > 0) out.now = Math.floor(now);
    out.items = mergeItems([], Array.isArray(body.items) ? body.items.map(normalizeItem).filter(Boolean) : [], MAX_ITEMS);
    return out;
  }

  /** Suma list po id (nowsza wersja wygrywa), od najnowszej, do `max` pozycji. */
  function mergeItems(existing, incoming, max) {
    const byId = {};
    (existing || []).concat(incoming || []).forEach((item) => { if (item && item.id) byId[item.id] = item; });
    return Object.keys(byId).map((id) => byId[id])
      .sort((a, b) => (b.at - a.at) || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
      .slice(0, max || MAX_ITEMS);
  }

  /** Ustawienia: domyślnie wszystkie grupy włączone i nic nie wyciszone; nieznane pola są ignorowane. */
  function normalizeSettings(body) {
    const out = { groups: { episode: true, album: true, discovery: true }, muted: { shows: [], artists: [] } };
    if (!body || typeof body !== 'object') return out;
    if (body.groups && typeof body.groups === 'object') GROUPS.forEach((g) => { if (typeof body.groups[g] === 'boolean') out.groups[g] = body.groups[g]; });
    const names = (list) => {
      const seen = {}, result = [];
      (Array.isArray(list) ? list : []).forEach((v) => { const name = clampText(v, MAX_NAME); const k = name.toLowerCase(); if (name && !seen[k]) { seen[k] = true; result.push(name); } });
      return result.slice(0, MAX_MUTED);
    };
    if (body.muted && typeof body.muted === 'object') { out.muted.shows = names(body.muted.shows); out.muted.artists = names(body.muted.artists); }
    return out;
  }

  // ── wyciszenia i widoczność ──
  /** Co można wyciszyć przy tej pozycji: audycję (odcinek) albo wykonawcę (album); odkrycia nie mają wyciszenia. */
  function muteInfo(item) {
    const t = item && item.target;
    if (!t) return null;
    if (item.group === 'episode' && t.show) return { type: 'show', name: t.show };
    if (item.group === 'album' && t.artist) return { type: 'artist', name: t.artist };
    return null;
  }

  const same = (a, b) => String(a || '').trim().toLowerCase() === String(b || '').trim().toLowerCase();
  function isMuted(item, settings) {
    const info = muteInfo(item);
    if (!info || !settings) return false;
    const list = info.type === 'show' ? settings.muted.shows : settings.muted.artists;
    return list.some((name) => same(name, info.name));
  }

  /** Pozycje do pokazania: grupa włączona i audycja/wykonawca nie wyciszeni (serwer też filtruje; to zabezpieczenie po zmianie ustawień). */
  function visibleItems(items, settings) {
    const s = settings || normalizeSettings(null);
    return (items || []).filter((item) => s.groups[item.group] !== false && !isMuted(item, s));
  }

  /** Wpisy do listy wyciszonych: [{type, name, label}] (najpierw audycje, potem wykonawcy). */
  function mutedEntries(settings) {
    const s = settings || normalizeSettings(null);
    return s.muted.shows.map((name) => ({ type: 'show', name, label: tr('Audycja: ', 'Show: ') + name }))
      .concat(s.muted.artists.map((name) => ({ type: 'artist', name, label: tr('Wykonawca: ', 'Artist: ') + name })));
  }

  /** Lokalnie odwzorowuje łatkę z POST na ustawieniach (natychmiastowy efekt w oknie, zanim odpowie serwer). */
  function applyPatch(settings, patch) {
    const next = normalizeSettings(settings);
    if (!patch || typeof patch !== 'object') return next;
    if (patch.groups) GROUPS.forEach((g) => { if (typeof patch.groups[g] === 'boolean') next.groups[g] = patch.groups[g]; });
    const m = patch.mute;
    if (m && (m.type === 'show' || m.type === 'artist')) {
      const key = m.type === 'show' ? 'shows' : 'artists';
      const name = clampText(m.name, MAX_NAME);
      const rest = next.muted[key].filter((n) => !same(n, name));
      next.muted[key] = m.on === false || !name ? rest : rest.concat([name]);
    }
    return next;
  }
  const togglePatch = (group, on) => (GROUPS.indexOf(group) < 0 ? null : { groups: { [group]: !!on } });
  const mutePatch = (type, name, on) => ((type === 'show' || type === 'artist') && clampText(name, MAX_NAME) ? { mute: { type, name: clampText(name, MAX_NAME), on: !!on } } : null);

  // ── przeczytane i licznik ──
  /** Mapa {id: czas przeczytania (s)}: oznacza podane id jako przeczytane. */
  function markRead(map, ids, nowSec) {
    const next = Object.assign({}, map || {});
    (ids || []).forEach((id) => { if (id) next[id] = Math.floor(nowSec) || 1; });
    return next;
  }
  /** Usuwa zapisy starsze niż READ_KEEP_S (pozycje tak starych i tak już nie wrócą z serwera). */
  function pruneRead(map, nowSec) {
    const next = {};
    Object.keys(map || {}).forEach((id) => { const at = num(map[id]); if (at > 0 && nowSec - at <= READ_KEEP_S) next[id] = at; });
    return next;
  }
  const isRead = (map, id) => !!(map && map[id]);
  function unreadItems(items, readMap, settings) {
    return visibleItems(items, settings).filter((item) => !isRead(readMap, item.id));
  }
  const unreadCount = (items, readMap, settings) => unreadItems(items, readMap, settings).length;
  /** Tekst znacznika na dzwonku: pusty przy zerze, „9+” powyżej dziewięciu (znacznik jest mały). */
  const badgeText = (n) => (n > 9 ? '9+' : n > 0 ? String(n) : '');

  // ── okno „since” ──
  const feedUrl = (since, limit) => '/piterfy-api/notify/feed?since=' + Math.max(0, Math.floor(num(since)) || 0) + '&limit=' + Math.min(FEED_LIMIT, Math.max(1, Math.floor(num(limit)) || FEED_LIMIT));
  const settingsUrl = () => '/piterfy-api/notify/settings';
  /** Od kiedy pytać: zapamiętany czas serwera, a bez niego ostatnie 3 dni. Nigdy z przyszłości. */
  function sinceFor(stored, nowSec) {
    const s = num(stored);
    if (s > 0 && s <= nowSec + 3600) return Math.floor(s);
    return Math.max(0, Math.floor(nowSec) - INITIAL_WINDOW_S);
  }
  /** Zakładka po udanym zapytaniu: czas serwera minus mały zapas (duplikaty znikają po id); bez czasu serwera bez zmian. */
  function nextSince(prevSince, feed, nowSec) {
    const serverNow = feed && feed.now > 0 ? feed.now : 0;
    if (!serverNow) return prevSince;
    return Math.max(num(prevSince) || 0, Math.min(serverNow, Math.floor(nowSec) + 3600) - OVERLAP_S);
  }

  // ── pamięć lokalna ──
  function parseCache(text) {
    try { return mergeItems([], (JSON.parse(text || '[]') || []).map(normalizeItem).filter(Boolean), MAX_ITEMS); } catch (e) { return []; }
  }
  /** Tekst do localStorage (najnowsze pozycje, w limicie rozmiaru). */
  function serializeCache(items) {
    let list = mergeItems([], items, MAX_ITEMS);
    let text = JSON.stringify(list);
    while (text.length > CACHE_BYTES && list.length > 5) { list = list.slice(0, Math.floor(list.length * 0.8)); text = JSON.stringify(list); }
    return text;
  }
  function parseRead(text) {
    try { const v = JSON.parse(text || '{}'); return v && typeof v === 'object' && !Array.isArray(v) ? v : {}; } catch (e) { return {}; }
  }

  // ── odpytywanie ──
  const pollInterval = (lite) => (lite ? POLL_LITE_MS : POLL_MS);
  const firstDelay = (lite) => (lite ? FIRST_DELAY_LITE_MS : FIRST_DELAY_MS);
  /** Powrót na kartę: odśwież, jeśli ostatnie zapytanie było dawno albo jeszcze go nie było. */
  const shouldRefreshOnFocus = (lastAtMs, nowMs) => !lastAtMs || nowMs - lastAtMs >= FOCUS_REFRESH_MS;

  // ── prezentacja ──
  const pad = (n) => (n < 10 ? '0' : '') + n;
  /** „teraz”, „5 min temu”, „2 godz. temu”, „wczoraj”, „3 dni temu”, a od tygodnia data dd.mm.rrrr. */
  function relativeTime(at, nowSec) {
    const a = num(at), n = num(nowSec);
    if (!(a > 0) || !(n > 0)) return '';
    const diff = Math.max(0, n - a);
    if (diff < 60) return tr('teraz', 'now');
    if (diff < 3600) return Math.floor(diff / 60) + tr(' min temu', ' min ago');
    if (diff < 86400) return Math.floor(diff / 3600) + tr(' godz. temu', ' hr ago');
    const days = Math.floor(diff / 86400);
    if (days === 1) return tr('wczoraj', 'yesterday');
    if (days < 7) return days + tr(' dni temu', ' days ago');
    const d = new Date(a * 1000);
    return pad(d.getDate()) + tr('.', '/') + pad(d.getMonth() + 1) + tr('.', '/') + d.getFullYear();
  }

  /** Sekcje do listy: [{group, label, items}] w stałej kolejności (odcinki, albumy, odkrycia), tylko niepuste; pozycje od najnowszej. */
  function groupItems(items) {
    return GROUPS.map((group) => ({ group, label: LABELS[group], items: (items || []).filter((i) => i.group === group) }))
      .filter((section) => section.items.length);
  }

  /** Dokąd prowadzi kliknięcie: {hash} (album, playlista) albo {play: id, hash} (odcinek: odtwórz i pokaż stronę „Podcasty”). */
  function routeFor(target) {
    if (!target || !target.id) return null;
    if (String(target.id).indexOf('radar:') === 0) return null;   // wydanie z radaru spoza biblioteki: brak odpowiednika w Navidrome
    const id = encodeURIComponent(target.id);
    if (target.type === 'album') return { hash: '#/album/' + id + '/show' };
    if (target.type === 'playlist') return { hash: '#/playlist/' + id + '/show' };
    if (target.type === 'episode') return { play: target.id, hash: '#/podcasty' };
    return null;
  }

  return {
    GROUPS, LABELS, SINGULAR, FEED_LIMIT, MAX_ITEMS, POLL_MS, POLL_LITE_MS, FOCUS_REFRESH_MS, INITIAL_WINDOW_S, OVERLAP_S, READ_KEEP_S, CACHE_BYTES,
    sinceKey, readKey, cacheKey,
    normalizeItem, normalizeFeed, mergeItems, normalizeSettings,
    muteInfo, isMuted, visibleItems, mutedEntries, applyPatch, togglePatch, mutePatch,
    markRead, pruneRead, isRead, unreadItems, unreadCount, badgeText,
    feedUrl, settingsUrl, sinceFor, nextSince,
    parseCache, serializeCache, parseRead,
    pollInterval, firstDelay, shouldRefreshOnFocus,
    relativeTime, groupItems, routeFor,
  };
});
