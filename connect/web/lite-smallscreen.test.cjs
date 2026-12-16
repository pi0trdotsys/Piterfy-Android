/* Strażnik małych ekranów trybu Lite (iPhone SE 1. gen.: 320×568 pt, z paskami Safari ok. 320×460, Safari 15). Układ mierzony w przeglądarce
 * (USAGE.md, „Małe ekrany”); tu tylko pilnujemy umów w lite.css, które łatwo zepsuć kolejną zmianą: bloki @media dla wąskich i niskich okien,
 * cele dotykowe ≥ 44 px, brak stałych szerokości powyżej 320 px, env(safe-area-inset-*) przy pasku i pełnym ekranie, bez nowych zależności. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const css = fs.readFileSync(path.join(__dirname, "lite.css"), "utf8").replace(/\/\*[\s\S]*?\*\//g, "");

/** Treść pierwszego bloku `@media <query> { … }` (z zagnieżdżonymi klamrami). */
function media(query) {
  const start = css.indexOf("@media " + query);
  assert.ok(start >= 0, "brak @media " + query);
  let depth = 0;
  for (let i = css.indexOf("{", start); i < css.length; i++) {
    if (css[i] === "{") depth++;
    if (css[i] === "}" && --depth === 0) return css.slice(css.indexOf("{", start) + 1, i);
  }
  throw new Error("niedomknięty @media " + query);
}
const px = (block, selector, prop) => {
  const rule = block.split("}").map((r) => r.split("{")).find(([sel]) => sel && sel.split(",").some((s) => s.trim() === selector));
  const m = rule && rule[1].match(new RegExp("(?:^|[;\\s])" + prop + ":\\s*(\\d+)px"));
  return m ? Number(m[1]) : null;
};

test("lite.css: blok dla wąskich ekranów (≤ 340 px) zmniejsza rzędy sterowania, ale zostawia cele dotykowe ≥ 44 px", () => {
  const narrow = media("(max-width: 340px)");
  // rząd prev/play/next: 2×64 + 88 + 2×16 = 248 ≤ 288 (320 − 2×16), pięć małych: 5×48 + 4×10 = 280 ≤ 288
  const prev = px(narrow, ".pf-lite-prev", "width"), play = px(narrow, ".pf-lite-play-big", "width"), gap = px(narrow, ".pf-lite-main", "gap");
  assert.ok(prev >= 44 && play >= 44 && gap >= 0, "przyciski główne ≥ 44 px");
  assert.ok(2 * prev + play + 2 * gap <= 320 - 2 * 16, "rząd prev/play/next mieści się w 320 pt");
  const small = px(narrow, ".pf-lite-small", "width"), subGap = px(narrow, ".pf-lite-sub", "gap");
  assert.ok(small >= 44, "małe przyciski ≥ 44 px (iOS)");
  assert.ok(5 * small + 4 * subGap <= 320 - 2 * 16, "pięć małych przycisków mieści się w 320 pt");
  assert.match(narrow, /-webkit-line-clamp:\s*2/, "tytuł zawija się do dwóch linii");
  assert.match(narrow, /text-overflow:\s*ellipsis/, "wykonawca ucinany wielokropkiem");
});

test("lite.css: blok dla niskich okien (≤ 600 px) zmniejsza okładkę i odstępy, a poniżej 480 px chowa okładkę", () => {
  const low = media("(max-height: 600px)");
  assert.match(low, /\.pf-lite-art\s*\{[^}]*max-height:\s*\d+vh/, "okładka skaluje się z wysokością okna");
  assert.match(low, /env\(safe-area-inset-bottom\)/, "odstęp pod przyciskami uwzględnia pasek systemowy");
  assert.match(media("(max-height: 480px)"), /\.pf-lite-art\s*\{\s*display:\s*none/, "okładka znika w bardzo niskim oknie");
});

test("lite.css: żadna stała szerokość/wysokość przycisku, paska i arkusza nie przekracza 320 px", () => {
  const onScreen = css.replace(/[^{}]*\{[^}]*left:\s*-10000px[^}]*\}/g, "");   // natywny panel Navidrome poza ekranem (760 px) nie liczy się
  const widths = [...onScreen.matchAll(/(?:^|[;{\s])(?:width|min-width|height):\s*(\d+)px/g)].map((m) => Number(m[1]));
  assert.ok(widths.length > 0);
  assert.ok(widths.every((w) => w <= 320), "stała wartość > 320 px: " + widths.filter((w) => w > 320).join(", "));
});

test("lite.css: pasek i pełny ekran uwzględniają safe-area (notch, dolny pasek Safari)", () => {
  const bar = css.match(/\.pf-lite-bar\s*\{[^}]*\}/)[0], sheet = css.match(/\.pf-lite-sheet\s*\{[^}]*overflow-y[^}]*\}/)[0];
  assert.match(bar, /env\(safe-area-inset-bottom\)/);
  assert.match(sheet, /env\(safe-area-inset-top\)/);
  assert.match(sheet, /env\(safe-area-inset-bottom\)/);
  assert.match(css, /\.pf-lite-volpop\s*\{[^}]*calc\(var\(--pf-lite-bar\)\s*\+\s*env\(safe-area-inset-bottom\)/, "okno głośności nad paskiem i safe-area");
});

test("lite.css: małe ekrany bez nowoczesnych funkcji niedostępnych w Safari 15 i bez nowych zależności", () => {
  assert.ok(!/:has\(|@container|\bdvh\b|\binset\s*:|@import|url\(\s*["']?https?:/.test(css), "funkcje spoza Safari 15 lub zewnętrzne zasoby w lite.css");
  assert.ok(!/blur\(|@keyframes/.test(css), "efekty niedozwolone w Lite");
});
