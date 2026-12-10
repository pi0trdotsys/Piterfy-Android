/* Strażnicy wydajności trybu Lite (iPhone SE 2016 / iPad mini 4, Safari 15). Nie mierzą czasu (do tego trzeba urządzenia, patrz USAGE.md),
 * tylko pilnują umów, które łatwo zepsuć kolejną zmianą: bez rozmyć i filtrów w CSS Lite, bez szybkich timerów, bez nieskalowanych okładek,
 * bez modułów pełnej wersji w kodzie Lite i bez Web Audio na iPhonie. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const DIR = __dirname;
const read = (f) => fs.readFileSync(path.join(DIR, f), "utf8");
const stripComments = (text) => text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/(^|[^:"'`\\])\/\/[^\n]*/g, "$1");

/** Lista plików startu Lite z lite-budget.test.cjs (jedno źródło prawdy: loadery uruchamia tamten test). */
function liteStartup() {
  const source = read("lite-budget.test.cjs");
  const block = source.slice(source.indexOf("const LITE_STARTUP = ["), source.indexOf("];", source.indexOf("const LITE_STARTUP = [")));
  return [...block.matchAll(/"([^"]+\.(?:js|css))"/g)].map((m) => m[1]);
}
const liteJs = () => liteStartup().filter((f) => f.endsWith(".js"));
const LITE_OWN = ["lite.js", "lite-core.js", "lite-captions.js", "lite-captions-core.js", "lite-governor.js", "lite-hint.js"];

/** Argumenty wywołania `name(...)`: zwraca listę napisów argumentów najwyższego poziomu (zagnieżdżone nawiasy, napisy i szablony liczone poprawnie). */
function calls(text, name) {
  const out = [];
  const re = new RegExp("(?:^|[^\\w$.])" + name + "\\(", "g");
  let m;
  while ((m = re.exec(text))) {
    let i = m.index + m[0].length, depth = 1, start = i, quote = "";
    const args = [];
    for (; i < text.length && depth > 0; i++) {
      const c = text[i];
      if (quote) { if (c === "\\") i++; else if (c === quote) quote = ""; continue; }
      if (c === '"' || c === "'" || c === "`") quote = c;
      else if (c === "(" || c === "[" || c === "{") depth++;
      else if (c === ")" || c === "]" || c === "}") { depth--; if (depth === 0) args.push(text.slice(start, i)); }
      else if (c === "," && depth === 1) { args.push(text.slice(start, i)); start = i + 1; }
    }
    out.push({ args: args.map((a) => a.trim()), line: text.slice(0, m.index).split("\n").length });
  }
  return out;
}

test("pomocnik calls() poprawnie wyciąga okres setInterval (kontrola samego testu)", () => {
  const found = calls("a(); setInterval(() => { x(1, 2); }, 1500); setInterval(f, 250);window.setInterval(g, 9)", "setInterval");
  assert.deepEqual(found.map((c) => c.args[c.args.length - 1]), ["1500", "250"], "window.setInterval celowo pomijane (kropka)");
});

test("lite.css: bez rozmyć, filtrów, will-change i własnych animacji (poza wyłączaniem ich)", () => {
  const css = stripComments(read("lite.css"));
  const decls = [...css.matchAll(/([a-z-]+)\s*:\s*([^;}]+)[;}]/g)].map((m) => [m[1], m[2].trim()]);
  const bad = [];
  decls.forEach(([prop, value]) => {
    if (/backdrop-filter$/.test(prop) && !/^none\b/.test(value)) bad.push(prop + ": " + value);
    if (prop === "filter" && !/^none\b/.test(value)) bad.push(prop + ": " + value);
    if (prop === "will-change" && !/^auto\b/.test(value)) bad.push(prop + ": " + value);
    if (prop === "animation" && !/^none\b/.test(value)) bad.push(prop + ": " + value);
    if (prop === "transition" && !/^none\b/.test(value)) bad.push(prop + ": " + value);
  });
  assert.deepEqual(bad, [], "lite.css włącza efekty: " + bad.join("; "));
  assert.ok(!/blur\(|drop-shadow\(|@keyframes/.test(css), "lite.css nie definiuje rozmyć ani własnych animacji");
  assert.ok(/backdrop-filter:\s*none\s*!important/.test(css), "reset efektów pod html[data-pf-lite] musi zostać");
});

test("kod startu Lite: setInterval poniżej 250 ms tylko jako krótkie odpytywanie, które samo się kończy (clearInterval w tym samym pliku)", () => {
  const offenders = [];
  [...liteJs(), "piterfy.js", ...LITE_OWN.filter((f) => !liteJs().includes(f))].forEach((file) => {
    const text = stripComments(read(file));
    calls(text, "setInterval").forEach((c) => {
      const period = Number(String(c.args[c.args.length - 1]).replace(/_/g, ""));
      if (!Number.isFinite(period) || period >= 250) return;   // 250 ms i więcej: reguluje je lite-governor.js (do 1 s)
      if (!/clearInterval/.test(text) || period < 50) offenders.push(file + ":" + c.line + " (" + period + " ms)");
    });
  });
  assert.deepEqual(offenders, [], "szybkie, niekończące się timery: " + offenders.join(", "));
});

test("własny kod Lite (lite*.js): nie ma requestAnimationFrame w pętli odtwarzacza, a przy ukrytej karcie napisy zwalniają", () => {
  assert.ok(!/requestAnimationFrame/.test(stripComments(read("lite.js"))), "lite.js bez requestAnimationFrame");
  assert.ok(!/requestAnimationFrame/.test(stripComments(read("lite-core.js"))));
  assert.ok(!/setInterval/.test(stripComments(read("lite-captions.js"))), "napisy: tylko jeden setTimeout, bez setInterval");
  assert.match(read("lite-captions.js"), /document\.hidden \? 2000/, "napisy w tle tykają rzadziej");
  const liteIntervals = calls(stripComments(read("lite.js")), "setInterval");
  assert.ok(liteIntervals.length <= 1, "lite.js: jeden timer oczekujący na store, kończący się sam (clearInterval)");
  assert.ok(/clearInterval\(wait\)/.test(read("lite.js")));
});

test("okładki w kodzie startu Lite zawsze z rozmiarem (size=), żeby nie dekodować pełnych obrazów na A9", () => {
  const offenders = [];
  [...liteJs(), "lite.js", "lite-captions.js"].forEach((file) => {
    const lines = read(file).split("\n");
    lines.forEach((line, i) => {
      if (!/getCoverArt/.test(line) || /^\s*(\*|\/\/|\/\*)/.test(line)) return;
      const window = lines.slice(Math.max(0, i - 3), i + 2).join("\n");
      if (!/\bsize\b/.test(window)) offenders.push(file + ":" + (i + 1));
    });
  });
  assert.deepEqual(offenders, [], "getCoverArt bez size: " + offenders.join(", "));
  assert.ok(/withCoverSize\(/.test(read("lite.js")), "odtwarzacz Lite prosi o okładki przez withCoverSize");
});

test("kod Lite nie wciąga modułów pełnej wersji (szkło, canvas, morph, miniplayer, crossfade, speed, feel, gesty, fala, tryb nauki, statystyki…)", () => {
  const forbidden = /\b(glass|canvas|morph|miniplayer|crossfade|speed|artist|radar|dj-flow|dj-core|feel|gestures|wave|lang|lang-core|stats|audit|notify|lyrics|transcript)(?:-core)?\.(?:js|css)\b/g;
  const allowed = new Set(["transcript-core.js", "lyrics-core.js"]);   // napisy w Lite korzystają tylko z rdzeni
  const offenders = [];
  LITE_OWN.forEach((file) => {
    [...stripComments(read(file)).matchAll(forbidden)].forEach((m) => { if (!allowed.has(m[0])) offenders.push(file + ": " + m[0]); });
  });
  assert.deepEqual(offenders, [], "pełna wersja w kodzie Lite: " + offenders.join(", "));
});

test("Web Audio tylko na iPadzie: graf powstaje wyłącznie za strażnikiem iOS (iPad), a iPhone nie dostaje ani suwaka, ani AudioContext", () => {
  const code = stripComments(read("lite.js"));
  const body = (name) => code.slice(code.indexOf("function " + name + "("), code.indexOf("\n  }\n", code.indexOf("function " + name + "(")));
  assert.match(body("ensureGraph"), /^function ensureGraph\(\) \{\s*if \(!iOS \|\| vol\.mode === "off"\) return;/, "ensureGraph: najpierw strażnik iPada");
  assert.match(body("attachGraph"), /^function attachGraph\(\) \{\s*if \(!iOS \|\| vol\.mode === "off"/, "attachGraph: najpierw strażnik iPada");
  assert.match(code, /const iOS = core\.needsGainNode\(browser\)/);
  assert.match(code, /mode: hwVolume \? "off" : iOS \? "pending" : "element"/, "iPhone startuje w trybie off (bez Web Audio)");
  assert.match(code, /if \(!hwVolume\) ui\.volBtn = /, "przycisk głośności nie powstaje na iPhonie");
  assert.match(code, /if \(!hwVolume\) volumeWidget\(sheet/, "suwak w „Teraz gra” nie powstaje na iPhonie");
  assert.equal((code.match(/createMediaElementSource/g) || []).length, 1, "jedno miejsce podpinania elementu audio");
  assert.equal((code.match(/new AC\(/g) || []).length, 1, "jeden AudioContext");
  // nic poza lite.js nie podpina elementu audio w trybie Lite
  ["lite-captions.js", "lite-core.js", "lite-hint.js", "lite-governor.js"].forEach((f) => assert.ok(!/createMediaElementSource|AudioContext/.test(stripComments(read(f))), f));
});

test("regulator timerów: boot.js ładuje go tylko w Lite, a piterfy.js w Lite ogranicza update() i pomija zmiany w odtwarzaczu", () => {
  const boot = read("boot.js");
  assert.ok(boot.indexOf("lite-governor.js") > boot.indexOf("pf-lite-css"), "po lite.css");
  const main = read("piterfy.js");
  assert.match(main, /const LITE = root\.hasAttribute\("data-pf-lite"\)/);
  assert.match(main, /if \(LITE && insidePlayer\(r\.target\)\) return;/, "Lite: zmiany w odtwarzaczu nie uruchamiają update()");
  assert.match(main, /LITE \? Math\.max\(150, 400 - \(Date\.now\(\) - lastUpdate\)\) : 50/, "Lite: update() najwyżej co ~400 ms, pełna wersja bez zmian (50 ms)");
  assert.match(main, /PLAYER_AREA = "\.react-jinke-music-player-main, \.react-jinke-music-player-mobile, \.pf-lite-np"/);
});

test("pełna wersja nie dostaje regulatora ani zmian Lite: lite-governor.js nie jest ładowany przez loadery piterfy.js", () => {
  assert.ok(!/lite-governor/.test(read("piterfy.js")));
  const guard = read("lite-governor.js");
  assert.match(guard, /hasAttribute\("data-pf-lite"\)/, "plik sam sprawdza tryb Lite");
});
