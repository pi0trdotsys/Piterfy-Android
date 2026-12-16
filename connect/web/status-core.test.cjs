const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("./status-core.js");

const err = (name, message) => { const e = new Error(message || name); e.name = name; return e; };

test("describe: błędy sieci z różnych przeglądarek to „brak połączenia”, nie „coś poszło nie tak”", () => {
  ["Failed to fetch", "Load failed", "NetworkError when attempting to fetch resource.", "Network request failed"].forEach((m) => {
    const d = core.describe(err("TypeError", m));
    assert.equal(d.kind, "network", m);
    assert.equal(d.action, "retry");
    assert.equal(d.connection, true);
    assert.match(d.title, /serwerem/);
  });
  assert.equal(core.describe(0).kind, "network");
  assert.equal(core.describe({ offline: true }).kind, "offline");
});

test("describe: przekroczenie czasu (także polifill AbortSignal.timeout z Safari 15, który zgłasza AbortError)", () => {
  assert.equal(core.describe(err("TimeoutError")).kind, "timeout");
  assert.equal(core.describe(err("AbortError")).kind, "timeout");
  assert.equal(core.describe(408).kind, "timeout");
});

test("describe: statusy HTTP", () => {
  const kind = (status, source) => core.describe({ status, source }).kind;
  assert.equal(kind(401), "auth");
  assert.equal(core.describe(401).action, "login");
  assert.equal(kind(403), "forbidden");
  assert.equal(core.describe(403).action, "none");
  assert.equal(kind(404), "notfound");
  assert.equal(kind(404, "piterfy-api"), "pending");          // dane liczone na serwerze: „jeszcze się liczą”
  assert.equal(kind(429), "ratelimit");
  [502, 503, 504].forEach((s) => assert.equal(kind(s), "unavailable"));
  assert.equal(kind(500), "server");
  assert.equal(kind(418), "rejected");
  assert.equal(core.describe(502).connection, true);
  assert.equal(core.describe(500).connection, false);
});

test("describe: odpowiedź Subsonic/Navidrome „failed” z kodem błędu", () => {
  assert.equal(core.describe({ status: "failed", error: { code: 40, message: "Wrong username or password" } }).kind, "auth");
  assert.equal(core.describe({ subsonic: { code: 44 } }).kind, "auth");
  assert.equal(core.describe({ subsonic: { code: 50 } }).kind, "forbidden");
  assert.equal(core.describe({ subsonic: { code: 70 } }).kind, "notfound");
  assert.equal(core.describe({ subsonic: { code: 0 } }).kind, "unknown");
});

test("describe: nieczytelna odpowiedź, nieznane i puste dane; każdy rodzaj ma pełny, polski opis", () => {
  assert.equal(core.describe(err("SyntaxError", "Unexpected token < in JSON")).kind, "format");
  assert.equal(core.describe(null).kind, "unknown");
  assert.equal(core.describe(undefined).kind, "unknown");
  assert.equal(core.describe("nic").kind, "unknown");
  assert.equal(core.describe({ kind: "pending" }).kind, "pending");
  ["offline", "network", "timeout", "unavailable", "auth", "forbidden", "pending", "notfound", "ratelimit", "server", "rejected", "format", "unknown"].forEach((k) => {
    const d = core.describe({ kind: k });
    assert.ok(d.title.length > 4 && d.hint.length > 10, k);
    assert.ok(["retry", "login", "none"].includes(d.action), k);
    assert.ok(["info", "warn", "error"].includes(d.tone), k);
    assert.doesNotMatch(d.title + d.hint, /HTTP|undefined|\[object|TypeError|fetch/, k + ": żargon w komunikacie");
  });
});

test("line: jedna linijka z kropką; zapas tylko dla nierozpoznanych", () => {
  assert.equal(core.line(err("TypeError", "Failed to fetch")), "Nie mogę połączyć się z serwerem.");
  assert.equal(core.line(null, "Nie udało się zapisać."), "Nie udało się zapisać.");
  assert.equal(core.line(503, "Nie udało się zapisać."), "Serwer się uruchamia.");
  assert.equal(core.line(null), "Coś poszło nie tak.");
});

test("failLine: znane błędy łączą opis akcji z przyczyną, nieznane zachowują własny komunikat albo dają zapas", () => {
  assert.equal(core.failLine(err("TypeError", "Failed to fetch"), "Nie udało się zapisać"), "Nie udało się zapisać — nie mogę połączyć się z serwerem.");
  assert.equal(core.failLine(503, "Nie udało się zapisać."), "Nie udało się zapisać — serwer się uruchamia.");
  assert.equal(core.failLine({ status: 401 }, "Nie udało się zapisać"), "Nie udało się zapisać — sesja wygasła.");
  assert.equal(core.failLine({ offline: true }, "Nie udało się wysłać prośby"), "Nie udało się wysłać prośby — brak internetu.");
  assert.equal(core.failLine(new Error("Odtwarzacz nie jest jeszcze gotowy — spróbuj za chwilę."), "Nie udało się odtworzyć"), "Odtwarzacz nie jest jeszcze gotowy — spróbuj za chwilę.");
  assert.equal(core.failLine(new Error("dislike"), "Nie udało się zapisać", false), "Nie udało się zapisać. Spróbuj ponownie.");   // wewnętrzny komunikat nie trafia do użytkownika
  assert.equal(core.failLine(null, "Nie udało się zapisać"), "Nie udało się zapisać. Spróbuj ponownie.");
  assert.equal(core.failLine(new Error("  "), "Nie udało się zapisać"), "Nie udało się zapisać. Spróbuj ponownie.");
  assert.equal(core.failLine(null), "Nie udało się. Spróbuj ponownie.");
  assert.equal(core.failLine({ status: "failed", error: { code: 40 } }, "Nie udało się zapisać"), "Nie udało się zapisać — sesja wygasła.");
});

test("countsAsDown: sieć, czas i 502/503/504 tak; ręczne przerwanie i błędy aplikacji nie", () => {
  assert.equal(core.countsAsDown(err("TypeError", "Failed to fetch")), true);
  assert.equal(core.countsAsDown(err("TimeoutError")), true);
  assert.equal(core.countsAsDown(err("AbortError")), false);
  assert.equal(core.countsAsDown(err("SyntaxError")), false);
  assert.equal(core.countsAsDown(null, 502), true);
  assert.equal(core.countsAsDown(null, 503), true);
  assert.equal(core.countsAsDown(null, 504), true);
  assert.equal(core.countsAsDown(null, 500), false);
  assert.equal(core.countsAsDown(null, 401), false);
  assert.equal(core.countsAsDown(null, 200), false);
  assert.equal(core.countsAsDown(null), false);
});

test("backoff: 2, 4, 8, 15, 30 s, potem co minutę; rozrzut ±15%", () => {
  assert.deepEqual([0, 1, 2, 3, 4, 5, 6, 40].map((n) => core.backoffMs(n)), [2000, 4000, 8000, 15000, 30000, 60000, 60000, 60000]);
  assert.equal(core.backoffMs(-3), 2000);
  assert.equal(core.backoffMs("x"), 2000);
  assert.equal(core.backoffMs(2, 0), 6800);
  assert.equal(core.backoffMs(2, 1), 9200);
  assert.equal(core.backoffMs(2, 0.5), 8000);
  assert.equal(core.backoffMs(2, 9), 9200);              // rozrzut ucięty do 0..1
});

test("formatDelay: sekundy do minuty, potem minuty", () => {
  assert.equal(core.formatDelay(2000), "2 s");
  assert.equal(core.formatDelay(15000), "15 s");
  assert.equal(core.formatDelay(60000), "1 min");
  assert.equal(core.formatDelay(0), "1 s");
});

test("automat połączenia: dwie porażki z rzędu włączają belkę, jedna nie; sukces ją zdejmuje", () => {
  let s = core.connectionInitial();
  s = core.connectionStep(s, { type: "fail" }, 1000);
  assert.equal(s.down, false);
  assert.equal(s.changed, null);
  s = core.connectionStep(s, { type: "fail" }, 2000);
  assert.equal(s.down, true);
  assert.equal(s.changed, "down");
  assert.equal(s.since, 2000);
  s = core.connectionStep(s, { type: "fail" }, 3000);
  assert.equal(s.down, true);
  assert.equal(s.changed, null);                          // zmiana zgłaszana tylko raz
  assert.equal(s.since, 2000);
  s = core.connectionStep(s, { type: "ok" }, 4000);
  assert.equal(s.down, false);
  assert.equal(s.changed, "up");
  assert.equal(s.failures, 0);
  assert.equal(s.attempt, 0);
});

test("automat: sukces między porażkami zeruje licznik (pojedyncze potknięcia nie budzą belki)", () => {
  let s = core.connectionInitial();
  for (let i = 0; i < 6; i++) {
    s = core.connectionStep(s, { type: "fail" }, i * 10);
    s = core.connectionStep(s, { type: "ok" }, i * 10 + 5);
  }
  assert.equal(s.down, false);
});

test("automat: „offline” z przeglądarki włącza belkę od razu, „online” tylko skraca czekanie, a zdejmuje dopiero sukces", () => {
  let s = core.connectionStep(core.connectionInitial(), { type: "offline" }, 500);
  assert.equal(s.down, true);
  assert.equal(s.offline, true);
  assert.equal(s.changed, "down");
  s = core.connectionStep(s, { type: "probe-fail" }, 600);
  s = core.connectionStep(s, { type: "probe-fail" }, 700);
  assert.equal(s.attempt, 2);
  s = core.connectionStep(s, { type: "online" }, 800);
  assert.equal(s.offline, false);
  assert.equal(s.attempt, 0);                             // pierwsza próba od razu
  assert.equal(s.down, true);                             // jeszcze nie wiemy, czy serwer odpowiada
  s = core.connectionStep(s, { type: "ok" }, 900);
  assert.equal(s.down, false);
  assert.equal(s.changed, "up");
});

test("automat: próby z belki zwiększają numer próby (backoff), a nie zakładają belki bez progu", () => {
  let s = core.connectionStep(core.connectionInitial(), { type: "probe-fail" }, 1);
  assert.equal(s.down, false);
  assert.equal(s.attempt, 1);
  s = core.connectionStep(s, { type: "probe-fail" }, 2);
  assert.equal(s.down, true);
  assert.equal(s.attempt, 2);
});

test("automat nie psuje przekazanego stanu i znosi śmieci", () => {
  const before = core.connectionInitial();
  core.connectionStep(before, { type: "fail" }, 1);
  assert.deepEqual(before, core.connectionInitial());
  assert.equal(core.connectionStep(null, null, null).down, false);
  assert.equal(core.connectionStep(undefined, { type: "???" }, 1).down, false);
});

test("barText: napisy belki zależą od tego, czy brakuje internetu, czy serwera", () => {
  const net = core.barText({ offline: false, attempt: 2 });
  assert.match(net.title, /serwerem/);
  assert.equal(net.retryIn, "8 s");
  assert.equal(net.button, "Spróbuj ponownie");
  const off = core.barText({ offline: true, attempt: 0 });
  assert.match(off.title, /internetu/);
  assert.equal(off.retryIn, "2 s");
});

test("trackedPath: tylko API Subsonic, Navidrome i Piterfy", () => {
  ["/rest/getAlbumList2", "/api/song", "/piterfy-api/stats"].forEach((p) => assert.equal(core.trackedPath(p), true, p));
  ["/piterfy-ui/piterfy.js", "/", "/gust/data/taste.json", "/app/song", "", null].forEach((p) => assert.equal(core.trackedPath(p), false, String(p)));
});

test("snapshot: zapis i odczyt, wiek, wersja i ważność", () => {
  const key = core.snapKey("start", "ala");
  assert.equal(key, "pf-snap-v1:ala:start");
  const text = core.snapPack({ recent: [{ id: "1" }] }, 1000);
  const got = core.snapUnpack(text, 61000);
  assert.deepEqual(got.data, { recent: [{ id: "1" }] });
  assert.equal(got.at, 1000);
  assert.equal(got.age, 60000);
  assert.equal(core.snapUnpack(text, 1000 + core.SNAP_MAX_AGE_MS + 1), null);       // po 7 dniach wygasa
  assert.ok(core.snapUnpack(text, 1000 + core.SNAP_MAX_AGE_MS));
  assert.equal(core.snapUnpack(text, 500).age, 0);                                  // zegar cofnięty: wiek nie jest ujemny
  assert.equal(core.snapUnpack(text.replace('"v":1', '"v":2'), 2000), null);        // inna wersja formatu
});

test("snapshot: odrzuca śmieci, za duże dane i wartości niezserializowalne", () => {
  ["", null, undefined, "nie json", "[]", "null", '{"v":1}', '{"v":1,"at":"x","d":{}}', '{"v":1,"at":1,"d":5}', 42].forEach((raw) => assert.equal(core.snapUnpack(raw, 10), null, String(raw)));
  assert.equal(core.snapPack(null, 1), null);
  assert.equal(core.snapPack("tekst", 1), null);
  assert.equal(core.snapPack({ big: "x".repeat(1000) }, 1, 500), null);
  const loop = {}; loop.self = loop;
  assert.equal(core.snapPack(loop, 1), null);
  assert.ok(core.snapPack({ a: 1 }, 1));
});

test("foreignSnapshotKeys: czyści tylko cudze zapamiętane dane", () => {
  const keys = ["pf-snap-v1:ala:start", "pf-snap-v1:ola:start", "pf-snap-v1:ola:wrapped", "pf-snap-v1:alan:start", "pf-swr-v1", "token", "pf-lite"];
  assert.deepEqual(core.foreignSnapshotKeys(keys, "ala"), ["pf-snap-v1:ola:start", "pf-snap-v1:ola:wrapped", "pf-snap-v1:alan:start"]);
  assert.deepEqual(core.foreignSnapshotKeys(null, "ala"), []);
  assert.equal(core.foreignSnapshotKeys(["pf-snap-v1:ala:start"], "ala").length, 0);
});

test("ageLabel: po polsku, rosnąco", () => {
  const min = 60000, h = 60 * min;
  assert.equal(core.ageLabel(10000), "przed chwilą");
  assert.equal(core.ageLabel(5 * min), "5 min temu");
  assert.equal(core.ageLabel(59 * min), "59 min temu");
  assert.equal(core.ageLabel(3 * h), "3 godz. temu");
  assert.equal(core.ageLabel(30 * h), "wczoraj");
  assert.equal(core.ageLabel(4 * 24 * h), "4 dni temu");
  assert.equal(core.ageLabel(-5), "przed chwilą");
  assert.equal(core.ageLabel(NaN), "przed chwilą");
});

test("skeletonMode: statyczny w Lite, przy ograniczonym ruchu, oszczędzaniu danych i małej pamięci", () => {
  assert.equal(core.skeletonMode({}), "pulse");
  assert.equal(core.skeletonMode(), "pulse");
  assert.equal(core.skeletonMode({ lite: true }), "static");
  assert.equal(core.skeletonMode({ reducedMotion: true }), "static");
  assert.equal(core.skeletonMode({ saveData: true }), "static");
  assert.equal(core.skeletonMode({ deviceMemory: 2 }), "static");
  assert.equal(core.skeletonMode({ deviceMemory: 8 }), "pulse");
  assert.equal(core.skeletonMode({ deviceMemory: 0 }), "pulse");
});

test("bramka /piterfy-api: otwiera się po 3 porażkach, przerwy rosną 30 s → 5 min, jedna porażka po przerwie otwiera ją znowu", () => {
  let g = core.apiGateInitial();
  assert.equal(core.apiGateAllows(g, 0), true);
  g = core.apiGateStep(g, { type: "fail" }, 0);
  g = core.apiGateStep(g, { type: "fail" }, 0);
  assert.equal(core.apiGateAllows(g, 0), true, "dwie porażki to jeszcze nie awaria");
  g = core.apiGateStep(g, { type: "fail" }, 1000);
  assert.equal(g.openUntil, 31000);
  assert.equal(core.apiGateAllows(g, 30999), false);
  assert.equal(core.apiGateAllows(g, 31000), true);
  const waits = [];
  for (let i = 0; i < 4; i++) { g = core.apiGateStep(g, { type: "fail" }, 0); waits.push(g.openUntil); }
  assert.deepEqual(waits, [60000, 120000, 300000, 300000]);
});

test("bramka /piterfy-api: sukces zeruje wszystko, a odrzucenie to TypeError rozpoznawany jako błąd sieci", () => {
  let g = core.apiGateInitial();
  for (let i = 0; i < 3; i++) g = core.apiGateStep(g, { type: "fail" }, 0);
  g = core.apiGateStep(g, { type: "ok" }, 40000);
  assert.deepEqual(g, core.apiGateInitial());
  const error = core.apiGateError();
  assert.equal(core.kindOf(error), "network");
  assert.equal(core.countsAsDown(error), true);
  assert.equal(core.isApiPath("/piterfy-api/radar"), true);
  assert.equal(core.isApiPath("/rest/ping"), false);
});
