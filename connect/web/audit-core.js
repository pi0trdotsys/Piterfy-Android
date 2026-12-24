/* Piterfy — „Audyt biblioteki”: czysta logika strony (bez DOM i sieci; testy: audit-core.test.cjs).
 *
 * Dane daje serwer (audit.py w discoverze) pod GET /piterfy-api/audit:
 *   {v:1, generated, summary:{duplicates,no_cover,tag_issues,fixable},
 *    duplicates:[{id, keep, tracks:[{id,path,format,bitrate,size,plays,starred,rating}]}],
 *    no_cover:[{id, album, artist, albumId, tracks, suggest}],
 *    tag_issues:[{id, type, detail, items:[songId…], suggest:{field,from,to}|null}]}
 * Poprawki idą dwuetapowo: POST /piterfy-api/audit/preview {id[, keep]} → {actions:[zdania po polsku][, keep]},
 * potem POST /piterfy-api/audit/fix {id, confirm:true[, keep]} (tylko administrator, inaczej 403) → {ok, done, undo},
 * a cofnięcie to POST /piterfy-api/audit/undo {undo}. Nic nie stosuje się samo: „Zastosuj” jest możliwe dopiero po podglądzie,
 * a przy zmienionym wyborze „Zostaw” podgląd trzeba zrobić od nowa (i serwer musi go potwierdzić, patrz `keepMismatch`). */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.PiterfyAuditCore = api;
})(typeof window !== 'undefined' ? window : globalThis, () => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const DAY_MS = 86400000;
  const UNDO_TTL_MS = 7 * DAY_MS;
  const UNDO_CAP = 20;
  const UNDO_KEY = 'pf-audit-undo';
  const TABS = [['duplicates', tr('Duplikaty', 'Duplicates')], ['no_cover', tr('Brak okładek', 'Missing covers')], ['tag_issues', tr('Błędy tagów', 'Tag errors')]];
  const TYPE_LABELS = {
    artist_variant: tr('Różne zapisy wykonawcy', 'Artist spelled differently'), missing_albumartist: tr('Brak wykonawcy albumu', 'No album artist'),
    unknown_tag: tr('Nieznany lub pusty tag', 'Unknown or empty tag'), album_variant: tr('Różne zapisy albumu', 'Album spelled differently'),
  };
  const LOSSLESS = ['flac', 'alac', 'wav', 'aiff', 'aif', 'ape', 'wv', 'tta', 'dsf'];

  const num = (v) => { if (v == null || v === '' || typeof v === 'boolean') return null; const n = Number(v); return Number.isFinite(n) ? n : null; };
  const text = (v, limit = 400) => String(v == null ? '' : v).replace(/\s+/g, ' ').trim().slice(0, limit);
  const list = (v) => (Array.isArray(v) ? v : []);
  const obj = (v) => (v && typeof v === 'object' && !Array.isArray(v) ? v : {});

  // ── formatowanie ───────────────────────────────────────────────────────────
  function formatSize(bytes) {
    const n = num(bytes);
    if (n == null || n < 0) return '—';
    if (n < 1024) return Math.round(n) + ' B';
    const units = ['KB', 'MB', 'GB', 'TB'];
    let v = n / 1024, i = 0;
    while (v >= 1024 && i < units.length - 1) { v /= 1024; i++; }
    const digits = v >= 100 ? 0 : v >= 10 ? 1 : 2;
    return v.toFixed(digits).replace('.', tr(',', '.')) + ' ' + units[i];
  }

  function formatBitrate(kbps, format) {
    const f = text(format, 10).toLowerCase();
    if (LOSSLESS.indexOf(f) >= 0) return tr('bezstratny', 'lossless');
    const n = num(kbps);
    return n && n > 0 ? Math.round(n) + ' kb/s' : '—';
  }

  const plural = (n, one, few, many) => {
    const a = Math.abs(n) % 100, b = a % 10;
    return n + ' ' + (n === 1 ? one : (a > 10 && a < 20) || b < 2 || b > 4 ? many : few);
  };

  /** „ostatnio sprawdzono”: względny czas po polsku; pusty tekst, gdy daty nie da się odczytać. */
  function formatAgo(iso, now) {
    const t = Date.parse(iso || '');
    if (!Number.isFinite(t)) return '';
    const s = Math.max(0, Math.round(((now == null ? Date.now() : now) - t) / 1000));
    if (s < 90) return tr('przed chwilą', 'just now');
    const m = Math.round(s / 60);
    if (m < 60) return tr(plural(m, 'minutę', 'minuty', 'minut') + ' temu', m + (m === 1 ? ' minute' : ' minutes') + ' ago');
    const h = Math.round(m / 60);
    if (h < 36) return tr(plural(h, 'godzinę', 'godziny', 'godzin') + ' temu', h + (h === 1 ? ' hour' : ' hours') + ' ago');
    return tr(plural(Math.round(h / 24), 'dzień', 'dni', 'dni') + ' temu', Math.round(h / 24) + ' days ago');
  }

  // ── jakość pliku (do podpowiedzi „Zostaw”) ─────────────────────────────────
  /** Im większa liczba, tym lepszy plik: bezstratny przed stratnym, potem bitrate, potem rozmiar. */
  function quality(track) {
    const f = text(track && track.format, 10).toLowerCase();
    const lossless = LOSSLESS.indexOf(f) >= 0 ? 1 : 0;
    return lossless * 1e12 + (num(track && track.bitrate) || 0) * 1e6 + Math.min(num(track && track.size) || 0, 999999999) / 1e3;
  }

  function bestTrack(tracks) {
    let best = null;
    list(tracks).forEach((t) => { if (!best || quality(t) > quality(best)) best = t; });
    return best;
  }

  // ── model ──────────────────────────────────────────────────────────────────
  function normTrack(t) {
    const x = obj(t);
    return {
      id: text(x.id, 80), path: text(x.path, 500), format: text(x.format, 10).toLowerCase(), bitrate: num(x.bitrate),
      size: num(x.size), plays: num(x.plays) || 0, starred: !!x.starred, rating: num(x.rating) || 0,
    };
  }

  function normDuplicate(g) {
    const x = obj(g);
    const tracks = list(x.tracks).map(normTrack).filter((t) => t.id);
    if (tracks.length < 2) return null;
    const keep = tracks.some((t) => t.id === text(x.keep, 80)) ? text(x.keep, 80) : bestTrack(tracks).id;
    const sorted = tracks.slice().sort((a, b) => (a.id === keep ? -1 : b.id === keep ? 1 : quality(b) - quality(a)));
    const wasted = sorted.filter((t) => t.id !== keep).reduce((sum, t) => sum + (t.size || 0), 0);
    return { id: text(x.id, 80), keep, tracks: sorted, wasted };
  }

  const normCover = (c) => { const x = obj(c); return { id: text(x.id, 80), album: text(x.album, 160), artist: text(x.artist, 160), albumId: text(x.albumId, 80), tracks: num(x.tracks) || 0, suggest: text(x.suggest, 40) }; };

  function normIssue(i) {
    const x = obj(i), s = obj(x.suggest);
    const suggest = s.field && s.to != null ? { field: text(s.field, 40), from: text(s.from, 200), to: text(s.to, 200) } : null;
    return { id: text(x.id, 80), type: text(x.type, 40) || 'unknown_tag', detail: text(x.detail, 400), items: list(x.items).map((v) => text(v, 80)).filter(Boolean), suggest };
  }

  /** Odpowiedź serwera → model strony; każde pole opcjonalne. null, gdy to nie wygląda na audyt. */
  function parse(raw) {
    const d = obj(raw);
    if (!d.duplicates && !d.no_cover && !d.tag_issues && !d.summary && !d.generated) return null;
    const duplicates = list(d.duplicates).map(normDuplicate).filter((g) => g && g.id);
    const noCover = list(d.no_cover).map(normCover).filter((c) => c.id);
    const tagIssues = list(d.tag_issues).map(normIssue).filter((i) => i.id);
    const sum = obj(d.summary);
    const fixable = num(sum.fixable);
    return {
      generated: text(d.generated, 40),
      duplicates: duplicates.sort((a, b) => b.wasted - a.wasted || b.tracks.length - a.tracks.length),
      no_cover: noCover.sort((a, b) => b.tracks - a.tracks || a.album.localeCompare(b.album, 'pl')),
      tag_issues: tagIssues.sort((a, b) => (a.type === b.type ? b.items.length - a.items.length : a.type.localeCompare(b.type))),
      summary: {
        duplicates: duplicates.length, no_cover: noCover.length, tag_issues: tagIssues.length,
        fixable: fixable != null ? fixable : duplicates.length + noCover.length + tagIssues.filter((i) => i.suggest).length,
        // serwer mógł przyciąć listy: do nagłówka bierzemy jego liczby, gdy je podał
        serverCounts: { duplicates: num(sum.duplicates), no_cover: num(sum.no_cover), tag_issues: num(sum.tag_issues) },
      },
    };
  }

  /** Liczby do nagłówka: serwerowe (pełne), gdy podał, inaczej z list. */
  function counts(model) {
    const m = model || { summary: {} };
    const s = m.summary || {}, sc = s.serverCounts || {};
    const pick = (key) => (sc[key] != null ? sc[key] : s[key] || 0);
    return { duplicates: pick('duplicates'), no_cover: pick('no_cover'), tag_issues: pick('tag_issues'), fixable: s.fixable || 0 };
  }

  function searchText(tab, item) {
    if (tab === 'duplicates') return item.tracks.map((t) => t.path).join(' ');
    if (tab === 'no_cover') return item.album + ' ' + item.artist;
    return item.detail + ' ' + item.type + ' ' + (item.suggest ? item.suggest.from + ' ' + item.suggest.to : '');
  }

  const fold = (s) => String(s || '').normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/* i18n:ok (litery do porównań) */ /ł/g, 'l').replace(/* i18n:ok (litery do porównań) */ /Ł/g, 'L').toLowerCase();

  /** Lista dla zakładki, opcjonalnie przefiltrowana tekstem (bez wielkości liter i bez polskich znaków) i typem błędu tagu. */
  function view(model, tab, query, type) {
    const items = model && Array.isArray(model[tab]) ? model[tab] : [];
    const q = fold(query).trim();
    return items.filter((it) => (!type || type === 'all' || it.type === type) && (!q || fold(searchText(tab, it)).indexOf(q) >= 0));
  }

  const issueTypes = (model) => {
    const seen = [];
    list(model && model.tag_issues).forEach((i) => { if (seen.indexOf(i.type) < 0) seen.push(i.type); });
    return seen;
  };

  // ── dwuetapowa poprawka: automat stanów jednej pozycji ─────────────────────
  // idle → previewing → previewed → applying → done | error;   „Zastosuj” tylko z previewed;   zmiana „Zostaw” cofa do idle.
  const IDLE = { status: 'idle', actions: [], error: '', undo: '', keep: null, done: [] };

  function reduce(state, event) {
    const s = Object.assign({}, IDLE, state || {});
    const e = event || {};
    switch (e.type) {
      case 'preview':
        return s.status === 'idle' || s.status === 'error' || s.status === 'previewed' ? Object.assign({}, s, { status: 'previewing', error: '' }) : s;
      case 'preview_ok': {
        if (s.status !== 'previewing') return s;
        const actions = list(e.actions).map((a) => text(a, 400)).filter(Boolean);
        const mismatch = keepMismatch(s.keep, e.keep);
        if (mismatch) return Object.assign({}, s, { status: 'error', actions, error: mismatch });
        return Object.assign({}, s, { status: 'previewed', actions });
      }
      case 'preview_fail':
        return s.status === 'previewing' ? Object.assign({}, s, { status: 'error', error: failText(e.status, e.message, tr('podglądu', 'preview')) }) : s;
      case 'apply':
        return s.status === 'previewed' && e.confirmed === true ? Object.assign({}, s, { status: 'applying', error: '' }) : s;
      case 'apply_ok':
        return s.status === 'applying' ? Object.assign({}, s, { status: 'done', undo: text(e.undo, 200), done: list(e.done).map((a) => text(a, 400)).filter(Boolean) }) : s;
      case 'apply_fail':
        return s.status === 'applying' ? Object.assign({}, s, { status: 'error', error: failText(e.status, e.message, tr('poprawki', 'fix')) }) : s;
      case 'undo':
        return s.status === 'done' && s.undo ? Object.assign({}, s, { status: 'undoing', error: '' }) : s;
      case 'undo_ok':
        return s.status === 'undoing' ? Object.assign({}, IDLE, { undone: true }) : s;
      case 'undo_fail':
        return s.status === 'undoing' ? Object.assign({}, s, { status: 'done', error: failText(e.status, e.message, tr('cofnięcia', 'undo')) }) : s;
      case 'choose_keep':   // inny „Zostaw”: stary podgląd przestaje być prawdziwy
        return s.status === 'applying' || s.status === 'previewing' || s.status === 'done' || s.status === 'undoing' ? s : Object.assign({}, IDLE, { keep: e.keep || null });
      case 'cancel':
        return s.status === 'previewed' || s.status === 'error' ? Object.assign({}, IDLE, { keep: s.keep }) : s;
      case 'reset':
        return Object.assign({}, IDLE);
      default:
        return s;
    }
  }

  /** Serwer przy podglądzie powinien potwierdzić wybranego „Zostaw” (pole keep); inaczej nie ryzykujemy innej decyzji niż widzi użytkownik. */
  function keepMismatch(chosen, echoed) {
    if (!chosen) return '';
    if (echoed == null || echoed === '') return tr('Serwer nie potwierdził wybranego pliku do zostawienia (może jeszcze tego nie obsługiwać). Zastosuj poprawkę z rekomendowanym wyborem.', 'The server did not confirm the file you chose to keep (it may not support this yet). Apply the fix with the recommended choice.');
    return String(echoed) === String(chosen) ? '' : tr('Serwer chce zostawić inny plik niż wybrany. Podgląd odrzucony.', 'The server wants to keep a different file than the one you chose. Preview rejected.');
  }

  function failText(status, message, what) {
    if (status === 403) return tr('Tylko administrator może stosować poprawki.', 'Only an administrator can apply fixes.');
    if (status === 401) return tr('Zaloguj się ponownie w Piterfy.', 'Sign in to Piterfy again.');
    if (status === 404) return tr('Serwer nie zna tej pozycji (dane mogły się zmienić) — odśwież audyt.', 'The server does not know this item (the data may have changed). Refresh the audit.');
    if (status === 409) return tr('Pozycja zmieniła się na serwerze — odśwież audyt i zobacz podgląd jeszcze raz.', 'The item has changed on the server. Refresh the audit and check the preview again.');
    if (status === 429) return tr('Za dużo poprawek naraz — poczekaj chwilę.', 'Too many fixes at once. Wait a moment.');
    if (status === 0 || status == null) return tr('Brak połączenia z serwerem', 'No connection to the server') + (what ? ' (' + what + ')' : '') + '.';
    return text(message, 200) || tr('Serwer odpowiedział błędem ', 'The server returned error ') + status + '.';
  }

  /** Treści żądań. Wybór „Zostaw” (keep) wysyłamy tylko wtedy, gdy różni się od rekomendacji serwera. */
  function previewBody(issue, keep) {
    const body = { id: issue.id };
    if (keep && issue.keep && keep !== issue.keep) body.keep = keep;
    return body;
  }
  function fixBody(issue, keep) { return Object.assign(previewBody(issue, keep), { confirm: true }); }
  const undoBody = (token) => ({ undo: String(token) });

  /** Wybór „Zostaw”, który trzeba potwierdzić (inny niż rekomendowany). */
  const keepOverride = (issue, keep) => (keep && issue && issue.keep && keep !== issue.keep ? keep : null);
  /** Wartość do zapisania w stanie po kliknięciu pliku: wybór równy rekomendacji serwera to brak nadpisania (null). */
  const chooseKeep = keepOverride;

  /** Czy ten użytkownik (wg podpowiedzi z Navidrome: localStorage role) może stosować poprawki. 'unknown' = zdecyduje odpowiedź serwera. */
  function adminHint(role) {
    const r = text(role, 20).toLowerCase();
    if (r === 'admin') return 'admin';
    if (r) return 'regular';
    return 'unknown';
  }

  // ── lista cofnięć w localStorage (pf-audit-undo), ważna 7 dni ───────────────
  function undoParse(raw, now) {
    let rows;
    try { rows = JSON.parse(raw || '[]'); } catch (e) { rows = []; }
    return undoPrune(Array.isArray(rows) ? rows : [], now);
  }

  function undoPrune(rows, now) {
    const t = now == null ? Date.now() : now;
    return list(rows).map((r) => obj(r))
      .filter((r) => r.token && Number.isFinite(Number(r.at)) && t - Number(r.at) < UNDO_TTL_MS && Number(r.at) <= t + DAY_MS)
      .map((r) => ({ token: text(r.token, 200), id: text(r.id, 80), label: text(r.label, 200), at: Number(r.at) }))
      .sort((a, b) => b.at - a.at).slice(0, UNDO_CAP);
  }

  function undoAdd(rows, entry, now) {
    const t = now == null ? Date.now() : now;
    const row = { token: text(entry && entry.token, 200), id: text(entry && entry.id, 80), label: text(entry && entry.label, 200), at: t };
    if (!row.token) return undoPrune(rows, t);
    return undoPrune([row].concat(list(rows).filter((r) => r && r.token !== row.token)), t);
  }

  const undoRemove = (rows, token) => list(rows).filter((r) => r && r.token !== token);
  const undoSerialize = (rows) => JSON.stringify(rows);
  /** Ile dni zostało do wygaśnięcia możliwości cofnięcia (zaokrąglone w górę, min. 0). */
  const undoDaysLeft = (row, now) => Math.max(0, Math.ceil((UNDO_TTL_MS - ((now == null ? Date.now() : now) - Number(row && row.at))) / DAY_MS));

  /** Krótki opis pozycji do paska „Cofnij” i etykiet. */
  function labelFor(tab, item) {
    if (!item) return '';
    if (tab === 'duplicates') { const k = item.tracks.find((t) => t.id === item.keep) || item.tracks[0]; return tr('Duplikaty: ', 'Duplicates: ') + (k ? baseName(k.path) : item.id); }
    if (tab === 'no_cover') return tr('Okładka: ', 'Cover: ') + item.album + (item.artist ? ' — ' + item.artist : '');
    return (TYPE_LABELS[item.type] || 'Tag') + (item.suggest ? ': ' + item.suggest.from + ' → ' + item.suggest.to : '');
  }

  function baseName(path) {
    const p = text(path, 500).replace(/\\/g, '/');
    return p.slice(p.lastIndexOf('/') + 1) || p;
  }

  /** Czy dla pozycji istnieje bezpieczna poprawka (tagi bez `suggest` to tylko informacja). */
  const fixable = (tab, item) => tab !== 'tag_issues' || !!(item && item.suggest);

  return {
    TABS, TYPE_LABELS, UNDO_KEY, UNDO_TTL_MS, UNDO_CAP, formatSize, formatBitrate, formatAgo, plural, quality, bestTrack, parse, counts, view,
    issueTypes, reduce, keepMismatch, failText, previewBody, fixBody, undoBody, keepOverride, chooseKeep, adminHint, undoParse, undoPrune, undoAdd,
    undoRemove, undoSerialize, undoDaysLeft, labelFor, baseName, fixable, fold,
  };
});
