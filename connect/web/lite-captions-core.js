/* Piterfy — napisy w trybie Lite: czysta logika bez DOM (testy: lite-captions-core.test.cjs).
 *
 * Napisy to teksty piosenek (synchronizowane LRC) i transkrypty podcastów, ze śledzeniem bieżącej linii i tłumaczeniem PL pod spodem.
 * Moduł tylko liczy: które wiersze pokazać (okno wokół bieżącego, bo iPad mini 4 nie udźwignie tysięcy elementów), który jest aktywny,
 * czy śledzenie ma wrócić po ręcznym przewinięciu, gdzie przewinąć listę i jak wygląda rozmiar tekstu. Reszta (pobieranie, DOM) jest
 * w lite-captions.js, a parsowanie LRC i transkryptów robią istniejące rdzenie (lyrics-core.js, transcript-core.js).
 *
 * Wiersz: { t: tekst, tr: tłumaczenie albo "", at: sekunda początku albo null (tekst bez czasów), who: mówca albo "" }. */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.PiterfyLiteCaptionsCore = api;
})(typeof window !== "undefined" ? window : globalThis, () => {
  "use strict";
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const RADIUS = 8;                 // wiersze wokół bieżącego (po 8 w górę i w dół = 17)
  const RESUME_MS = 6000;           // po tylu ms bez dotyku śledzenie wraca samo
  const FOLLOW_ANCHOR = 0.36;       // bieżący wiersz ma stać mniej więcej tu (ułamek wysokości listy od góry)
  const LEAD_S = 0.15;              // podświetlenie minimalnie przed początkiem linii
  const SIZES = [20, 23, 26, 30, 36];   // px: A− … A+
  const DEFAULT_SIZE = 2;
  const SIZE_KEY = "pf-lite-capt-size";
  const TRANSLATE_KEY = "pf-lite-capt-translate";
  const MAX_ROWS = 6000;

  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  const finite = (v) => typeof v === "number" && Number.isFinite(v);

  /** Poziom rozmiaru tekstu 0–4 (domyślnie 2); śmieci z pamięci wracają do domyślnego. */
  function clampSize(value) {
    if (value === null || value === undefined || String(value).trim() === "") return DEFAULT_SIZE;
    const n = Math.round(Number(value));
    return Number.isFinite(n) ? clamp(n, 0, SIZES.length - 1) : DEFAULT_SIZE;
  }
  const sizePx = (level) => SIZES[clampSize(level)];

  /**
   * Zakres wierszy do narysowania: `radius` w obie strony wokół `center`; przy brzegu zakres się przesuwa, żeby nadal było
   * 2·radius+1 wierszy (o ile tyle jest). Zwraca {from, to} (to wyłącznie).
   */
  function windowRange(count, center, radius) {
    const n = Math.max(0, Math.floor(Number(count) || 0));
    const r = radius > 0 ? Math.floor(radius) : RADIUS;
    if (!n) return { from: 0, to: 0 };
    const size = Math.min(n, 2 * r + 1);
    const c = clamp(Math.floor(Number(center) || 0), 0, n - 1);
    let from = c - r;
    if (from < 0) from = 0;
    if (from + size > n) from = n - size;
    return { from, to: from + size };
  }

  /** Indeks wiersza, którego czas jest ostatnim ≤ `position` (s); −1 przed pierwszym albo gdy wiersze nie mają czasów. */
  function activeIndex(rows, position, lead) {
    if (!rows || !rows.length || !finite(position) || !finite(rows[0].at)) return -1;
    const at = position + (lead === undefined ? LEAD_S : lead);
    let lo = 0, hi = rows.length - 1, found = -1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      if (finite(rows[mid].at) && rows[mid].at <= at) { found = mid; lo = mid + 1; } else hi = mid - 1;
    }
    return found;
  }

  /**
   * Czy śledzenie ma działać: włączone, albo wyłączone przez ręczne przewinięcie, ale od ostatniego dotyku minęło `resumeMs`.
   * `lastTouch` to Date.now() ostatniego dotyku (0 = nigdy).
   */
  function followAllowed(follow, lastTouch, now, resumeMs) {
    if (follow) return true;
    const wait = resumeMs > 0 ? resumeMs : RESUME_MS;
    return finite(lastTouch) && finite(now) && now - lastTouch >= wait;
  }

  /** scrollTop, przy którym wiersz (`rowTop`, `rowHeight`) stoi w `anchor` wysokości listy; nigdy ujemny. */
  function scrollTarget(viewHeight, rowTop, rowHeight, anchor) {
    const a = anchor === undefined ? FOLLOW_ANCHOR : anchor;
    return Math.max(0, Math.round(rowTop + (rowHeight || 0) / 2 - viewHeight * a));
  }

  /** Czy bieżący wiersz jest już blisko docelowego miejsca (nie ruszamy listy o kilka pikseli co linię). */
  const nearTarget = (current, target, tolerance) => Math.abs(current - target) <= (tolerance > 0 ? tolerance : 4);

  // Wiersze mają różną wysokość (długość tekstu, tłumaczenie), a rysujemy tylko okno wokół bieżącego; nierysowane wiersze zastępują
  // przekładki. Wysokość znanego (zmierzonego) wiersza bierzemy z `heights[i]`, nieznanego ze średniej `avg`.
  const rowHeight = (heights, avg, i) => (heights && heights[i] > 0 ? heights[i] : (avg > 0 ? avg : 60));

  /** Położenie (px od początku listy) górnej krawędzi wiersza `index`. */
  function offsetOf(heights, avg, index) {
    let y = 0;
    for (let i = 0; i < index; i++) y += rowHeight(heights, avg, i);
    return y;
  }

  /** Indeks wiersza, który leży na wysokości `y` px od początku listy (0 … count−1). */
  function indexAtOffset(heights, avg, y, count) {
    const n = Math.max(0, Math.floor(Number(count) || 0));
    if (!n) return 0;
    let top = 0;
    for (let i = 0; i < n; i++) {
      top += rowHeight(heights, avg, i);
      if (y < top) return i;
    }
    return n - 1;
  }

  /** Wysokości przekładek nad (przed `from`) i pod (od `to`) oknem wierszy. */
  function spacers(heights, avg, count, from, to) {
    const n = Math.max(0, Math.floor(Number(count) || 0));
    const top = offsetOf(heights, avg, from);
    return { top, bottom: Math.max(0, offsetOf(heights, avg, n) - offsetOf(heights, avg, to)) };
  }

  /** Średnia wysokość wiersza z pomiarów (nowy pomiar liczy się z wagą, żeby jedna zmiana rozmiaru tekstu nie zmieniała wszystkiego naraz). */
  function nextAverage(previous, measured) {
    if (!(measured > 0)) return previous > 0 ? previous : 60;
    if (!(previous > 0)) return measured;
    return Math.round((previous * 3 + measured) / 4);
  }

  // ── wiersze ──

  /**
   * Tekst piosenki (wynik lyrics-core: {lines:[{start (ms), value}], offset, synced}) i tłumaczenie (tablica równoległa do linii albo null)
   * → wiersze. Czas linii w sekundach: (start − offset)/1000, tak jak liczy to okno tekstów (timing.active porównuje start ≤ pozycja + offset).
   */
  function lyricRows(result, translation) {
    if (!result || !Array.isArray(result.lines)) return [];
    const synced = !!result.synced;
    const offset = finite(result.offset) ? result.offset : 0;
    const out = [];
    result.lines.slice(0, MAX_ROWS).forEach((line, i) => {
      const value = String((line && line.value) || "").replace(/\s+/g, " ").trim();
      const at = synced && line && finite(line.start) ? Math.max(0, (line.start - offset) / 1000) : null;
      const translated = Array.isArray(translation) && translation[i] ? String(translation[i]).replace(/\s+/g, " ").trim() : "";
      out.push({ t: value || "♪", tr: translated && translated !== value ? translated : "", at, who: "" });
    });
    return out;
  }

  /**
   * Transkrypt (wynik transcript-core.normalize: {timed, segments:[{s, t, who, i}]}) i mapa tłumaczenia {i segmentu → tekst} → wiersze.
   * Bez czasów (timed=false) `at` to null, więc nie ma śledzenia.
   */
  function transcriptRows(data, map) {
    if (!data || !Array.isArray(data.segments)) return [];
    const timed = data.timed !== false;
    return data.segments.slice(0, MAX_ROWS).map((seg) => ({
      t: String(seg.t || ""),
      tr: map && seg.i !== undefined && map[seg.i] ? String(map[seg.i]) : "",
      at: timed && finite(seg.s) ? seg.s : null,
      who: seg.who ? String(seg.who) : "",
    }));
  }

  /** Wiersze z dopisanym tłumaczeniem (po przyjściu tłumaczenia nie trzeba pobierać tekstu od nowa). */
  function withTranslation(rows, translations) {
    return (rows || []).map((row, i) => Object.assign({}, row, { tr: translations && translations[i] ? String(translations[i]) : row.tr || "" }));
  }

  /** Ciało zapytania o tłumaczenie tekstu piosenki: POST /piterfy-api/translate (serwer cache'uje wynik). */
  function lyricsTranslateBody(songId, rows) {
    return { song: String(songId || ""), target: "pl", lines: (rows || []).map((row) => String(row.t === "♪" ? "" : row.t || "")) };
  }

  /**
   * Odpowiedź /piterfy-api/translate → {skipped:true} (tekst już po polsku), {lines:[…]} (tyle samo co wierszy) albo null (zły format).
   */
  function normalizeLyricsTranslation(body, count) {
    if (!body || typeof body !== "object") return null;
    if (body.skipped) return { skipped: true, lines: null };
    if (!Array.isArray(body.lines) || body.lines.length !== count) return null;
    return { skipped: false, lines: body.lines.map((x) => String(x == null ? "" : x)) };
  }

  /** Czy ten rodzaj napisów pozwala na śledzenie (ma czasy). */
  const hasTiming = (rows) => !!(rows && rows.length && finite(rows[0].at));

  /** Krótki opis stanu do paska nad napisami. */
  function statusText(kind, state, extra) {
    if (state === "loading") return kind === "podcast" ? tr("Szukam transkrypcji…", "Looking for a transcript…") : tr("Szukam tekstu…", "Looking for lyrics…");
    if (state === "none") return extra || (kind === "podcast" ? tr("Dla tego odcinka nie ma transkrypcji.", "There is no transcript for this episode.") : tr("Brak tekstu dla tego nagrania.", "No lyrics for this recording."));
    if (state === "error") return extra || tr("Nie udało się pobrać napisów.", "Could not load the captions.");
    if (state === "idle") return tr("Włącz utwór, aby zobaczyć napisy.", "Play a song to see captions.");
    return extra || "";
  }

  /** Opis stanu tłumaczenia (pusty = nic do pokazania). */
  function translationText(state) {
    switch (state) {
      case "loading": return tr("Tłumaczę…", "Translating…");
      case "pending": return tr("Tłumaczenie się liczy, wróć za chwilę.", "The translation is being prepared, check back soon.");
      case "unavailable": return tr("Tłumaczenie niedostępne.", "Translation unavailable.");
      case "off": return tr("Tłumaczenia nie są skonfigurowane na serwerze.", "Translations are not set up on the server.");
      case "error": return tr("Tłumaczenie chwilowo niedostępne.", "Translation temporarily unavailable.");
      case "same": return tr("To już po polsku.", "Already in Polish.");
      default: return "";
    }
  }

  return {
    RADIUS, RESUME_MS, FOLLOW_ANCHOR, LEAD_S, SIZES, DEFAULT_SIZE, SIZE_KEY, TRANSLATE_KEY, MAX_ROWS,
    clampSize, sizePx, windowRange, activeIndex, followAllowed, scrollTarget, nearTarget, rowHeight, offsetOf, indexAtOffset, spacers, nextAverage,
    lyricRows, transcriptRows, withTranslation, lyricsTranslateBody, normalizeLyricsTranslation, hasTiming, statusText, translationText,
  };
});
