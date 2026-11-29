import test from "node:test";
import assert from "node:assert/strict";
import {
  DEFAULTS, cleanMessage, duration, emptyState, failReminder, onPing, onTick, parseConfig, parseStatus, statusView, tokenEquals,
} from "./logic.js";

const MIN = 60e3;
const H = 3600e3;
const T0 = 1_800_000_000_000;
const cfg = { staleMin: 15, realertH: 6 };

test("parseConfig: wartości domyślne, liczby i śmieci", () => {
  assert.deepEqual(parseConfig({}), DEFAULTS);
  assert.deepEqual(parseConfig({ STALE_MIN: "30", REALERT_H: "0" }), { staleMin: 30, realertH: 0 });
  assert.deepEqual(parseConfig({ STALE_MIN: "0", REALERT_H: "abc" }), DEFAULTS);
  assert.deepEqual(parseConfig(undefined), DEFAULTS);
});

test("tokenEquals: stały czas, różne długości i puste wartości", () => {
  assert.equal(tokenEquals("abc", "abc"), true);
  assert.equal(tokenEquals("abc", "abd"), false);
  assert.equal(tokenEquals("abc", "abcd"), false);
  assert.equal(tokenEquals("", ""), false);          // brak skonfigurowanego tokenu nigdy nie przepuszcza
  assert.equal(tokenEquals(undefined, "x"), false);
  assert.equal(tokenEquals("x", undefined), false);
});

test("parseStatus: ?status, sufiks /fail i styl Uptime Kuma", () => {
  const q = (s) => new URLSearchParams(s);
  assert.equal(parseStatus(q(""), ""), "ok");
  assert.equal(parseStatus(q("status=ok"), ""), "ok");
  assert.equal(parseStatus(q("status=up"), ""), "ok");
  assert.equal(parseStatus(q("status=fail"), ""), "fail");
  assert.equal(parseStatus(q("status=DOWN"), ""), "fail");
  assert.equal(parseStatus(q(""), "fail"), "fail");
  assert.equal(parseStatus(q("status=cokolwiek"), ""), "ok");
});

test("cleanMessage i duration", () => {
  assert.equal(cleanMessage("  a \n b  "), "a b");
  assert.equal(cleanMessage("x".repeat(500)).length, 140);
  assert.equal(cleanMessage(null), "");
  assert.equal(duration(20 * MIN), "20 min");
  assert.equal(duration(3 * H + 5 * MIN), "3 godz. 05 min");
  assert.equal(duration(72 * H), "3 dni");
});

test("pierwszy ping zapisuje stan i nic nie zgłasza", () => {
  const { state, messages } = onPing(null, { status: "ok", msg: "" }, T0, cfg);
  assert.equal(state.lastSeen, T0);
  assert.deepEqual(messages, []);
});

test("cron bez żadnego pingu (świeża instalacja) milczy", () => {
  const { state, messages } = onTick(emptyState(), T0, cfg);
  assert.deepEqual(messages, []);
  assert.equal(state.down, false);
});

test("cisza krótsza niż próg nie alarmuje, dłuższa tak (raz)", () => {
  let s = onPing(null, { status: "ok" }, T0, cfg).state;
  let r = onTick(s, T0 + 10 * MIN, cfg);
  assert.deepEqual(r.messages, []);
  r = onTick(s, T0 + 16 * MIN, cfg);
  assert.equal(r.messages.length, 1);
  assert.match(r.messages[0], /nie odpowiada od 16 min/);
  assert.equal(r.state.down, true);
  s = r.state;
  r = onTick(s, T0 + 21 * MIN, cfg);                  // kolejny cron: bez powtórki
  assert.deepEqual(r.messages, []);
});

test("przypomnienie co REALERT_H godzin, dopóki trwa cisza", () => {
  let s = onPing(null, { status: "ok" }, T0, cfg).state;
  s = onTick(s, T0 + 20 * MIN, cfg).state;
  let r = onTick(s, T0 + 20 * MIN + 5 * H, cfg);
  assert.deepEqual(r.messages, []);
  r = onTick(s, T0 + 20 * MIN + 6 * H, cfg);
  assert.equal(r.messages.length, 1);
  assert.match(r.messages[0], /dalej nie odpowiada/);
  s = r.state;
  r = onTick(s, T0 + 20 * MIN + 6 * H + 5 * MIN, cfg);
  assert.deepEqual(r.messages, []);
});

test("REALERT_H = 0 wyłącza przypomnienia", () => {
  const c = { staleMin: 15, realertH: 0 };
  let s = onPing(null, { status: "ok" }, T0, c).state;
  s = onTick(s, T0 + 20 * MIN, c).state;
  assert.deepEqual(onTick(s, T0 + 100 * H, c).messages, []);
});

test("powrót pingów kończy przerwę komunikatem z jej długością", () => {
  let s = onPing(null, { status: "ok" }, T0, cfg).state;
  s = onTick(s, T0 + 20 * MIN, cfg).state;
  const r = onPing(s, { status: "ok" }, T0 + 2 * H, cfg);
  assert.equal(r.messages.length, 1);
  assert.match(r.messages[0], /znów odpowiada \(przerwa trwała 2 godz\. 00 min\)/);
  assert.equal(r.state.down, false);
  assert.equal(onTick(r.state, T0 + 2 * H + 5 * MIN, cfg).messages.length, 0);
});

test("status=fail alarmuje natychmiast, raz, z opisem", () => {
  let r = onPing(null, { status: "fail", msg: "Brak katalogu biblioteki" }, T0, cfg);
  assert.equal(r.messages.length, 1);
  assert.match(r.messages[0], /zgłasza awarię: Brak katalogu biblioteki/);
  r = onPing(r.state, { status: "fail", msg: "Brak katalogu biblioteki" }, T0 + 5 * MIN, cfg);
  assert.deepEqual(r.messages, []);
});

test("awaria zgłoszona przez serwer: przypomnienie po REALERT_H i komunikat o powrocie do normy", () => {
  let r = onPing(null, { status: "fail", msg: "dysk" }, T0, cfg);
  let s = r.state;
  s = onPing(s, { status: "fail", msg: "dysk" }, T0 + 5 * H + 55 * MIN, cfg).state;     // pingi płyną cały czas
  assert.deepEqual(failReminder(s, T0 + 5 * H + 56 * MIN, cfg).messages, []);
  r = onTick(s, T0 + 6 * H, cfg);                       // cron: pingi nie milczą (ostatni 5 min temu)
  assert.deepEqual(r.messages, []);                     // onTick sam nie przypomina o awarii…
  r = failReminder(s, T0 + 6 * H, cfg);                 // …robi to failReminder (wołany po onTick w cronie)
  assert.equal(r.messages.length, 1);
  assert.match(r.messages[0], /dalej zgłasza awarię: dysk/);
  s = r.state;
  r = onPing(s, { status: "ok" }, T0 + 6 * H + MIN, cfg);
  assert.equal(r.messages.length, 1);
  assert.match(r.messages[0], /stan wrócił do normy/);
  assert.equal(r.state.failing, false);
});

test("serwer zgłasza awarię, potem znika: brak pingów liczony osobno, bez dublowania przypomnienia", () => {
  let s = onPing(null, { status: "fail", msg: "x" }, T0, cfg).state;
  const r = onTick(s, T0 + 20 * MIN, cfg);
  assert.equal(r.messages.length, 1);
  assert.match(r.messages[0], /nie odpowiada/);
  assert.deepEqual(failReminder(r.state, T0 + 7 * H, cfg).messages, []);   // przy ciszy nie przypominamy dwa razy
});

test("powrót po ciszy z równoczesnym status=fail: i koniec przerwy, i awaria", () => {
  let s = onPing(null, { status: "ok" }, T0, cfg).state;
  s = onTick(s, T0 + 20 * MIN, cfg).state;
  const r = onPing(s, { status: "fail", msg: "dysk" }, T0 + 30 * MIN, cfg);
  assert.equal(r.messages.length, 2);
  assert.match(r.messages[0], /znów odpowiada/);
  assert.match(r.messages[1], /zgłasza awarię: dysk/);
});

test("statusView", () => {
  assert.equal(statusView(null, T0, cfg).ok, false);
  const s = onPing(null, { status: "ok" }, T0, cfg).state;
  const v = statusView(s, T0 + 3 * MIN, cfg);
  assert.deepEqual([v.ok, v.ageMin, v.down, v.failing], [true, 3, false, false]);
  assert.equal(statusView(onTick(s, T0 + 20 * MIN, cfg).state, T0 + 20 * MIN, cfg).ok, false);
});
