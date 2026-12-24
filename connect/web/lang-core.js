/* Piterfy — tryb nauki języków w transkrypcie podcastów: czysta logika (bez DOM i sieci), testy: lang-core.test.cjs.
 *
 * Serwer (osobny fork, kontrakt dosłownie):
 *   GET  /piterfy-api/lang/lookup?word=&sentence=&from=&to=pl → {word, from, to, translation, alternatives:[…], status: ready|unavailable}
 *   GET  /piterfy-api/vocab → {items:[{id, word, translation, sentence, lang, episode, startMs, added, due, interval, ease, reps}], due:N}
 *   POST /piterfy-api/vocab {action:"add", word, translation, sentence, lang, episode, startMs} | {action:"remove", id} | {action:"review", id, grade:0-5}
 *
 * Tu: wyznaczanie słowa pod palcem (granice słów, apostrof, łącznik, ślady elizji w francuskim i włoskim, znaki diakrytyczne), pętla A–B
 * (zdanie albo rozdział; automat bez zegara i bez DOM), normalizacja odpowiedzi serwera i oceny powtórek. Bez lookbehind i bez API
 * nowszych niż Safari 15 (iPad mini 4). */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyLangCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const MODE_KEY = 'pf-lang-mode';
  const MAX_WORD = 60, MAX_TEXT = 600, MAX_ITEMS = 2000, MAX_ALTERNATIVES = 6;
  const LETTER = /[\p{L}\p{M}]/u, DIGIT = /\p{N}/u;
  const APOSTROPHES = "'’ʼ`´";
  const HYPHENS = '-‐‑';
  // języki z elizją (l'homme, dell'arte, qu'il): cząstka przed apostrofem nie jest samodzielnym słowem do sprawdzenia
  const ELISION_LANGS = ['fr', 'it', 'ca', 'oc'];
  const ELISION_LONG = ['qu', 'jusqu', 'lorsqu', 'puisqu', 'quoiqu', 'quelqu', 'presqu', 'dell', 'nell', 'sull', 'dall', 'all', 'coll', 'quest', 'quell', 'bell', 'grand', 'tutt', 'senz', 'anch', 'nient', 'com'];

  const isLetter = (ch) => !!ch && LETTER.test(ch);
  const isDigit = (ch) => !!ch && DIGIT.test(ch) && !LETTER.test(ch);
  const isApostrophe = (ch) => !!ch && APOSTROPHES.indexOf(ch) >= 0;
  const isHyphen = (ch) => !!ch && HYPHENS.indexOf(ch) >= 0;
  const baseLang = (lang) => String(lang || '').trim().toLowerCase().split(/[-_]/)[0].slice(0, 3);

  /** Znak „wewnątrz słowa”: litera, cyfra albo apostrof/łącznik otoczony literami. */
  function inWord(chars, i) {
    const ch = chars[i];
    if (isLetter(ch) || isDigit(ch)) return true;
    if (isApostrophe(ch) || isHyphen(ch)) return isLetter(chars[i - 1]) && isLetter(chars[i + 1]);
    return false;
  }

  /**
   * Słowo w `text` przy znaku o indeksie `offset` (jednostki UTF-16, jak w DOM) → {word, start, end} (koniec wyłączny) albo null,
   * gdy pod tym miejscem nie ma słowa (spacja, interpunkcja, sama liczba). Kliknięcie tuż za ostatnią literą też trafia w to słowo.
   * W języku z elizją (fr, it, ca) „l'homme” to dwa miejsca: cząstka „l'” i słowo „homme”; w pozostałych apostrof zostaje w słowie
   * (don't, it's, O'Brien), a łącznik łączy („peut-être”, „Baden-Württemberg”).
   */
  function wordAt(text, offset, lang) {
    const src = String(text == null ? '' : text);
    if (!src || !Number.isFinite(Number(offset)) || Number(offset) < 0) return null;
    const chars = Array.from(src);
    // indeksy w jednostkach UTF-16 → indeksy znaków (punktów kodowych)
    const starts = [];
    let unit = 0;
    for (const ch of chars) { starts.push(unit); unit += ch.length; }
    let at = starts.length - 1;
    for (let i = 0; i < starts.length; i++) { if (starts[i] + chars[i].length > offset) { at = i; break; } }
    if (!inWord(chars, at)) {
      if (at > 0 && inWord(chars, at - 1) && Number(offset) >= starts[at]) at -= 1;        // tuż za słowem
      else return null;
    }
    let from = at, to = at;
    while (from > 0 && inWord(chars, from - 1)) from--;
    while (to < chars.length - 1 && inWord(chars, to + 1)) to++;
    // elizja: dzielimy po apostrofie, gdy cząstka przed nim jest krótka (l', d', j', qu'…)
    if (ELISION_LANGS.indexOf(baseLang(lang)) >= 0) {
      for (let i = from + 1; i < to; i++) {
        if (!isApostrophe(chars[i])) continue;
        const particle = chars.slice(from, i).join('').toLowerCase();
        if (particle.length <= 2 || ELISION_LONG.indexOf(particle) >= 0) {
          if (at <= i) to = i;           // klik w cząstce: samo „l'”
          else from = i + 1;             // klik w słowie po apostrofie: samo „homme”
          break;
        }
      }
    }
    const word = chars.slice(from, to + 1).join('');
    if (!word || !Array.from(word).some(isLetter) || Array.from(word).length > MAX_WORD) return null;
    const startUnit = starts[from], endUnit = starts[to] + chars[to].length;
    return { word, start: startUnit, end: endUnit };
  }

  /** Wszystkie słowa zdania po kolei: [{word, start, end}] (te same granice co `wordAt`; liczby i interpunkcja pomijane). */
  function wordsOf(text, lang) {
    const src = String(text == null ? '' : text);
    const out = [];
    let i = 0;
    while (i < src.length) {
      const found = wordAt(src, i, lang);
      if (found && found.start >= i && found.end > i) { out.push(found); i = found.end; } else i += 1;     // start < i: to słowo sprzed i
    }
    return out;
  }

  /** Słowo obok `word` (z `wordsOf`) w kierunku `dir` (1 dalej, -1 wstecz) albo null na krańcu zdania; bez `word` zaczyna od brzegu. */
  function neighbourWord(text, word, dir, lang) {
    const list = wordsOf(text, lang);
    if (!list.length) return null;
    if (!word) return dir < 0 ? list[list.length - 1] : list[0];
    const at = list.findIndex((w) => w.start === word.start);
    if (at < 0) return list[0];
    return list[at + (dir < 0 ? -1 : 1)] || null;
  }

  /** Zdanie z podświetlonym słowem: [{text, hit}] (słowo w pierwszym wystąpieniu od `start`, gdy znamy miejsce). */
  function highlightWord(sentence, word, start) {
    const text = String(sentence == null ? '' : sentence);
    const w = String(word == null ? '' : word);
    if (!w) return [{ text, hit: false }];
    const at = Number.isFinite(start) && start >= 0 && text.slice(start, start + w.length) === w ? start : text.toLowerCase().indexOf(w.toLowerCase());
    if (at < 0) return [{ text, hit: false }];
    const out = [];
    if (at > 0) out.push({ text: text.slice(0, at), hit: false });
    out.push({ text: text.slice(at, at + w.length), hit: true });
    if (at + w.length < text.length) out.push({ text: text.slice(at + w.length), hit: false });
    return out;
  }

  // ── tryb nauki (zapamiętany) ─────────────────────────────────────────────────────────────────────────────────
  const modeOn = (stored) => stored === '1';

  // ── adresy i odpowiedzi serwera ──────────────────────────────────────────────────────────────────────────────
  const langCode = (lang, fallback) => { const c = baseLang(lang); return /^[a-z]{2,3}$/.test(c) ? c : (fallback || ''); };

  function lookupUrl(word, sentence, from, to) {
    const w = String(word == null ? '' : word).trim().slice(0, MAX_WORD);
    const s = String(sentence == null ? '' : sentence).replace(/\s+/g, ' ').trim().slice(0, MAX_TEXT);
    return '/piterfy-api/lang/lookup?word=' + encodeURIComponent(w) + '&sentence=' + encodeURIComponent(s)
      + '&from=' + encodeURIComponent(langCode(from, '')) + '&to=' + encodeURIComponent(langCode(to, 'pl'));
  }

  const cleanText = (v, max) => String(v == null ? '' : v).replace(/\s+/g, ' ').trim().slice(0, max);

  /** Odpowiedź lookup → {word, from, to, translation, alternatives, status} albo null (nie obiekt). Bez tłumaczenia status to „unavailable”. */
  function normalizeLookup(body) {
    if (!body || typeof body !== 'object') return null;
    const translation = cleanText(body.translation, 200);
    const seen = new Set([translation.toLowerCase()]);
    const alternatives = [];
    for (const raw of Array.isArray(body.alternatives) ? body.alternatives : []) {
      const t = cleanText(raw, 120);
      if (!t || seen.has(t.toLowerCase())) continue;
      seen.add(t.toLowerCase()); alternatives.push(t);
      if (alternatives.length >= MAX_ALTERNATIVES) break;
    }
    const ready = body.status === 'ready' && !!translation;
    return { word: cleanText(body.word, MAX_WORD), from: langCode(body.from, ''), to: langCode(body.to, 'pl'), translation, alternatives, status: ready ? 'ready' : 'unavailable' };
  }

  /** Czas z serwera (liczba sekund, liczba ms albo tekst ISO) → ms od 1970 albo null. */
  function toMs(value) {
    if (value === null || value === undefined || value === '') return null;
    if (typeof value === 'number' || /^\d+(\.\d+)?$/.test(String(value))) {
      const n = Number(value);
      if (!Number.isFinite(n) || n <= 0) return null;
      return n < 1e11 ? Math.round(n * 1000) : Math.round(n);
    }
    const t = Date.parse(String(value));
    return Number.isFinite(t) ? t : null;
  }

  /** Odpowiedź vocab → {items, due} (items: id, word, translation, sentence, lang, episode, startMs, added, due, interval, ease, reps), posortowane wg terminu. */
  function normalizeVocab(body, nowMs) {
    const now = Number.isFinite(nowMs) ? nowMs : Date.now();
    const list = body && Array.isArray(body.items) ? body.items : [];
    const items = [];
    for (const raw of list) {
      if (!raw || typeof raw !== 'object' || raw.id === undefined || raw.id === null || raw.id === '') continue;
      const word = cleanText(raw.word, MAX_WORD);
      if (!word) continue;
      const start = Number(raw.startMs);
      items.push({
        id: String(raw.id), word, translation: cleanText(raw.translation, 200), sentence: cleanText(raw.sentence, MAX_TEXT),
        lang: langCode(raw.lang, ''), episode: raw.episode ? String(raw.episode).slice(0, 80) : '',
        startMs: Number.isFinite(start) && start >= 0 ? Math.round(start) : null,
        added: toMs(raw.added), due: toMs(raw.due), interval: Number(raw.interval) || 0, ease: Number(raw.ease) || 0, reps: Number(raw.reps) || 0,
      });
      if (items.length >= MAX_ITEMS) break;
    }
    items.sort((a, b) => (a.due === null ? 0 : a.due) - (b.due === null ? 0 : b.due));
    const counted = dueItems(items, now).length;
    const declared = body && Number.isFinite(Number(body.due)) && Number(body.due) >= 0 ? Math.floor(Number(body.due)) : null;
    return { items, due: declared !== null ? declared : counted };
  }

  /** Karty do powtórki teraz: termin minął albo go nie ma (nowa karta), od najstarszego terminu. */
  function dueItems(items, nowMs) {
    const now = Number.isFinite(nowMs) ? nowMs : Date.now();
    return (items || []).filter((i) => i.due === null || i.due <= now);
  }

  /** Czy słowo jest już na liście (wg języka i słowa bez wielkości liter). */
  function hasWord(items, word, lang) {
    const w = String(word || '').toLowerCase(), l = langCode(lang, '');
    return (items || []).some((i) => i.word.toLowerCase() === w && (!l || !i.lang || i.lang === l));
  }

  const vocabUrl = () => '/piterfy-api/vocab';
  function addBody(entry) {
    return {
      action: 'add', word: cleanText(entry.word, MAX_WORD), translation: cleanText(entry.translation, 200), sentence: cleanText(entry.sentence, MAX_TEXT),
      lang: langCode(entry.lang, ''), episode: entry.episode ? String(entry.episode).slice(0, 80) : '',
      startMs: Number.isFinite(Number(entry.startMs)) && Number(entry.startMs) >= 0 ? Math.round(Number(entry.startMs)) : 0,
    };
  }
  const removeBody = (id) => ({ action: 'remove', id: String(id) });
  const reviewBody = (id, grade) => ({ action: 'review', id: String(id), grade: gradeValue(grade) });

  // oceny: Znów / Trudne / Dobrze / Łatwe → 0 / 3 / 4 / 5
  const GRADES = [
    { key: 'again', label: tr('Znów', 'Again'), grade: 0 },
    { key: 'hard', label: tr('Trudne', 'Hard'), grade: 3 },
    { key: 'good', label: tr('Dobrze', 'Good'), grade: 4 },
    { key: 'easy', label: tr('Łatwe', 'Easy'), grade: 5 },
  ];
  function gradeValue(input) {
    const found = GRADES.find((g) => g.key === input || g.label === input || g.grade === input);
    if (found) return found.grade;
    const n = Math.round(Number(input));
    return Number.isFinite(n) ? Math.max(0, Math.min(5, n)) : 0;
  }

  // ── pętla A–B: zdanie albo rozdział ──────────────────────────────────────────────────────────────────────────
  const LOOP_LEAD = 0.1, LOOP_SLACK = 1.5, LOOP_PENDING_MS = 900, LOOP_FIRST_MS = 1800;
  const finite = (v) => (v === null || v === undefined || v === '' ? null : (Number.isFinite(Number(v)) ? Number(v) : null));

  /** Region pętli dla zdania `index` (segmenty z transcript-core: {s, e, t}); koniec = e, a bez niego początek następnego zdania. */
  function sentenceRegion(segments, index, duration) {
    const seg = segments && segments[index];
    if (!seg || finite(seg.s) === null) return null;
    const start = Number(seg.s);
    let end = finite(seg.e);
    if (end === null || end <= start) { const next = segments[index + 1]; end = next && finite(next.s) !== null && Number(next.s) > start ? Number(next.s) : null; }
    if (end === null) { const total = finite(duration); end = total !== null && total > start ? Math.min(total, start + 8) : start + 6; }
    if (end - start < 0.4) return null;
    return { kind: 'sentence', n: index + 1, start, end };
  }

  /** Region pętli dla rozdziału, w którym jest `position` (rozdziały z podcast-ux-core: {start, end|null, title}); null bez rozdziałów. */
  function chapterRegion(chapters, position, duration) {
    const list = chapters || [];
    if (!list.length || !Number.isFinite(position)) return null;
    let found = -1;
    for (let i = 0; i < list.length; i++) { if (list[i].start <= position + 0.15) found = i; else break; }
    if (found < 0) found = 0;
    const c = list[found];
    const next = list[found + 1];
    let end = finite(c.end);
    if (next && (end === null || end > next.start)) end = next.start;
    if (end === null) end = finite(duration);
    if (end === null || end - c.start < 1) return null;
    return { kind: 'chapter', n: found + 1, start: c.start, end, title: c.title || '' };
  }

  /** Nowa pętla; pierwszy przebieg to ×1. Pozycja zaraz po przewinięciu do początku bywa jeszcze stara, więc przez chwilę jej nie oceniamy. */
  const startLoop = (region, nowMs) => ({ region, plays: 1, pending: { until: (Number(nowMs) || 0) + LOOP_FIRST_MS } });

  /**
   * Jeden krok pętli przy pozycji `position` (s) i zegarze `nowMs`. Zwraca {state, action}: action to null, {type:'seek', to} (koniec
   * przebiegu: wracamy na początek) albo {type:'exit', reason:'outside'} (użytkownik sam przewinął poza pętlę). Pauza nic nie zmienia.
   */
  function loopStep(state, position, nowMs, playing) {
    if (!state || !state.region || !Number.isFinite(position)) return { state, action: null };
    const { start, end } = state.region;
    const now = Number(nowMs) || 0;
    let next = state;
    if (state.pending) {
      const inside = position >= start - 0.5 && position < end - LOOP_LEAD;
      if (inside) next = Object.assign({}, state, { pending: null });
      else if (now < state.pending.until) return { state, action: null };            // odtwarzacz jeszcze nie dojechał na początek
      else next = Object.assign({}, state, { pending: null });
    }
    if (playing === false) return { state: next, action: null };
    if (position < start - LOOP_SLACK || position > end + LOOP_SLACK) return { state: next, action: { type: 'exit', reason: 'outside' } };
    if (position >= end - LOOP_LEAD) {
      return { state: Object.assign({}, next, { plays: next.plays + 1, pending: { until: now + LOOP_PENDING_MS } }), action: { type: 'seek', to: start } };
    }
    return { state: next, action: null };
  }

  /** Napis wskaźnika: „Pętla: zdanie 3 ×2”, „Pętla: rozdział 2 ×1”. */
  function loopLabel(state) {
    if (!state || !state.region) return '';
    const r = state.region;
    return tr('Pętla: ', 'Loop: ') + (r.kind === 'chapter' ? tr('rozdział', 'chapter') : tr('zdanie', 'sentence')) + ' ' + r.n + ' ×' + state.plays;
  }

  /** Odcinek na wynik wyszukiwania/odtwarzania zdania: argumenty PiterfyLibrary.play (2 s przed zdaniem). */
  function playArgs(episode, startMs) {
    const s = Number(startMs);
    return { songs: [{ id: String(episode) }], index: 0, position: Number.isFinite(s) && s > 0 ? Math.max(0, s / 1000 - 1) : 0 };
  }

  return { MODE_KEY, GRADES, wordAt, wordsOf, neighbourWord, highlightWord, modeOn, langCode, lookupUrl, normalizeLookup, toMs, normalizeVocab, dueItems, hasWord, vocabUrl, addBody, removeBody, reviewBody,
    gradeValue, sentenceRegion, chapterRegion, startLoop, loopStep, loopLabel, playArgs };
});
