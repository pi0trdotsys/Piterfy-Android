/* status.js w udawanej przeglądarce (bez jsdom): śledzenie fetch, belka, ponawianie z backoffem, zapamiętane dane i bloki błędów. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const SOURCE = fs.readFileSync(path.join(__dirname, "status.js"), "utf8");
const CORE = require("./status-core.js");

function makeEnv(options) {
  const opts = options || {};
  const timers = [];
  let clock = 1000000;
  const events = [];
  const listeners = { window: {}, document: {} };
  const storage = new Map(Object.entries(opts.storage || {}));
  const localStorage = {
    get length() { return storage.size; },
    key: (i) => Array.from(storage.keys())[i] || null,
    getItem: (k) => (storage.has(k) ? storage.get(k) : null),
    setItem: (k, v) => { if (opts.quotaFull) throw new Error("QuotaExceededError"); storage.set(k, String(v)); },
    removeItem: (k) => { storage.delete(k); },
  };

  // minimalny element: tylko to, czego używa status.js
  function element(tag) {
    const el = {
      tag, hidden: false, disabled: false, textContent: "", dataset: {}, attrs: {}, children: [], isConnected: false, id: "", className: "",
      setAttribute(k, v) { this.attrs[k] = String(v); }, getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; },
      hasAttribute(k) { return k in this.attrs; }, removeAttribute(k) { delete this.attrs[k]; },
      appendChild(c) { c.isConnected = true; this.children.push(c); return c; },
      querySelector(sel) { return (this.parts || {})[sel] || null; },
      closest() { return null; },
    };
    Object.defineProperty(el, "innerHTML", {
      set(html) {
        this._html = html;
        this.parts = {
          ".pf-status-title": element("b"), ".pf-status-hint": element("span"),
          "[data-pf-status-retry]": element("button"),
        };
      },
      get() { return this._html || ""; },
    });
    return el;
  }

  const root = element("html");
  Object.keys(opts.rootAttrs || {}).forEach((k) => root.setAttribute(k, opts.rootAttrs[k]));
  const body = element("body");
  const head = element("head");
  const byId = {};
  const document = {
    documentElement: root, body, head, hidden: false,
    createElement: (t) => element(t),
    getElementById: (id) => byId[id] || null,
    addEventListener: (t, f) => { (listeners.document[t] = listeners.document[t] || []).push(f); },
  };
  head.appendChild = function (c) { c.isConnected = true; if (c.id) byId[c.id] = c; return c; };

  const fetchCalls = [];
  const queue = [];
  const nativeFetch = function (input) {
    fetchCalls.push(String(input));
    const next = queue.length ? queue.shift() : { status: 200 };
    if (next.throw) return Promise.reject(next.throw);
    return Promise.resolve({ status: next.status, ok: next.status < 400, headers: { get: (k) => (next.headers || {})[k] || null } });
  };

  const window = {
    PiterfyStatusCore: CORE,
    fetch: nativeFetch,
    localStorage,
    addEventListener: (t, f) => { (listeners.window[t] = listeners.window[t] || []).push(f); },
    dispatchEvent: (e) => { events.push(e.type); (listeners.window[e.type] || []).forEach((f) => f(e)); return true; },
  };
  const context = {
    window, document, localStorage, navigator: { onLine: opts.onLine !== false, connection: opts.connection, deviceMemory: opts.deviceMemory },
    location: { origin: "https://muzyka.test", href: "https://muzyka.test/#/start" }, URL, URLSearchParams, Promise, JSON, Date: { now: () => clock },
    CustomEvent: function (type) { this.type = type; },
    MutationObserver: function () { this.observe = () => {}; },
    AbortController: function () { this.signal = {}; this.abort = () => {}; },
    setTimeout: (fn, ms) => { timers.push({ fn, ms, at: clock + ms, on: true }); return timers.length; },
    clearTimeout: (id) => { if (timers[id - 1]) timers[id - 1].on = false; },
    console,
  };
  context.self = context.globalThis = context;
  window.document = document; window.navigator = context.navigator; window.location = context.location;
  window.AbortController = context.AbortController; window.URL = URL; window.CustomEvent = context.CustomEvent;
  vm.createContext(context);
  vm.runInContext(SOURCE, context);

  return {
    window, document, root, body, events, storage, fetchCalls, queue, timers,
    fire: (target, type, arg) => (listeners[target][type] || []).forEach((f) => f(arg || {})),
    advance(ms) {
      clock += ms;
      timers.filter((t) => t.on && t.at <= clock).forEach((t) => { t.on = false; t.fn(); });
    },
    pending: () => timers.filter((t) => t.on),
    bar: () => body.children.find((c) => c.id === "pf-status-bar"),
    flush: () => new Promise((resolve) => setImmediate(resolve)),
    setClock: (v) => { clock = v; },
  };
}

const net = () => Object.assign(new TypeError("Failed to fetch"), {});

test("status.js: zapytania do /rest, /api i /piterfy-api są śledzone, reszta nie", async () => {
  const env = makeEnv();
  env.queue.push({ throw: net() }, { throw: net() }, { throw: net() }, { throw: net() });
  await env.window.fetch("/piterfy-ui/piterfy.js").catch(() => {});
  await env.window.fetch("https://inna.domena/rest/getAlbum").catch(() => {});
  await env.window.fetch("/gust/data/taste.json").catch(() => {});
  assert.equal(env.bar(), undefined, "niepilnowane adresy nie włączają belki");
  assert.equal(env.window.PiterfyStatus.state().down, false);
});

test("status.js: dwa nieudane zapytania z rzędu włączają belkę z przyciskiem i zdarzeniem pf-status-down", async () => {
  const env = makeEnv();
  env.queue.push({ throw: net() }, { throw: net() });
  await env.window.fetch("/rest/getPlaylists?x=1").catch(() => {});
  assert.equal(env.bar(), undefined, "jedna porażka to jeszcze nie awaria");
  await env.window.fetch("/api/song").catch(() => {});
  const bar = env.bar();
  assert.ok(bar && bar.hidden === false);
  assert.equal(bar.dataset.tone, "warn");
  assert.match(bar.parts[".pf-status-title"].textContent, /Nie mogę połączyć się z serwerem/);
  assert.match(bar.parts[".pf-status-hint"].textContent, /Kolejna próba za 2 s/);
  assert.equal(bar.parts["[data-pf-status-retry]"].hidden, false);
  assert.ok(env.events.includes("pf-status-down"));
  assert.ok(env.pending().length >= 1, "zaplanowana kolejna próba");
});

test("status.js: błąd wewnątrz fetch jest przekazywany dalej bez zmian, a odpowiedź nie jest ruszana", async () => {
  const env = makeEnv();
  const boom = net();
  env.queue.push({ throw: boom }, { status: 200 });
  await assert.rejects(env.window.fetch("/rest/ping"), (e) => e === boom);
  const response = await env.window.fetch("/rest/getAlbum");
  assert.equal(response.status, 200);
});

test("status.js: 502/503/504 liczą się jak brak serwera, 401 i 500 nie; odpowiedź z podręcznego SWR nie dowodzi łączności", async () => {
  const env = makeEnv();
  env.queue.push({ status: 401 }, { status: 500 }, { status: 401 }, { status: 500 });
  for (let i = 0; i < 4; i++) await env.window.fetch("/rest/x");
  assert.equal(env.window.PiterfyStatus.state().down, false);
  env.queue.push({ status: 502 }, { status: 200, headers: { "X-Pf-Cache": "hit" } }, { status: 503 });
  await env.window.fetch("/rest/a");
  await env.window.fetch("/rest/b");        // trafienie w podręczne dane nie zeruje licznika porażek
  await env.window.fetch("/rest/c");
  assert.equal(env.window.PiterfyStatus.state().down, true);
});

test("status.js: sukces zdejmuje awarię: komunikat „Połączenie wróciło”, po 2,5 s belka znika, zdarzenie pf-status-up", async () => {
  const env = makeEnv();
  env.queue.push({ throw: net() }, { throw: net() }, { status: 200 });
  await env.window.fetch("/rest/a").catch(() => {});
  await env.window.fetch("/rest/b").catch(() => {});
  assert.equal(env.window.PiterfyStatus.state().down, true);
  await env.window.fetch("/rest/c");
  const bar = env.bar();
  assert.equal(bar.dataset.tone, "ok");
  assert.match(bar.parts[".pf-status-title"].textContent, /Połączenie wróciło/);
  assert.equal(bar.parts["[data-pf-status-retry]"].hidden, true);
  assert.ok(env.events.includes("pf-status-up"));
  env.advance(2600);
  assert.equal(bar.hidden, true);
  assert.equal(env.window.PiterfyStatus.state().down, false);
});

test("status.js: ponawianie z backoffem pyta /rest/ping, a odpowiedź serwera (nawet 200 z błędem logowania) kończy awarię", async () => {
  const env = makeEnv();
  env.queue.push({ throw: net() }, { throw: net() });
  await env.window.fetch("/rest/a").catch(() => {});
  await env.window.fetch("/rest/b").catch(() => {});
  env.fetchCalls.length = 0;
  env.queue.push({ throw: net() });                  // pierwsza próba: dalej nic
  env.advance(2600);                                 // po ~2 s
  await env.flush();
  assert.equal(env.fetchCalls.length, 1);
  assert.match(env.fetchCalls[0], /^\/rest\/ping\?.*c=PiterfyProbe/);
  assert.equal(env.window.PiterfyStatus.state().attempt, 1);
  assert.match(env.bar().parts[".pf-status-hint"].textContent, /Kolejna próba za (3|4|5) s/);   // 4 s ±15%
  env.queue.push({ status: 200 });                   // druga próba: serwer odpowiada
  env.advance(6000);
  await env.flush();
  assert.equal(env.window.PiterfyStatus.state().down, false);
  assert.ok(env.events.includes("pf-status-up"));
});

test("status.js: próby z belki nie są liczone jako zapytania strony (nie zerują licznika przez własny wynik)", async () => {
  const env = makeEnv();
  env.queue.push({ throw: net() }, { throw: net() });
  await env.window.fetch("/rest/a").catch(() => {});
  await env.window.fetch("/rest/b").catch(() => {});
  env.queue.push({ status: 504 });
  env.advance(2600);
  await env.flush();
  assert.equal(env.window.PiterfyStatus.state().down, true);   // 504 z pinga = nadal brak serwera
});

test("status.js: przycisk „Spróbuj ponownie” sprawdza serwer od razu i wysyła pf-status-retry; „Ukryj” chowa belkę do końca awarii", async () => {
  const env = makeEnv();
  env.queue.push({ throw: net() }, { throw: net() });
  await env.window.fetch("/rest/a").catch(() => {});
  await env.window.fetch("/rest/b").catch(() => {});
  env.fetchCalls.length = 0;
  env.queue.push({ status: 200 });
  const retryButton = { hasAttribute: (n) => n === "data-pf-status-retry" };
  env.fire("document", "click", { target: { closest: (sel) => (/needs-net/.test(sel) ? null : retryButton) }, preventDefault() {} });
  await env.flush();
  assert.ok(env.events.includes("pf-status-retry"));
  assert.equal(env.fetchCalls.length, 1);
  assert.equal(env.window.PiterfyStatus.state().down, false);
  // druga awaria: ukrycie belki
  env.queue.push({ throw: net() }, { throw: net() });
  await env.window.fetch("/rest/a").catch(() => {});
  await env.window.fetch("/rest/b").catch(() => {});
  assert.equal(env.bar().hidden, false);
  env.fire("document", "click", { target: { closest: (sel) => (/needs-net/.test(sel) ? null : { hasAttribute: (n) => n === "data-pf-status-hide" }) }, preventDefault() {} });
  assert.equal(env.bar().hidden, true);
});

test("status.js: zdarzenia offline/online przeglądarki włączają belkę od razu i skracają czekanie po powrocie sieci", async () => {
  const env = makeEnv();
  env.fire("window", "offline");
  assert.equal(env.bar().hidden, false);
  assert.match(env.bar().parts[".pf-status-title"].textContent, /Brak internetu/);
  env.fetchCalls.length = 0;
  env.queue.push({ status: 200 });
  env.fire("window", "online");
  await env.flush();
  assert.equal(env.fetchCalls.length, 1, "po powrocie sieci pierwsza próba jest natychmiastowa");
  assert.equal(env.window.PiterfyStatus.state().down, false);
});

test("status.js: start bez sieci (navigator.onLine=false) od razu pokazuje belkę", () => {
  const env = makeEnv({ onLine: false });
  assert.equal(env.window.PiterfyStatus.state().offline, true);
  assert.equal(env.bar().hidden, false);
});

test("snapshot: zapis (po chwili), odczyt tego samego użytkownika, brak użytkownika, brak miejsca i śmieci w pamięci", () => {
  const env = makeEnv({ storage: { username: "ala" } });
  const S = env.window.PiterfyStatus;
  S.snapshot.save("start", { recent: [{ id: "1" }] });
  assert.equal(env.storage.has("pf-snap-v1:ala:start"), false, "zapis jest odroczony poza krytyczną ścieżką");
  env.advance(400);
  assert.equal(env.storage.has("pf-snap-v1:ala:start"), true);
  const got = S.snapshot.load("start");
  assert.deepEqual(got.data, { recent: [{ id: "1" }] });
  assert.ok(got.age >= 0);
  assert.equal(S.snapshot.load("wrapped"), null);
  env.storage.set("pf-snap-v1:ala:podcasty", "{uszkodzone");
  assert.equal(S.snapshot.load("podcasty"), null);
  assert.equal(env.storage.has("pf-snap-v1:ala:podcasty"), false, "uszkodzony wpis jest sprzątany");
  const anon = makeEnv();
  anon.window.PiterfyStatus.snapshot.save("start", { a: 1 });
  anon.advance(400);
  assert.equal(anon.storage.size, 0);
  assert.equal(anon.window.PiterfyStatus.snapshot.load("start"), null);
  const full = makeEnv({ storage: { username: "ala" }, quotaFull: true });
  full.window.PiterfyStatus.snapshot.save("start", { a: 1 });
  assert.doesNotThrow(() => full.advance(400));
});

test("snapshot: dane innych użytkowników znikają przy starcie (urządzenie współdzielone), a clear() czyści wszystkie", () => {
  const env = makeEnv({ storage: { username: "ala", "pf-snap-v1:ola:start": "{}", "pf-snap-v1:ala:start": "{}", "pf-lite": "1" } });
  assert.equal(env.storage.has("pf-snap-v1:ola:start"), false);
  assert.equal(env.storage.has("pf-snap-v1:ala:start"), true);
  assert.equal(env.storage.get("pf-lite"), "1");
  env.window.PiterfyStatus.snapshot.clear();
  assert.equal(env.storage.has("pf-snap-v1:ala:start"), false);
  assert.equal(env.storage.get("pf-lite"), "1");
});

test("errorHtml: tytuł, podpowiedź i przycisk; ucieka znaki HTML; własny atrybut przycisku; logowanie zamiast ponawiania", () => {
  const S = makeEnv().window.PiterfyStatus;
  const html = S.errorHtml({ status: 503 });
  assert.match(html, /role="alert"/);
  assert.match(html, /Serwer się uruchamia/);
  assert.match(html, /<button type="button" class="pf-status-btn" data-pf-status-retry>Spróbuj ponownie<\/button>/);
  assert.match(S.errorHtml({ status: 503 }, { retryAttr: "data-st-retry" }), /data-st-retry>/);
  assert.doesNotMatch(S.errorHtml({ status: 503 }, { retry: false }), /<button/);
  const login = S.errorHtml({ status: 401 });
  assert.match(login, /href="#\/login"/);
  assert.doesNotMatch(login, /<button/);
  const forbidden = S.errorHtml({ status: 403 });
  assert.doesNotMatch(forbidden, /<button|<a /);
  const hostile = S.errorHtml({ title: "<img src=x onerror=alert(1)>", hint: "\"&'", action: "none", tone: "<x>" });
  assert.doesNotMatch(hostile, /<img|<x>/);
  assert.match(hostile, /&lt;img/);
});

test("staleHtml: wiek zapamiętanych danych, a po nieudanym odświeżeniu przyczyna i przycisk", () => {
  const S = makeEnv().window.PiterfyStatus;
  assert.match(S.staleHtml(3 * 3600000), /Zapamiętane dane · 3 godz\. temu — odświeżam…/);
  const failed = S.staleHtml(5 * 60000, { status: 503 });
  assert.match(failed, /data-failed="1"/);
  assert.match(failed, /5 min temu — nie udało się odświeżyć: serwer się uruchamia\./);
  assert.match(failed, /data-pf-status-retry/);
});

test("html[data-pf-skel]: static w trybie Lite, przy ograniczonym ruchu, oszczędzaniu danych i małej pamięci; inaczej pulse", () => {
  assert.equal(makeEnv().root.getAttribute("data-pf-skel"), "pulse");
  assert.equal(makeEnv({ rootAttrs: { "data-pf-lite": "1" } }).root.getAttribute("data-pf-skel"), "static");
  assert.equal(makeEnv({ rootAttrs: { "data-pf-motion": "reduced" } }).root.getAttribute("data-pf-skel"), "static");
  assert.equal(makeEnv({ rootAttrs: { "data-pf-motion": "full" } }).root.getAttribute("data-pf-skel"), "pulse");
  assert.equal(makeEnv({ connection: { saveData: true } }).root.getAttribute("data-pf-skel"), "static");
  assert.equal(makeEnv({ deviceMemory: 1 }).root.getAttribute("data-pf-skel"), "static");
  assert.equal(makeEnv({ deviceMemory: 8 }).root.getAttribute("data-pf-skel"), "pulse");
});

test("status.js: ładuje własny arkusz od razu i ogłasza gotowość", () => {
  const env = makeEnv();
  assert.ok(env.document.getElementById("pf-status-css"), "status.css dołączony przy starcie (znaczniki i bloki błędów go potrzebują)");
  assert.ok(env.events.includes("pf-status-ready"));
});

// ── bramka /piterfy-api/ ──
test("status.js: po 3 nieudanych zapytaniach do /piterfy-api bramka odrzuca kolejne od razu, a /rest/ dalej wychodzi", async () => {
  const env = makeEnv();
  env.queue.push({ status: 502 }, { status: 502 }, { status: 502 });
  for (let i = 0; i < 3; i++) await env.window.fetch("/piterfy-api/radar");
  const before = env.fetchCalls.length;
  await assert.rejects(env.window.fetch("/piterfy-api/stats"), (e) => e instanceof TypeError && e.pfGate === true);
  assert.equal(env.fetchCalls.length, before, "odrzucone zapytanie nie wychodzi do sieci");
  const response = await env.window.fetch("/rest/getAlbum");                  // muzyka z Navidrome nie jest blokowana
  assert.equal(response.status, 200);
  assert.ok(env.window.PiterfyStatus.state().apiOpenUntil > 0);
});

test("status.js: po przerwie bramka przepuszcza próbę; jedna porażka otwiera ją znowu, sukces zamyka", async () => {
  const env = makeEnv();
  env.queue.push({ status: 503 }, { status: 503 }, { status: 503 });
  for (let i = 0; i < 3; i++) await env.window.fetch("/piterfy-api/a");
  env.setClock(1000000 + 31000);
  env.queue.push({ status: 503 });
  await env.window.fetch("/piterfy-api/b");                                    // próba po przerwie: znów porażka
  await assert.rejects(env.window.fetch("/piterfy-api/c"), (e) => e.pfGate === true);
  env.setClock(1000000 + 31000 + 61000);
  env.queue.push({ status: 200 });
  assert.equal((await env.window.fetch("/piterfy-api/d")).status, 200);
  assert.equal(env.window.PiterfyStatus.state().apiOpenUntil, 0);
  assert.equal((await env.window.fetch("/piterfy-api/e")).status, 200);
});

test("status.js: 500, 401 i odpowiedź z podręcznego SWR nie otwierają bramki", async () => {
  const env = makeEnv();
  env.queue.push({ status: 500 }, { status: 401 }, { status: 502, headers: { "X-Pf-Cache": "hit" } }, { status: 500 }, { status: 404 });
  for (let i = 0; i < 5; i++) await env.window.fetch("/piterfy-api/x");
  assert.equal(env.window.PiterfyStatus.state().apiOpenUntil, 0);
});

test("status.js: „Spróbuj ponownie” otwiera bramkę od razu, bez czekania na koniec przerwy", async () => {
  const env = makeEnv();
  env.queue.push({ status: 502 }, { status: 502 }, { status: 502 });
  for (let i = 0; i < 3; i++) await env.window.fetch("/piterfy-api/radar");
  await assert.rejects(env.window.fetch("/piterfy-api/radar"), (e) => e.pfGate === true);
  env.window.PiterfyStatus.retry();
  assert.equal((await env.window.fetch("/piterfy-api/radar")).status, 200);
});
