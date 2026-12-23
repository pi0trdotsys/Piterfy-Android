"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const source = fs.readFileSync(path.join(__dirname, "connect.js"), "utf8");
const flush = async () => { for (let i = 0; i < 20; i++) await new Promise((r) => setImmediate(r)); };

function start({ stored = {}, server, playing = false, gesture = true, library = [] }) {
  const storage = new Map(Object.entries({ token: "T", username: "u", ...stored }));
  const timers = [], intervals = [], listeners = {}, calls = [], elements = [];
  const audio = { paused: !playing, ended: false, currentTime: 5, playbackRate: 1, volume: 1, readyState: 4,
    pause() { this.paused = true; }, async play() { this.paused = false; } };
  const track = { uuid: "q1", trackId: "s1", song: { title: "Utwór", artist: "A", duration: 100 } };
  const player = { queue: [track], current: track, mode: "order" };
  const store = { getState: () => ({ player }), dispatch({ type, data, id }) {
    if (type !== "PLAYER_PLAY_TRACKS") return;
    player.queue = Object.entries(data).map(([key, song]) => ({ uuid: key, trackId: song.id, song }));
    player.current = player.queue.find((x) => x.uuid === id);
  } };
  const element = () => {
    const el = { dataset: {}, open: false, textContent: "", children: [], appendChild(c) { this.children.push(c); },
      handlers: {}, addEventListener(name, fn) { this.handlers[name] = fn; }, setAttribute() {}, querySelector: () => null, querySelectorAll: () => [], replaceChildren() { this.children = []; }, showModal() { this.open = true; }, close() { this.open = false; },
      append(...c) { this.children.push(...c); } };
    elements.push(el);
    return el;
  };
  const context = {
    window: { addEventListener() {}, PiterfyMediaKinds: require("./media-kind-core.js") },
    navigator: { userAgent: "test", userActivation: { isActive: gesture } },
    crypto: { randomUUID: () => "me" },
    localStorage: { getItem: (k) => storage.get(k) ?? null, setItem: (k, v) => storage.set(k, v), removeItem: (k) => storage.delete(k) },
    document: {
      body: element(), head: element(), createElement: element,
      getElementById: () => ({ _reactRootContainer: { current: { memoizedProps: { store } } } }),
      querySelector: () => audio,
      addEventListener: (name, fn) => { listeners[name] = fn; },
    },
    performance: { now: () => 0 },
    AbortSignal: { timeout: () => undefined },
    setTimeout: (fn) => timers.push(fn), clearTimeout() {}, setInterval: (fn) => intervals.push(fn),
    fetch: async (url, options) => {
      if (url.startsWith("/api/song?")) return { ok: true, status: 200, json: async () => library.filter((x) => url.includes("id=" + x.id)) };
      const body = JSON.parse(options.body);
      calls.push({ kind: url.split("/").pop(), body });
      const reply = server(url.split("/").pop(), body);
      return { ok: true, status: 200, json: async () => reply };
    },
    console,
  };
  vm.createContext(context);
  vm.runInContext(source, context);
  return {
    calls, audio, storage,
    dock: () => elements.find((e) => e.id === "pf-dock"),
    undo: () => elements.find((e) => e.id === "pf-dock-undo"),
    click: async (el) => { el.handlers.click(); await flush(); },
    rows: () => elements.filter((e) => e.className === "pf-connect-device"),
    button: () => elements.find((e) => e.id === "pf-connect-button"),
    async tick() { await flush(); timers.splice(0).forEach((fn) => fn()); await flush(); },
    async userPlays() { audio.paused = false; listeners.play({ target: audio }); await flush(); },
  };
}

const state = (over) => ({ version: "v1", owner: null, pending: null, playing: false, index: 0, position: 0, repeat: 0, shuffle: false, speed: 1, volume: 1,
  items: [{ id: "x", title: "Na telefonie", artist: "B" }], devices: [{ id: "phone", name: "Telefon", online: true }], ...over });

test("po zalogowaniu włącza się sam i pokazuje, gdzie i co gra", async () => {
  const tab = start({ server: () => state({ owner: "phone", playing: true }) });
  await flush();
  assert.equal(tab.calls[0].kind, "poll");
  assert.equal(tab.button().textContent, "Odtwarzane na: Telefon · Na telefonie");
});

test("zapamiętane wyłączenie i brak logowania zostawiają Connect wyłączony", async () => {
  for (const stored of [{ "pf-connect-off": "1" }, { token: "" }]) {
    const tab = start({ stored, server: () => state({}) });
    await tab.tick();
    assert.equal(tab.calls.length, 0);
  }
});

test("gdy nikt nie gra, grająca karta zostaje aktywnym urządzeniem", async () => {
  const tab = start({ playing: true, server: () => state({}) });
  await tab.tick();
  const adopt = tab.calls.find((c) => c.body.action === "adopt");
  assert.equal(adopt.body.target, "web-me");
  assert.equal(adopt.body.state.items[0].id, "s1");
  assert.equal(tab.audio.paused, false);
});

test("▶ przy wstrzymanym innym urządzeniu przenosi sesję tutaj i nie wycisza karty", async () => {
  const tab = start({ server: (kind) => kind === "command"
    ? state({ owner: "phone", version: "v2", pending: { id: "p", from: "phone", to: "web-me" } })
    : state({ owner: "phone" }) });
  await flush();
  await tab.userPlays();
  assert.equal(tab.audio.paused, false);
  assert.deepEqual(tab.calls.at(-1).body.action, "transfer");
  assert.equal(tab.calls.at(-1).body.target, "web-me");
});

test("▶ przy grającym innym urządzeniu nie odbiera mu sesji", async () => {
  const tab = start({ server: () => state({ owner: "phone", playing: true }) });
  await flush();
  await tab.userPlays();
  assert.equal(tab.audio.paused, true);
  assert.ok(!tab.calls.some((c) => c.kind === "command"));
});

test("pasek „Odtwarzane na” jest zawsze, także gdy nic nie gra albo Connect jest wyłączony", async () => {
  const idle = start({ server: () => state({}) });
  await idle.tick();
  assert.equal(idle.button().textContent, "Odtwarzane na: Ten komputer");
  const off = start({ stored: { "pf-connect-off": "1" }, server: () => state({}) });
  await off.tick();
  assert.equal(off.button().textContent, "Odtwarzane na: Ten komputer");
  assert.ok(off.dock(), "pasek istnieje");
});

test("wstrzymane inne urządzenie jest nazwane, a brak sieci przy lokalnym graniu nie zastępuje nazwy urządzenia", async () => {
  const paused = start({ server: () => state({ owner: "phone" }) });
  await flush();
  assert.equal(paused.button().textContent, "Wstrzymano na: Telefon · Na telefonie");
  let down = false;
  const tab = start({ server: () => { if (down) throw new TypeError("Failed to fetch"); return state({}); } });
  await flush(); down = true; await tab.tick();
  assert.equal(tab.button().textContent, "Odtwarzane na: Ten komputer");
});

test("przeniesienie: od razu „Przenoszę na”, po potwierdzeniu nazwa celu i „Cofnij”, które wraca na poprzednie urządzenie", async () => {
  let owner = "phone", pending = null, n = 0;
  const devices = [{ id: "phone", name: "Telefon", online: true }, { id: "watch", name: "Zegarek", online: true }];
  const tab = start({ server: (kind, body) => {
    if (kind === "command") pending = { id: "p", from: owner, to: body.target };
    else if (pending) { owner = pending.to; pending = null; }
    return state({ owner, pending, playing: true, devices, version: "v" + n++ });
  } });
  await flush();
  await tab.click(tab.button());
  tab.rows().at(-1).handlers.click();                    // wiersz „Zegarek”, w trakcie odpytywania albo nie
  assert.equal(tab.button().textContent, "Przenoszę na: Zegarek…");
  await flush();
  assert.equal(tab.button().textContent, "Przenoszę na: Zegarek…");
  assert.equal(tab.undo().hidden, true);
  await tab.tick();
  assert.equal(tab.button().textContent, "Odtwarzane na: Zegarek · Na telefonie");
  assert.equal(tab.undo().hidden, false);
  await tab.click(tab.undo());
  assert.equal(tab.calls.at(-1).body.target, "phone");
  await tab.tick();
  assert.equal(tab.button().textContent, "Odtwarzane na: Telefon · Na telefonie");
  assert.equal(tab.undo().hidden, true, "cofnięcia nie cofamy w kółko");
});

test("mieszana kolejka z telefonu gra na stronie, a meldunek zachowuje rodzaj każdej pozycji", async () => {
  const library = [{ id: "m1", title: "Piosenka", genre: "Rock", duration: 200 }, { id: "p1", title: "Odcinek", path: "Podcasty/Raport/1.mp3", duration: 1400 }, { id: "m2", title: "Druga", duration: 200 }];
  const items = library.map((x) => ({ id: x.id, title: x.title, type: x.id === "p1" ? "podcast" : "music", duration: x.duration }));
  const tab = start({ library, server: () => state({ owner: "web-me", version: "v2", items, index: 1, position: 137000, playing: true }) });
  await tab.tick();
  assert.equal(tab.audio.paused, false);
  assert.equal(tab.audio.currentTime, 137);
  await tab.tick();
  const report = tab.calls.at(-1).body.report;
  assert.deepEqual(Array.from(report.items, (x) => [x.id, x.type]), [["m1", "music"], ["p1", "podcast"], ["m2", "music"]]);
  assert.equal(report.index, 1);
});

test("na stronie nie ma pływających pigułek: narzędzia siedzą w jednym pasku", () => {
  const css = fs.readdirSync(__dirname).filter((f) => f.endsWith(".css")).map((f) => fs.readFileSync(path.join(__dirname, f), "utf8")).join("\n");
  for (const id of ["pf-connect-button", "pf-lyrics-button", "pf-canvas-button", "pf-transcript-button", "pf-radio-chip"])
    assert.ok(!new RegExp("#" + id + "[^{}]*\\{[^}]*position:\\s*fixed").test(css), id);
  for (const f of ["lyrics.js", "canvas.js", "transcript.js", "radio.js"])
    assert.ok(fs.readFileSync(path.join(__dirname, f), "utf8").includes("pf-dock-tools"), f);
});
