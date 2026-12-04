/* lite-captions.js w udawanej przeglądarce (bez jsdom): ładowanie tekstu piosenki i transkrypcji, okno ±8 wierszy, śledzenie bieżącej linii,
 * stuknięcie linii, tłumaczenie (POST dla piosenek, ready/pending dla podcastów), czyszczenie liczników czasu po schowaniu napisów.
 * Układ i przewijanie sprawdza się w prawdziwej przeglądarce (stół probierczy opisany w docs/wip/lite-captions-volume.md), nie tutaj. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const read = (f) => fs.readFileSync(path.join(__dirname, f), "utf8");
const settle = async () => { for (let i = 0; i < 12; i++) await new Promise((resolve) => setImmediate(resolve)); };

class El {
  constructor(tag) {
    this.tagName = String(tag).toUpperCase(); this.children = []; this.parentNode = null; this.attrs = {}; this.listeners = {};
    this.style = { setProperty() {} }; this._classes = new Set(); this.scrollTop = 0; this.hidden = false; this.disabled = false;
    this._text = ""; this.tabIndex = 0; this.type = "";
    const self = this;
    this.classList = { toggle(name, on) { if (on === undefined ? !self._classes.has(name) : on) self._classes.add(name); else self._classes.delete(name); }, contains: (name) => self._classes.has(name), add: (name) => self._classes.add(name) };
  }
  set className(value) { this._classes = new Set(String(value).split(/\s+/).filter(Boolean)); }
  get className() { return [...this._classes].join(" "); }
  set textContent(value) { this._text = String(value); if (this._text === "") this.children = []; }
  get textContent() { return this._text; }
  get offsetHeight() { return 60; }
  get clientHeight() { return 400; }
  get offsetTop() {
    const siblings = this.parentNode ? this.parentNode.children : [];
    let y = 0;
    for (const s of siblings) { if (s === this) break; y += parseFloat(s.style.height) || 60; }
    return y;
  }
  get dataset() { return { i: this.attrs["data-i"] }; }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; }
  removeAttribute(k) { delete this.attrs[k]; }
  addEventListener(name, fn) { (this.listeners[name] = this.listeners[name] || []).push(fn); }
  detach() { if (this.parentNode) { this.parentNode.children = this.parentNode.children.filter((c) => c !== this); this.parentNode = null; } }
  appendChild(node) { node.detach(); node.parentNode = this; this.children.push(node); return node; }
  removeChild(node) { node.detach(); return node; }
  insertBefore(node, ref) {
    node.detach();
    const at = this.children.indexOf(ref);
    if (ref && at < 0) throw new Error("NotFoundError");
    node.parentNode = this;
    if (at < 0) this.children.push(node); else this.children.splice(at, 0, node);
    return node;
  }
  replaceChildren(...nodes) { this.children.forEach((c) => { c.parentNode = null; }); this.children = []; nodes.forEach((n) => this.appendChild(n)); }
  closest(selector) {
    const cls = selector.replace(/^\./, "");
    for (let node = this; node; node = node.parentNode) if (node._classes && node._classes.has(cls)) return node;
    return null;
  }
  all(cls) { return this.children.flatMap((c) => (c._classes.has(cls) ? [c] : []).concat(c.all(cls))); }
  click() { (this.listeners.click || []).forEach((fn) => fn({ target: this, preventDefault() {} })); }
}

function setup({ store, audioSrc = "/rest/stream?id=1", routes = {}, position = 0, local = {} }) {
  const timers = [];
  const storage = Object.assign({ token: "t", username: "ala" }, local);
  const audio = { src: audioSrc, currentTime: position, paused: false, ended: false, getAttribute(k) { return k === "src" ? this.src : null; } };
  const fetches = [];
  const state = { songs: store };
  const window = {
    PiterfyMediaKinds: { isPodcast: (s) => /podcast/i.test(s.genre || "") },
    PiterfyLibrary: { store: () => ({ getState: () => ({ player: { current: state.songs ? { song: state.songs } : null } }) }) },
  };
  window.window = window;
  const document = {
    createElement: (tag) => new El(tag), hidden: false,
    querySelector: (sel) => (/audio/.test(sel) ? audio : null),
    createDocumentFragment: () => new El("fragment"),
  };
  const fetch = async (url, options = {}) => {
    fetches.push({ url: String(url), options });
    const key = Object.keys(routes).find((k) => String(url).indexOf(k) >= 0);
    if (!key) return { ok: false, status: 404, json: async () => ({}), text: async () => "{}" };
    const reply = typeof routes[key] === "function" ? routes[key](options, fetches.length) : routes[key];
    if (reply instanceof Error) throw reply;
    const { status = 200, body = {} } = reply;
    return { ok: status >= 200 && status < 300, status, json: async () => JSON.parse(JSON.stringify(body)), text: async () => JSON.stringify(body) };
  };
  const context = vm.createContext(Object.assign(window, {
    document, fetch, console: { warn() {}, log() {} }, URL, URLSearchParams, AbortController, Promise, Date, Math, JSON, Object, Array, Number, String, Map, Set, Error, parseFloat,
    performance: { now: () => 0 }, location: { href: "http://x.test/" },
    localStorage: { getItem: (k) => (k in storage ? storage[k] : null), setItem: (k, v) => { storage[k] = String(v); }, removeItem: (k) => { delete storage[k]; } },
    setTimeout: (fn, ms) => { timers.push({ fn, ms }); return timers.length; },
    clearTimeout: (id) => { if (timers[id - 1]) timers[id - 1].fn = null; },
    requestAnimationFrame: () => 1, cancelAnimationFrame() {},
  }));
  ["transcript-core.js", "lyrics-core.js", "lite-captions-core.js"].forEach((f) => vm.runInContext(read(f), context, { filename: f }));
  vm.runInContext(read("lite-captions.js"), context, { filename: "lite-captions.js" });
  const runTimers = async () => { const due = timers.splice(0); for (const t of due) if (t.fn) t.fn(); await settle(); };
  const pendingTimers = () => timers.filter((t) => t.fn).length;
  return { window, audio, storage, fetches, state, timers, runTimers, pendingTimers, caps: window.PiterfyLiteCaptions, container: new El("div") };
}

const lyricsRecord = {
  id: "1", title: "Song", artist: "Artist", album: "Alb", duration: 240, genre: "Rock", path: "Artist/Alb/song.mp3",
  lyrics: JSON.stringify([{ lang: "eng", synced: true, line: Array.from({ length: 60 }, (_, i) => ({ start: i * 4000, value: "Line " + (i + 1) })) }]),
};
const segments = Array.from({ length: 300 }, (_, i) => ({ s: i * 3.5, e: i * 3.5 + 3, t: "Segment " + (i + 1), who: i % 8 < 4 ? "Ala" : "Ola" }));

const rowsOf = (env) => env.container.all("pf-lite-cap-row");
const indices = (env) => rowsOf(env).map((r) => Number(r.attrs["data-i"]));
const toolButton = (env, label) => env.container.all("pf-lite-cap-btn").find((b) => b.textContent === label);

test("piosenka: tekst z biblioteki, okno 17 wierszy, aktywna linia podąża za pozycją", async () => {
  const env = setup({ store: { id: "1", genre: "Rock", path: "a/b.mp3" }, routes: { "/api/song/1": { body: lyricsRecord } } });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  assert.equal(env.caps.state().loadState, "ready");
  assert.equal(env.caps.state().rows, 60);
  assert.equal(env.caps.state().rendered, 17);
  assert.deepEqual(indices(env), Array.from({ length: 17 }, (_, i) => i));
  assert.ok(rowsOf(env)[0].classList.contains("pf-on"), "pierwsza linia jest aktywna na początku");
  assert.match(env.container.all("pf-lite-cap-status")[0].textContent, /Tekst z Twojej biblioteki/);

  env.audio.currentTime = 9.9;           // linie co 4 s: linia 3 zaczyna się o 8 s
  await env.runTimers();
  const active = rowsOf(env).filter((r) => r.classList.contains("pf-on"));
  assert.equal(active.length, 1);
  assert.equal(active[0].attrs["data-i"], "2");
  assert.ok(rowsOf(env)[0].classList.contains("pf-past"));

  env.audio.currentTime = 100;           // linia 26 (indeks 25): okno przesuwa się z wiersza 17 do 33
  await env.runTimers();
  assert.deepEqual(indices(env), Array.from({ length: 17 }, (_, i) => i + 17));
  assert.equal(rowsOf(env).filter((r) => r.classList.contains("pf-on"))[0].attrs["data-i"], "25");
});

test("stuknięcie linii przewija odtwarzanie i włącza śledzenie", async () => {
  const env = setup({ store: { id: "1", genre: "Rock", path: "a/b.mp3" }, routes: { "/api/song/1": { body: lyricsRecord } } });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  const list = env.container.all("pf-lite-cap-list")[0];
  list.listeners.click.forEach((fn) => fn({ target: rowsOf(env)[6] }));   // stuknięcie obsługuje lista (delegacja zdarzeń)
  assert.equal(env.audio.currentTime, 24);
  assert.equal(env.caps.state().follow, true);
});

test("tłumaczenie piosenki: POST z liniami, zapamiętany przełącznik, linie PL pod oryginałem", async () => {
  const env = setup({
    store: { id: "1", genre: "Rock", path: "a/b.mp3" },
    routes: { "/api/song/1": { body: lyricsRecord }, "/piterfy-api/translate": (options) => ({ body: { lines: JSON.parse(options.body).lines.map((l) => "PL " + l) } }) },
  });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  assert.equal(env.container.all("pf-lite-cap-tr").length, 0);
  toolButton(env, "Tłumaczenie PL").click();
  await settle();
  assert.equal(env.storage["pf-lite-capt-translate"], "1");
  const post = env.fetches.find((f) => /translate/.test(f.url));
  assert.equal(post.options.method, "POST");
  const body = JSON.parse(post.options.body);
  assert.equal(body.target, "pl");
  assert.equal(body.song, "1");
  assert.equal(body.lines.length, 60);
  const tr = env.container.all("pf-lite-cap-tr");
  assert.equal(tr.length, 17);
  assert.equal(tr[0].textContent, "PL Line 1");
  assert.equal(env.container.all("pf-lite-cap-list")[0].attrs["data-tr"], "1");
  toolButton(env, "Tłumaczenie PL").click();   // wyłączenie: linie zostają w pamięci, ale są ukryte
  assert.equal(env.storage["pf-lite-capt-translate"], "0");
  assert.equal(env.container.all("pf-lite-cap-list")[0].attrs["data-tr"], "0");
});

test("tekst już po polsku: serwer odpowiada skipped, napisy to pokazują", async () => {
  const env = setup({
    store: { id: "1", genre: "Rock", path: "a/b.mp3" }, local: { "pf-lite-capt-translate": "1" },
    routes: { "/api/song/1": { body: lyricsRecord }, "/piterfy-api/translate": { body: { skipped: true } } },
  });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  assert.match(env.container.all("pf-lite-cap-status")[0].textContent, /po polsku/);
  assert.equal(env.container.all("pf-lite-cap-tr").length, 0);
});

test("podcast: transkrypcja z mówcami, tłumaczenie pending → ready po ponownym zapytaniu", async () => {
  let translateCalls = 0;
  const env = setup({
    store: { id: "2", genre: "Podcast", path: "Podcasty/x/ep.mp3" }, audioSrc: "/rest/stream?id=2", local: { "pf-lite-capt-translate": "1" },
    routes: {
      "/piterfy-api/transcript/2/translate": () => { translateCalls += 1; return translateCalls < 2 ? { body: { lang: "pl", status: "pending", lines: [] } } : { body: { lang: "pl", status: "ready", lines: segments.map((s, i) => ({ i, text: "Odcinek " + (i + 1) })) } }; },
      "/piterfy-api/transcript/2": { body: { v: 1, language: "en", timed: true, segments } },
    },
  });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  const state = env.caps.state();
  assert.equal(state.kind, "podcast");
  assert.equal(state.rows, 300);
  assert.equal(state.rendered, 17);
  assert.equal(env.container.all("pf-lite-cap-who").length >= 1, true);
  assert.match(env.container.all("pf-lite-cap-status")[0].textContent, /Tłumaczenie się liczy/);
  assert.equal(translateCalls, 1);
  await env.runTimers();                 // po odstępie (4 s) pytamy znowu
  await settle();
  assert.equal(translateCalls, 2);
  assert.equal(env.container.all("pf-lite-cap-tr")[0].textContent, "Odcinek 1");
  assert.equal(env.window.PiterfyLiteCaptions.transcriptHas("2"), true);
  assert.equal(env.window.PiterfyLiteCaptions.transcriptHas("77"), null);
});

test("podcast: serwer bez tłumaczenia (404) i odcinek po polsku", async () => {
  const unavailable = setup({
    store: { id: "2", genre: "Podcast", path: "Podcasty/x/ep.mp3" }, audioSrc: "/rest/stream?id=2", local: { "pf-lite-capt-translate": "1" },
    routes: { "/piterfy-api/transcript/2/translate": { status: 404 }, "/piterfy-api/transcript/2": { body: { language: "en", timed: true, segments } } },
  });
  unavailable.caps.mount(unavailable.container, {});
  unavailable.caps.show({});
  await unavailable.runTimers();
  assert.match(unavailable.container.all("pf-lite-cap-status")[0].textContent, /Tłumaczenie niedostępne/);
  const polish = setup({
    store: { id: "2", genre: "Podcast", path: "Podcasty/x/ep.mp3" }, audioSrc: "/rest/stream?id=2", local: { "pf-lite-capt-translate": "1" },
    routes: { "/piterfy-api/transcript/2": { body: { language: "pl-PL", timed: true, segments } } },
  });
  polish.caps.mount(polish.container, {});
  polish.caps.show({});
  await polish.runTimers();
  assert.match(polish.container.all("pf-lite-cap-status")[0].textContent, /po polsku/);
  assert.equal(polish.fetches.filter((f) => /translate/.test(f.url)).length, 0, "po polsku nie pytamy o tłumaczenie");
});

test("podcast bez transkrypcji i piosenka bez tekstu: stan „brak” z przyciskiem ponownej próby", async () => {
  const none = setup({ store: { id: "2", genre: "Podcast", path: "Podcasty/x/ep.mp3" }, audioSrc: "/rest/stream?id=2", routes: {} });
  none.caps.mount(none.container, {});
  none.caps.show({});
  await none.runTimers();
  assert.equal(none.caps.state().loadState, "none");
  assert.match(none.container.all("pf-lite-cap-status")[0].textContent, /nie ma transkrypcji/);
  assert.equal(toolButton(none, "Spróbuj ponownie").hidden, false);
  const song = setup({ store: { id: "4", genre: "Rock", path: "x.mp3" }, audioSrc: "/rest/stream?id=4", routes: { "/api/song/4": { body: { id: "4", title: "T", artist: "A", duration: 99999 } } } });
  song.caps.mount(song.container, {});
  song.caps.show({});
  await song.runTimers();
  assert.match(song.container.all("pf-lite-cap-status")[0].textContent, /Brak tekstu/);
});

test("błąd sieci przy tekście: komunikat i ponowna próba; schowanie napisów zatrzymuje wszystkie liczniki", async () => {
  const env = setup({ store: { id: "1", genre: "Rock", path: "a/b.mp3" }, routes: { "/api/song/1": new Error("offline") } });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  assert.equal(env.caps.state().loadState, "error");
  assert.match(env.container.all("pf-lite-cap-status")[0].textContent, /Nie udało się pobrać napisów/);
  env.caps.hide();
  assert.equal(env.pendingTimers(), 0, "po schowaniu nie zostaje żaden licznik czasu");
  env.caps.refresh();                    // refresh poza widokiem nic nie planuje
  assert.equal(env.pendingTimers(), 0);
  assert.equal(env.caps.state().timer, false);
});

test("zmiana utworu czyści wiersze i ładuje napisy nowego utworu", async () => {
  const env = setup({ store: { id: "1", genre: "Rock", path: "a/b.mp3" }, routes: { "/api/song/1": { body: lyricsRecord }, "/api/song/3": { body: Object.assign({}, lyricsRecord, { id: "3", lyrics: JSON.stringify([{ synced: false, line: [{ value: "Plain A" }, { value: "Plain B" }] }]) }) } } });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  assert.equal(env.caps.state().rows, 60);
  env.audio.src = "/rest/stream?id=3"; env.state.songs = { id: "3", genre: "Rock", path: "a/c.mp3" };
  await env.runTimers();
  await settle();
  assert.equal(env.caps.state().rows, 2);
  assert.deepEqual(rowsOf(env).map((r) => r.children[0].textContent), ["Plain A", "Plain B"]);
  assert.equal(rowsOf(env).some((r) => r.classList.contains("pf-seek")), false, "tekst bez czasów nie przewija utworu");
  assert.match(env.container.all("pf-lite-cap-status")[0].textContent, /bez śledzenia/);
});

test("rozmiar tekstu: A+ / A− zapamiętane, granice zablokowane", async () => {
  const env = setup({ store: { id: "1", genre: "Rock", path: "a/b.mp3" }, routes: { "/api/song/1": { body: lyricsRecord } } });
  env.caps.mount(env.container, {});
  env.caps.show({});
  await env.runTimers();
  const list = env.container.all("pf-lite-cap-list")[0];
  assert.equal(list.style.fontSize, "26px");
  toolButton(env, "A+").click();
  assert.equal(list.style.fontSize, "30px");
  assert.equal(env.storage["pf-lite-capt-size"], "3");
  toolButton(env, "A+").click();
  assert.equal(toolButton(env, "A+").disabled, true);
  for (let i = 0; i < 6; i++) toolButton(env, "A−").click();
  assert.equal(toolButton(env, "A−").disabled, true);
  assert.equal(list.style.fontSize, "20px");
});
