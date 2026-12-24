/* Piterfy — odtwarzacz podcastów (strona): prędkość odtwarzania per audycja i wspólna kolejka „Do posłuchania” przez wszystkie audycje.
 * Czysta logika bez DOM (testy: podcast-core.test.cjs). Interfejs i zapis: podcast.js.
 *
 * Prędkość: 0,8×–3,0× w krokach co 0,05, zapamiętana osobno dla każdej audycji (klucz z nazwy audycji), poza podcastami zawsze 1×.
 * Kolejka: do 100 odcinków; dodaj (na koniec albo jako następny), usuń, przesuń, „zagrane znikają”; plan odtwarzania od wybranego
 * odcinka przekazujemy do PiterfyLibrary.play, więc kolejne odcinki grają dalej same.
 * „Pomijanie ciszy” i rozdziały: przeglądarka nie daje do nich rzetelnego dostępu (<audio> nie udostępnia ramek ID3 CHAP,
 * a analiza ciszy w locie w Safari/Chrome jest zawodna), więc ich tu nie ma. */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyPodcastCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const MIN_SPEED = 0.8, MAX_SPEED = 3, STEP = 0.05;
  const PRESETS = [1, 1.25, 1.5, 1.75, 2];
  const QUEUE_CAP = 100;
  const SPEED_PREFIX = 'pf-podcast-speed:';

  const LETTERS = { /* i18n:ok (litery do porównań) */ 'ł': 'l', 'đ': 'd', 'ø': 'o', 'ß': 'ss', 'æ': 'ae', 'œ': 'oe' };
  function fold(text) {
    return String(text == null ? '' : text).normalize('NFKD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
      .replace(/* i18n:ok (litery do porównań) */ /[łđøßæœ]/g, (c) => LETTERS[c]).replace(/[^a-z0-9]+/g, ' ').trim();
  }

  /** Klucz audycji z odcinka: wykonawca (nazwa audycji), a gdy go nie ma — album. */
  function showKey(song) {
    if (!song) return '';
    return fold(song.artist || song.album || '').slice(0, 80);
  }

  // ── prędkość ────────────────────────────────────────────────────────────────
  function clampSpeed(value) {
    const n = value == null || value === '' ? NaN : Number(value);
    if (!Number.isFinite(n)) return 1;
    const inRange = Math.min(MAX_SPEED, Math.max(MIN_SPEED, n));
    return Number((Math.round(inRange / STEP) * STEP).toFixed(2));
  }
  /** „1×”, „1,25×”, „1,5×”. */
  function speedLabel(value) { return String(clampSpeed(value)).replace('.', tr(',', '.')) + '×'; }
  const speedKey = (show) => SPEED_PREFIX + show;
  /** Zapisany tekst z localStorage → prędkość (zepsuty lub pusty = 1). */
  function parseSpeed(text) { return text == null || text === '' ? 1 : clampSpeed(text); }
  /** Krok o `steps` kroków (±0,05); wynik zawsze w zakresie. */
  function nudge(value, steps) { return clampSpeed(clampSpeed(value) + steps * STEP); }
  /** Następne ustawienie z listy: najbliższe większe od bieżącego, a po ostatnim wraca do pierwszego. */
  function nextPreset(value) {
    const v = clampSpeed(value);
    for (const preset of PRESETS) if (preset > v + 1e-9) return preset;
    return PRESETS[0];
  }

  // ── kolejka „Do posłuchania” ─────────────────────────────────────────────────
  /** Odcinek w kolejce: { id, title, show, albumId, added }. */
  function entry(song, now) {
    if (!song || !song.id) return null;
    return {
      id: String(song.id), title: String(song.title || tr('Odcinek', 'Episode')).slice(0, 200), show: String(song.artist || song.album || '').slice(0, 120),
      albumId: song.albumId ? String(song.albumId) : '', added: Number.isFinite(Number(now)) ? Number(now) : 0,
    };
  }
  /** Czyści stan z localStorage: tylko poprawne wpisy, bez duplikatów, do QUEUE_CAP. */
  function normalizeQueue(raw, cap = QUEUE_CAP) {
    const seen = new Set(), out = [];
    for (const item of Array.isArray(raw) ? raw : []) {
      if (!item || !item.id || seen.has(String(item.id))) continue;
      seen.add(String(item.id));
      out.push({ id: String(item.id), title: String(item.title || tr('Odcinek', 'Episode')).slice(0, 200), show: String(item.show || '').slice(0, 120),
        albumId: item.albumId ? String(item.albumId) : '', added: Number(item.added) || 0 });
      if (out.length >= cap) break;
    }
    return out;
  }
  /** Dodaje odcinek (na koniec albo jako następny); ten sam odcinek nie powtarza się; pełna kolejka odrzuca nowe wpisy. */
  function add(queue, item, options) {
    const base = normalizeQueue(queue), next = !!(options && options.next);
    if (!item || !item.id) return { queue: base, added: false, reason: 'invalid' };
    if (base.some((x) => x.id === item.id)) {
      if (!next) return { queue: base, added: false, reason: 'exists' };
      const moved = [item].concat(base.filter((x) => x.id !== item.id));
      return { queue: normalizeQueue(moved), added: false, reason: 'moved' };
    }
    if (base.length >= QUEUE_CAP) return { queue: base, added: false, reason: 'full' };
    return { queue: next ? [item].concat(base) : base.concat([item]), added: true, reason: '' };
  }
  function addMany(queue, items, options) {
    let current = normalizeQueue(queue), added = 0;
    for (const item of items || []) {
      const result = add(current, item, options);
      current = result.queue;
      if (result.added) added += 1;
    }
    return { queue: current, added };
  }
  function remove(queue, id) { return normalizeQueue(queue).filter((x) => x.id !== String(id)); }
  /** Przesuwa odcinek o `delta` miejsc (−1 wyżej, +1 niżej); poza zakresem zostaje bez zmian. */
  function move(queue, id, delta) {
    const list = normalizeQueue(queue), from = list.findIndex((x) => x.id === String(id));
    if (from < 0) return list;
    const to = from + delta;
    if (to < 0 || to >= list.length) return list;
    const [item] = list.splice(from, 1);
    list.splice(to, 0, item);
    return list;
  }
  /** Plan odtwarzania od odcinka `startId` (cała lista, od niego w dół, potem od początku do niego): { ids, index: 0 } albo null. */
  function playPlan(queue, startId) {
    const list = normalizeQueue(queue);
    if (!list.length) return null;
    const from = Math.max(0, list.findIndex((x) => x.id === String(startId)));
    return { ids: list.slice(from).concat(list.slice(0, from)).map((x) => x.id), index: 0 };
  }
  /** Czy odcinek jest „zagrany”: naturalny koniec albo co najmniej 90%. */
  function isPlayed(ratio, ended) { return !!ended || Number(ratio) >= 0.9; }

  // ── następne odcinki audycji ──────────────────────────────────────────────────
  const stamp = (song) => { const t = Date.parse(song && (song.created || song.played || '')); return Number.isFinite(t) ? t : 0; };
  const unplayed = (song) => !(Number(song && song.playCount) > 0);
  /** Kolejność odcinków audycji od najstarszego: data dodania, potem numer utworu. */
  function chronological(songs) {
    return (songs || []).filter((s) => s && s.id).slice().sort((a, b) => stamp(a) - stamp(b) || (Number(a.track) || 0) - (Number(b.track) || 0));
  }
  /** Najnowsze odcinki audycji (najnowszy pierwszy). */
  function newest(songs, count) { return chronological(songs).reverse().slice(0, count || 15); }
  /**
   * Następne nieodsłuchane odcinki po bieżącym (chronologicznie); gdy po bieżącym nic nie ma — najstarsze nieodsłuchane.
   * Bieżący odcinek nigdy nie wraca.
   */
  function nextEpisodes(songs, currentId, count) {
    const list = chronological(songs), at = list.findIndex((s) => s.id === String(currentId));
    const after = at >= 0 ? list.slice(at + 1) : list;
    const pool = after.filter((s) => s.id !== String(currentId) && unplayed(s));
    const chosen = pool.length ? pool : list.filter((s) => s.id !== String(currentId) && unplayed(s));
    return chosen.slice(0, count || 1);
  }
  /** Odcinki nieodsłuchane (do „Dodaj wszystkie nieodsłuchane”), od najstarszego. */
  function allUnplayed(songs, limit) { return chronological(songs).filter(unplayed).slice(0, limit || QUEUE_CAP); }

  return {
    MIN_SPEED, MAX_SPEED, STEP, PRESETS, QUEUE_CAP, fold, showKey, clampSpeed, speedLabel, speedKey, parseSpeed, nudge, nextPreset,
    entry, normalizeQueue, add, addMany, remove, move, playPlan, isPlayed, chronological, newest, nextEpisodes, allUnplayed,
  };
});
