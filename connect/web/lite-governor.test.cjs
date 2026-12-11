/* Testy regulatora timerów trybu Lite (lite-governor.js): okresy, karta w tle, grająca muzyka, przekazywanie argumentów, odinstalowanie. */
const test = require("node:test");
const assert = require("node:assert/strict");
const gov = require("./lite-governor.js");

/** Udawane okno: setInterval zapamiętuje wywołania, a test sam „tyka” zegarem i zdarzeniami audio. */
function fakeWindow() {
  const calls = [];
  const listeners = {};
  let clock = 0;
  const document = {
    hidden: false,
    addEventListener(name, fn) { (listeners[name] = listeners[name] || []).push(fn); },
    removeEventListener(name, fn) { listeners[name] = (listeners[name] || []).filter((x) => x !== fn); },
  };
  const win = {
    document,
    performance: { now: () => clock },
    setInterval(fn, delay, ...rest) { calls.push({ fn, delay, rest }); return calls.length; },
  };
  const emit = (name, tagName = "AUDIO") => (listeners[name] || []).slice().forEach((fn) => fn({ target: { tagName } }));
  return { win, document, calls, emit, listeners, advance: (ms) => { clock += ms; } };
}

test("effectiveDelay: 250–999 ms podnosi do 1 s, krótsze (odpytywanie) i od 5 s zostawia, śmieci przechodzą bez zmian", () => {
  assert.equal(gov.effectiveDelay(80), 80);
  assert.equal(gov.effectiveDelay(100), 100);
  assert.equal(gov.effectiveDelay(249), 249);
  assert.equal(gov.effectiveDelay(250), 1000);
  assert.equal(gov.effectiveDelay(500), 1000);
  assert.equal(gov.effectiveDelay(999), 1000);
  assert.equal(gov.effectiveDelay(1000), 1000);
  assert.equal(gov.effectiveDelay(1500), 1500);
  assert.equal(gov.effectiveDelay(2500), 2500);
  assert.equal(gov.effectiveDelay(4999), 4999);
  assert.equal(gov.effectiveDelay(5000), 5000);
  assert.equal(gov.effectiveDelay(60000), 60000);
  for (const bad of [0, -5, NaN, undefined, "abc"]) assert.equal(gov.governed(bad), false, String(bad));
  assert.equal(gov.governed(null), false);
});

test("shouldRun: widoczna karta zawsze, tło bez muzyki nigdy, tło z muzyką co najmniej co 5 s", () => {
  assert.equal(gov.shouldRun(false, false, 0), true);
  assert.equal(gov.shouldRun(false, true, 0), true);
  assert.equal(gov.shouldRun(true, false, 999999), false);
  assert.equal(gov.shouldRun(true, true, 1000), false);
  assert.equal(gov.shouldRun(true, true, 4999), false);
  assert.equal(gov.shouldRun(true, true, 5000), true);
});

test("install: setInterval 250–999 ms dostaje okres 1 s; odpytywanie (<250 ms) i długie timery przechodzą bez zmian i bez opakowania", () => {
  const { win, calls } = fakeWindow();
  const original = win.setInterval;
  assert.ok(gov.install(win));
  const f = () => {};
  win.setInterval(f, 500);
  win.setInterval(f, 1500);
  win.setInterval(f, 60000);
  win.setInterval(f, 80);
  win.setInterval(f, 100);
  assert.equal(calls[0].delay, 1000);
  assert.equal(calls[1].delay, 1500);
  assert.equal(calls[2].delay, 60000);
  assert.equal(calls[2].fn, f, "długi timer nie jest opakowywany");
  assert.equal(calls[3].delay, 80);
  assert.equal(calls[3].fn, f, "krótkie odpytywanie (np. „czekaj na hub.js”) nie jest ani spowalniane, ani pomijane w tle");
  assert.equal(calls[4].delay, 100);
  assert.notEqual(win.setInterval, original);
});

test("install: napis zamiast funkcji i brak obsługiwanego okna przechodzą bez błędu", () => {
  const { win, calls } = fakeWindow();
  gov.install(win);
  win.setInterval("alert(1)", 600);
  assert.equal(calls[0].fn, "alert(1)");
  assert.equal(calls[0].delay, 600, "stary styl (napis) idzie do natywnego setInterval bez zmian");
  assert.equal(gov.install(null), null);
  assert.equal(gov.install({}), null);
  assert.equal(gov.install({ setInterval() {} }), null);
});

test("install: dwa razy to jedno opakowanie", () => {
  const { win } = fakeWindow();
  const first = gov.install(win);
  const wrapped = win.setInterval;
  assert.equal(gov.install(win), first);
  assert.equal(win.setInterval, wrapped);
});

test("tyknięcie: widoczna karta wykonuje wywołanie z argumentami", () => {
  const { win, calls, advance } = fakeWindow();
  gov.install(win);
  const seen = [];
  win.setInterval(function (a, b) { seen.push([a, b, arguments.length]); }, 1000, "x", 7);
  advance(1000);
  calls[0].fn();
  assert.deepEqual(seen, [["x", 7, 2]]);
});

test("tyknięcie: karta w tle bez muzyki pomija wywołania, po powrocie działa dalej", () => {
  const { win, document, calls, advance } = fakeWindow();
  gov.install(win);
  let n = 0;
  win.setInterval(() => { n += 1; }, 1000);
  document.hidden = true;
  for (let i = 0; i < 10; i++) { advance(1000); calls[0].fn(); }
  assert.equal(n, 0);
  document.hidden = false;
  advance(1000); calls[0].fn();
  assert.equal(n, 1);
});

test("tyknięcie: w tle przy grającej muzyce wywołanie najwyżej co 5 s (zapis postępu dalej działa)", () => {
  const { win, document, calls, advance, emit } = fakeWindow();
  const handle = gov.install(win);
  let n = 0;
  win.setInterval(() => { n += 1; }, 1000);
  emit("playing");
  assert.equal(handle.playing(), true);
  document.hidden = true;
  for (let i = 0; i < 10; i++) { advance(1000); calls[0].fn(); }
  assert.equal(n, 2, "10 s w tle = 2 wywołania (co 5 s)");
  emit("pause");
  assert.equal(handle.playing(), false);
  for (let i = 0; i < 10; i++) { advance(1000); calls[0].fn(); }
  assert.equal(n, 2, "po pauzie w tle nic");
});

test("zdarzenia nie-audio nie zmieniają stanu odtwarzania; ended i emptied kończą go", () => {
  const { win, emit } = fakeWindow();
  const handle = gov.install(win);
  emit("play", "VIDEO");
  assert.equal(handle.playing(), false);
  emit("play");
  assert.equal(handle.playing(), true);
  emit("ended");
  assert.equal(handle.playing(), false);
  emit("playing");
  emit("emptied");
  assert.equal(handle.playing(), false);
});

test("uninstall przywraca natywny setInterval i zdejmuje nasłuchy", () => {
  const { win, listeners } = fakeWindow();
  const original = win.setInterval;
  const handle = gov.install(win);
  handle.uninstall();
  assert.equal(win.setInterval, original);
  assert.equal(win.__pfGovernor, undefined);
  assert.deepEqual(Object.values(listeners).flat(), []);
});

test("plik jest mały i bez składni nowszej niż Safari 15", () => {
  const fs = require("node:fs");
  const text = fs.readFileSync(require("node:path").join(__dirname, "lite-governor.js"), "utf8");
  assert.ok(Buffer.byteLength(text) <= 6000, "lite-governor.js: " + Buffer.byteLength(text) + " B (próg 6 000)");
  assert.ok(!/\?\?|\?\.|\bstructuredClone\b|\.at\(|\.replaceAll\(|\bObject\.hasOwn\b/.test(text.replace(/\/\*[\s\S]*?\*\//g, "")), "składnia/API nowsze niż Safari 15");
});
