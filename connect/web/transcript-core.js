/* Piterfy — transkrypcje podcastów: czysta logika (bez DOM i sieci), testy: transcript-core.test.cjs.
 *
 * Serwer (GET /piterfy-api/transcript/{id}) oddaje {v:1, id, language, source, type, timed, segments:[{s, e, t, who}]}; `timed:false`
 * znaczy zwykły tekst bez czasów (segmenty to akapity). Tutaj: weryfikacja i normalizacja odpowiedzi, aktywny segment po pozycji
 * (wyszukiwanie binarne), wyszukiwanie w tekście bez względu na wielkość liter i polskie znaki (z zachowaniem pozycji w ORYGINALNYM
 * tekście do podświetlenia), nawigacja po trafieniach, wyniki globalnego wyszukiwania i formatowanie czasu. */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyTranscriptCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';

  const MAX_SEGMENTS = 4000, MAX_TEXT = 2000, MAX_RESULTS = 30, MIN_QUERY = 2;
  const SPECIAL = { 'ł': 'l', 'Ł': 'l', 'đ': 'd', 'Đ': 'd', 'ø': 'o', 'Ø': 'o', 'ß': 'ss', 'æ': 'ae', 'Æ': 'ae', 'œ': 'oe', 'Œ': 'oe', 'ı': 'i' };

  const finite = (v) => (v === null || v === undefined || v === '' ? null : (Number.isFinite(Number(v)) ? Number(v) : null));

  /**
   * Odpowiedź serwera → {timed, language, type, segments:[{s, e, t, who}]} albo null, gdy niczego użytecznego nie ma.
   * Segmenty bez tekstu odpadają, czasy muszą być rosnące (przy timed) — sortujemy; długie teksty są przycinane.
   */
  function normalize(body) {
    if (!body || typeof body !== 'object' || !Array.isArray(body.segments)) return null;
    let segments = [];
    for (const raw of body.segments) {
      if (!raw || typeof raw !== 'object') continue;
      const t = String(raw.t == null ? '' : raw.t).replace(/\s+/g, ' ').trim().slice(0, MAX_TEXT);
      if (!t) continue;
      const s = finite(raw.s), e = finite(raw.e);
      segments.push({ s: s !== null && s >= 0 ? s : null, e: e !== null && e >= 0 ? e : null, t, who: raw.who ? String(raw.who).slice(0, 60) : null });
      if (segments.length >= MAX_SEGMENTS) break;
    }
    if (!segments.length) return null;
    const timed = body.timed !== false && segments.every((x) => x.s !== null) ? true : false;
    if (timed) segments.sort((a, b) => a.s - b.s);
    else segments = segments.map((x) => ({ s: null, e: null, t: x.t, who: x.who }));
    return { timed, language: body.language ? String(body.language).slice(0, 12) : '', type: body.type ? String(body.type).slice(0, 40) : '', segments };
  }

  /** Indeks aktywnego segmentu (ostatni, który zaczął się najpóźniej w `position` sekund); -1 przed pierwszym albo bez czasów. */
  function activeIndex(segments, position, lead = 0.15) {
    if (!segments || !segments.length || !Number.isFinite(position) || segments[0].s === null) return -1;
    const at = position + lead;
    let lo = 0, hi = segments.length - 1, found = -1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      if (segments[mid].s <= at) { found = mid; lo = mid + 1; } else hi = mid - 1;
    }
    return found;
  }

  /** Mapa złożenia: tekst bez wielkości liter i znaków diakrytycznych + indeks pierwotnego znaku dla każdego znaku wyniku. */
  function foldMap(text) {
    const src = String(text == null ? '' : text);
    let out = '';
    const map = [];
    let i = 0;
    for (const ch of src) {             // for…of idzie po punktach kodowych (emoji = jeden znak, ale 2 jednostki indeksu)
      const units = ch.length;
      let piece = SPECIAL[ch] !== undefined ? SPECIAL[ch] : ch.normalize('NFKD').replace(/[̀-ͯ]/g, '').toLowerCase();
      for (let k = 0; k < piece.length; k++) { out += piece[k]; map.push(i); }
      i += units;
    }
    return { folded: out, map };
  }
  const fold = (text) => foldMap(text).folded;

  /** Czy zapytanie jest dość długie, żeby szukać (min. 2 znaki po złożeniu i przycięciu). */
  const validQuery = (q) => fold(String(q == null ? '' : q).trim()).replace(/\s+/g, ' ').length >= MIN_QUERY;

  /** Trafienia w jednym tekście: [[start, end)] w indeksach oryginału; bez nakładania się. */
  function findInText(text, query) {
    const q = fold(String(query == null ? '' : query).trim()).replace(/\s+/g, ' ');
    if (q.length < MIN_QUERY) return [];
    const { folded, map } = foldMap(text);
    const ranges = [];
    let from = 0;
    while (from <= folded.length - q.length) {
      const at = folded.indexOf(q, from);
      if (at < 0) break;
      const start = map[at], last = map[at + q.length - 1];
      // koniec = początek następnego znaku oryginału po ostatnim dopasowanym (obejmuje znak złożony z kilku jednostek)
      const end = at + q.length < map.length ? map[at + q.length] : String(text).length;
      ranges.push([start, Math.max(end, last + 1)]);
      from = at + q.length;
    }
    return ranges;
  }

  /** Trafienia w segmentach: [{index, ranges}] w kolejności segmentów; `total` to liczba wszystkich trafień. */
  function findMatches(segments, query) {
    const hits = [];
    let total = 0;
    (segments || []).forEach((seg, index) => {
      const ranges = findInText(seg.t, query);
      if (ranges.length) { hits.push({ index, ranges }); total += ranges.length; }
    });
    return { hits, total };
  }

  /** Płaska lista trafień {index, range} do nawigacji „następne / poprzednie”. */
  function flatten(matches) {
    const out = [];
    for (const hit of (matches && matches.hits) || []) hit.ranges.forEach((range, k) => out.push({ index: hit.index, range, k }));
    return out;
  }

  /** Kolejne trafienie po `current` (-1 = od początku); cyklicznie. `dir` = 1 (dalej) albo -1 (wstecz). Zwraca -1, gdy nie ma trafień. */
  function stepMatch(count, current, dir = 1) {
    if (!(count > 0)) return -1;
    if (current < 0 || current >= count) return dir < 0 ? count - 1 : 0;
    return (current + (dir < 0 ? -1 : 1) + count) % count;
  }

  /** Pierwsze trafienie od pozycji odtwarzania (żeby „szukaj” zaczynało od tego, co teraz słychać); -1 bez trafień. */
  function firstFrom(segments, flat, position) {
    if (!flat.length) return -1;
    if (!segments || !segments.length || segments[0].s === null || !Number.isFinite(position)) return 0;
    const at = activeIndex(segments, position);
    const found = flat.findIndex((m) => m.index >= Math.max(0, at));
    return found < 0 ? 0 : found;
  }

  /** Dzieli tekst na kawałki {text, hit} wg zakresów (posortowanych, bez nakładania); zakresy poza tekstem są przycinane. */
  function parts(text, ranges) {
    const src = String(text == null ? '' : text);
    const out = [];
    let at = 0;
    for (const [a, b] of (ranges || []).slice().sort((x, y) => x[0] - y[0])) {
      const start = Math.max(at, Math.min(a, src.length)), end = Math.min(src.length, Math.max(b, start));
      if (end <= start) continue;
      if (start > at) out.push({ text: src.slice(at, start), hit: false });
      out.push({ text: src.slice(start, end), hit: true });
      at = end;
    }
    if (at < src.length) out.push({ text: src.slice(at), hit: false });
    return out.length ? out : [{ text: src, hit: false }];
  }

  /** Czas jako m:ss albo h:mm:ss. */
  function clock(seconds) {
    const n = Math.max(0, Math.floor(Number(seconds) || 0));
    const h = Math.floor(n / 3600), m = Math.floor((n % 3600) / 60), s = n % 60;
    return h ? h + ':' + String(m).padStart(2, '0') + ':' + String(s).padStart(2, '0') : m + ':' + String(s).padStart(2, '0');
  }

  /** Czy przy segmencie `i` pokazać nazwę mówcy (zmienił się względem poprzedniego). */
  const showSpeaker = (segments, i) => !!(segments[i] && segments[i].who && (i === 0 || segments[i - 1].who !== segments[i].who));

  /** Wyniki globalnego wyszukiwania: [{id, title, show, s, snippet}], max 30, bez wpisów bez id lub fragmentu. */
  function normalizeResults(body) {
    const list = body && Array.isArray(body.results) ? body.results : [];
    const out = [];
    for (const r of list) {
      if (!r || !r.id) continue;
      const snippet = String(r.snippet == null ? '' : r.snippet).replace(/\s+/g, ' ').trim().slice(0, 400);
      if (!snippet) continue;
      const s = finite(r.s);
      out.push({ id: String(r.id), title: String(r.title || 'Odcinek').slice(0, 160), show: String(r.show || '').slice(0, 120), s: s !== null && s >= 0 ? s : null, snippet });
      if (out.length >= MAX_RESULTS) break;
    }
    return out;
  }

  /** Argumenty dla PiterfyLibrary.play(songs, index, position): odcinek z wyniku, start w sekundach (min. 0, 2 s wcześniej niż trafienie). */
  function playArgs(result) {
    const start = result && result.s !== null && result.s !== undefined ? Math.max(0, result.s - 2) : 0;
    return { songs: [{ id: result.id }], index: 0, position: start };
  }

  /** Adres wyszukiwania (zapytanie zakodowane, limit 1–30). */
  function searchUrl(q, limit = MAX_RESULTS) {
    const n = Math.max(1, Math.min(MAX_RESULTS, Math.floor(Number(limit) || MAX_RESULTS)));
    return '/piterfy-api/transcript/search?q=' + encodeURIComponent(String(q || '').trim()) + '&limit=' + n;
  }

  return { MAX_SEGMENTS, MIN_QUERY, normalize, activeIndex, foldMap, fold, validQuery, findInText, findMatches, flatten, stepMatch, firstFrom,
    parts, clock, showSpeaker, normalizeResults, playArgs, searchUrl };
});
