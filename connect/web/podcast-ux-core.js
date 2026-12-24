/* Piterfy — odtwarzacz podcastów: rozdziały i pomijanie reklam. Czysta logika (bez DOM i sieci), testy: podcast-ux-core.test.cjs.
 *
 * Serwer oddaje (GET /piterfy-api/podcast/{id}/…):
 *   chapters → {chapters:[{start, title, end|null}]}                                        (sekundy)
 *   skips    → {status:'ready'|'pending'|'none', segments:[{start, end, kind, confidence, source}]}
 *              kind: sponsor | promo | intro | outro; source: chapter | transcript
 *
 * Pomijanie jest ostrożne: tylko segmenty o pewności ≥ 0,8 i tylko wtedy, gdy odtwarzanie NATURALNIE wchodzi w segment. Gdy
 * użytkownik sam przewinie w jego środek, nic nie skaczemy (chciał to usłyszeć). Każdy segment pomijamy najwyżej raz na odcinek,
 * więc „Cofnij” i ręczne przewinięcie wstecz nie wywołują pomijania ponownie.
 * Nie używa niczego nowszego niż Safari 15. */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyPodcastUxCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const MIN_CONFIDENCE = 0.8, MAX_CHAPTERS = 200, MAX_SEGMENTS = 60, MAX_TITLE = 120;
  const ENTRY_TOLERANCE = 1.5;     // s: tyle za początkiem segmentu liczy się jeszcze jako „weszliśmy naturalnie” (start odcinka)
  const MAX_STEP = 4;              // s: większy skok pozycji między odczytami to przewinięcie, nie zwykłe odtwarzanie
  const KINDS = ['sponsor', 'promo', 'intro', 'outro'];
  const AD_KINDS = ['sponsor', 'promo'];
  const ADS_KEY = 'pf-podcast-adskip', INTRO_KEY = 'pf-podcast-introskip', SHOW_ADS_PREFIX = 'pf-podcast-adskip-off:';
  const RETURN_KEY = 'pf-podcast-return', RETURN_PREF_KEY = 'pf-podcast-returnhint';
  const CHAPTER_SOURCES = ['id3', 'rss', 'notes', 'transcript'];
  const AUTO_SOURCES = ['notes', 'transcript'];   // rozdziały wyliczone przez serwer (z opisu odcinka albo z transkrypcji), nie wpisane przez autora

  const num = (v) => (v === null || v === undefined || v === '' ? null : (Number.isFinite(Number(v)) ? Number(v) : null));
  const dur = (d) => (Number.isFinite(d) && d > 0 ? d : null);

  // ── ustawienia (wartości z localStorage) ──
  /** „Pomijaj reklamy”: domyślnie włączone, wyłącza je tylko „0”. */
  const adsOn = (value) => String(value == null ? '' : value) !== '0';
  /** „Pomijaj też intro i outro”: domyślnie wyłączone, włącza je tylko „1”. */
  const introOn = (value) => String(value == null ? '' : value) === '1';
  /** „Podpowiedź powrotu po przewinięciu”: domyślnie włączona, wyłącza ją tylko „0”. */
  const returnOn = (value) => String(value == null ? '' : value) !== '0';
  /** Klucz localStorage przełącznika „Nie pomijaj reklam w tym podcaście” (`show` to klucz audycji z PiterfyPodcastCore.showKey); '' bez audycji. */
  const showAdsKey = (show) => (show ? SHOW_ADS_PREFIX + String(show) : '');
  /** Czy w tym podcaście wyłączono pomijanie reklam („1”). */
  const showAdsOff = (value) => String(value == null ? '' : value) === '1';
  /** Skuteczne „pomijaj reklamy”: ustawienie ogólne włączone i podcast nie jest wyłączony osobno. */
  const adsEffective = (globalValue, showValue) => adsOn(globalValue) && !showAdsOff(showValue);

  // ── adresy ──
  const chaptersUrl = (id) => '/piterfy-api/podcast/' + encodeURIComponent(String(id || '')) + '/chapters';
  const skipsUrl = (id) => '/piterfy-api/podcast/' + encodeURIComponent(String(id || '')) + '/skips';

  // ── rozdziały ──

  /**
   * Odpowiedź serwera → [{start, end, title}] posortowane po czasie. Bez tytułu albo z błędnym czasem odpadają, rozdziały
   * zaczynające się mniej niż 0,5 s po poprzednim są łączone (zostaje pierwszy), a koniec to początek następnego
   * (ostatni: koniec z serwera, a gdy go brak — długość odcinka, jeśli znana). `source` (id3|rss|notes|transcript, opcjonalne) zostaje,
   * a `auto` jest prawdą dla rozdziałów wyliczonych automatycznie (notes, transcript) — UI oznacza je subtelną etykietą „automatyczny”.
   */
  function normalizeChapters(body, duration) {
    const list = body && Array.isArray(body.chapters) ? body.chapters : [];
    const total = dur(duration);
    const raw = [];
    for (const c of list) {
      if (!c || typeof c !== 'object') continue;
      const start = num(c.start), title = String(c.title == null ? '' : c.title).replace(/\s+/g, ' ').trim().slice(0, MAX_TITLE);
      if (start === null || start < 0 || !title || (total !== null && start >= total)) continue;
      const source = CHAPTER_SOURCES.indexOf(c.source) >= 0 ? c.source : '';
      raw.push({ start, end: num(c.end), title, source });
    }
    raw.sort((a, b) => a.start - b.start);
    const out = [];
    for (const c of raw) {
      if (out.length && c.start - out[out.length - 1].start < 0.5) continue;
      out.push(c);
      if (out.length >= MAX_CHAPTERS) break;
    }
    return out.map((c, i) => {
      const next = out[i + 1];
      let end = next ? next.start : (c.end !== null && c.end > c.start ? c.end : total);
      if (end !== null && end <= c.start) end = null;
      return { start: c.start, end, title: c.title, source: c.source, auto: AUTO_SOURCES.indexOf(c.source) >= 0 };
    });
  }

  /** Indeks rozdziału, w którym jest `position` (ostatni, który już się zaczął; margines 0,15 s); -1 przed pierwszym albo bez rozdziałów. */
  function chapterAt(chapters, position, lead = 0.15) {
    if (!chapters || !chapters.length || !Number.isFinite(position)) return -1;
    const at = position + lead;
    let lo = 0, hi = chapters.length - 1, found = -1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      if (chapters[mid].start <= at) { found = mid; lo = mid + 1; } else hi = mid - 1;
    }
    return found;
  }

  /** Znaczniki na pasku postępu: [{percent, title}] dla rozdziałów po pierwszej sekundzie (kreska na samym początku nic nie mówi). */
  function chapterMarks(chapters, duration) {
    const total = dur(duration);
    if (!total) return [];
    return (chapters || []).filter((c) => c.start > 1 && c.start < total)
      .map((c) => ({ percent: Math.round((c.start / total) * 1000) / 10, title: c.title }));
  }

  // ── pomijanie ──

  /**
   * Odpowiedź serwera → {status:'ready'|'pending'|'none', segments:[{start, end, kind, confidence, source, key}]} posortowane po czasie.
   * Odpadają: nieznany rodzaj, koniec ≤ początek, ujemny czas, początek poza odcinkiem; koniec ponad długość odcinka jest przycinany;
   * segment nakładający się na poprzedni jest pomijany (zostaje wcześniejszy), żeby skok nigdy nie cofał pozycji.
   */
  function normalizeSkips(body, duration) {
    if (!body || typeof body !== 'object') return { status: 'none', segments: [] };
    const status = body.status === 'ready' || body.status === 'pending' ? body.status : 'none';
    const total = dur(duration);
    const raw = [];
    for (const s of Array.isArray(body.segments) ? body.segments : []) {
      if (!s || typeof s !== 'object' || KINDS.indexOf(s.kind) < 0) continue;
      const start = num(s.start);
      let end = num(s.end);
      if (start === null || end === null || start < 0 || end <= start) continue;
      if (total !== null) { if (start >= total) continue; end = Math.min(end, total); }
      const c = num(s.confidence);
      raw.push({ start, end, kind: s.kind, confidence: c === null ? 0 : Math.max(0, Math.min(1, c)), source: s.source === 'chapter' ? 'chapter' : 'transcript' });
    }
    raw.sort((a, b) => a.start - b.start);
    const segments = [];
    for (const s of raw) {
      const last = segments[segments.length - 1];
      if (last && s.start < last.end) continue;
      segments.push(Object.assign({ key: s.kind + ':' + s.start + ':' + s.end }, s));
      if (segments.length >= MAX_SEGMENTS) break;
    }
    return { status: segments.length ? 'ready' : (status === 'pending' ? 'pending' : 'none'), segments };
  }

  /** Czy ten segment wolno pominąć przy ustawieniach `opts` = {ads, intro}. */
  function eligible(segment, opts) {
    if (!segment || !(segment.confidence >= MIN_CONFIDENCE)) return false;
    if (AD_KINDS.indexOf(segment.kind) >= 0) return !!(opts && opts.ads);
    return !!(opts && opts.intro);
  }

  /** Nowy stan silnika pomijania dla odcinka. */
  const freshState = () => ({ last: NaN, done: {} });

  /**
   * Jeden krok silnika: dostaje stan, bieżącą pozycję (s), segmenty i ustawienia; zwraca {state, action}, gdzie action to
   * {segment, to} (skocz do `to`) albo null. Stan nie jest mutowany.
   *  • naturalne wejście w segment (poprzedni odczyt tuż przed początkiem, albo start odcinka) → skok na koniec segmentu;
   *  • wejście przez przewinięcie (skok pozycji o więcej niż MAX_STEP albo prosto w środek) → bez skoku, segment uznany za „załatwiony”;
   *  • segment załatwiony (pominięty lub celowo zostawiony) nie jest pomijany drugi raz.
   * Po skoku `last` ustawiamy tuż przed końcem segmentu, żeby sąsiedni segment (np. sponsor tuż przed promo) też wszedł „naturalnie”.
   */
  function step(state, position, segments, opts) {
    const prev = state || freshState();
    if (!Number.isFinite(position)) return { state: prev, action: null };
    let done = prev.done, action = null;
    for (const seg of segments || []) {
      if (position < seg.start) break;
      if (position >= seg.end || done[seg.key] || !eligible(seg, opts)) continue;
      const natural = Number.isFinite(prev.last)
        ? prev.last < seg.start && position - prev.last <= MAX_STEP && position - seg.start <= MAX_STEP
        : position - seg.start <= ENTRY_TOLERANCE;
      done = Object.assign({}, done); done[seg.key] = true;
      if (natural) action = { segment: seg, to: seg.end };
      break;
    }
    return { state: { last: action ? action.to - 0.01 : position, done }, action };
  }

  /** Oznacza segment jako załatwiony (np. po „Cofnij”), żeby nie został pominięty ponownie. */
  function markDone(state, segment) {
    const prev = state || freshState();
    const done = Object.assign({}, prev.done);
    if (segment && segment.key) done[segment.key] = true;
    return { last: prev.last, done };
  }

  /**
   * Użytkownik sam wybrał miejsce (np. rozdział w spisie treści): segmenty, które zaczynają się tuż za nim albo obejmują to miejsce,
   * uznajemy za „załatwione”, żeby nie skoczyć z nich od razu (wybrał „Sponsora” — usłyszy sponsora).
   */
  function markAround(state, segments, position) {
    const prev = state || freshState();
    if (!Number.isFinite(position)) return prev;
    const done = Object.assign({}, prev.done);
    for (const seg of segments || []) if (position >= seg.start - 0.5 && position < seg.end) done[seg.key] = true;
    return { last: NaN, done };
  }

  /** Tekst komunikatu po pominięciu. */
  function skipLabel(segment) {
    const kind = segment && segment.kind;
    if (kind === 'intro') return tr('Pominięto intro', 'Intro skipped');
    if (kind === 'outro') return tr('Pominięto outro', 'Outro skipped');
    return tr('Pominięto reklamę', 'Ad skipped');
  }


  // ── powrót do ostatniego momentu po przypadkowym przewinięciu ───────────────────────────────────────────────────
  // Gdy użytkownik SAM przewinie (pasek, rozdział, transkrypt) o ≥ 30 s w odcinku dłuższym niż 10 min, zapamiętujemy pozycję sprzed
  // skoku; przy serii szybkich przewinięć (kolejne w ciągu 15 s) zostaje ORYGINALNA pozycja sprzed serii. Skok z pomijania reklam i
  // zwykłe odtwarzanie niczego nie zapamiętują. Podpowiedź (toast + chip „Wróć do 12:03”) znika, gdy nowe miejsce zagra ≥ 60 s,
  // zmieni się odcinek albo wrócimy w okolice miejsca sprzed serii. „Wróć” można ponowić w drugą stronę („Do 45:10”).
  const JUMP_MIN = 30, JUMP_MIN_DURATION = 600, SERIES_MS = 15000, LISTENED_CLEAR = 60, EXPECT_MS = 3000, MAX_GAP_S = 20, STORE_LIMIT = 5, STORE_TTL_MS = 12 * 3600 * 1000;

  const freshWatch = (id) => ({ id: id || '', last: NaN, lastAt: 0, expect: null, anchor: null });

  /**
   * Jeden krok: obs = {id, position (s), now (ms), duration (s), playing, rate, enabled}. Zwraca {state, event}:
   * event = {type:'jump', back, here} (nowe przewinięcie do podpowiedzenia), {type:'cleared'} (podpowiedź przestała obowiązywać) albo null.
   * Stan nie jest mutowany. Pierwszy odczyt odcinka i przerwa dłuższa niż MAX_GAP_S (uśpiona karta) tylko ustawiają punkt odniesienia.
   */
  function watchStep(state, obs) {
    const prev = state || freshWatch();
    if (!obs || !Number.isFinite(obs.position)) return { state: prev, event: null };
    if (obs.id !== prev.id) {
      const next = freshWatch(obs.id);
      next.last = obs.position; next.lastAt = obs.now;
      return { state: next, event: prev.anchor ? { type: 'cleared' } : null };
    }
    const dt = (obs.now - prev.lastAt) / 1000;
    const next = { id: prev.id, last: obs.position, lastAt: obs.now, expect: prev.expect, anchor: prev.anchor };
    const clear = () => { const had = !!next.anchor; next.anchor = null; return had ? { type: 'cleared' } : null; };
    if (!obs.enabled) return { state: next, event: clear() };
    if (next.expect) {                                      // skok zlecony przez nas (pomijanie reklamy, „Wróć”): nie jest przewinięciem użytkownika
      if (obs.now > next.expect.until || Math.abs(obs.position - next.expect.to) <= 2) next.expect = null;
      if (next.expect || prev.expect) return { state: next, event: null };
    }
    if (!Number.isFinite(prev.last) || !(dt >= 0) || dt > MAX_GAP_S) return { state: next, event: null };
    const rate = obs.rate > 0 ? obs.rate : 1;
    const expected = prev.last + (obs.playing ? Math.min(dt, 5) * rate : 0);
    const drift = obs.position - expected;
    if (Math.abs(drift) >= JUMP_MIN && obs.duration > JUMP_MIN_DURATION) {
      const series = !!prev.anchor && obs.now - prev.anchor.at <= SERIES_MS;
      const back = series ? prev.anchor.back : prev.last;
      if (Math.abs(obs.position - back) < JUMP_MIN) return { state: next, event: clear() };     // wróciliśmy tam, skąd zaczęła się seria
      next.anchor = { back, here: obs.position, at: obs.now, listened: 0, swapped: series ? prev.anchor.swapped : false };
      return { state: next, event: { type: 'jump', back, here: obs.position } };
    }
    if (next.anchor && obs.playing) {
      const delta = obs.position - prev.last;
      if (delta > 0 && delta < 10) next.anchor = Object.assign({}, next.anchor, { listened: next.anchor.listened + delta });
      if (next.anchor.listened >= LISTENED_CLEAR) return { state: next, event: clear() };
    }
    return { state: next, event: null };
  }

  /** Zaznacza, że zaraz skoczymy sami na `to` (pomijanie reklamy, „Cofnij”, „Wróć”): ten skok nie jest przewinięciem użytkownika. */
  function watchExpect(state, to, now) {
    const prev = state || freshWatch();
    return Object.assign({}, prev, { expect: { to, until: now + EXPECT_MS } });
  }

  /** „Wróć” / „Do …”: zwraca {state, target} (pozycja, na którą trzeba skoczyć) albo {state, target: null}, gdy nie ma podpowiedzi. */
  function watchSwap(state, now) {
    const prev = state || freshWatch();
    const a = prev.anchor;
    if (!a) return { state: prev, target: null };
    const next = Object.assign({}, prev, { anchor: { back: a.here, here: a.back, at: now, listened: 0, swapped: !a.swapped }, expect: { to: a.back, until: now + EXPECT_MS } });
    return { state: next, target: a.back };
  }

  /** Teksty podpowiedzi: pierwszy skok „Wróć do 12:03” (toast: „Przewinięto do 45:10”), po powrocie w drugą stronę „Do 45:10”. */
  function returnLabels(anchor) {
    if (!anchor) return null;
    const back = clock(anchor.back), here = clock(anchor.here);
    return anchor.swapped
      ? { chip: tr('Do ', 'To ') + back, toast: tr('Wróciłeś do ', 'You are back at ') + here, action: tr('Do ', 'To ') + back, chipTitle: tr('Skocz z powrotem do ', 'Jump back to ') + back }
      : { chip: tr('Wróć do ', 'Back to ') + back, toast: tr('Przewinięto do ', 'Skipped to ') + here, action: tr('Wróć do ', 'Back to ') + back, chipTitle: tr('Wróć do miejsca sprzed przewinięcia (', 'Go back to where you were before skipping (') + back + ')' };
  }

  // ── zapamiętanie w localStorage: {id: {back, here, at, swapped}}, kilka ostatnich odcinków ─────────────────────────
  /** Tekst z pamięci → obiekt {id: {back, here, at, swapped}} (śmieci i zbyt stare wpisy odpadają). */
  function unpackReturns(text, now) {
    let data = null;
    try { data = JSON.parse(String(text || 'null')); } catch (_) { data = null; }
    const out = {};
    if (!data || typeof data !== 'object' || Array.isArray(data)) return out;
    for (const id of Object.keys(data)) {
      const v = data[id];
      if (!v || typeof v !== 'object') continue;
      const back = num(v.back), here = num(v.here), at = num(v.at);
      if (back === null || here === null || at === null || back < 0 || here < 0 || now - at > STORE_TTL_MS) continue;
      out[id] = { back, here, at, swapped: v.swapped === true };
    }
    return out;
  }
  /** Zapisuje (albo usuwa, gdy `anchor` = null) podpowiedź odcinka; zostaje najwyżej STORE_LIMIT najnowszych. Zwraca tekst do localStorage. */
  function packReturns(text, id, anchor, now) {
    const map = unpackReturns(text, now);
    if (!id) return JSON.stringify(map);
    if (anchor) map[id] = { back: Math.round(anchor.back * 10) / 10, here: Math.round(anchor.here * 10) / 10, at: Math.round(anchor.at), swapped: !!anchor.swapped };
    else delete map[id];
    const ids = Object.keys(map).sort((a, b) => map[b].at - map[a].at).slice(0, STORE_LIMIT);
    const out = {};
    ids.forEach((k) => { out[k] = map[k]; });
    return JSON.stringify(out);
  }
  /** Zapamiętana podpowiedź odcinka, o ile wznowiliśmy go w okolicy miejsca, do którego przewinięto (±5 s); inaczej null. */
  function pickReturn(text, id, position, now) {
    const v = unpackReturns(text, now)[id];
    if (!v || !Number.isFinite(position) || Math.abs(position - v.here) > 5) return null;
    return { back: v.back, here: v.here, at: v.at, listened: 0, swapped: v.swapped };
  }
  /** Stan nasłuchu z odtworzoną podpowiedzią (po wznowieniu odcinka). */
  const watchWith = (state, anchor) => Object.assign({}, state || freshWatch(), { anchor });

  const POLL = [10000, 20000, 30000, 60000, 60000];
  /** Po ilu ms znowu zapytać o rozdziały/pomijanie, które serwer jeszcze liczy (`attempt` od 0); null = dość czekania. */
  const nextPollMs = (attempt) => (attempt >= 0 && attempt < POLL.length ? POLL[attempt] : null);

  /** Czas jako m:ss albo h:mm:ss. */
  function clock(seconds) {
    const n = Math.max(0, Math.floor(Number(seconds) || 0));
    const h = Math.floor(n / 3600), m = Math.floor((n % 3600) / 60), s = n % 60;
    return h ? h + ':' + String(m).padStart(2, '0') + ':' + String(s).padStart(2, '0') : m + ':' + String(s).padStart(2, '0');
  }

  /** Łączny czas pominiętych/wykrytych reklam do jednego zdania („3 reklamy · 4:20”) albo ''. */
  function adSummary(segments) {
    const ads = (segments || []).filter((s) => AD_KINDS.indexOf(s.kind) >= 0 && s.confidence >= MIN_CONFIDENCE);
    if (!ads.length) return '';
    const total = ads.reduce((n, s) => n + (s.end - s.start), 0);
    const n = ads.length;
    const word = tr(n === 1 ? 'reklama' : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 10 || n % 100 >= 20) ? 'reklamy' : 'reklam', n === 1 ? 'ad' : 'ads');
    return n + ' ' + word + ' · ' + clock(total);
  }

  return { MIN_CONFIDENCE, ADS_KEY, INTRO_KEY, KINDS, CHAPTER_SOURCES, adsOn, introOn, showAdsKey, showAdsOff, adsEffective, markAround, RETURN_KEY, RETURN_PREF_KEY, returnOn,
    freshWatch, watchStep, watchExpect, watchSwap, watchWith, returnLabels, packReturns, unpackReturns, pickReturn, chaptersUrl, skipsUrl, normalizeChapters, chapterAt, chapterMarks,
    normalizeSkips, eligible, freshState, step, markDone, skipLabel, nextPollMs, clock, adSummary };
});
