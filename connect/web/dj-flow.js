/* Piterfy — płynniejsze przejścia (DJ), strona przeglądarkowa: cechy utworów z serwera (tempo, tonacja, energia) i ich użycie.
 * Serwer liczy cechy w kontenerze beets: POST /piterfy-api/features {ids:[…≤200]} → {v:1, features:{id:{bpm, bpm_conf, key, key_conf,
 * energy, intro_s, outro_s}}, pending:[id…]} (policzone dopiero w kolejce → pending, dopytujemy później). Cechy trzymamy tylko w pamięci
 * karty; brak serwera, 404 albo błąd sieci nie psuje niczego — wszystko wraca do zachowania sprzed tej funkcji (cicho, z krótkim backoffem).
 *
 * Co z tego wychodzi (czysta logika: dj-core.js, testy: dj-core.test.cjs):
 *   • plan(od, do, ustawienie) — długość przejścia dla crossfade.js (tempo zgodne → na uderzeniach, kolizja tonacji/skok energii → cięcie…);
 *   • flowFor(utwory, ostatni) — mnożnik wagi kandydatów w inteligentnym odtwarzaniu (piterfy.js, ustawienie pf-smart-flow);
 *   • orderQueue(…) — akcja „Po energii” w oknie „Twoja kolejka” (library.js) układa nadchodzące utwory po gładkiej ścieżce energii;
 *   • napis „128 BPM · 8A” przy odznace jakości w „Teraz gra”, gdy cechy są znane.
 * W trybie Lite ten plik się nie ładuje (analiza i dodatkowe zapytania obciążają słabe urządzenia). */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyFlow) return;
  const core = window.PiterfyDjCore;
  if (!core) return;
  const root = document.documentElement;
  if (root.hasAttribute('data-pf-lite')) return;

  const MAX_BATCH = 200, AHEAD = 10, CACHE_MAX = 600;
  const PENDING_RETRY_MS = 20000, MISSING_RETRY_MS = 10 * 60000, FAIL_BACKOFF_MS = 60000, TICK_MS = 4000;

  const cache = new Map();            // id → { f: cechy | null, retry: czas (ms) kolejnej próby dla braków }
  let backoffUntil = 0, inflight = null, lastBadge = '', tickTimer = 0;

  const token = () => { try { return localStorage.getItem('token') || ''; } catch (_) { return ''; } };
  const store = () => { try { return window.PiterfyLibrary && window.PiterfyLibrary.store && window.PiterfyLibrary.store(); } catch (_) { return null; } };
  const isPodcast = (song) => !!(song && window.PiterfyMediaKinds && window.PiterfyMediaKinds.isPodcast(song));
  const idOf = (item) => (item && (item.trackId || (item.song && (item.song.mediaFileId || item.song.id)) || item.id)) || '';
  const now = () => Date.now();

  function remember(id, entry) {
    cache.delete(id);
    cache.set(id, entry);
    while (cache.size > CACHE_MAX) cache.delete(cache.keys().next().value);
  }

  const get = (id) => { const e = id && cache.get(id); return e && e.f ? e.f : null; };
  const needs = (id) => { const e = cache.get(id); return !e || (!e.f && e.retry <= now()); };

  /** Dopytuje serwer o brakujące cechy (jedna partia naraz); nigdy nie rzuca. */
  function request(ids) {
    const wanted = [...new Set((ids || []).filter(Boolean))].filter(needs).slice(0, MAX_BATCH);
    if (!wanted.length || now() < backoffUntil || !token()) return Promise.resolve(false);
    if (inflight) return inflight.then(() => request(ids), () => false);
    const batch = wanted;
    inflight = (async () => {
      try {
        const response = await fetch('/piterfy-api/features', {
          method: 'POST', cache: 'no-store', signal: AbortSignal.timeout(10000),
          headers: { 'Content-Type': 'application/json', 'X-ND-Authorization': 'Bearer ' + token() },
          body: JSON.stringify({ ids: batch }),
        });
        if (!response.ok) throw new Error('http ' + response.status);
        const body = await response.json();
        const features = body && typeof body.features === 'object' && body.features ? body.features : {};
        const pending = new Set(Array.isArray(body && body.pending) ? body.pending : []);
        for (const id of batch) {
          if (features[id] && typeof features[id] === 'object') remember(id, { f: features[id], retry: 0 });
          else remember(id, { f: null, retry: now() + (pending.has(id) ? PENDING_RETRY_MS : MISSING_RETRY_MS) });
        }
        return true;
      } catch (_) {
        backoffUntil = now() + FAIL_BACKOFF_MS;
        return false;
      } finally { inflight = null; }
    })();
    return inflight;
  }

  /** Czeka na cechy najwyżej `waitMs` (potem oddaje to, co jest). Dla pending ponawia raz po krótkiej przerwie. */
  async function ensure(ids, waitMs = 1500) {
    const list = (ids || []).filter(Boolean);
    const work = (async () => {
      await request(list);
      if (list.some((id) => { const e = cache.get(id); return e && !e.f && e.retry - now() <= PENDING_RETRY_MS && e.retry > now(); })) {
        await new Promise((r) => setTimeout(r, Math.min(2500, waitMs / 2)));
        list.forEach((id) => { const e = cache.get(id); if (e && !e.f) e.retry = 0; });
        await request(list);
      }
    })().catch(() => {});
    await Promise.race([work, new Promise((r) => setTimeout(r, waitMs))]);
  }

  // ── przejście: długość dla silnika przenikania ──
  function plan(from, to, base) {
    try {
      return core.planTransition({ from: get(idOf(from)), to: get(idOf(to)), base });
    } catch (_) { return null; }
  }

  // ── inteligentne odtwarzanie: mnożnik „płynności” względem ostatnio granego ──
  const enabled = () => {
    try { return !(window.PiterfyPrefsCore ? !window.PiterfyPrefsCore.readFlow(localStorage) : localStorage.getItem('pf-smart-flow') === '0'); } catch (_) { return true; }
  };
  /** Funkcja song → mnożnik albo null (płynność wyłączona / nie znamy cech ostatniego utworu). Czeka krótko na cechy kandydatów. */
  async function flowFor(songs, last) {
    if (!enabled() || !last) return null;
    const lastId = idOf(last) || last.id;
    await ensure([lastId, ...(songs || []).slice(0, 120).map((s) => s && s.id)], 1500);
    const lastFeatures = get(lastId);
    if (!lastFeatures) return null;
    return (song) => core.flowFactor(lastFeatures, get(song && song.id));
  }

  // ── kolejka: układanie nadchodzących utworów po energii ──
  /**
   * @param items  kolejka odtwarzacza (elementy z uuid i song), index — pozycja bieżącego, pins — id przypiętych utworów
   * @returns {order: [uuid…] pełna nowa kolejność, changed, known (z energią), total (nadchodzących)}
   */
  async function orderQueue({ items, index, pins }) {
    const all = items || [];
    const upcomingStart = Number.isInteger(index) && index >= 0 ? index + 1 : 0;
    const upcoming = all.slice(upcomingStart);
    const pinned = new Set(pins || []);
    const current = upcomingStart > 0 ? all[upcomingStart - 1] : null;
    await ensure([idOf(current), ...upcoming.map(idOf)], 6000);
    const entries = upcoming.map((item) => ({ id: item.uuid, features: isPodcast(item.song) ? null : get(idOf(item)), pinned: pinned.has(idOf(item)) || isPodcast(item.song) }));
    const known = entries.filter((e) => !e.pinned && e.features && Number.isFinite(Number(e.features.energy))).length;
    const ordered = core.energyOrder(current ? get(idOf(current)) : null, entries);
    const order = all.slice(0, upcomingStart).map((item) => item.uuid).concat(ordered);
    const before = all.map((item) => item.uuid);
    return { order, changed: JSON.stringify(order) !== JSON.stringify(before), known, total: upcoming.length };
  }

  // ── napis „128 BPM · 8A” przy odznace jakości ──
  function currentItem() {
    try {
      const s = store(), player = s && s.getState().player;
      if (!player) return { player: null, item: null };
      return { player, item: (player.queue || []).find((x) => x.uuid === (player.current && player.current.uuid)) || null };
    } catch (_) { return { player: null, item: null }; }
  }
  function badge(text) {
    const host = document.querySelector('.react-jinke-music-player-main .songArtist');
    let node = document.querySelector('.pf-flow-badge');
    if (!text || !host) { if (node) node.remove(); lastBadge = ''; return; }
    if (!node) { node = document.createElement('span'); node.className = 'pf-flow-badge'; node.title = tr('Tempo i tonacja utworu (Camelot) — z analizy serwera', 'Song tempo and key (Camelot), from the server analysis'); }
    node.textContent = text;
    // miejsce: tuż za odznaką jakości (jeśli stoi obok artysty), inaczej za artystą; stałe między odświeżeniami (odznaka sama nie jest kotwicą)
    const quality = document.querySelector('.react-jinke-music-player-main .pf-quality');
    const anchor = quality && quality.parentNode === host.parentNode ? quality : host;
    if (anchor.nextElementSibling !== node) anchor.after(node);
    lastBadge = text;
  }

  // ── dopytywanie z wyprzedzeniem: kilka następnych utworów kolejki (żeby plan miał dane, zanim zacznie się przenikanie) ──
  function tick() {
    tickTimer = 0;
    try {
      if (!document.hidden && token()) {
        const { player, item } = currentItem();
        if (player && item) {
          const queue = player.queue || [], at = queue.indexOf(item);
          const ahead = queue.slice(at + 1, at + 1 + AHEAD).concat(player.mode === 'orderLoop' && at + AHEAD >= queue.length ? queue.slice(0, 2) : []);
          request([idOf(item)].concat(ahead.filter((x) => !isPodcast(x.song)).map(idOf)));
          badge(isPodcast(item.song) ? '' : core.label(get(idOf(item))));
        } else badge('');
      }
    } catch (_) { /* dodatek nigdy nie psuje strony */ }
    schedule();
  }
  function schedule() { if (!tickTimer) tickTimer = setTimeout(tick, TICK_MS); }
  document.addEventListener('loadedmetadata', () => { clearTimeout(tickTimer); tickTimer = setTimeout(tick, 600); }, true);
  schedule();

  window.PiterfyFlow = { core, get, request, ensure, plan, enabled, flowFor, orderQueue, label: (id) => core.label(get(id)), stats: () => ({ cached: cache.size, backoff: Math.max(0, backoffUntil - now()), badge: lastBadge }) };
})();
