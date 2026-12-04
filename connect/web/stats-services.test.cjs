const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const core = require("./stats-core.js");

const nb = (s) => s.replace(/\u00a0/g, " ");
const epoch = (iso) => Date.parse(iso) / 1000;

test("servicesModel: null without a list, problems first, plain-text states", () => {
  assert.equal(core.servicesModel(undefined), null);
  assert.equal(core.servicesModel("x"), null);
  assert.equal(core.servicesModel([]), null);
  const now = Date.parse("2026-12-04T12:00:00Z");
  const m = core.servicesModel([
    { id: "navidrome", name: "Navidrome", role: "biblioteka", state: "ok", last_ok: epoch("2026-12-04T09:00:00Z"), streak: 0 },
    { id: "lastfm", name: "Last.fm", role: "rekomendacje", state: "warn", last_ok: null, last_error: "artist.getSimilar: HTTP Error 403: Forbidden",
      error_code: 403, streak: 3, fallback: "Deezer", using_fallback: true, hint: "Popraw LASTFM_API_KEY w .env, potem docker compose up -d --no-deps piterfy-discover." },
    { id: "telegram", name: "Telegram (bot)", role: "alerty", state: "unknown" },
    { id: "mail", name: "Poczta", role: "alerty", state: "crit", last_error: "boom", streak: 5, last_ok: epoch("2026-12-04T11:58:00Z") },
  ], now);
  assert.deepEqual(m.rows.map((r) => r.id), ["mail", "lastfm", "telegram", "navidrome"]);       // crit, warn, bez danych, ok
  assert.equal(m.problems, 2);
  const lastfm = m.rows[1];
  assert.equal(lastfm.stateText, "wymaga uwagi");
  assert.equal(lastfm.error, "artist.getSimilar: HTTP Error 403: Forbidden");     // kod już jest w tekście: nie dublujemy
  assert.equal(nb(lastfm.streak), "3 błędy z rzędu");
  assert.equal(lastfm.fallback, "Używam zamiennika: Deezer");
  assert.match(lastfm.hint, /LASTFM_API_KEY/);
  assert.equal(lastfm.lastOk, "bez sukcesu od startu");
  assert.equal(m.rows[2].lastOk, "jeszcze bez wywołań");
  assert.equal(nb(m.rows[0].lastOk), "ostatnio OK: 2 minuty temu");
  assert.equal(nb(m.rows[3].lastOk), "ostatnio OK: 3 godziny temu");
  assert.equal(m.rows[3].error, "");                                                // zdrowa usługa nie pokazuje starego błędu
});

test("servicesModel: adds the HTTP code when the error text lacks it, tolerates junk", () => {
  const m = core.servicesModel([{ name: "Telegram (bot)", state: "warn", last_error: "Unauthorized", error_code: 401, streak: 2 }, null, { id: "x" }, { name: "Dziwna", state: "???" }]);
  assert.equal(m.rows.length, 2);
  assert.equal(m.rows[0].error, "HTTP 401: Unauthorized");
  assert.equal(m.rows[1].state, "unknown");
  assert.equal(nb(core.servicesModel([{ name: "A", state: "warn", streak: 1 }]).rows[0].streak), "1 błąd z rzędu");
  assert.equal(nb(core.servicesModel([{ name: "A", state: "warn", streak: 7 }]).rows[0].streak), "7 błędów z rzędu");
});

test("stats.js renders the services section inside the health card and keeps old stacks working", () => {
  const source = fs.readFileSync(path.join(__dirname, "stats.js"), "utf8");
  assert.match(source, /function servicesHtml\(list\)/);
  assert.match(source, /servicesHtml\(health && health\.services\)/);       // starszy stos bez health.services → pusta sekcja
  assert.match(source, /pf-st-svc-state/);                                  // stan podany słowem, nie tylko kolorem
  const css = fs.readFileSync(path.join(__dirname, "stats.css"), "utf8");
  for (const cls of [".pf-st-services", ".pf-st-svc.warn", ".pf-st-svc.crit", ".pf-st-svc.unknown", ".pf-st-svc-fallback.on"]) assert.ok(css.includes(cls), cls);
});
