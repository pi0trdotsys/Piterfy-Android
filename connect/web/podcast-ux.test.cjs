/* podcast-ux.js w udawanej przeglądarce (bez jsdom): adresy i nagłówki zapytań, pomijanie reklam w odtwarzaniu, przewinięcie ręczne, „Cofnij”,
 * przełączniki, odcinki spoza podcastów. Plus podłączenie: loader, arkusz stylów i zasady Safari 15 / trybu Lite. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const read = (f) => fs.readFileSync(path.join(__dirname, f), "utf8");
const SOURCE = read("podcast-ux.js");
const CORE_SOURCE = read("podcast-ux-core.js");

function makeEnv(options) {
  const opts = options || {};
  const timers = [];
  const listeners = {};
  const storage = new Map(Object.entries(Object.assign({ token: "tok" }, opts.storage || {})));
  const calls = { fetch: [], seek: [], toast: [] };
  const state = { position: 0, playing: true, id: "ep1", song: { id: "ep1", genre: "Podcast", artist: "Raport o stanie świata", duration: 3600 } };
  const routes = Object.assign({
    "/piterfy-api/podcast/ep1/chapters": { chapters: [{ start: 0, title: "Wstęp" }, { start: 300, title: "Temat" }] },
    "/piterfy-api/podcast/ep1/skips": { status: "ready", segments: [{ start: 100, end: 160, kind: "sponsor", confidence: 0.92, source: "transcript" },
      { start: 500, end: 530, kind: "intro", confidence: 0.95, source: "chapter" }, { start: 700, end: 760, kind: "promo", confidence: 0.5, source: "transcript" }] },
  }, opts.routes || {});

  const element = (tag) => ({ tag, attrs: {}, children: [], style: {}, hidden: false, className: "", textContent: "",
    setAttribute(k, v) { this.attrs[k] = String(v); }, getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; },
    append(...c) { this.children.push(...c); }, appendChild(c) { this.children.push(c); return c; }, remove() {}, addEventListener() {},
    querySelector() { return null; }, querySelectorAll() { return []; } });
  const root = Object.assign(element("html"), { hasAttribute: (k) => k in (opts.rootAttrs || {}) });
  const document = {
    documentElement: root, body: element("body"), head: element("head"), currentScript: null, hidden: false,
    createElement: element, getElementById: () => null,
    querySelector: () => null, querySelectorAll: () => [],
    addEventListener: (type, fn) => { (listeners[type] = listeners[type] || []).push(fn); },
  };
  const ctx = {
    document, console, URL, AbortController, Promise, setImmediate,
    localStorage: {
      getItem: (k) => (storage.has(k) ? storage.get(k) : null),
      setItem: (k, v) => { if (opts.quotaFull) throw new Error("QuotaExceededError"); storage.set(k, String(v)); },
      removeItem: (k) => { storage.delete(k); },
    },
    fetch: (url, init) => {
      calls.fetch.push({ url: String(url), headers: (init && init.headers) || {} });
      const body = routes[String(url)];
      if (body === undefined) return Promise.resolve({ ok: false, status: 404, json: () => Promise.reject(new Error("404")) });
      if (body && body.__status) return Promise.resolve({ ok: false, status: body.__status, json: () => Promise.resolve({}) });
      return Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve(body) });
    },
    setTimeout: (fn) => { timers.push(fn); return timers.length; },
    setInterval: () => 1, clearTimeout: () => {}, clearInterval: () => {},
    PiterfyPodcastCore: { showKey: (s) => (s && s.artist ? "show:" + s.artist : "") },
    PiterfyMediaKinds: { isPodcast: (s) => !!s && /podcast/i.test(s.genre || "") },
    PiterfyLibrary: { store: () => ({ getState: () => ({ player: { current: { song: state.song } } }) }) },
    PiterfyPlayback: {
      current: () => (state.id ? { id: state.id, position: state.position * 1000, playing: state.playing } : null),
      seek: (ms) => { calls.seek.push(ms / 1000); state.position = ms / 1000; },
    },
    PiterfyFeel: { toast: (o) => { calls.toast.push(o); return { dismiss() {} }; } },
    PiterfyStatus: { toast: (o) => { calls.toast.push(o); return { dismiss() {} }; } },   // jedno wspólne wejście komunikatów (status.js)
  };
  ctx.window = ctx;
  vm.createContext(ctx);
  vm.runInContext(CORE_SOURCE, ctx);
  vm.runInContext(SOURCE, ctx);
  const flush = async () => { for (let i = 0; i < 4; i++) await new Promise((r) => setImmediate(r)); };
  /** Jeden odczyt odtwarzacza: ustawia pozycję i wykonuje zaplanowany tik (jak timeupdate). */
  async function at(position, extra) {
    state.position = position;
    Object.assign(state, extra || {});
    (listeners.timeupdate || []).forEach((fn) => fn({ target: { tagName: "AUDIO" } }));
    while (timers.length) timers.shift()();
    await flush();
  }
  return { ctx, state, calls, at, flush, storage, routes };
}

test("pierwszy tik pobiera rozdziały i segmenty z tokenem w nagłówku, dla odcinka podcastu", async () => {
  const env = makeEnv();
  await env.at(1);
  const urls = env.calls.fetch.map((c) => c.url).sort();
  assert.deepEqual(urls, ["/piterfy-api/podcast/ep1/chapters", "/piterfy-api/podcast/ep1/skips"]);
  env.calls.fetch.forEach((c) => assert.equal(c.headers["X-ND-Authorization"], "Bearer tok"));
  await env.at(2);
  assert.equal(env.calls.fetch.length, 2, "dane pobrane raz, bez ponownych zapytań");
});

test("muzyka i brak tokenu: żadnych zapytań", async () => {
  const music = makeEnv();
  music.state.song = { id: "ep1", genre: "Rock" };
  await music.at(1);
  assert.equal(music.calls.fetch.length, 0);
  const anon = makeEnv({ storage: { token: "" } });
  await anon.at(1);
  assert.equal(anon.calls.fetch.length, 0);
});

test("naturalne wejście w reklamę: skok na koniec, komunikat „Pominięto reklamę” z „Cofnij”", async () => {
  const env = makeEnv();
  for (const p of [97, 97.5, 98, 98.5, 99, 99.5, 100.2]) await env.at(p);
  assert.deepEqual(env.calls.seek, [160]);
  assert.equal(env.calls.toast.length, 1);
  assert.equal(env.calls.toast[0].text, "Pominięto reklamę");
  assert.equal(env.calls.toast[0].action, "Cofnij");
});

test("„Cofnij” wraca na początek reklamy i jej nie pomija ponownie", async () => {
  const env = makeEnv();
  for (const p of [98, 98.5, 99, 99.5, 100.2]) await env.at(p);
  env.calls.toast[0].onAction();
  assert.deepEqual(env.calls.seek, [160, 100]);
  for (const p of [100.1, 100.6, 101.1, 101.6, 102.1]) await env.at(p);
  assert.deepEqual(env.calls.seek, [160, 100], "po cofnięciu słuchamy reklamy bez kolejnego skoku");
});

test("ręczne przewinięcie w środek reklamy niczego nie pomija", async () => {
  const env = makeEnv();
  for (const p of [10, 10.5, 130, 130.5, 131]) await env.at(p);
  assert.deepEqual(env.calls.seek, []);
  assert.deepEqual(env.calls.toast.map((t) => t.text), ["Przewinięto do 2:10"], "żadnego „Pominięto reklamę”; jest tylko podpowiedź powrotu po przewinięciu");
});

test("wyłączone „Pomijaj reklamy” (pf-podcast-adskip=0) nie pomija; intro tylko po włączeniu", async () => {
  const off = makeEnv({ storage: { "pf-podcast-adskip": "0" } });
  for (const p of [98, 98.5, 99, 99.5, 100.2]) await off.at(p);
  assert.deepEqual(off.calls.seek, []);
  const intro = makeEnv();
  for (const p of [498.5, 499, 499.5, 500.2]) await intro.at(p);
  assert.deepEqual(intro.calls.seek, [], "intro domyślnie wyłączone");
  const introOn = makeEnv({ storage: { "pf-podcast-introskip": "1" } });
  for (const p of [498.5, 499, 499.5, 500.2]) await introOn.at(p);
  assert.deepEqual(introOn.calls.seek, [530]);
  assert.equal(introOn.calls.toast[0].text, "Pominięto intro");
});

test("niska pewność (0,5) nie jest pomijana; pauza nie skacze", async () => {
  const env = makeEnv();
  for (const p of [698.5, 699, 699.5, 700.2]) await env.at(p);
  assert.deepEqual(env.calls.seek, []);
  const paused = makeEnv();
  for (const p of [98, 98.5, 99, 99.5, 100.2]) await paused.at(p, { playing: false });
  assert.deepEqual(paused.calls.seek, []);
});

test("starszy serwer (404) i błąd serwera: cisza, bez wyjątków i bez ponawiania co tik", async () => {
  const env = makeEnv({ routes: { "/piterfy-api/podcast/ep1/chapters": { __status: 500 } } });
  delete env.routes["/piterfy-api/podcast/ep1/skips"];       // 404
  for (const p of [1, 2, 3, 4]) await env.at(p);
  assert.equal(env.calls.fetch.length, 2, "po błędzie dopiero po przerwie");
  assert.deepEqual(env.calls.seek, []);
});

test("status pending: segmentów jeszcze nie ma, nic nie skacze", async () => {
  const env = makeEnv({ routes: { "/piterfy-api/podcast/ep1/skips": { status: "pending", segments: [] } } });
  for (const p of [98, 99, 99.5, 100.2]) await env.at(p);
  assert.deepEqual(env.calls.seek, []);
});

test("Raport o stanie świata: przełącznik per podcast (pf-podcast-adskip-off:<audycja>) wyłącza pomijanie tylko tu", async () => {
  const off = makeEnv({ storage: { "pf-podcast-adskip-off:show:Raport o stanie świata": "1" } });
  for (const p of [98, 98.5, 99, 99.5, 100.2]) await off.at(p);
  assert.deepEqual(off.calls.seek, [], "wyłączone dla tego podcastu");
  const other = makeEnv({ storage: { "pf-podcast-adskip-off:show:Inny podcast": "1" } });
  for (const p of [98, 98.5, 99, 99.5, 100.2]) await other.at(p);
  assert.deepEqual(other.calls.seek, [160], "wyłączenie innego podcastu nie przeszkadza");
});

test("przewinięcie o ponad 30 s: komunikat „Przewinięto do …” z „Wróć do …”, zapis w pamięci, a „Wróć” skacze i zamienia kierunek", async () => {
  const env = makeEnv();
  env.state.position = 723;
  for (const p of [723, 723.5, 724, 724.5, 725]) await env.at(p);
  await env.at(2710);                                       // użytkownik przeciągnął suwak na 45:10
  assert.equal(env.calls.toast.length, 1);
  assert.equal(env.calls.toast[0].text, "Przewinięto do 45:10");
  assert.equal(env.calls.toast[0].action, "Wróć do 12:05");
  assert.equal(env.calls.toast[0].ms, 10000);
  const saved = JSON.parse(env.storage.get("pf-podcast-return"));
  assert.equal(saved.ep1.here, 2710);
  assert.equal(saved.ep1.back, 725);
  env.calls.toast[0].onAction();                            // „Wróć”
  assert.deepEqual(env.calls.seek, [725]);
  await env.at(725); await env.at(725.5);
  assert.equal(env.calls.toast.length, 1, "powrót nie jest nowym przewinięciem");
  assert.equal(JSON.parse(env.storage.get("pf-podcast-return")).ep1.swapped, true);
});

test("pomijanie reklamy nie wywołuje podpowiedzi powrotu, a wyłączona podpowiedź (pf-podcast-returnhint=0) nic nie pokazuje", async () => {
  const env = makeEnv();
  for (const p of [97, 97.5, 98, 98.5, 99, 99.5, 100.2, 160.5, 161, 161.5]) await env.at(p);
  assert.deepEqual(env.calls.seek, [160]);
  assert.equal(env.calls.toast.length, 1, "tylko „Pominięto reklamę”");
  assert.equal(env.storage.get("pf-podcast-return"), undefined);
  const off = makeEnv({ storage: { "pf-podcast-returnhint": "0" } });
  for (const p of [723, 723.5, 724]) await off.at(p);
  await off.at(2710);
  assert.equal(off.calls.toast.length, 0);
});

test("wznowienie odcinka w miejscu, do którego przewinięto: podpowiedź wraca z pamięci", async () => {
  const saved = JSON.stringify({ ep1: { back: 725, here: 2710, at: Date.now() - 1000, swapped: false } });
  const env = makeEnv({ storage: { "pf-podcast-return": saved } });
  await env.at(2711);
  await env.at(2711.5);
  const labels = env.ctx.PiterfyPodcastUx.core.returnLabels(JSON.parse(saved).ep1);
  assert.equal(labels.chip, "Wróć do 12:05");
});

test("podłączenie: loader ładuje rdzeń przed modułem, a arkusz dołącza sam moduł", () => {
  const piterfy = read("piterfy.js");
  const block = piterfy.slice(piterfy.indexOf("// piterfy-why-loader\n"), piterfy.indexOf("// piterfy-why-loader-end"));
  // rdzenie najpierw, potem moduły; w Lite moduły dochodzą po chwili spokoju (PiterfyDefer.later), w pełnej wersji od razu
  assert.match(block, /Promise\.all\(\["why-core\.js", "podcast-core\.js", "podcast-ux-core\.js"\]\.map\(load\)\)\.then\(\(\) => \{ if \(window\.PiterfyDefer\) window\.PiterfyDefer\.later\(startUi, 3000\); else startUi\(\); \}\)/);
  assert.match(block, /const startUi = \(\) => \["why\.js", "podcast\.js", "podcast-ux\.js"\]\.forEach\(load\)/);
  assert.match(SOURCE, /\/piterfy-ui\/podcast-ux\.css/);
  const workflow = fs.readFileSync(path.join(__dirname, "..", "..", ".github", "workflows", "github_release.yml"), "utf8");
  ["podcast-ux-core.js", "podcast-ux.js", "podcast-ux-core.test.cjs", "podcast-ux-toc.test.cjs", "podcast-ux-return.test.cjs", "podcast-ux.test.cjs", "transcript-layout.test.cjs"].forEach((f) => assert.ok(workflow.includes("connect/web/" + f), "CI nie sprawdza " + f));
});

test("podcast-ux i transcript: nic nowszego niż Safari 15, localStorage w try/catch", () => {
  const code = (read("podcast-ux.js") + read("podcast-ux-core.js") + read("transcript.js") + read("transcript-core.js")).replace(/\/\*[\s\S]*?\*\//g, "").replace(/\s\/\/ .*$/gm, "");
  assert.doesNotMatch(code, /serviceWorker|structuredClone|requestIdleCallback|\.at\(\s*-?\d|Object\.hasOwn|replaceAll|findLast|AbortSignal\.(timeout|any)/);
  ["podcast-ux.js", "transcript.js"].forEach((f) => {
    const lines = read(f).split("\n").filter((l) => /localStorage\./.test(l) && !/^\s*(\/\/|\*)/.test(l));
    lines.forEach((l) => assert.match(l, /try \{/, f + ": localStorage poza try/catch: " + l.trim()));
  });
});

test("CSS: tryb Lite ma duże cele dotykowe i brak animacji, bez zagnieżdżeń i color-mix", () => {
  ["podcast-ux.css", "transcript.css"].forEach((f) => {
    const css = read(f).replace(/\/\*[\s\S]*?\*\//g, "");
    [/color-mix\(/, /:has\(/, /@container/, /@layer/, /\binset\s*:/, /text-wrap/, /oklch|oklab|lab\(|lch\(/].forEach((re) => assert.doesNotMatch(css, re, f + " " + re));
    assert.match(css, /html\[data-pf-lite\][^{]*\{[^}]*min-height: ?4[48]px/, f + ": cele dotykowe w Lite");
    assert.match(css, /html\[data-pf-lite\][^{]*\{[^}]*transition: ?none/, f + ": bez animacji w Lite");
  });
});

test("transcript.js: tłumaczenie PL, rozmiar tekstu, akapity i przycisk zapamiętane w pamięci przeglądarki", () => {
  const s = read("transcript.js");
  assert.match(s, /core\.translateUrl\(id, 'pl'\)/);
  assert.match(s, /pf-transcript-translate/);
  assert.match(s, /pf-transcript-size/);
  assert.match(s, /core\.paragraphs\(data\.segments\)/);
  assert.match(s, /PiterfyStatus\.failLine\(e, what, own\)/);
  assert.match(s, /failText\(e, tr\('Nie udało się pobrać tłumaczenia', '[^']+'\), false\)/);
  assert.match(s, /core\.nextPollMs\(attempt\)/);
});
