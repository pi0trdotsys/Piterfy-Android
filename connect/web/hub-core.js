/* Piterfy — „Teraz dla Ciebie” (strona startowa), podcasty jak w aplikacji i „Poranny przegląd”. Czysta logika bez DOM, sieci i zegara
 * (czas i stan dostają jako argumenty); testy: hub-core.test.cjs. Interfejs: hub.js. Wzór logiki: PiterfyHomeHubPlan i PiterfyPodcastLibrary
 * z aplikacji Android.
 *
 * Stan odsłuchania: `state.episodes[id] = {position (ms), duration (ms), completed, updatedAt}` z /piterfy-api/connect/library (wspólny z Androidem),
 * a bez wpisu odcinek uznajemy za odsłuchany, gdy Navidrome zna jego playCount > 0.
 * „Ulubiona audycja”: subskrybowana (state.subscriptions) albo z co najmniej dwoma odsłuchanymi odcinkami (strona nie zna ocen „lubię”).
 * Nie używa niczego nowszego niż Safari 15. */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyHubCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const DAY = 86400000;
  const num = (v) => { const n = Number(v); return Number.isFinite(n) ? n : 0; };
  const str = (v) => (v == null ? '' : String(v));
  const clamp01 = (v) => Math.min(1, Math.max(0, num(v)));

  // ── układ strony startowej ────────────────────────────────────────────────────────────────────────────────────────
  const SECTIONS = ['continue', 'episodes', 'mix', 'discover', 'more'];
  const SECTION_LABELS = { continue: tr('Kontynuuj', 'Continue'), episodes: tr('Nowe odcinki', 'New episodes'), mix: tr('Miks dnia', 'Mix of the day'), discover: tr('Odkrycia', 'Discoveries'), more: tr('Więcej', 'More') };
  /** Tytuły półek (h2 z piterfy.js i radar.js, więc tłumaczenie musi być takie samo jak tam), które lądują w sekcji „Odkrycia” (reszta nieznanych półek idzie do „Więcej”). */
  const DISCOVER_TITLES = [tr('Odkryte dla Ciebie', 'Discovered for you'), tr('Świeże odkrycia', 'Fresh discoveries'), tr('Nowości od Twoich artystów', 'New from your artists')];
  const MIX_TITLE = tr('Twoje miksy', 'Your mixes');

  const defaultLayout = () => SECTIONS.map((id) => ({ id, on: true }));

  /** Zapisany układ (z localStorage) → pełna lista pięciu sekcji: nieznane i powtórzone znikają, brakujące wracają na koniec. */
  function normalizeLayout(raw) {
    const seen = new Set();
    const out = [];
    (Array.isArray(raw) ? raw : []).forEach((item) => {
      const id = str(item && item.id);
      if (!SECTIONS.includes(id) || seen.has(id)) return;
      seen.add(id);
      out.push({ id, on: !(item && item.on === false) });
    });
    SECTIONS.forEach((id) => { if (!seen.has(id)) out.push({ id, on: true }); });
    return out;
  }
  function parseLayout(text) { try { return normalizeLayout(JSON.parse(text || 'null')); } catch (_) { return defaultLayout(); } }
  const layoutKey = (user) => 'pf-hub-layout:' + str(user);
  /** Przesuwa sekcję o jedno miejsce (dir −1 wyżej, +1 niżej); poza zakresem bez zmian. */
  function moveSection(layout, id, dir) {
    const list = normalizeLayout(layout);
    const i = list.findIndex((s) => s.id === id);
    const j = i + (dir < 0 ? -1 : 1);
    if (i < 0 || j < 0 || j >= list.length) return list;
    const copy = list.slice();
    const tmp = copy[i]; copy[i] = copy[j]; copy[j] = tmp;
    return copy;
  }
  function toggleSection(layout, id) { return normalizeLayout(layout).map((s) => (s.id === id ? { id: s.id, on: !s.on } : s)); }
  /** Identyfikatory włączonych sekcji w kolejności układu. */
  const visibleOrder = (layout) => normalizeLayout(layout).filter((s) => s.on).map((s) => s.id);

  /** Do której sekcji należy półka o danym tytule (h2): 'mix' | 'discover' | 'more'. */
  function sectionOfTitle(title) {
    const t = str(title).trim();
    if (t === MIX_TITLE) return 'mix';
    if (DISCOVER_TITLES.includes(t)) return 'discover';
    return 'more';
  }

  /** Kolumny na stronie startowej: 1 / 2 (od 900 px) / 3 (od 1400 px); Lite zawsze 1. */
  function columns(width, lite) {
    if (lite) return 1;
    const w = num(width);
    return w >= 1400 ? 3 : w >= 900 ? 2 : 1;
  }
  /** Szeroki układ dwupanelowy (lista + szczegóły): od 900 px (iPad mini w poziomie), poza Lite. */
  const isWide = (width) => num(width) >= 900;

  // ── Kontynuuj, miks dnia ─────────────────────────────────────────────────────────────────────────────────────────
  const kindClass = (e) => (e && e.kind === 'episode' ? 'podcast' : 'music');
  /** Wyróżniona karta wznowienia i mniejsza, najlepiej drugiego rodzaju (podcast kontra muzyka). */
  function pickContinue(entries) {
    const list = (Array.isArray(entries) ? entries : []).filter((e) => e && e.key && Array.isArray(e.items) && e.items.length);
    const featured = list[0] || null;
    if (!featured) return { featured: null, secondary: null };
    const rest = list.slice(1);
    const secondary = rest.find((e) => kindClass(e) !== kindClass(featured)) || rest[0] || null;
    return { featured, secondary };
  }
  /** Postęp wpisu „Kontynuuj” 0–1 (continue-core ma to samo, tu bez zależności). */
  const entryProgress = (e) => { const d = num(e && e.duration); return d > 0 ? clamp01(num(e.position) / d) : 0; };

  /** Miks dnia: pierwszy po uporządkowaniu wg pory dnia (`orderFn(names, period)` z continue-core) jest wyróżniony, reszta to chipy. */
  function splitMixes(names, period, orderFn) {
    const list = (Array.isArray(names) ? names : []).map(str).filter(Boolean);
    let ordered = list;
    try { if (typeof orderFn === 'function') { const r = orderFn(list, period); if (Array.isArray(r) && r.length === list.length) ordered = r; } } catch (_) { ordered = list; }
    return { main: ordered[0] || '', others: ordered.slice(1) };
  }

  // ── stan odcinków ────────────────────────────────────────────────────────────────────────────────────────────────
  const createdMs = (song) => Date.parse(str(song && (song.createdAt || song.created || song.birthTime))) || 0;

  /** {played, started, completed, position (s), duration (s), progress 0–1} dla odcinka wg stanu z serwera (albo playCount z Navidrome). */
  function episodeState(song, state) {
    const rec = state && state.episodes ? state.episodes[str(song && song.id)] : null;
    const duration = num(song && song.duration) || (rec ? num(rec.duration) / 1000 : 0);
    let position = 0, completed = false;
    if (rec) {
      position = Math.max(0, num(rec.position) / 1000);
      completed = !!rec.completed || (duration > 0 && position / duration >= 0.95);
    }
    const started = !completed && position > 5;
    const played = completed || (!started && num(song && song.playCount) > 0);
    return { played, started, completed, position, duration, progress: completed ? 1 : duration > 0 ? clamp01(position / duration) : 0 };
  }
  const isUnplayed = (song, state) => !episodeState(song, state).played;
  const unplayedCount = (songs, state) => (Array.isArray(songs) ? songs : []).reduce((n, s) => n + (isUnplayed(s, state) ? 1 : 0), 0);
  /** Nowe = nieodsłuchane i dodane w ciągu ostatnich `days` dni. */
  function newCount(songs, state, now, days) {
    const from = num(now) - (days || 7) * DAY;
    return (Array.isArray(songs) ? songs : []).reduce((n, s) => n + (isUnplayed(s, state) && createdMs(s) >= from ? 1 : 0), 0);
  }
  /** Znaczek na kafelku audycji: pusty dla 0, „99+” od 100. */
  const badgeLabel = (n) => { const c = Math.floor(num(n)); return c <= 0 ? '' : c > 99 ? '99+' : String(c); };

  /** Ulubione audycje (identyfikatory albumów): subskrybowane albo z ≥ 2 odsłuchanymi odcinkami. */
  function favoriteShows(songs, state) {
    const fav = new Set();
    ((state && state.subscriptions) || []).forEach((id) => fav.add(str(id)));
    const played = new Map();
    (Array.isArray(songs) ? songs : []).forEach((s) => {
      if (!s || !s.albumId) return;
      if (episodeState(s, state).played) played.set(str(s.albumId), (played.get(str(s.albumId)) || 0) + 1);
    });
    played.forEach((n, id) => { if (n >= 2) fav.add(id); });
    return fav;
  }

  const groupBy = (songs, key) => {
    const map = new Map();
    (Array.isArray(songs) ? songs : []).forEach((s) => { const k = str(s && s[key]); if (!k) return; if (!map.has(k)) map.set(k, []); map.get(k).push(s); });
    return map;
  };

  /** „Nowe odcinki” na stronie startowej: nieodsłuchane z ostatnich `days` dni (domyślnie 7), po `perShow` na audycję, najnowsze pierwsze.
   * Z ulubionych audycji; gdy żadnej nie znamy, ze wszystkich. */
  function newEpisodes(songs, ctx, options) {
    const o = Object.assign({ days: 7, perShow: 2, limit: 8 }, options || {});
    const state = ctx && ctx.state, now = num(ctx && ctx.now);
    const fav = ctx && ctx.favorites instanceof Set && ctx.favorites.size ? ctx.favorites : null;
    const from = now - o.days * DAY;
    const perShow = new Map();
    return (Array.isArray(songs) ? songs : []).filter((s) => s && s.id && isUnplayed(s, state) && createdMs(s) >= from && (!fav || fav.has(str(s.albumId))))
      .sort((a, b) => createdMs(b) - createdMs(a))
      .filter((s) => { const k = str(s.albumId); const n = perShow.get(k) || 0; if (n >= o.perShow) return false; perShow.set(k, n + 1); return true; })
      .slice(0, o.limit);
  }

  // ── Poranny przegląd ────────────────────────────────────────────────────────────────────────────────────────────
  const DIGEST_LIMITS = [20, 30, 45, 60, 0];     // minuty; 0 = bez limitu
  const DIGEST_DEFAULT = 45;
  const DIGEST_KEY = 'pf-digest-limit';
  const normalizeDigestLimit = (v) => { if (v == null || v === '') return DIGEST_DEFAULT; const n = Number(v); return Number.isFinite(n) && DIGEST_LIMITS.includes(n) ? n : DIGEST_DEFAULT; };
  const digestLimitLabel = (n) => (n === 0 ? tr('bez limitu', 'no limit') : n + ' min');

  /**
   * Kolejka z nieodsłuchanych odcinków ULUBIONYCH audycji: po jednym na audycję (zaczęty, a w braku — najnowszy z ostatnich `days` dni),
   * od NAJKRÓTSZYCH (liczy się to, co zostało do końca), do łącznego czasu `limitMin` (0 = bez limitu); pierwszy wchodzi zawsze, żeby
   * przegląd nie był pusty przy krótkim limicie. Gdy nie znamy ulubionych, bierze wszystkie audycje (`fallback: true`).
   * Zwraca {items:[{id,title,show,albumId,duration,remaining,position,started}], totalSec, count, cut, fallback}.
   */
  function morningDigest(songs, ctx, options) {
    const o = Object.assign({ days: 3, limitMin: DIGEST_DEFAULT }, options || {});
    const state = ctx && ctx.state, now = num(ctx && ctx.now);
    const favs = ctx && ctx.favorites instanceof Set && ctx.favorites.size ? ctx.favorites : null;
    const from = now - o.days * DAY;
    const byShow = groupBy(songs, 'albumId');
    const picks = [];
    byShow.forEach((eps, albumId) => {
      if (favs && !favs.has(albumId)) return;
      const open = eps.filter((s) => s && s.id && isUnplayed(s, state));
      if (!open.length) return;
      const started = open.map((s) => ({ s, st: episodeState(s, state) })).filter((x) => x.st.started)
        .sort((a, b) => num(state && state.episodes && state.episodes[str(b.s.id)] && state.episodes[str(b.s.id)].updatedAt) - num(state && state.episodes && state.episodes[str(a.s.id)] && state.episodes[str(a.s.id)].updatedAt))[0];
      let song = started ? started.s : null;
      if (!song) song = open.filter((s) => createdMs(s) >= from).sort((a, b) => createdMs(b) - createdMs(a))[0] || null;
      if (!song) return;
      const st = episodeState(song, state);
      const remaining = st.duration > 0 ? Math.max(30, st.duration - st.position) : 0;
      picks.push({ id: str(song.id), title: str(song.title) || tr('Odcinek', 'Episode'), show: str(song.artist || song.album), albumId, duration: st.duration, remaining, position: st.position, started: st.started });
    });
    // odcinki bez znanej długości idą na koniec (nie wiemy, jak długie)
    picks.sort((a, b) => (a.remaining || Infinity) - (b.remaining || Infinity) || a.show.localeCompare(b.show, 'pl'));
    const limit = num(o.limitMin) * 60;
    const items = [];
    let total = 0;
    for (const p of picks) {
      if (limit > 0 && items.length && total + p.remaining > limit) continue;   // długi odcinek nie mieści się, krótszy dalej może
      items.push(p);
      total += p.remaining;
    }
    return { items, totalSec: total, count: items.length, cut: picks.length - items.length, fallback: !favs };
  }
  const plural = (n, one, few, many) => (n === 1 ? one : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 10 || n % 100 >= 20) ? few : many);
  /** „3 odcinki · ok. 38 min” (od 90 min: „ok. 1 godz. 35 min”). */
  function digestSummary(digest) {
    const n = digest ? digest.count : 0;
    if (!n) return '';
    const minutes = Math.round(num(digest.totalSec) / 60);
    let time = minutes < 1 ? tr('poniżej minuty', 'under a minute') : minutes < 90 ? minutes + ' min' : Math.floor(minutes / 60) + tr(' godz.', ' hr') + (minutes % 60 ? ' ' + (minutes % 60) + ' min' : '');
    return tr(n + ' ' + plural(n, 'odcinek', 'odcinki', 'odcinków') + ' · ok. ' + time, n + (n === 1 ? ' episode' : ' episodes') + (minutes < 1 ? ' · ' : ' · about ') + time);
  }

  // ── strona audycji: filtry, sortowanie, etykiety ────────────────────────────────────────────────────────────────
  const FILTERS = ['all', 'unplayed', 'chapters', 'transcript'];
  const FILTER_LABELS = { all: tr('Wszystkie', 'All'), unplayed: tr('Nieodsłuchane', 'Unplayed'), chapters: tr('Z rozdziałami', 'With chapters'), transcript: tr('Z transkrypcją', 'With transcript') };
  const ORDERS = ['new', 'old'];
  const showPrefsKey = (albumId) => 'pf-show-prefs:' + str(albumId);
  function normalizeShowPrefs(raw) {
    let o = raw;
    if (typeof raw === 'string') { try { o = JSON.parse(raw); } catch (_) { o = null; } }
    const filter = o && FILTERS.includes(o.filter) ? o.filter : 'all';
    const order = o && ORDERS.includes(o.order) ? o.order : 'new';
    return { filter, order };
  }
  /**
   * Filtr odcinków. `known` = {chapters:{id:bool}, transcript:{id:bool}}: dla „Z rozdziałami/Z transkrypcją” liczą się tylko odcinki, o których
   * WIEMY, że to mają (serwer nie podaje listy, więc hub sprawdza partiami i zapamiętuje).
   */
  function filterEpisodes(songs, filter, state, known) {
    const list = Array.isArray(songs) ? songs : [];
    if (filter === 'unplayed') return list.filter((s) => isUnplayed(s, state));
    if (filter === 'chapters') return list.filter((s) => known && known.chapters && known.chapters[str(s.id)] === true);
    if (filter === 'transcript') return list.filter((s) => known && known.transcript && known.transcript[str(s.id)] === true);
    return list.slice();
  }
  function sortEpisodes(songs, order) {
    const sign = order === 'old' ? 1 : -1;
    return (Array.isArray(songs) ? songs : []).slice().sort((a, b) => sign * (createdMs(a) - createdMs(b)) || str(a.title).localeCompare(str(b.title), 'pl'));
  }
  /** Które odcinki sprawdzić pod kątem „rozdziały”/„transkrypcja” (najnowsze jeszcze niesprawdzone, najwyżej `max`). */
  function probeCandidates(songs, known, kind, max) {
    const map = (known && known[kind]) || {};
    return sortEpisodes(songs, 'new').filter((s) => !(str(s.id) in map)).slice(0, max || 25).map((s) => str(s.id));
  }

  /** „Odtwórz” na stronie audycji: zaczęty odcinek (ostatnio ruszany), inaczej najstarszy nieodsłuchany, inaczej najnowszy. */
  function playTarget(songs, state) {
    const list = Array.isArray(songs) ? songs : [];
    const started = list.map((s) => ({ s, st: episodeState(s, state) })).filter((x) => x.st.started)
      .sort((a, b) => num(state && state.episodes && state.episodes[str(b.s.id)] && state.episodes[str(b.s.id)].updatedAt) - num(state && state.episodes && state.episodes[str(a.s.id)] && state.episodes[str(a.s.id)].updatedAt))[0];
    if (started) return started.s;
    const unplayed = sortEpisodes(list.filter((s) => isUnplayed(s, state)), 'old')[0];
    return unplayed || sortEpisodes(list, 'new')[0] || null;
  }

  const MONTHS = tr(['sty', 'lut', 'mar', 'kwi', 'maj', 'cze', 'lip', 'sie', 'wrz', 'paź', 'lis', 'gru'],
    ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']);
  /** „Dziś”, „Wczoraj”, „3 dni temu” (do tygodnia), potem „12 gru” (z rokiem dla innego roku). Dzień liczony w lokalnym czasie. */
  function dayLabel(ms, now) {
    const t = num(ms);
    if (!t) return '';
    const a = new Date(t), b = new Date(num(now));
    const startOf = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
    const diff = Math.round((startOf(b) - startOf(a)) / DAY);
    if (diff <= 0) return tr('Dziś', 'Today');
    if (diff === 1) return tr('Wczoraj', 'Yesterday');
    if (diff < 7) return tr(diff + ' ' + plural(diff, 'dzień', 'dni', 'dni') + ' temu', diff + ' days ago');
    return a.getDate() + ' ' + MONTHS[a.getMonth()] + (a.getFullYear() !== b.getFullYear() ? ' ' + a.getFullYear() : '');
  }
  /** „45 min”, „1 godz. 5 min”; pusty bez czasu trwania. */
  function durationLabel(seconds) {
    const s = num(seconds);
    if (s <= 0) return '';
    const m = Math.max(1, Math.round(s / 60));
    return m < 60 ? m + ' min' : Math.floor(m / 60) + tr(' godz.', ' hr') + (m % 60 ? ' ' + (m % 60) + ' min' : '');
  }
  /** „Zostało 23 min” dla zaczętego odcinka; pusty dla niezaczętego i ukończonego. */
  function remainingLabel(st) {
    if (!st || !st.started || st.duration <= 0) return '';
    const left = Math.max(0, st.duration - st.position);
    if (left < 60) return tr('Zostało poniżej minuty', 'Under a minute left');
    const m = Math.round(left / 60);
    return tr('Zostało ' + (m < 60 ? m + ' min' : Math.floor(m / 60) + ' godz.' + (m % 60 ? ' ' + (m % 60) + ' min' : '')),
      (m < 60 ? m + ' min' : Math.floor(m / 60) + ' hr' + (m % 60 ? ' ' + (m % 60) + ' min' : '')) + ' left');
  }
  /** Podpis kafelka audycji: „3 nowe” (ostatni tydzień), inaczej „N odcinków”. */
  function showSubtitle(total, fresh) {
    if (fresh > 0) return tr(fresh + ' ' + plural(fresh, 'nowy', 'nowe', 'nowych'), fresh + ' new');
    return tr(total + ' ' + plural(total, 'odcinek', 'odcinki', 'odcinków'), total + (total === 1 ? ' episode' : ' episodes'));
  }
  const countLabel = (n) => tr(n + ' ' + plural(n, 'odcinek', 'odcinki', 'odcinków'), n + (n === 1 ? ' episode' : ' episodes'));

  // ── opis odcinka bez HTML: akapity z tekstu i linków (render przez textContent, więc nic nie wykona się w stronie) ────────────────
  const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', hellip: '…', ndash: '–', mdash: '—', laquo: '«', raquo: '»', bdquo: '„', rdquo: '”', ldquo: '“' };
  function decodeEntities(text) {
    return str(text).replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (m, e) => {
      if (e[0] === '#') {
        const code = e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10);
        return Number.isFinite(code) && code > 0 && code < 0x110000 ? String.fromCodePoint(code) : m;
      }
      const v = ENTITIES[e.toLowerCase()];
      return v === undefined ? m : v;
    });
  }
  const URL_RE = /https?:\/\/[^\s<>"')\]]+/g;
  /** Tekst z gołymi adresami → części {t:'text'|'link', v, href?}. */
  function linkify(text) {
    const out = [];
    let at = 0, m;
    URL_RE.lastIndex = 0;
    const s = str(text);
    while ((m = URL_RE.exec(s))) {
      const url = m[0].replace(/[.,;:!?]+$/, '');
      if (m.index > at) out.push({ t: 'text', v: s.slice(at, m.index) });
      out.push({ t: 'link', v: url, href: url });
      at = m.index + url.length;
      URL_RE.lastIndex = at;
    }
    if (at < s.length) out.push({ t: 'text', v: s.slice(at) });
    return out;
  }
  /**
   * HTML opisu (RSS/komentarz) → akapity: [[{t:'text',v}|{t:'link',v,href}]]. Skrypty, style i wszystkie znaczniki znikają, zostają tylko
   * zwykły tekst i linki http(s) (z <a href> oraz gołe adresy). Do 40 akapitów i 4000 znaków.
   */
  function descriptionParts(html) {
    let s = str(html);
    if (!s.trim()) return [];
    s = s.replace(/<(script|style)\b[\s\S]*?<\/\1\s*>/gi, ' ');
    const links = [];
    s = s.replace(/<a\b[^>]*?href\s*=\s*(?:"([^"]*)"|'([^']*)')[^>]*>([\s\S]*?)<\/a\s*>/gi, (m, d, sq, inner) => {
      const href = decodeEntities(d || sq || '').trim();
      const label = decodeEntities(str(inner).replace(/<[^>]*>/g, '')).trim();
      if (!/^https?:\/\//i.test(href)) return label ? ' ' + label + ' ' : ' ';
      links.push({ href, label: label || href });
      return '\u0001' + (links.length - 1) + '\u0002';
    });
    s = s.replace(/<li\b[^>]*>/gi, '\n• ').replace(/<br\s*\/?>|<\/(p|div|li|h[1-6]|ul|ol|tr)\s*>/gi, '\n').replace(/<[^>]*>/g, '');
    s = decodeEntities(s).replace(/\r/g, '');
    const paragraphs = [];
    let used = 0;
    for (const line of s.split('\n')) {
      const text = line.replace(/[ \t ]+/g, ' ').trim();
      if (!text) continue;
      const parts = [];
      text.split(/(\u0001\d+\u0002)/).forEach((chunk) => {
        const m = /^\u0001(\d+)\u0002$/.exec(chunk);
        if (m) { const l = links[Number(m[1])]; if (l) parts.push({ t: 'link', v: l.label.slice(0, 160), href: l.href }); }
        else if (chunk) linkify(chunk).forEach((p) => parts.push(p));
      });
      if (!parts.length) continue;
      used += text.length;
      paragraphs.push(parts);
      if (paragraphs.length >= 40 || used > 4000) break;
    }
    return paragraphs;
  }
  /** Bezpieczny adres linku: tylko http(s). */
  const safeHref = (href) => (/^https?:\/\//i.test(str(href)) ? str(href) : '');

  return {
    SECTIONS, SECTION_LABELS, DISCOVER_TITLES, MIX_TITLE, defaultLayout, normalizeLayout, parseLayout, layoutKey, moveSection, toggleSection, visibleOrder, sectionOfTitle,
    columns, isWide, pickContinue, entryProgress, splitMixes,
    createdMs, episodeState, isUnplayed, unplayedCount, newCount, badgeLabel, favoriteShows, newEpisodes,
    DIGEST_LIMITS, DIGEST_DEFAULT, DIGEST_KEY, normalizeDigestLimit, digestLimitLabel, morningDigest, digestSummary,
    FILTERS, FILTER_LABELS, ORDERS, showPrefsKey, normalizeShowPrefs, filterEpisodes, sortEpisodes, probeCandidates, playTarget,
    dayLabel, durationLabel, remainingLabel, showSubtitle, countLabel, plural, decodeEntities, linkify, descriptionParts, safeHref,
  };
});
