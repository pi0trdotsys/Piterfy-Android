/* Strażnik tokenów projektowych (docs/design-tokens-web.md): „gołe” kolory i rozmiary czcionek poza tokenami nie mogą się mnożyć (ratchet),
 * każdy użyty token --pf-* jest zdefiniowany, a pary kolorów tokenów spełniają kontrast WCAG (tekst 4,5:1, elementy interfejsu 3:1).
 * Dodajesz styl? Użyj var(--pf-…). Zmniejszyłeś liczbę gołych wartości? Obniż BASELINE niżej (test nie pozwoli jej podnieść).
 * PF_PRINT_BASELINE=1 node design-tokens.test.cjs wypisuje aktualne liczby. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const DIR = __dirname;
const files = fs.readdirSync(DIR).filter((f) => f.endsWith(".css")).sort();
const read = (f) => fs.readFileSync(path.join(DIR, f), "utf8");

/** CSS bez komentarzy, bez wygenerowanego bloku motywów i bez bloku tokenów (tam kolory i rozmiary są definicjami). */
function stripped(name) {
  let text = read(name).replace(/\/\*[\s\S]*?\*\//g, "");
  if (name === "piterfy.css") {
    text = text.replace(/\/\* piterfy-themes:begin[\s\S]*?piterfy-themes:end \*\//g, "");
    text = text.replace(/\/\*[\s\S]*?\*\//g, "");
  }
  return text;
}
function withoutTokenBlock(name, text) {
  if (name !== "piterfy.css") return text;
  return text.replace(/:root \{\s*--pf-accent: #1db954;[\s\S]*?--pf-tap: 44px;\s*\}/, "");
}
const blocks = (text) => (text.match(/\{([^{}]*)\}/g) || []).join("\n");

function counts(name) {
  const body = blocks(withoutTokenBlock(name, stripped(name)));
  // czysta biel i czerń to stałe, nie kolory motywu: nie liczymy ich do „gołych” kolorów
  const colors = (body.match(/#[0-9a-fA-F]{3,8}\b/g) || []).filter((c) => !/^#(?:fff|ffffff|000|000000)$/i.test(c)).length;
  const fonts = (body.match(/font-size:\s*\d+(?:\.\d+)?px/g) || []).length +
    (body.match(/\bfont:\s*(?:(?:italic|normal|bold|bolder|[1-9]00)\s+)*\d+(?:\.\d+)?px/g) || []).length;
  return { colors, fonts };
}

// Stan po wprowadzeniu tokenów. Poza migracją: pliki startu Lite (lite, cover, why, podcast, status; budżet bajtów), cast-receiver (osobna strona)
// i miniplayer (ładowany też do okienka Picture-in-Picture, czyli osobnego dokumentu bez piterfy.css, więc bez zmiennych).
const BASELINE = {
  "appearance.css": { colors: 24, fonts: 0 },
  "artist.css": { colors: 9, fonts: 0 },
  "audit.css": { colors: 18, fonts: 0 },
  "canvas.css": { colors: 4, fonts: 0 },
  "cast-receiver.css": { colors: 48, fonts: 0 },
  "connect.css": { colors: 13, fonts: 0 },
  "cover.css": { colors: 1, fonts: 0 },
  "crossfade.css": { colors: 26, fonts: 0 },
  "dj-flow.css": { colors: 1, fonts: 0 },
  "experience.css": { colors: 20, fonts: 2 },
  "glass.css": { colors: 14, fonts: 0 },
  "hub.css": { colors: 17, fonts: 0 },
  "lang.css": { colors: 48, fonts: 0 },
  "library.css": { colors: 50, fonts: 0 },
  "lite.css": { colors: 40, fonts: 15 },
  "lyrics.css": { colors: 15, fonts: 0 },
  "miniplayer.css": { colors: 32, fonts: 12 },
  "motion.css": { colors: 6, fonts: 0 },
  "notify.css": { colors: 10, fonts: 0 },
  "piterfy.css": { colors: 428, fonts: 4 },
  "podcast-ux.css": { colors: 1, fonts: 0 },
  "podcast.css": { colors: 2, fonts: 8 },
  "search-all.css": { colors: 1, fonts: 0 },
  "stats.css": { colors: 7, fonts: 2 },
  "status.css": { colors: 11, fonts: 11 },
  "transcript.css": { colors: 31, fonts: 0 },
  "why.css": { colors: 4, fonts: 3 },
};

if (process.env.PF_PRINT_BASELINE) {
  const out = {};
  files.forEach((f) => { out[f] = counts(f); });
  console.log(JSON.stringify(out));
}

test("ratchet: gołe kolory i rozmiary czcionek nie przybywają (nowe style używają tokenów --pf-*)", () => {
  const over = [];
  files.forEach((f) => {
    const now = counts(f), was = BASELINE[f] || { colors: 0, fonts: 0 };
    if (now.colors > was.colors) over.push(f + ": kolorów " + now.colors + " > " + was.colors + " — użyj var(--pf-…) albo dodaj token");
    if (now.fonts > was.fonts) over.push(f + ": rozmiarów czcionki " + now.fonts + " > " + was.fonts + " — użyj var(--pf-fs-…)");
  });
  assert.deepEqual(over, [], "\n" + over.join("\n"));
});

test("każdy użyty token skali (--pf-fs-*, --pf-r-*, --pf-sp-*, --pf-ov-*, --pf-shade-*, --pf-ok/warn/danger, --pf-tap) jest zdefiniowany w piterfy.css", () => {
  const defined = new Set((read("piterfy.css").match(/--pf-[a-z0-9-]+(?=\s*:)/g) || []));
  const used = new Set();
  files.forEach((f) => (read(f).match(/var\(\s*(--pf-(?:fs|r|sp|ov|shade)-[a-z0-9]+|--pf-(?:ok|warn|danger|tap|accent-hover))\b/g) || [])
    .forEach((m) => used.add(m.replace(/var\(\s*/, ""))));
  const missing = [...used].filter((t) => !defined.has(t));
  assert.deepEqual(missing, [], "niezdefiniowane tokeny: " + missing.join(", "));
  assert.ok(used.size >= 15, "migracja powinna używać wielu tokenów, jest: " + used.size);
});

test("skala czcionek ma osiem stopni i rośnie", () => {
  const scale = ["xs", "sm", "md", "base", "lg", "xl", "xxl", "xxxl"].map((k) => Number(new RegExp("--pf-fs-" + k + ":\\s*(\\d+)px").exec(read("piterfy.css"))[1]));
  assert.equal(scale.length, 8);
  scale.forEach((v, i) => { if (i) assert.ok(v > scale[i - 1], "stopnie rosną: " + scale.join(", ")); });
  assert.ok(scale[0] >= 11, "najmniejszy tekst nie mniejszy niż 11 px");
});

// ── kontrast WCAG ──
const lum = (hex) => {
  const h = hex.replace("#", "");
  const c = [0, 2, 4].map((i) => parseInt(h.slice(i, i + 2), 16) / 255).map((x) => (x <= 0.03928 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4)));
  return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
};
const ratio = (a, b) => { const [hi, lo] = [lum(a), lum(b)].sort((x, y) => y - x); return (hi + 0.05) / (lo + 0.05); };

test("kontrast: domyślny motyw i każdy motyw okolicznościowy — tekst 4,5:1, tekst przygaszony 4,5:1, akcent 3:1", () => {
  const css = read("piterfy.css");
  const sets = { domyslny: { bg: "#000000", panel: "#121212", card: "#181818", text: "#ffffff", muted: "#b3b3b3", accent: "#1db954" } };
  const re = /html\[data-pf-theme="([a-z_0-9]+)"\] \{([^}]*)\}/g;
  let m;
  while ((m = re.exec(css))) {
    const v = {};
    (m[2].match(/--pf-[a-z0-9-]+:\s*#[0-9A-Fa-f]{6}/g) || []).forEach((d) => { const [k, val] = d.split(/:\s*/); v[k.replace("--pf-", "")] = val; });
    if (v.text && v.bg) sets[m[1]] = v;
  }
  assert.ok(Object.keys(sets).length >= 10, "znaleziono motywy: " + Object.keys(sets).join(", "));
  const bad = [];
  Object.entries(sets).forEach(([name, v]) => {
    [["text", "bg", 4.5], ["text", "card", 4.5], ["muted", "bg", 4.5], ["muted", "card", 4.5], ["accent", "card", 3]].forEach(([fg, bg, min]) => {
      if (v[fg] && v[bg] && ratio(v[fg], v[bg]) < min) bad.push(name + ": " + fg + " na " + bg + " = " + ratio(v[fg], v[bg]).toFixed(2) + " < " + min);
    });
  });
  assert.deepEqual(bad, [], "za niski kontrast:\n" + bad.join("\n"));
});

test("kontrast: kolory stanu (ok, ostrzeżenie, błąd) czytelne na tle karty", () => {
  const css = read("piterfy.css");
  const get = (k) => new RegExp("--pf-" + k + ":\\s*(#[0-9a-fA-F]{6})").exec(css)[1];
  ["ok", "warn", "danger"].forEach((k) => assert.ok(ratio(get(k), "#181818") >= 4.5, k + " na karcie"));
});

test("żaden token nie wskazuje sam na siebie (cykl w CSS unieważnia zmienną: tak zniknął zielony kolor marki w domyślnym motywie)", () => {
  files.forEach((f) => {
    const cycle = stripped(f).match(/(--[\w-]+)\s*:\s*var\(\1\b[^)]*\)/);
    assert.equal(cycle, null, f + ": " + (cycle && cycle[0]));
  });
});
