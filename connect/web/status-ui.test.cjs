/* Wspólny toast, stany panelu (pusty / ładowanie / błąd) i atrybut połączenia z status.js + status-core.js. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const core = require("./status-core.js");

const SOURCE = fs.readFileSync(path.join(__dirname, "status.js"), "utf8");

// ── logika ──
test("toastModel: tekst albo obiekt, czas 4 s (7 s z przyciskiem), błąd to role=alert", () => {
  assert.deepEqual(core.toastModel("Zapisano."), { text: "Zapisano.", action: "", tone: "info", ms: 4000, role: "status" });
  const undo = core.toastModel({ text: "Usunięto", action: "Cofnij", tone: "ok" });
  assert.equal(undo.ms, 7000);
  assert.equal(undo.action, "Cofnij");
  assert.equal(core.toastModel({ text: "Błąd", tone: "error" }).role, "alert");
  assert.equal(core.toastModel({ text: "x", tone: "nieznany" }).tone, "info", "nieznany ton wraca do info");
  assert.equal(core.toastModel({ text: "x", ms: 999999 }).ms, 30000, "czas ma górną granicę");
  assert.equal(core.toastModel("").text, "");
  assert.equal(core.toastModel(null).text, "");
});

test("stateModel: pusty ma własny tekst i opcjonalną akcję, ładowanie to szkielet, błąd bierze opis z describe()", () => {
  const empty = core.stateModel("empty", { title: "Brak podcastów.", hint: "Dodaj audycję.", action: { label: "Dodaj", attr: "data-add" } });
  assert.equal(empty.kind, "empty");
  assert.equal(empty.role, "status");
  assert.equal(empty.action.label, "Dodaj");
  const loading = core.stateModel("loading", { title: "Wczytuję", lines: 99 });
  assert.equal(loading.busy, true);
  assert.equal(loading.lines, 8, "najwyżej osiem linii szkieletu");
  const failed = core.stateModel("error", { error: 0 });
  assert.equal(failed.role, "alert");
  assert.match(failed.title, /serwerem/);
  assert.equal(failed.action.label, "Spróbuj ponownie");
  assert.equal(core.stateModel("error", { error: 0, retry: false }).action, null);
  assert.equal(core.stateModel("error", { error: 401 }).action.href, "#/login", "wylogowany dostaje link do logowania, nie „Spróbuj ponownie”");
  assert.equal(core.stateModel("coś", {}).kind, "empty", "nieznany rodzaj to stan pusty");
});

test("connectionAttr i needsNetText: offline, serwer nie odpowiada, wszystko gra", () => {
  assert.equal(core.connectionAttr({ offline: true, down: true }), "offline", "offline ma pierwszeństwo przed „serwer nie odpowiada”");
  assert.equal(core.connectionAttr({ offline: false, down: true }), "down");
  assert.equal(core.connectionAttr({ offline: false, down: false }), "");
  assert.equal(core.connectionAttr(null), "");
  assert.match(core.needsNetText("offline"), /sieci/);
  assert.match(core.needsNetText("down"), /serwera/);
  assert.equal(core.needsNetText(""), "");
});

// ── status.js w udawanej stronie ──
function fakeElement(tag) {
  const el = {
    tag, attrs: {}, children: [], className: "", _text: "", _html: "", dataset: {}, hidden: false, isConnected: false,
    setAttribute(k, v) { this.attrs[k] = String(v); }, getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; },
    hasAttribute(k) { return k in this.attrs; }, removeAttribute(k) { delete this.attrs[k]; },
    appendChild(c) { c.isConnected = true; this.children.push(c); return c; }, remove() { this.removed = true; },
    classList: { add(cls) { el.className += " " + cls; } },
    closest() { return null; }, querySelector(sel) { this._q = this._q || {}; return this._q[sel] || (this._q[sel] = fakeElement("x")); },
    get outerHTML() {
      const attrs = Object.keys(this.attrs).map((k) => " " + k + (this.attrs[k] === "" ? "" : '="' + this.attrs[k] + '"')).join("");
      const inner = this._html || this._text.replace(/&/g, "&amp;").replace(/</g, "&lt;") + this.children.map((c) => c.outerHTML).join("");
      return "<" + tag + (this.className ? ' class="' + this.className + '"' : "") + attrs + ">" + inner + "</" + tag + ">";
    },
  };
  Object.defineProperty(el, "textContent", { get() { return this._text; }, set(v) { this._text = String(v); } });
  Object.defineProperty(el, "innerHTML", { get() { return this._html; }, set(v) { this._html = String(v); } });
  return el;
}

function makeEnv(extra) {
  const listeners = { document: {}, window: {} };
  const root = fakeElement("html");
  const body = fakeElement("body");
  const nodes = [];
  const document = {
    documentElement: root, body, head: fakeElement("head"), hidden: false,
    createElement: (t) => fakeElement(t),
    getElementById: () => null,
    querySelectorAll: () => nodes,
    addEventListener: (t, f, capture) => { (listeners.document[t] = listeners.document[t] || []).push({ f, capture: !!capture }); },
  };
  const timers = [];
  const window = Object.assign({
    PiterfyStatusCore: core, localStorage: { getItem: () => null, setItem() {}, removeItem() {}, length: 0, key: () => null },
    fetch: () => Promise.resolve({ status: 200, ok: true, headers: { get: () => null } }), addEventListener: (t, f) => { (listeners.window[t] = listeners.window[t] || []).push(f); }, dispatchEvent: () => true,
  }, extra || {});
  const context = {
    window, document, localStorage: window.localStorage, navigator: { onLine: true }, location: { origin: "https://x.test", href: "https://x.test/" }, URL, Promise, JSON, Date,
    CustomEvent: function (type) { this.type = type; }, MutationObserver: function () { this.observe = () => {}; }, AbortController: function () { this.signal = {}; this.abort = () => {}; },
    setTimeout: (fn, ms) => { timers.push({ fn, ms }); return timers.length; }, clearTimeout() {}, console,
  };
  context.self = context.globalThis = context;
  window.document = document; window.navigator = context.navigator;
  vm.createContext(context);
  vm.runInContext(SOURCE, context);
  return { window, root, body, nodes, timers, listeners, fire: (type, event) => (listeners.document[type] || []).forEach((l) => l.f(event)), fireWindow: (type) => (listeners.window[type] || []).forEach((f) => f({})) };
}

test("toast: bez Feel i Why powstaje prosty .pf-toast z role, a znika po czasie", () => {
  const env = makeEnv();
  const handle = env.window.PiterfyStatus.toast({ text: "Zapisano", tone: "error" });
  const node = env.body.children[0];
  assert.match(node.className, /pf-toast/);
  assert.equal(node.attrs.role, "alert");
  assert.equal(node.textContent, "Zapisano");
  assert.ok(handle && typeof handle.dismiss === "function");
  assert.equal(env.window.PiterfyStatus.toast(""), null, "pusty tekst nic nie pokazuje");
  assert.deepEqual(env.timers.map((t) => t.ms).sort((a, b) => a - b), [3700, 4000]);
});

test("toast: PiterfyFeel (pełna wersja) ma pierwszeństwo, potem PiterfyWhy (Lite); przycisk i czas przechodzą dalej", () => {
  const got = [];
  const env = makeEnv({ PiterfyFeel: { toast: (o) => { got.push(["feel", o]); return { dismiss() {} }; } } });
  let acted = 0;
  env.window.PiterfyStatus.toast({ text: "Usunięto", action: "Cofnij", onAction: () => { acted += 1; } });
  assert.equal(got[0][0], "feel");
  assert.equal(got[0][1].text, "Usunięto");
  assert.equal(got[0][1].action, "Cofnij");
  assert.equal(got[0][1].ms, 7000);
  got[0][1].onAction();
  assert.equal(acted, 1);
  const lite = makeEnv({ PiterfyWhy: { notify: (o) => { got.push(["why", o]); return null; } } });
  lite.window.PiterfyStatus.toast("Gotowe");
  assert.equal(got[1][0], "why");
  assert.equal(got[1][1].text, "Gotowe");
  assert.equal(lite.body.children.length, 0, "gdy jest renderer Lite, nie powstaje drugi toast");
});

test("stateHtml: pusty, ładowanie i błąd mają jedną strukturę .pf-state i jedne role; tekst jest zabezpieczony", () => {
  const env = makeEnv();
  const status = env.window.PiterfyStatus;
  const empty = status.stateHtml("empty", { title: "Nic nie pasuje do <b>x</b>.", hint: "Spróbuj inaczej." });
  assert.match(empty, /class="pf-state pf-empty"/);
  assert.match(empty, /role="status"/);
  assert.doesNotMatch(empty, /<b>x<\/b>/, "znaczniki z danych nie przechodzą");
  assert.match(empty, /&lt;b>x&lt;\/b>/);
  const loading = status.stateHtml("loading", { title: "Wczytuję", lines: 2 });
  assert.match(loading, /aria-busy="true"/);
  assert.equal((loading.match(/pf-state-skel"/g) || []).length + (loading.match(/pf-state-skel-short/g) || []).length, 2);
  const failed = status.stateHtml("error", { error: 0 });
  assert.match(failed, /role="alert"/);
  assert.match(failed, /data-pf-status-retry/);
  assert.match(failed, /Spróbuj ponownie/);
  const login = status.stateHtml("error", { error: 401 });
  assert.match(login, /href="#\/login"/);
  const action = status.stateHtml("empty", { title: "Pusto", action: { label: "Dodaj", attr: "data-dodaj" } });
  assert.match(action, /<button[^>]*type="button"[^>]*data-dodaj/);
});

test("data-pf-conn: offline i „serwer nie odpowiada” ustawiają atrybut, pierwsza udana odpowiedź go zdejmuje; akcja data-pf-needs-net dostaje wyjaśnienie", async () => {
  const env = makeEnv();
  const action = fakeElement("button");
  action.setAttribute("data-pf-needs-net", "");
  action.setAttribute("title", "Szukaj");
  env.nodes.push(action);
  env.fireWindow("offline");
  assert.equal(env.root.getAttribute("data-pf-conn"), "offline");
  assert.equal(action.getAttribute("aria-disabled"), "true");
  assert.match(action.getAttribute("title"), /offline/);
  env.fireWindow("online");
  assert.equal(env.root.getAttribute("data-pf-conn"), "down", "sieć wróciła, ale serwer jeszcze nie odpowiedział");
  await env.window.fetch("/rest/getPlaylists");
  assert.equal(env.root.hasAttribute("data-pf-conn"), false, "po udanej odpowiedzi atrybut znika");
  assert.equal(action.hasAttribute("aria-disabled"), false);
  assert.equal(action.getAttribute("title"), "Szukaj", "wraca dawna podpowiedź");
});

test("dotknięcie wyszarzonej akcji: bez serwera nic nie robi i mówi dlaczego, z serwerem przechodzi dalej", () => {
  const env = makeEnv();
  const target = { closest: (sel) => (/needs-net/.test(sel) ? { hasAttribute: () => true } : null) };
  const click = () => { const e = { target, prevented: 0, stopped: 0, preventDefault() { this.prevented += 1; }, stopPropagation() { this.stopped += 1; } }; env.fire("click", e); return e; };
  const online = click();
  assert.equal(online.prevented, 0, "z łącznością akcja działa normalnie");
  env.fireWindow("offline");
  const offline = click();
  assert.equal(offline.prevented, 1);
  assert.equal(offline.stopped, 1);
  assert.match(env.body.children[env.body.children.length - 1].textContent, /offline/, "toast z powodem");
});

test("źródła: moduły nie mają własnych toastów (jedno wejście PiterfyStatus.toast), a stany pustych paneli idą przez stateHtml/stateNode", () => {
  const read = (f) => fs.readFileSync(path.join(__dirname, f), "utf8");
  ["artist.js", "audit.js", "continue.js", "radio.js", "piterfy.js", "hub.js"].forEach((f) => {
    assert.doesNotMatch(read(f), /className\s*=\s*["']pf-toast/, f + " nie tworzy własnego .pf-toast");
    assert.match(read(f), /PiterfyStatus/, f + " korzysta z PiterfyStatus");
  });
  ["notify.js", "podcast-ux.js", "podcast.js"].forEach((f) => assert.match(read(f), /s\.toast\(options\)/, f + " przekazuje komunikaty do PiterfyStatus.toast"));
  assert.match(read("piterfy.js"), /stateHtml\("empty"/);
  assert.match(read("hub.js"), /stateNode\('empty'/);
});
