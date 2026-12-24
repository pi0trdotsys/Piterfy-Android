/* Piterfy — płynniejsze przejścia (DJ): czysta logika, bez DOM i sieci (testy: dj-core.test.cjs).
 *
 * Wejście to cechy utworu z serwera (POST /piterfy-api/features): { bpm, bpm_conf, key (Camelot, np. "8A"), key_conf, energy 0–1,
 * intro_s, outro_s }. Z nich wychodzą trzy rzeczy:
 *   • planTransition  — jak długo i jak przenikać dwa sąsiednie utwory (używa tego crossfade.js);
 *   • flowFactor      — mnożnik wagi kandydata w inteligentnym odtwarzaniu („płynność” energii, tempa i tonacji);
 *   • energyOrder     — kolejność nadchodzących utworów po gładkiej ścieżce energii (akcja „Po energii” w kolejce).
 *
 * Zasady przejścia (te same liczby ma Android w PiterfyDjPlan):
 *   • brak cech albo niska pewność → NIC nie zmieniamy: dokładnie dzisiejsze przejście (długość z ustawień użytkownika);
 *   • duży skok energii (≥ 0,45) albo kolizja tonacji na kole Camelot → krótkie, niemal twarde cięcie (1,5 s);
 *   • tempo zgodne (±6 % albo połowa/podwójne) → przejście wyrównane do uderzeń: największy blok 16/8/4 uderzeń, który mieści się
 *     w ustawieniu użytkownika i w „outro” poprzedniego utworu;
 *   • tonacje zgodne (ta sama, sąsiednia na kole albo względna A↔B), ale tempa niezgodne albo nieznane → pełna długość z ustawień;
 *   • tempa wyraźnie różne i brak wiedzy o tonacji → krótsze przejście (połowa ustawienia, min. 2 s).
 * Długość nigdy nie przekracza ustawienia użytkownika (1–10 s). */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyDjCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const BPM_CONF = 0.6;          // poniżej tej pewności tempo jest ignorowane
  const KEY_CONF = 0.6;          // poniżej tej pewności tonacja jest ignorowana
  const BPM_TOLERANCE = 0.06;    // ±6 % (też dla połowy i podwójnego tempa)
  const ENERGY_JUMP = 0.45;      // skok energii, od którego tniemy
  const CUT_SECONDS = 1.5;       // „twarde” cięcie: krótki zjazd, bo silnik nie przechodzi bez przenikania
  const MIN_TEMPO_SECONDS = 2;   // najkrótsze przejście dla utworów o różnym tempie
  const BEAT_BLOCKS = [16, 8, 4];
  const MIN_SECONDS = 1, MAX_SECONDS = 10;
  const BPM_MIN = 60, BPM_MAX = 200;

  const num = (v) => (v === null || v === undefined || v === '' ? NaN : Number(v));
  const finite = (v) => Number.isFinite(num(v));
  const clamp = (n, lo, hi) => Math.max(lo, Math.min(hi, n));

  /** Odczyt cech (może być null / niepełny); zwraca {bpm, key, energy, outro, intro} z polami null, gdy nieużyteczne. */
  function normalize(raw) {
    if (!raw || typeof raw !== 'object') return null;
    const bpm = num(raw.bpm), bpmConf = num(raw.bpm_conf);
    const bpmOk = Number.isFinite(bpm) && bpm >= BPM_MIN && bpm <= BPM_MAX && (Number.isFinite(bpmConf) ? bpmConf : 0) >= BPM_CONF;
    const key = parseKey(raw.key), keyConf = num(raw.key_conf);
    const keyOk = !!key && (Number.isFinite(keyConf) ? keyConf : 0) >= KEY_CONF;
    const energy = num(raw.energy);
    const outro = num(raw.outro_s), intro = num(raw.intro_s);
    return {
      bpm: bpmOk ? bpm : null,
      key: keyOk ? key : null,
      energy: Number.isFinite(energy) ? clamp(energy, 0, 1) : null,
      outro: Number.isFinite(outro) && outro > 0 ? outro : null,
      intro: Number.isFinite(intro) && intro > 0 ? intro : null,
    };
  }

  /** Tonacja Camelot: "8A" → {n: 8, l: "A"}; wszystko inne daje null. */
  function parseKey(value) {
    const m = /^\s*(1[0-2]|[1-9])\s*([AaBb])\s*$/.exec(String(value == null ? '' : value));
    return m ? { n: Number(m[1]), l: m[2].toUpperCase() } : null;
  }

  /** Relacja tonacji: 'same' | 'adjacent' | 'relative' | 'clash'; null, gdy którejś nie znamy. */
  function keyRelation(a, b) {
    const ka = a && a.n ? a : parseKey(a), kb = b && b.n ? b : parseKey(b);
    if (!ka || !kb) return null;
    if (ka.n === kb.n) return ka.l === kb.l ? 'same' : 'relative';
    const d = Math.abs(ka.n - kb.n);
    if (ka.l === kb.l && (d === 1 || d === 11)) return 'adjacent';
    return 'clash';
  }
  const keysCompatible = (rel) => rel === 'same' || rel === 'adjacent' || rel === 'relative';

  /** Relacja tempa: 'match' (±6 %), 'half' (połowa albo podwójne ±6 %), 'far'; null, gdy którego nie znamy. */
  function bpmRelation(a, b) {
    const x = num(a), y = num(b);
    if (!(x > 0) || !(y > 0)) return null;
    if (Math.abs(x / y - 1) <= BPM_TOLERANCE) return 'match';
    if (Math.abs(x / (2 * y) - 1) <= BPM_TOLERANCE || Math.abs(2 * x / y - 1) <= BPM_TOLERANCE) return 'half';
    return 'far';
  }

  /** Napis przy jakości: "128 BPM · 8A" (tylko to, co pewne); pusty, gdy nic nie wiemy. */
  function label(raw) {
    const f = normalize(raw);
    if (!f) return '';
    const parts = [];
    if (f.bpm) parts.push(Math.round(f.bpm) + ' BPM');
    if (f.key) parts.push(f.key.n + f.key.l);
    return parts.join(' · ');
  }

  /**
   * Plan przejścia między dwoma sąsiednimi utworami.
   * @param from, to   surowe cechy z serwera (lub null)
   * @param base       długość z ustawień użytkownika w sekundach (1–10)
   * @returns {{kind: 'default'|'cut'|'beat'|'key'|'tempo', seconds: number, reason: string, beats?: number}}
   */
  function planTransition({ from, to, base }) {
    const setting = clamp(Number.isFinite(num(base)) ? Math.round(num(base)) : 5, MIN_SECONDS, MAX_SECONDS);
    const dflt = { kind: 'default', seconds: setting, reason: tr('brak pewnych cech — przejście bez zmian', 'no reliable features — crossfade unchanged') };
    const a = normalize(from), b = normalize(to);
    if (!a || !b) return dflt;
    const bpmRel = a.bpm && b.bpm ? bpmRelation(a.bpm, b.bpm) : null;
    const keyRel = a.key && b.key ? keyRelation(a.key, b.key) : null;
    const jump = a.energy !== null && b.energy !== null ? Math.abs(a.energy - b.energy) : null;
    if (bpmRel === null && keyRel === null && jump === null) return dflt;

    // do ogona poprzedniego utworu („outro”) nie nakładamy się głębiej niż on trwa (min. 2 s, żeby przejście miało sens)
    const cap = Math.min(setting, a.outro ? Math.max(2, a.outro) : setting);

    if (jump !== null && jump >= ENERGY_JUMP) {
      return { kind: 'cut', seconds: Math.min(cap, CUT_SECONDS), reason: tr('duży skok energii', 'big jump in energy') };
    }
    if (keyRel === 'clash') {
      return { kind: 'cut', seconds: Math.min(cap, CUT_SECONDS), reason: tr('kolizja tonacji', 'keys clash') };
    }
    if (bpmRel === 'match' || bpmRel === 'half') {
      const beat = 60 / a.bpm;
      const beats = BEAT_BLOCKS.find((n) => n * beat <= cap + 1e-9);
      if (beats) return { kind: 'beat', seconds: round1(beats * beat), beats, reason: tr('zgodne tempo — przejście na uderzeniach', 'matching tempo — crossfade on the beat') };
      return { kind: 'beat', seconds: round1(cap), reason: tr('zgodne tempo, krótkie ustawienie', 'matching tempo, short setting') };
    }
    if (keysCompatible(keyRel)) {
      return { kind: 'key', seconds: round1(cap), reason: tr('zgodne tonacje', 'matching keys') };
    }
    if (bpmRel === 'far' && keyRel === null) {
      return { kind: 'tempo', seconds: round1(Math.min(cap, Math.max(MIN_TEMPO_SECONDS, setting / 2))), reason: tr('różne tempa', 'different tempos') };
    }
    return dflt;
  }
  const round1 = (n) => Math.round(n * 10) / 10;

  /**
   * Mnożnik wagi kandydata względem ostatnio granego utworu (1 = bez wpływu). Energia i tempo ważą więcej niż tonacja.
   * Zakres 0,7–1,6; brak danych po którejś stronie = czynnik neutralny.
   */
  function flowFactor(last, candidate) {
    const a = normalize(last), b = normalize(candidate);
    if (!a || !b) return 1;
    let f = 1;
    if (a.energy !== null && b.energy !== null) {
      const closeness = 1 - Math.min(1, Math.abs(a.energy - b.energy) / 0.5);
      f *= 0.85 + 0.4 * closeness;                       // 0,85 … 1,25
    }
    if (a.bpm && b.bpm) {
      const rel = bpmRelation(a.bpm, b.bpm);
      const d = Math.abs(a.bpm - b.bpm) / b.bpm;
      f *= rel === 'match' ? 1.15 : rel === 'half' ? 1.1 : d <= 0.12 ? 1 : 0.9;
    }
    const rel = a.key && b.key ? keyRelation(a.key, b.key) : null;
    if (rel) f *= keysCompatible(rel) ? 1.08 : 0.95;
    return round2(clamp(f, 0.7, 1.6));
  }
  const round2 = (n) => Math.round(n * 100) / 100;

  /** Koszt przejścia między dwoma utworami do porządkowania (0 = idealnie gładko). */
  function stepCost(a, b) {
    let c = 0;
    if (a.energy !== null && b.energy !== null) c += Math.abs(a.energy - b.energy);
    if (a.bpm && b.bpm) {
      const rel = bpmRelation(a.bpm, b.bpm);
      c += rel === 'match' || rel === 'half' ? 0 : Math.min(1, Math.abs(a.bpm - b.bpm) / Math.max(a.bpm, b.bpm)) * 0.25;
    }
    const rel = a.key && b.key ? keyRelation(a.key, b.key) : null;
    if (rel === 'clash') c += 0.1;
    return c;
  }

  /**
   * Gładka ścieżka energii dla nadchodzących utworów.
   * @param current  cechy bieżącego utworu (może być null)
   * @param items    [{id, features, pinned}] w dotychczasowej kolejności
   * @returns {string[]} id w nowej kolejności. Utwory bez energii i przypięte zostają dokładnie na swoich miejscach;
   *          pozostałe układane są zachłannie od bieżącego, potem poprawiane zamianami sąsiadów.
   */
  function energyOrder(current, items) {
    const list = (items || []).map((item) => ({ id: item.id, pinned: !!item.pinned, f: normalize(item.features) }));
    const slots = [];                       // indeksy, w które wolno wstawiać uporządkowane utwory
    const movable = [];
    list.forEach((item, i) => {
      if (!item.pinned && item.f && item.f.energy !== null) { slots.push(i); movable.push(item); }
    });
    if (movable.length < 3) return list.map((x) => x.id);   // 0–2 utwory: nie ma czego układać

    const start = normalize(current) || null;
    const remaining = movable.slice();
    const path = [];
    let last = start && start.energy !== null ? start : null;
    if (!last) {                            // bez bieżącego: zaczynamy od utworu o najniższej energii (spokojne wejście)
      remaining.sort((a, b) => a.f.energy - b.f.energy);
      const first = remaining.shift();
      path.push(first); last = first.f;
    }
    while (remaining.length) {
      let best = 0, bestCost = Infinity;
      remaining.forEach((cand, i) => {
        const cost = stepCost(last, cand.f);
        if (cost < bestCost - 1e-9) { bestCost = cost; best = i; }
      });
      const next = remaining.splice(best, 1)[0];
      path.push(next); last = next.f;
    }
    // poprawka: zamiana sąsiadów, gdy zmniejsza łączny koszt (kilka przebiegów wystarczy dla kolejek rzędu kilkudziesięciu)
    const total = (arr) => arr.reduce((sum, item, i) => sum + stepCost(i === 0 ? (start && start.energy !== null ? start : item.f) : arr[i - 1].f, item.f), 0);
    for (let pass = 0; pass < 6; pass++) {
      let improved = false;
      for (let i = 0; i + 1 < path.length; i++) {
        const before = total(path);
        [path[i], path[i + 1]] = [path[i + 1], path[i]];
        if (total(path) < before - 1e-9) improved = true;
        else [path[i], path[i + 1]] = [path[i + 1], path[i]];
      }
      if (!improved) break;
    }
    const out = list.map((x) => x.id);
    slots.forEach((slot, i) => { out[slot] = path[i].id; });
    return out;
  }

  /** Łączny koszt kolejności (do testów i podglądu): suma kosztów kolejnych przejść, od `current`. */
  function pathCost(current, items) {
    const feats = (items || []).map((item) => normalize(item.features));
    let total = 0, prev = normalize(current);
    feats.forEach((f) => { if (f && prev) total += stepCost(prev, f); if (f) prev = f; });
    return Math.round(total * 1000) / 1000;
  }

  return { BPM_CONF, KEY_CONF, BPM_TOLERANCE, ENERGY_JUMP, CUT_SECONDS, MIN_TEMPO_SECONDS, BEAT_BLOCKS,
    normalize, parseKey, keyRelation, keysCompatible, bpmRelation, label, planTransition, flowFactor, stepCost, energyOrder, pathCost };
});
