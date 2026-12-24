/* Budżet trybu Lite (iPad mini 4, Safari 15, 2 GB RAM): sprawdza, ile plików i bajtów ładują loadery z końca piterfy.js na starcie w trybie Lite
 * i że ciężkie moduły się tam nie wkradają. Loadery są uruchamiane w udawanej stronie (vm), więc test zna prawdziwą listę plików, a nie zgadywaną.
 *
 * Progi pochodzą z pomiaru po odchudzeniu (docs/wip/lite-captions-volume.md): start Lite 28 plików / 482 671 B (przed: 39 / 701 146 B); potem odroczenie
 * interfejsu podcastów (why.js, podcast.js, podcast-ux.js, ~68 KB) do chwili spokoju: 25 plików, ok. 418 KB na samym starcie. Do tego boot.js dopisuje w Lite
 * jeszcze lite-governor.js (~5 KB, poza tą listą, bo nie pochodzi z loaderów piterfy.js; jego próg jest niżej).
 * Test nie zastępuje próby na prawdziwym iPadzie, ale łapie najczęstszy błąd: ktoś dokłada kolejny moduł do ścieżki startu Lite.
 * Dodajesz plik świadomie? Dopisz go do LITE_STARTUP i podnieś próg, z uzasadnieniem w commicie. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const DIR = __dirname;
const read = (f) => fs.readFileSync(path.join(DIR, f), "utf8");
const size = (f) => { try { return fs.statSync(path.join(DIR, f)).size; } catch (e) { return 0; } };
const tick = () => new Promise((resolve) => setImmediate(resolve));

/** Uruchamia loadery z piterfy.js w udawanej stronie i zwraca pliki, które dokładają (kolejność ładowania). */
async function startup({ lite, hash = "#/", events = [], flushTimers = false }) {
  const source = read("piterfy.js");
  const tail = source.slice(source.indexOf("// piterfy-cover-loader"));
  const seen = [];
  const attrs = new Set(lite ? ["data-pf-lite"] : []);
  const pending = [], timers = [], listeners = {};
  const element = (tag) => ({
    tagName: tag.toUpperCase(), style: {}, setAttribute() {}, appendChild() {}, classList: { add() {} },
    set src(v) { this._src = v; }, get src() { return this._src; }, set href(v) { this._href = v; }, get href() { return this._href; },
  });
  const document = {
    currentScript: { src: "https://x.test/piterfy-ui/piterfy.js?v=1" }, readyState: "complete",
    documentElement: { hasAttribute: (k) => attrs.has(k), setAttribute: (k) => attrs.add(k), removeAttribute() {}, toggleAttribute() {} },
    createElement: element, getElementById: () => null,
    head: {
      append(el) { this.appendChild(el); },
      appendChild(el) { const url = el._src || el._href; if (url) seen.push(url.replace(/^.*\/piterfy-ui\//, "").replace(/\?.*$/, "")); if (el.onload) pending.push(el.onload); },
    },
    body: { appendChild() {} }, querySelector: () => null, querySelectorAll: () => [], addEventListener() {},
  };
  const win = {
    document, localStorage: { getItem: () => null }, matchMedia: () => ({ matches: false }), innerWidth: 1024, location: { hash }, navigator: {},
    addEventListener(name, fn) { (listeners[name] = listeners[name] || []).push(fn); },
    removeEventListener(name, fn) { listeners[name] = (listeners[name] || []).filter((x) => x !== fn); },
  };
  win.window = win;
  const context = vm.createContext(Object.assign(win, {
    Promise, console, clearTimeout() {}, setTimeout: (fn) => { timers.push(fn); return timers.length; },
    MutationObserver: class { observe() {} }, IntersectionObserver: class { observe() {} },
  }));
  const flush = async () => {
    for (let i = 0; i < 400; i++) {
      while (pending.length) { const fn = pending.shift(); try { fn(); } catch (e) { /* jak w przeglądarce: błąd jednego skryptu nie zatrzymuje reszty */ } }
      await tick();
      if (!pending.length && i > 15) break;
    }
  };
  vm.runInContext(tail, context, { filename: "piterfy-loaders" });
  await flush();
  if (flushTimers) { while (timers.length) { const fn = timers.shift(); try { fn(); } catch (e) { /* jw. */ } } await flush(); }
  for (const event of events) {
    if (event.hash !== undefined) win.location.hash = event.hash;
    (listeners[event.name] || []).slice().forEach((fn) => { try { fn({}); } catch (e) { /* jw. */ } });
    await flush();
  }
  return [...new Set(seen)];
}

const bytes = (files) => files.reduce((sum, f) => sum + size(f), 0);

// Pliki startu Lite (stan po odchudzeniu). Nowy plik na tej liście to świadoma decyzja: dopisz go tu i uzasadnij.
const LITE_STARTUP = [
  "cover.css", "cover-core.js", "cover.js", "status-core.js", "status.js", "connect.js", "radio.js", "prefs-core.js", "appearance.js",
  "continue-core.js", "continue.js", "hub-core.js", "hub.js", "why.css", "podcast.css", "why-core.js", "podcast-core.js", "podcast-ux-core.js",
  "transcript-core.js", "lite.css", "lite-core.js", "lite.js", "library.js", "offline-core.js", "offline-sync.js",
];
// Moduły, które NIE mogą ładować się na starcie Lite (ciężkie albo dociągane dopiero na żądanie).
const NOT_AT_STARTUP = [
  "lyrics.js", "lyrics-core.js", "lyrics.css", "transcript.js", "transcript.css", "lang.js", "lang-core.js", "lang.css",
  "stats.js", "stats-core.js", "audit.js", "audit-core.js", "notify.js", "notify-core.js",
  "lite-captions.js", "lite-captions-core.js", "lite-hint.js", "why.js", "podcast.js", "podcast-ux.js",   // trzy ostatnie dochodzą po chwili spokoju (patrz test niżej)
  "miniplayer.js", "crossfade.js", "canvas.js", "glass.js", "morph.js", "speed.js", "artist.js", "radar.js", "dj-core.js", "dj-flow.js", "feel.js", "gestures.js", "wave.js", "motion.css",
];

test("start Lite: tylko znane pliki, żaden ciężki moduł się nie wkrada", async () => {
  const files = await startup({ lite: true });
  const unexpected = files.filter((f) => !LITE_STARTUP.includes(f));
  assert.deepEqual(unexpected, [], "nowe pliki na starcie Lite: " + unexpected.join(", ") + " — dopisz do LITE_STARTUP świadomie albo ładuj je leniwie");
  NOT_AT_STARTUP.forEach((f) => assert.ok(!files.includes(f), f + " nie może ładować się na starcie Lite"));
  ["lite.js", "lite-core.js", "lite.css", "library.js"].forEach((f) => assert.ok(files.includes(f), f + " musi być na starcie Lite"));
});

test("start Lite: budżet plików i bajtów (przed odchudzeniem: 39 plików / 701 146 B)", async () => {
  const files = await startup({ lite: true });
  const total = bytes(files);
  const css = bytes(files.filter((f) => f.endsWith(".css")));
  assert.ok(files.length <= 25, "plików: " + files.length + " (próg 25)");
  // 425 000 → 427 000: bramka /piterfy-api/ w status-core.js/status.js (+1,7 KB) oszczędza zapytania i czas, gdy usługa nie odpowiada
  // 427 000 → 429 000: Connect włączony po zalogowaniu i przejmowanie sesji jak w Spotify (connect.js +1,5 KB)
  // 429 000 → 434 000: stały pasek „Odtwarzane na” z cofnięciem, głośnością i kolejkowaniem poleceń (connect.js +3,7 KB); jego style ładuje sam connect.js
  // 434 000 → 457 000: każdy tekst jest po polsku i po angielsku, w miejscu użycia (+21 KB przed kompresją we wszystkich modułach naraz)
  assert.ok(total <= 457000, "bajtów: " + total + " (próg 457 000)");
  assert.ok(css <= 28000, "CSS ładowany przez loadery: " + css + " (próg 28 000)");
  assert.ok(size("lite.css") <= 20000, "lite.css: " + size("lite.css") + " (próg 20 000)");
  assert.ok(size("lite.js") <= 36000, "lite.js: " + size("lite.js") + " (próg 36 000)");
  assert.ok(size("lite-governor.js") <= 6000, "lite-governor.js: " + size("lite-governor.js") + " (próg 6 000)");
  assert.ok(size("i18n.js") <= 5000, "i18n.js: " + size("i18n.js") + " (próg 5 000)");
  assert.ok(total + size("lite-governor.js") + size("i18n.js") <= 467000, "start Lite razem z regulatorem timerów i językiem (próg 467 000)");   // jak wyżej: dwa języki
});

test("Lite: interfejs podcastów (why.js, podcast.js, podcast-ux.js) dochodzi po chwili spokoju albo przy pierwszym dotyku, a nie na starcie", async () => {
  const late = ["why.js", "podcast.js", "podcast-ux.js"];
  const startupFiles = await startup({ lite: true });
  late.forEach((f) => assert.ok(!startupFiles.includes(f), f + " nie na starcie"));
  ["why-core.js", "podcast-core.js", "podcast-ux-core.js", "why.css", "podcast.css"].forEach((f) => assert.ok(startupFiles.includes(f), f + " zostaje na starcie (korzysta z niego strona startowa)"));
  const afterTimer = await startup({ lite: true, flushTimers: true });
  late.forEach((f) => assert.ok(afterTimer.includes(f), f + " po czasie"));
  const afterTouch = await startup({ lite: true, events: [{ name: "touchstart" }] });
  late.forEach((f) => assert.ok(afterTouch.includes(f), f + " po dotyku"));
  const full = await startup({ lite: false });
  late.forEach((f) => assert.ok(full.includes(f), f + " w pełnej wersji ładuje się od razu, bez zmian"));
});

test("start Lite jest wyraźnie lżejszy niż pełna wersja", async () => {
  const lite = await startup({ lite: true });
  const full = await startup({ lite: false });
  assert.ok(bytes(lite) / bytes(full) <= 0.6, "Lite " + bytes(lite) + " B, pełna " + bytes(full) + " B (Lite ma być ≤ 60% pełnej)");
  assert.ok(lite.length < full.length);
});

test("pełna wersja nie pobiera odtwarzacza Lite, tylko mały lite-hint.js", async () => {
  const full = await startup({ lite: false });
  assert.ok(full.includes("lite-hint.js"));
  assert.ok(!full.includes("lite.js"));
  assert.ok(size("lite-hint.js") <= 6000, "lite-hint.js: " + size("lite-hint.js"));
  ["lyrics.js", "transcript.js", "lang.js", "stats.js", "audit.js", "notify.js"].forEach((f) => assert.ok(full.includes(f), f + " zostaje w pełnej wersji"));
});

test("Lite: Nowości ładują się po załadowaniu strony albo od razu przy pierwszym dotyku", async () => {
  const startupFiles = await startup({ lite: true });
  assert.ok(!startupFiles.includes("notify.js"));
  const afterTimer = await startup({ lite: true, flushTimers: true });
  assert.ok(afterTimer.includes("notify-core.js") && afterTimer.includes("notify.js"), "po czasie");
  const afterTouch = await startup({ lite: true, events: [{ name: "pointerdown" }] });
  assert.ok(afterTouch.includes("notify-core.js") && afterTouch.includes("notify.js"), "po dotyku");
});

test("Lite: Statystyki, Wrapped i Audyt ładują się dopiero na swoich stronach (także po zmianie adresu)", async () => {
  const home = await startup({ lite: true });
  ["stats.js", "stats-core.js", "audit.js", "audit-core.js"].forEach((f) => assert.ok(!home.includes(f), f));
  const stats = await startup({ lite: true, hash: "#/statystyki" });
  assert.ok(stats.includes("stats-core.js") && stats.includes("stats.js") && !stats.includes("audit.js"));
  const wrapped = await startup({ lite: true, hash: "#/wrapped" });
  assert.ok(wrapped.includes("stats.js"));
  const audit = await startup({ lite: true, hash: "#/audyt" });
  assert.ok(audit.includes("audit-core.js") && audit.includes("audit.js") && !audit.includes("stats.js"));
  const navigated = await startup({ lite: true, events: [{ name: "hashchange", hash: "#/audyt" }] });
  assert.ok(navigated.includes("audit.js"), "po przejściu na #/audyt");
  const elsewhere = await startup({ lite: true, hash: "#/ulubione", events: [{ name: "hashchange", hash: "#/podcasty" }] });
  assert.ok(!elsewhere.includes("stats.js") && !elsewhere.includes("audit.js"));
});

test("Lite: napisy dociągają się leniwie (lite.js zna cztery pliki, a start ich nie zawiera)", () => {
  const source = read("lite.js");
  ["transcript-core.js", "lyrics-core.js", "lite-captions-core.js", "lite-captions.js"].forEach((f) => assert.ok(source.includes('"' + f + '"'), "lite.js nie ładuje " + f));
  const loader = read("piterfy.js");
  const flow = loader.slice(loader.indexOf("// piterfy-flow-loader\n"), loader.indexOf("// piterfy-flow-loader-end"));
  assert.match(flow, /if \(lite\) load\("transcript-core\.js"\);/);
  assert.match(loader.slice(loader.indexOf("// piterfy-lyrics-loader\n"), loader.indexOf("// piterfy-miniplayer-loader")), /data-pf-lite'\)\) return/);
});

// ── liczniki czasu i obserwatory ──
const codeOf = (f) => read(f).split("\n").filter((l) => !/^\s*(\/\/|\*|\/\*)/.test(l)).map((l) => l.replace(/\s\/\/ .*$/, "")).join("\n");
const count = (re, text) => (text.match(re) || []).length;

test("start Lite: liczba setInterval i MutationObserver w plikach startu nie rośnie (przed: 21 / 5, teraz: 18 / 5)", async () => {
  const files = (await startup({ lite: true })).filter((f) => f.endsWith(".js"));
  const code = files.map(codeOf).join("\n");
  assert.ok(count(/\bsetInterval\s*\(/g, code) <= 18, "setInterval: " + count(/\bsetInterval\s*\(/g, code));
  assert.ok(count(/new\s+MutationObserver\s*\(/g, code) <= 5, "MutationObserver: " + count(/new\s+MutationObserver\s*\(/g, code));
  assert.equal(count(/\brequestAnimationFrame\s*\(/g, code), 0, "na starcie Lite nic nie animuje klatka po klatce");
});

test("napisy Lite: bez cyklicznych liczników, obserwatorów i animacji klatkowych poza krótkim przewijaniem", () => {
  const code = codeOf("lite-captions.js");
  assert.equal(count(/\bsetInterval\s*\(/g, code), 0);
  assert.equal(count(/new\s+(Mutation|Intersection|Resize)Observer\s*\(/g, code), 0);
  assert.equal(count(/\brequestAnimationFrame\s*\(/g, code), 2, "tylko krótkie przewijanie (≈0,25 s) przy zmianie linii");
  assert.match(code, /RADIUS|windowRange/, "rysuje tylko okno wierszy");
  const core = codeOf("lite-captions-core.js");
  assert.match(core, /const RADIUS = 8;/);
});

// ── zgodność z Safari 15 w modułach Lite ──
const SAFARI15_FORBIDDEN = [
  [/\bAbortSignal\.timeout\b/, "AbortSignal.timeout"], [/\bAbortSignal\.any\b/, "AbortSignal.any"], [/\brequestIdleCallback\b/, "requestIdleCallback"],
  [/\bstructuredClone\s*\(/, "structuredClone"], [/\bObject\.hasOwn\b/, "Object.hasOwn"], [/\.at\(\s*-?\d/, "Array.at"], [/\.findLast(Index)?\(/, "findLast"],
  [/\.toSorted\(|\.toReversed\(|\.toSpliced\(/, "toSorted/toReversed"], [/\?\?=|\|\|=|&&=/, "operatory przypisania logicznego"], [/\(\?<[=!]/, "lookbehind"],
  [/\bcrypto\.randomUUID\b/, "randomUUID"], [/\bIntl\.Segmenter\b/, "Intl.Segmenter"], [/^await\s/, "top-level await"], [/^\s+#[a-zA-Z_]+\s*[=;(]/, "pola prywatne"],
  [/\bnew\s+CSSStyleSheet\b|\badoptedStyleSheets\b/, "constructable stylesheets"], [/\.showPopover\(|\.showModal\b.*popover/, "popover"],
  [/scrollTo\(\s*\{[^}]*behavior/, "scrollTo({behavior}) (Safari 15.4+)"], [/\.scrollIntoView\(\s*\{[^}]*behavior\s*:\s*["']smooth/, "scrollIntoView smooth (Safari 15.4+)"],
];
["lite.js", "lite-hint.js", "lite-core.js", "lite-captions.js", "lite-captions-core.js"].forEach((f) => {
  test(f + ": bez API ani składni nowszych niż Safari 15", () => {
    const lines = codeOf(f).split("\n");
    lines.forEach((line, i) => SAFARI15_FORBIDDEN.forEach(([re, what]) => assert.doesNotMatch(line, re, f + ":" + (i + 1) + " używa " + what + ": " + line.trim().slice(0, 90))));
  });
});

test("moduły Lite: localStorage zawsze w try/catch (tryb prywatny i zablokowane dane rzucają wyjątek)", () => {
  ["lite.js", "lite-hint.js", "lite-captions.js"].forEach((f) => {
    const lines = codeOf(f).split("\n");
    lines.forEach((line, i) => {
      if (!/\blocalStorage\b/.test(line)) return;
      const nearby = lines.slice(Math.max(0, i - 5), i + 1).join("\n");
      assert.match(nearby, /\btry\b/, f + ":" + (i + 1) + " odwołanie do localStorage poza try: " + line.trim().slice(0, 90));
    });
  });
});

test("lite.css: bez animacji, przejść, cieni, rozmyć i filtrów (poza resetem na `none`)", () => {
  const css = read("lite.css").replace(/\/\*[\s\S]*?\*\//g, "");
  assert.equal(count(/@keyframes/g, css), 0);
  // (?=\S) zapobiega cofaniu się \s*: „animation: none” nie może przejść jako „animation:” + spacja + „none”
  assert.doesNotMatch(css, /\banimation(-name)?\s*:\s*(?=\S)(?!none)/);
  assert.doesNotMatch(css, /\btransition\s*:\s*(?=\S)(?!none)/);
  assert.doesNotMatch(css, /\bbox-shadow\s*:\s*(?=\S)(?!none)/);
  assert.doesNotMatch(css, /(?:^|[;{\s])(?:-webkit-)?(?:backdrop-)?filter\s*:\s*(?=\S)(?!none)/);
  assert.doesNotMatch(css, /blur\(|gradient\(/);
});

test("lite.css: cele dotykowe napisów i głośności mają co najmniej 48 px", () => {
  const css = read("lite.css").replace(/\/\*[\s\S]*?\*\//g, "");
  assert.match(css, /\.pf-lite-cap-btn \{[^}]*min-height: (5[2-9]|[6-9]\d)px/);
  assert.match(css, /\.pf-lite-cap-row \{[^}]*min-height: 48px/);
  assert.match(css, /\.pf-lite-small \{ width: 60px; height: 60px; \}/);
  assert.match(css, /\.pf-lite-slider \{[^}]*height: 60px/);
});
