/* Piterfy — okładki: estetyczny zamiennik, gdy okładki brak albo się nie ładuje, i dobór rozmiaru (czysta logika bez DOM; testy: cover-core.test.cjs).
 *
 *   svg({ seed, title, kind, flat }) → deterministyczny obrazek SVG: gradient z wyselekcjonowanej palety (ten sam tytuł zawsze daje ten sam
 *                                      kolor), delikatny geometryczny wzór (inny dla muzyki i podcastów), monogram z tytułu i ikona rodzaju
 *                                      (nuta, mikrofon, osoba). Biały tekst ma na każdym kolorze palety kontrast co najmniej 3 : 1, więc
 *                                      zamiennik jest czytelny tak samo w jasnym i w ciemnym motywie (kolory są stałe, jak okładka).
 *   dataUri(opts)                    → ten sam obrazek jako data:image/svg+xml (do tła CSS albo <img>), z małym podręcznym zbiorem.
 *   flat: true                       → tryb Lite: jeden kolor i sam monogram (bez gradientu i wzoru).
 *   compact: true                    → miniatura w wierszu listy (~40 px): gradient i monogram, bez wzoru i ikony (przy tym rozmiarze to tylko szum).
 *   paletteFor(seed)                 → { from, to, angle, pattern, hash } (np. do rysowania na canvasie).
 *   snapSize(cssPx, dpr, opts)       → rozmiar getCoverArt: najmniejszy z przyjętych (cache serwera lubi powtarzalne rozmiary), który
 *                                      wystarcza na ekranie z daną gęstością pikseli; nie więcej niż `max`.
 * Bez bibliotek; składnia i API zgodne z Safari 15. */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.PiterfyCoverCore = api;
})(typeof window !== "undefined" ? window : globalThis, () => {
  "use strict";

  /** Pary [ciemniejszy, jaśniejszy] kolor gradientu. Biały tekst: ≥ 4,5 : 1 na ciemniejszym i ≥ 3 : 1 na jaśniejszym (pilnuje test). */
  const PALETTE = [
    ["#1d4ed8", "#3b82f6"], // niebieski
    ["#6d28d9", "#a855f7"], // fiolet
    ["#be185d", "#ec4899"], // róż
    ["#b91c1c", "#ef4444"], // czerwień
    ["#c2410c", "#ea580c"], // pomarańcz
    ["#92400e", "#d97706"], // bursztyn
    ["#15803d", "#22a355"], // zieleń
    ["#0f766e", "#0d9488"], // morski
    ["#0e7490", "#0891b2"], // cyjan
    ["#4338ca", "#6366f1"], // indygo
    ["#86198f", "#c026d3"], // fuksja
    ["#9f1239", "#e11d48"], // malina
    ["#1e3a8a", "#2563eb"], // granat
    ["#334155", "#64748b"], // grafit
    ["#3f6212", "#65a30d"], // oliwka
    ["#581c87", "#9333ea"], // śliwka
  ];
  const ANGLES = [135, 160, 115, 200, 150, 120];
  const PATTERNS = {
    music: ["rings", "stripes", "dots", "arcs"],
    podcast: ["bars", "radio", "wave", "ripple"],
    artist: ["rings", "arcs", "dots", "stripes"],
  };
  const KINDS = ["music", "podcast", "artist"];

  // ikony 24 × 24 (kształty proste, własny rysunek: nuta, mikrofon, osoba)
  const ICONS = {
    music: "M12 3v10.55A4 4 0 1 0 14 17V7h4V3h-6z",
    podcast: "M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zm5-3a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.92V21h2v-3.08A7 7 0 0 0 19 11h-2z",
    artist: "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z",
  };

  /** FNV-1a 32-bit po jednostkach UTF-16: szybki, równomierny, taki sam w każdej przeglądarce i w Node. */
  function hash32(text) {
    const s = String(text == null ? "" : text);
    let h = 0x811c9dc5;
    for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 0x01000193); }
    return h >>> 0;
  }

  function normKind(kind) { return KINDS.indexOf(kind) >= 0 ? kind : "music"; }

  function paletteFor(seed, kind) {
    const h = hash32(String(seed == null ? "" : seed).trim().toLowerCase());
    const pair = PALETTE[h % PALETTE.length];
    const patterns = PATTERNS[normKind(kind)];
    return { from: pair[0], to: pair[1], angle: ANGLES[(h >>> 8) % ANGLES.length], pattern: patterns[(h >>> 12) % patterns.length], hash: h };
  }

  // ── kontrast (WCAG) ──
  function channel(v) { const c = v / 255; return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4); }
  function luminance(hex) {
    const m = /^#?([0-9a-f]{6})$/i.exec(String(hex));
    if (!m) return 0;
    const n = parseInt(m[1], 16);
    return 0.2126 * channel((n >> 16) & 255) + 0.7152 * channel((n >> 8) & 255) + 0.0722 * channel(n & 255);
  }
  function contrast(a, b) {
    const x = luminance(a), y = luminance(b);
    return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
  }

  // ── monogram ──
  const SKIP = ["the", "a", "an", "i", "w", "z", "o", "u", "na", "do", "of", "de", "la", "le", "el"];
  function firstChar(word) { return Array.from(word)[0] || ""; }

  /** Jedna albo dwie litery z tytułu: „Komputer Świat Podcast” → „KŚ”, „Radiohead” → „R”, „The Beatles” → „B”. Bez liter i cyfr → „”. */
  function monogram(title) {
    const words = String(title == null ? "" : title).split(/[^\p{L}\p{N}]+/u).filter(Boolean);
    if (!words.length) return "";
    const meaningful = words.filter((w) => SKIP.indexOf(w.toLowerCase()) < 0);
    const use = meaningful.length ? meaningful : words;
    const letters = use.length > 1 ? firstChar(use[0]) + firstChar(use[1]) : firstChar(use[0]);
    return letters.toLocaleUpperCase("pl");
  }

  // ── rysowanie ──
  const esc = (s) => String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
  const W = 200;

  function pattern(name, h) {
    const wh = "#fff";
    switch (name) {
      case "rings": {
        const cx = 40 + ((h >>> 3) % 120), cy = 40 + ((h >>> 11) % 120);
        let out = "";
        [30, 58, 86, 114, 142].forEach((r, i) => { out += '<circle cx="' + cx + '" cy="' + cy + '" r="' + r + '" fill="none" stroke="' + wh + '" stroke-opacity="' + (i % 2 ? 0.08 : 0.15) + '" stroke-width="10"/>'; });
        return out;
      }
      case "stripes": {
        let out = '<g transform="rotate(' + (20 + ((h >>> 5) % 50)) + ' 100 100)" fill="' + wh + '" fill-opacity="0.1">';
        for (let i = -2; i < 8; i++) out += '<rect x="' + (i * 38 - 10) + '" y="-60" width="16" height="320"/>';
        return out + "</g>";
      }
      case "dots": {
        const ox = (h >>> 4) % 18, oy = (h >>> 9) % 18;
        let out = '<g fill="' + wh + '" fill-opacity="0.16">';
        for (let i = 0; i < 6; i++) for (let j = 0; j < 6; j++) out += '<circle cx="' + (ox + 12 + i * 34) + '" cy="' + (oy + 12 + j * 34) + '" r="' + (2 + ((h >>> ((i * 6 + j) % 24)) & 3)) + '"/>';
        return out + "</g>";
      }
      case "arcs": {
        const corner = (h >>> 5) & 3, cx = corner & 1 ? 200 : 0, cy = corner & 2 ? 200 : 0;
        return '<circle cx="' + cx + '" cy="' + cy + '" r="104" fill="none" stroke="' + wh + '" stroke-opacity="0.16" stroke-width="20"/>' +
          '<circle cx="' + cx + '" cy="' + cy + '" r="148" fill="none" stroke="' + wh + '" stroke-opacity="0.09" stroke-width="16"/>';
      }
      case "bars": {
        let out = '<g fill="' + wh + '" fill-opacity="0.2">';
        for (let i = 0; i < 11; i++) {
          const height = 22 + ((h >>> ((i * 3) % 26)) & 7) * 9;
          out += '<rect x="' + (20 + i * 16) + '" y="' + (150 - height / 2) + '" width="9" height="' + height + '" rx="4.5"/>';
        }
        return out + "</g>";
      }
      case "radio": {
        const cx = (h >>> 5) & 1 ? 200 : 0;
        let out = "";
        [50, 90, 130, 170].forEach((r, i) => { out += '<circle cx="' + cx + '" cy="0" r="' + r + '" fill="none" stroke="' + wh + '" stroke-opacity="' + (0.2 - i * 0.04) + '" stroke-width="9"/>'; });
        return out;
      }
      case "ripple": {
        let out = "";
        [38, 72, 106, 140].forEach((r, i) => { out += '<circle cx="100" cy="212" r="' + r + '" fill="none" stroke="' + wh + '" stroke-opacity="' + (i % 2 ? 0.1 : 0.17) + '" stroke-width="9"/>'; });
        return out;
      }
      case "wave": {
        const dy = (h >>> 6) % 30;
        return '<path d="M-10 ' + (120 + dy) + ' q27 -46 55 0 t55 0 t55 0 t55 0" fill="none" stroke="' + wh + '" stroke-opacity="0.22" stroke-width="7" stroke-linecap="round"/>' +
          '<path d="M-10 ' + (148 + dy) + ' q27 -46 55 0 t55 0 t55 0 t55 0" fill="none" stroke="' + wh + '" stroke-opacity="0.12" stroke-width="7" stroke-linecap="round"/>';
      }
      default: return "";
    }
  }

  /** Obrazek SVG 200 × 200 (bez deklaracji XML; rozciąga się do kafelka, bo ma viewBox). */
  function svg(opts) {
    const o = opts || {};
    const kind = normKind(o.kind);
    const title = o.title == null ? "" : String(o.title);
    const seed = o.seed != null && o.seed !== "" ? o.seed : title;
    const p = paletteFor(seed, kind);
    const mark = monogram(title);
    const font = "-apple-system,BlinkMacSystemFont,Roboto,Arial,sans-serif";   // bez cudzysłowów: atrybut jest w podwójnych
    let body;
    if (o.flat) {
      body = '<rect width="200" height="200" fill="' + p.from + '"/>';
    } else {
      const rad = (p.angle * Math.PI) / 180;
      const x1 = (50 - 50 * Math.sin(rad)).toFixed(1), y1 = (50 + 50 * Math.cos(rad)).toFixed(1);
      const x2 = (50 + 50 * Math.sin(rad)).toFixed(1), y2 = (50 - 50 * Math.cos(rad)).toFixed(1);
      body = '<defs><linearGradient id="g" x1="' + x1 + '%" y1="' + y1 + '%" x2="' + x2 + '%" y2="' + y2 + '%"><stop offset="0" stop-color="' + p.from + '"/><stop offset="1" stop-color="' + p.to + '"/></linearGradient>' +
        '<radialGradient id="v" cx="30%" cy="25%" r="85%"><stop offset="0" stop-color="#fff" stop-opacity="0.16"/><stop offset="1" stop-color="#000" stop-opacity="0.22"/></radialGradient></defs>' +
        '<rect width="200" height="200" fill="url(#g)"/><rect width="200" height="200" fill="url(#v)"/>' + (o.compact ? "" : pattern(p.pattern, p.hash));   // compact: miniatura w wierszu, bez wzoru
    }
    const icon = '<path d="' + ICONS[kind] + '" fill="#fff"/>';
    let front;
    if (mark) {
      const size = Array.from(mark).length > 1 ? 80 : 96;
      front = '<text x="100" y="' + (100 + size * 0.35).toFixed(1) + '" text-anchor="middle" font-family="' + font + '" font-weight="800" font-size="' + size + '" fill="#000" fill-opacity="0.18" transform="translate(2 3)">' + esc(mark) + "</text>" +
        '<text x="100" y="' + (100 + size * 0.35).toFixed(1) + '" text-anchor="middle" font-family="' + font + '" font-weight="800" font-size="' + size + '" fill="#fff" fill-opacity="0.96">' + esc(mark) + "</text>" +
        (o.flat || o.compact || kind === "artist" ? "" : '<g transform="translate(14 160) scale(1.1)" fill-opacity="0.8" opacity="0.8">' + icon + "</g>");   // artysta bywa w kole: bez ikony w rogu
    } else {
      front = '<g transform="translate(56 56) scale(3.5)" opacity="0.9">' + icon + "</g>";
    }
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ' + W + " " + W + '" preserveAspectRatio="xMidYMid slice">' + body + front + "</svg>";
  }

  const URI_MAX = 300;
  const uris = new Map();
  /** data:image/svg+xml dla tła CSS albo <img>; zapamiętuje do 300 ostatnich (ten sam tytuł nie jest budowany drugi raz). */
  function dataUri(opts) {
    const o = opts || {};
    const key = [normKind(o.kind), o.flat ? 1 : 0, o.compact ? 1 : 0, o.seed == null ? "" : o.seed, o.title == null ? "" : o.title].join("\u0001");
    const hit = uris.get(key);
    if (hit) return hit;
    const uri = "data:image/svg+xml," + encodeURIComponent(svg(o));
    if (uris.size >= URI_MAX) uris.delete(uris.keys().next().value);
    uris.set(key, uri);
    return uri;
  }

  // ── rozmiary okładek ──
  const SIZES = [64, 80, 120, 160, 240, 300, 480, 640];

  /** Rozmiar do getCoverArt: cssPx × gęstość pikseli (1–3), zaokrąglony w górę do przyjętego rozmiaru, nie większy niż opts.max (Lite: 160). */
  function snapSize(cssPx, dpr, opts) {
    const o = opts || {};
    const ratio = Math.min(3, Math.max(1, Number(dpr) || 1));
    const max = o.max > 0 ? o.max : SIZES[SIZES.length - 1];
    const wanted = Math.ceil((Number(cssPx) > 0 ? Number(cssPx) : 160) * ratio);
    for (let i = 0; i < SIZES.length; i++) if (SIZES[i] >= wanted) return Math.min(SIZES[i], max);
    return Math.min(SIZES[SIZES.length - 1], max);
  }

  return { PALETTE, KINDS, SIZES, hash32, paletteFor, luminance, contrast, monogram, svg, dataUri, snapSize };
});
