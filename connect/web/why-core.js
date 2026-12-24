/* Piterfy — „Dlaczego to polecone?”: czysta logika (bez DOM; testy: why-core.test.cjs).
 *
 * Dwa źródła powodu:
 *  1) rekomendacje inteligentnego odtwarzania w przeglądarce — powód znamy z samego doboru (od którego wzoru pochodzi utwór),
 *     więc budujemy go lokalnie (localReason, firstSources) i pamiętamy krótko (remember/lookup);
 *  2) odkrycia z serwera — GET /piterfy-api/why/{id} → 200 {v:1, id, source, reason, via, tags, pool, date, actions:{less,more}}
 *     (classify ocenia odpowiedź; 404 i błędy = brak powodu).
 * „Mniej takich” dla odkrycia z serwera to ocena 1★ (serwer wyrzuca utwór i rzadziej poleca wykonawcę) — ale tylko dla utworów,
 * które serwer sam zarządza (odkrycia, listy przebojów, soundtracki gier). Każdy inny utwór dostaje tylko lokalny, odwracalny
 * sygnał (lessPlan), żeby przypadkiem nie skasować Twojego utworu. */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyWhyCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const MAX_REASON = 140;
  const REMEMBER_CAP = 200;
  const MANAGED = ['discovery', 'chart', 'game'];

  const clean = (text, limit = MAX_REASON) => String(text == null ? '' : text).replace(/\s+/g, ' ').trim().slice(0, limit);

  /**
   * Powód dla utworu z listy podobnych do wzoru. kind: 'artist' (podobni do wykonawcy), 'track' (podobny do utworu),
   * 'genre' (ten sam gatunek), 'random' (z biblioteki). info: { seed:{artist,title,genre}, song:{genre} }.
   */
  function localReason(kind, info) {
    const seed = (info && info.seed) || {}, song = (info && info.song) || {};
    const artist = clean(seed.artist, 60), title = clean(seed.title, 80);
    const own = clean(song.genre, 40).toLowerCase();
    if (kind === 'artist') return artist ? tr('Podobne do: ', 'Similar to: ') + artist + (own ? ' · ' + own : '') : '';
    if (kind === 'track') return artist && title ? tr('Podobne do: ', 'Similar to: ') + artist + ' — ' + title : artist ? tr('Podobne do: ', 'Similar to: ') + artist : '';
    if (kind === 'genre') {
      const genre = clean(seed.genre || song.genre, 40).toLowerCase();
      return genre ? tr('Ten sam gatunek: ', 'Same genre: ') + genre : '';
    }
    if (kind === 'random') return tr('Z Twojej biblioteki — coś nowego dla Ciebie', 'From your library — something new for you');
    return '';
  }

  /**
   * lists: tablice utworów w kolejności zapytań; sources[i] = { kind, seed } opisuje, skąd pochodzi lists[i].
   * Zwraca Map id → { kind, seed } — pierwsza lista, w której utwór się pojawił (wcześniejsze wzory są ważniejsze).
   */
  function firstSources(lists, sources) {
    const out = new Map();
    (lists || []).forEach((list, i) => {
      const source = sources && sources[i];
      if (!source) return;
      for (const item of list || []) {
        const song = item && item.song ? item.song : item;
        if (song && song.id && !out.has(song.id)) out.set(song.id, source);
      }
    });
    return out;
  }

  /** Teksty powodów dla wybranych utworów: [[id, tekst], ...] (puste powody pomijamy). */
  function reasonsFor(picked, sourceMap) {
    const out = [];
    for (const song of picked || []) {
      const source = song && sourceMap && sourceMap.get(song.id);
      if (!source) continue;
      const text = localReason(source.kind, { seed: source.seed, song });
      if (text) out.push([song.id, text]);
    }
    return out;
  }

  /** Dopisuje powody do zapamiętanej listy [[id, tekst]] (nowe wypierają stare wpisy tego samego id; zostaje najnowszych `cap`). */
  function remember(list, entries, cap = REMEMBER_CAP) {
    const incoming = new Map((entries || []).filter((e) => Array.isArray(e) && e[0] && e[1]).map((e) => [String(e[0]), clean(e[1])]));
    const kept = (Array.isArray(list) ? list : []).filter((e) => Array.isArray(e) && e[0] && !incoming.has(String(e[0])));
    return kept.concat(Array.from(incoming.entries())).slice(-Math.max(1, cap));
  }

  function lookup(list, id) {
    if (!id || !Array.isArray(list)) return null;
    for (let i = list.length - 1; i >= 0; i -= 1) {
      if (Array.isArray(list[i]) && String(list[i][0]) === String(id)) return list[i][1] || null;
    }
    return null;
  }

  /** Ocena odpowiedzi serwera: { state:'ready', reason, source, via, tags, pool, less, more } albo { state:'none' }. */
  function classify(status, body) {
    if (status !== 200 || !body || typeof body !== 'object') return { state: 'none' };
    const reason = clean(body.reason);
    if (!reason) return { state: 'none' };
    const actions = body.actions && typeof body.actions === 'object' ? body.actions : {};
    return {
      state: 'ready',
      reason,
      source: clean(body.source, 20).toLowerCase(),
      via: clean(body.via, 120),
      tags: (Array.isArray(body.tags) ? body.tags : []).map((t) => clean(t, 30)).filter(Boolean).slice(0, 3),
      pool: clean(body.pool, 20),
      less: actions.less === 'rate1' ? 'rate1' : 'local',
      more: 'star',   // „Więcej takich” to zawsze gwiazdka (istniejąca ścieżka polubienia)
    };
  }

  /** Co robi „Mniej takich”: 'rate1' (ocena 1★ — tylko utwory zarządzane przez serwer) albo 'local' (odwracalny sygnał w przeglądarce). */
  function lessPlan(entry) {
    if (entry && entry.state === 'ready' && entry.less === 'rate1' && MANAGED.indexOf(entry.source) >= 0) return 'rate1';
    return 'local';
  }

  /** Tekst do wyświetlenia: powód + gatunki, jeśli jeszcze ich w nim nie ma (np. „… · pop rap”). */
  function chipText(entry) {
    if (!entry || !entry.reason) return '';
    const missing = (entry.tags || []).filter((t) => entry.reason.toLowerCase().indexOf(t.toLowerCase()) < 0);
    return missing.length ? entry.reason + ' · ' + missing.join(', ') : entry.reason;
  }

  return { MAX_REASON, REMEMBER_CAP, clean, localReason, firstSources, reasonsFor, remember, lookup, classify, lessPlan, chipText };
});
