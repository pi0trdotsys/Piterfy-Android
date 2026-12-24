/* Piterfy — wyszukiwanie zunifikowane na stronie „Podcasty”: czysta logika (bez DOM i sieci), testy: search-all-core.test.cjs.
 *
 * Karta „Szukaj w transkrypcjach” (transcript.js) szuka we frazach wypowiedzianych w odcinkach. Ten moduł dokłada do niej dwa źródła,
 * żeby jedno pole obejmowało też resztę (jak ekran wyszukiwania w aplikacji na Androida):
 *   • odcinki i audycje z biblioteki: GET /rest/search3 (Subsonic, tokenem sesji Navidrome); wyniki dzielimy na odcinki podcastów (gatunek
 *     Podcast albo katalog Podcasty) i ich audycje (album odcinka albo album z gatunkiem Podcast),
 *   • słówka z trybu nauki: GET /piterfy-api/vocab filtrowane lokalnie (słowo, tłumaczenie, zdanie).
 * Dopasowanie nie zależy od wielkości liter ani znaków diakrytycznych; ranking słówek jak w aplikacji: dokładne słowo, początek słowa,
 * początek wyrazu, fragment; słowo wyprzedza tłumaczenie, a to zdanie. Bez lookbehind i bez API nowszych niż Safari 15. */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfySearchAllCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const MIN_QUERY = 2, MAX_QUERY = 200, MAX_EPISODES = 10, MAX_SHOWS = 6, MAX_WORDS = 6, MAX_ITEMS = 5000;
  const SPECIAL = { /* i18n:ok (zamiana liter do porównań) */ 'ł': 'l', 'đ': 'd', 'ø': 'o', 'ß': 'ss', 'æ': 'ae', 'œ': 'oe', 'ı': 'i' };

  /** Tekst złożony do porównań: małe litery, bez znaków diakrytycznych, znaki inne niż litery i cyfry jako spacje, ciągi spacji skrócone. */
  function fold(text) {
    let out = '';
    for (const ch of String(text == null ? '' : text)) {
      const low = ch.toLowerCase();
      const base = SPECIAL[low] || low.normalize('NFD').replace(/[̀-ͯ]/g, '');
      for (const c of base) out += /[\p{L}\p{N}]/u.test(c) ? c : ' ';
    }
    return out.replace(/ +/g, ' ').trim();
  }

  /** Słowa zapytania (złożone); pusta lista, gdy zapytanie krótsze niż MIN_QUERY znaków. */
  function tokens(query) {
    const folded = fold(String(query == null ? '' : query).slice(0, MAX_QUERY));
    return folded.length < MIN_QUERY ? [] : folded.split(' ');
  }

  const validQuery = (query) => tokens(query).length > 0;

  // ── biblioteka (Subsonic search3) ──────────────────────────────────────────────────────────────────────────────────────

  /**
   * Adres zapytania search3 z danymi sesji Navidrome ({user, token, salt}); tylko albumy i utwory (wykonawców nie pokazujemy, bo audycja
   * jest też wykonawcą). Zwraca null bez danych sesji.
   */
  function searchUrl(session, query) {
    const s = session || {};
    if (!s.user || !s.token || !s.salt || !validQuery(query)) return null;
    const params = new URLSearchParams({
      u: s.user, t: s.token, s: s.salt, v: '1.16.1', c: 'PiterfySearch', f: 'json',
      query: String(query).trim().slice(0, MAX_QUERY), artistCount: '0', albumCount: '20', songCount: '60',
    });
    return '/rest/search3?' + params.toString();
  }

  const FOLDER = /(^|\/)(podcasts?|podcasty)(\/|$)/i, GENRE = /(^|[;,/])\s*(podcasts?|podcasty)\s*($|[;,/])/i;
  function isPodcast(song, mediaKinds) {
    if (!song) return false;
    if (mediaKinds && typeof mediaKinds.isPodcast === 'function') return mediaKinds.isPodcast(song);
    return String(song.type || '').toLowerCase() === 'podcast' || GENRE.test(song.genre || '') || FOLDER.test(String(song.path || '').replace(/\\/g, '/'));
  }

  const asList = (value) => (Array.isArray(value) ? value : value && typeof value === 'object' ? [value] : []);
  const text = (value, max) => String(value == null ? '' : value).replace(/\s+/g, ' ').trim().slice(0, max);

  /**
   * Odpowiedź search3 → {episodes:[{id,title,show,albumId,duration}], shows:[{id,name}]}. Audycja to album odcinka z wyników albo album
   * z gatunkiem Podcast; gdy trafił się tylko odcinek, audycję dokładamy z jego danych. Zepsuta odpowiedź to puste listy.
   */
  function normalizeSearch(body, mediaKinds) {
    const result = body && body['subsonic-response'] && body['subsonic-response'].searchResult3;
    const songs = asList(result && result.song), albums = asList(result && result.album);
    const episodes = [], showIds = new Set();
    for (const song of songs) {
      if (!song || !song.id || !isPodcast(song, mediaKinds)) continue;
      const albumId = song.albumId ? String(song.albumId) : '';
      if (albumId) showIds.add(albumId);
      if (episodes.length < MAX_EPISODES) {
        episodes.push({ id: String(song.id), title: text(song.title, 160) || tr('Odcinek', 'Episode'), show: text(song.album || song.artist, 120), albumId, duration: Number(song.duration) > 0 ? Number(song.duration) : 0 });
      }
    }
    const shows = [], known = new Set();
    const add = (id, name) => { if (id && name && !known.has(id) && shows.length < MAX_SHOWS) { known.add(id); shows.push({ id: String(id), name: text(name, 120) }); } };
    for (const album of albums) {
      if (album && album.id && (showIds.has(String(album.id)) || GENRE.test(album.genre || ''))) add(album.id, album.name || album.title);
    }
    for (const song of songs) if (song && song.albumId && isPodcast(song, mediaKinds)) add(song.albumId, song.album || song.artist);
    return { episodes, shows };
  }

  // ── słówka (GET /piterfy-api/vocab) ────────────────────────────────────────────────────────────────────────────────────

  /** Odpowiedź serwera → lista słówek {id, word, translation, sentence, lang, episode, startMs, due, added}; zepsuta odpowiedź to pusta lista. */
  function normalizeVocab(body) {
    const items = body && Array.isArray(body.items) ? body.items : [];
    const out = [];
    for (const raw of items) {
      if (!raw || typeof raw !== 'object' || !raw.word) continue;
      const number = (v) => { const n = Number(v); return Number.isFinite(n) ? n : null; };
      out.push({
        id: String(raw.id || raw.word), word: text(raw.word, 80), translation: text(raw.translation, 200), sentence: text(raw.sentence, 500),
        lang: text(raw.lang, 12), episode: text(raw.episode, 200), startMs: number(raw.startMs) || 0, due: number(raw.due), added: number(raw.added),
      });
      if (out.length >= MAX_ITEMS) break;
    }
    return out;
  }

  /**
   * Słówka pasujące do zapytania (wszystkie słowa zapytania w jednym polu) → [{item, field: 'word'|'translation'|'sentence', score}],
   * od najlepszego; przy remisie najpierw kartki czekające na powtórkę (`due` w sekundach albo milisekundach), potem nowsze.
   */
  function matchWords(items, query, limit, nowMs) {
    const toks = tokens(query);
    if (!toks.length) return [];
    const joined = toks.join(' '), now = Number.isFinite(nowMs) ? nowMs : Date.now();
    const ms = (v) => (v === null || v === undefined ? 0 : v < 1e11 ? v * 1000 : v);
    const hits = [];
    for (const item of items || []) {
      let best = null;
      for (const [field, value, bias] of [['word', item.word, 0], ['translation', item.translation, -25], ['sentence', item.sentence, -45]]) {
        const folded = fold(value);
        if (!folded || !toks.every((t) => folded.indexOf(t) >= 0)) continue;
        const score = (folded === joined ? 100 : folded.indexOf(joined) === 0 ? 80 : toks.every((t) => (' ' + folded).indexOf(' ' + t) >= 0) ? 65 : 50) + bias;
        if (!best || score > best.score) best = { item, field, score };
      }
      if (best) hits.push(best);
    }
    const due = (h) => (ms(h.item.due) <= now ? 1 : 0);
    hits.sort((a, b) => b.score - a.score || due(b) - due(a) || ms(b.item.added) - ms(a.item.added));
    return hits.slice(0, Math.max(1, Math.min(MAX_WORDS, Math.floor(Number(limit) || MAX_WORDS))));
  }

  // ── podświetlenie ───────────────────────────────────────────────────────────────────────────────────────────────────────

  /**
   * Zakresy [od, do) do podświetlenia w `value`: cała fraza, a gdy jej słowa nie stoją obok siebie, każde słowo osobno (krótsze niż dwa
   * znaki pomijamy); zakresy są posortowane i nie nakładają się. Pozycje dotyczą oryginału (z diakrytykami), nie złożonego tekstu.
   */
  function highlightRanges(value, query) {
    const src = String(value == null ? '' : value);
    const toks = tokens(query);
    if (!src || !toks.length) return [];
    let folded = '';
    const origin = [];
    let i = 0;
    for (const ch of src) {
      const low = ch.toLowerCase();
      const base = SPECIAL[low] || low.normalize('NFD').replace(/[̀-ͯ]/g, '');
      for (const c of base) {
        const out = /[\p{L}\p{N}]/u.test(c) ? c : ' ';
        if (out === ' ' && (!folded || folded[folded.length - 1] === ' ')) continue;
        folded += out; origin.push(i);
      }
      i += ch.length;
    }
    folded = folded.replace(/ $/, '');
    const find = (needle) => {
      const ranges = [];
      let from = 0, at;
      while (needle && (at = folded.indexOf(needle, from)) >= 0) {
        const end = origin[at + needle.length - 1] + 1;
        ranges.push([origin[at], end]);
        from = at + needle.length;
      }
      return ranges;
    };
    const phrase = find(toks.join(' '));
    if (phrase.length) return phrase;
    const all = [];
    toks.filter((t) => t.length >= MIN_QUERY).forEach((t) => all.push(...find(t)));
    all.sort((a, b) => a[0] - b[0]);
    const merged = [];
    for (const r of all) {
      const last = merged[merged.length - 1];
      if (last && r[0] <= last[1]) { if (r[1] > last[1]) last[1] = r[1]; } else merged.push([r[0], r[1]]);
    }
    return merged;
  }

  /** Tekst pocięty na części [{text, hit}] według zakresów z highlightRanges. */
  function parts(value, query) {
    const src = String(value == null ? '' : value), out = [];
    let at = 0;
    for (const [from, to] of highlightRanges(src, query)) {
      if (from > at) out.push({ text: src.slice(at, from), hit: false });
      out.push({ text: src.slice(from, to), hit: true });
      at = to;
    }
    if (at < src.length) out.push({ text: src.slice(at), hit: false });
    return out;
  }

  return { fold, tokens, validQuery, searchUrl, isPodcast, normalizeSearch, normalizeVocab, matchWords, highlightRanges, parts, MAX_EPISODES, MAX_SHOWS, MAX_WORDS };
});
