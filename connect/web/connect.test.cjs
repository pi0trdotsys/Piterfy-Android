"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const source = fs.readFileSync(path.join(__dirname, "connect.js"), "utf8");
const flush = async () => { for (let i = 0; i < 20; i++) await new Promise((r) => setImmediate(r)); };

function start({ stored = {}, server, playing = false, gesture = true }) {
  const storage = new Map(Object.entries({ token: "T", username: "u", ...stored }));
  const timers = [], intervals = [], listeners = {}, calls = [], elements = [];
  const audio = { paused: !playing, ended: false, currentTime: 5, playbackRate: 1, volume: 1, readyState: 4,
    pause() { this.paused = true; }, async play() { this.paused = false; } };
  const track = { uuid: "q1", trackId: "s1", song: { title: "Utwór", artist: "A", duration: 100 } };
  const store = { getState: () => ({ player: { queue: [track], current: track, mode: "order" } }), dispatch() {} };
  const element = () => {
    const el = { dataset: {}, open: false, textContent: "", children: [], appendChild(c) { this.children.push(c); },
      addEventListener() {}, setAttribute() {}, querySelector: () => null, querySelectorAll: () => [], replaceChildren() {} };
    elements.push(el);
    return el;
  };
  const context = {
    window: { addEventListener() {} },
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
  assert.equal(tab.button().textContent, "◉ Gra na: Telefon · Na telefonie");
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
