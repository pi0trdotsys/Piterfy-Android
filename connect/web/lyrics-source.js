/* Piterfy — skąd bierzemy tekst utworu: pamięć przeglądarki, biblioteka, LRCLIB (dokładne dopasowanie długości).
 * Wspólne dla okna tekstu (lyrics.js) i filmowego Canvasu (canvas.js), żeby oba pytały tylko raz (pamięć pf-lyrics:<konto>:<utwór>, 7 dni, 30 tekstów). */
(function (root) {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const account = () => localStorage.getItem('username') || '';
  const cacheKey = (user, id) => 'pf-lyrics:' + user + ':' + id;

  async function json(url, signal, local = false) {
    const response = await fetch(url, { signal, credentials: local ? 'same-origin' : 'omit',
      headers: local ? {'X-ND-Authorization':'Bearer ' + localStorage.getItem('token')} : {} });
    if (response.status === 404 && !local) return null;
    if (!response.ok) throw Error(tr('Nie udało się pobrać tekstu.', 'Could not load the lyrics.'));
    const text = await response.text();
    if (text.length > 500000) throw Error(tr('Tekst jest zbyt duży.', 'The lyrics are too long.'));
    return JSON.parse(text);
  }

  /** Ręczna poprawka synchronizacji utworu w ms (przycisk „Synchronizacja” w oknie tekstu). */
  const correction = (id) => Number(localStorage.getItem(cacheKey(account(), id) + ':offset')) || 0;

  /**
   * Wynik: {result: {synced, offset, lines, status} | null, status: powód braku tekstu, retry: warto ponowić, podcast}.
   * options: {signal, refresh: pomiń pamięć, onRecord(rekord): gdy znamy już opis utworu}. Zmiana konta w trakcie przerywa pracę (AbortError).
   */
  async function load(song, options = {}) {
    const timing = root.PiterfyLyricsTiming, signal = options.signal, user = account(), key = cacheKey(user, song.id);
    const none = (status, more) => ({ result: null, status, retry: false, podcast: false, ...more });
    const check = () => { if (signal?.aborted || user !== account()) throw Object.assign(Error(/* i18n:ok (przerwanie, nie trafia na ekran) */ 'Przerwano'), { name: 'AbortError' }); };
    let cached;
    try { cached = !options.refresh && JSON.parse(localStorage.getItem(key) || 'null'); } catch (_) { /* Ignore damaged cache entries. */ }
    if (cached?.lines && Date.now() - cached.at < 7 * 86400000) return none('', { result: cached });
    const record = await json('/api/song/' + encodeURIComponent(song.id), signal, true);
    check();
    options.onRecord?.(record);
    if (/podcasts?/i.test(record.genre || '') || /(^|\/)Podcasty\//.test(record.path || '')) return none('', { podcast: true });
    let embedded;
    try { embedded = typeof record.lyrics === 'string' ? JSON.parse(record.lyrics) : record.lyrics; } catch (_) { embedded = null; }
    let result = timing.structured(embedded);
    if (result) result.status = /* i18n:ok (stan zapisany w pamięci tekstów, napis: timing.statusLabel) */ 'Tekst z Twojej biblioteki';
    if (!result) {
      if (!record.title || !record.artist || !record.duration || record.duration > 3600) return none(tr('Brak tekstu dla tego nagrania.', 'No lyrics for this recording.'));
      const params = new URLSearchParams({track_name:record.title, artist_name:record.artist, album_name:record.album || '', duration:record.duration});
      const found = await json('https://lrclib.net/api/get?' + params, signal);
      check();
      if (!found || !Number.isFinite(found.duration) || Math.abs(found.duration - record.duration) > 2) return none(tr('Nie znaleziono tekstu dla tej wersji utworu.', 'No lyrics found for this version of the song.'), { retry: true });
      if (found.instrumental) return none(tr('Utwór instrumentalny · LRCLIB', 'Instrumental song · LRCLIB'));
      result = found.syncedLyrics ? timing.parse(found.syncedLyrics) : null;
      if (!result?.lines.length) {
        if (!found.plainLyrics?.trim()) return none(tr('Brak tekstu dla tego nagrania · LRCLIB', 'No lyrics for this recording · LRCLIB'));
        result = {synced:false, offset:0, lines:found.plainLyrics.split('\n').map(value => ({value}))};
      }
      result.status = result.synced ? /* i18n:ok (stan zapisany w pamięci tekstów, napis: timing.statusLabel) */ 'Tekst synchronizowany · LRCLIB' : /* i18n:ok (stan zapisany w pamięci tekstów, napis: timing.statusLabel) */ 'Tekst bez synchronizacji · LRCLIB';
    }
    try {
      const keys = Object.keys(localStorage).filter(k => k.startsWith('pf-lyrics:') && !k.endsWith(':offset'));
      if (keys.length >= 30) localStorage.removeItem(keys[0]);
      localStorage.setItem(key, JSON.stringify({...result, at:Date.now()}));
    } catch (_) { /* Storage may be full or disabled; lyrics still work. */ }
    return none('', { result });
  }

  const api = { load, correction };
  if (typeof module === 'object' && module.exports) module.exports = api;
  root.PiterfyLyricsSource = api;
})(typeof window !== 'undefined' ? window : globalThis);
