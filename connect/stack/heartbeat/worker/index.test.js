import test from "node:test";
import assert from "node:assert/strict";
import worker from "./index.js";

const MIN = 60e3;
const H = 3600e3;
const T0 = 1_800_000_000_000;

function makeEnv(extra = {}) {
  const store = new Map();
  return {
    store,
    HEARTBEAT: { get: async (k) => store.get(k) ?? null, put: async (k, v) => void store.set(k, v) },
    HEARTBEAT_TOKEN: "sekret-token",
    TELEGRAM_BOT_TOKEN: "123:ABC",
    TELEGRAM_CHAT_ID: "42",
    STALE_MIN: "15",
    REALERT_H: "6",
    ...extra,
  };
}

function setup(t, { telegramOk = () => true } = {}) {
  const sent = [];
  const realFetch = globalThis.fetch;
  const realNow = Date.now;
  let now = T0;
  Date.now = () => now;
  globalThis.fetch = async (url, init) => {
    if (String(url).startsWith("https://api.telegram.org/")) {
      const text = new URLSearchParams(init.body).get("text");
      if (!telegramOk()) return new Response("{}", { status: 500 });
      sent.push(text);
      return new Response('{"ok":true}', { status: 200 });
    }
    throw new Error("nieoczekiwany fetch " + url);
  };
  t.after(() => {
    globalThis.fetch = realFetch;
    Date.now = realNow;
  });
  return { sent, advance: (ms) => (now += ms) };
}

const ping = (env, path = "/ping/sekret-token", init) => worker.fetch(new Request("https://hb.example" + path, init), env);

test("zły albo brakujący token: 403, nieznana ścieżka: 404", async (t) => {
  setup(t);
  const env = makeEnv();
  assert.equal((await ping(env, "/ping/zly")).status, 403);
  assert.equal((await ping(env, "/ping")).status, 403);
  assert.equal((await ping(env, "/cos/sekret-token")).status, 404);
  assert.equal(env.store.size, 0);
});

test("token w nagłówku zamiast w ścieżce", async (t) => {
  setup(t);
  const env = makeEnv();
  const response = await ping(env, "/ping", { headers: { "X-Heartbeat-Token": "sekret-token" } });
  assert.equal(response.status, 200);
  assert.ok(env.store.get("state"));
});

test("ping zapisuje stan, /status go pokazuje, a metoda DELETE jest odrzucona", async (t) => {
  const { advance } = setup(t);
  const env = makeEnv();
  assert.equal((await ping(env)).status, 200);
  advance(3 * MIN);
  const view = await (await ping(env, "/status/sekret-token")).json();
  assert.deepEqual([view.ok, view.ageMin, view.down], [true, 3, false]);
  assert.equal((await ping(env, "/ping/sekret-token", { method: "DELETE" })).status, 405);
  assert.equal((await ping(env, "/ping/sekret-token", { method: "POST" })).status, 200);
});

test("cron: brak pingów → jeden alarm, potem powrót z komunikatem", async (t) => {
  const { sent, advance } = setup(t);
  const env = makeEnv();
  await ping(env);
  advance(10 * MIN);
  await worker.scheduled({}, env);
  assert.equal(sent.length, 0);
  advance(10 * MIN);
  await worker.scheduled({}, env);
  assert.equal(sent.length, 1);
  assert.match(sent[0], /nie odpowiada od 20 min/);
  advance(5 * MIN);
  await worker.scheduled({}, env);
  assert.equal(sent.length, 1);                        // bez powtórek co 5 minut
  advance(5 * MIN);
  await ping(env);
  assert.equal(sent.length, 2);
  assert.match(sent[1], /znów odpowiada/);
});

test("status=fail i /fail: natychmiastowy alarm z opisem", async (t) => {
  const { sent } = setup(t);
  const env = makeEnv();
  await ping(env, "/ping/sekret-token?status=fail&msg=Brak+katalogu+biblioteki");
  assert.equal(sent.length, 1);
  assert.match(sent[0], /zgłasza awarię: Brak katalogu biblioteki/);
  await ping(env, "/ping/sekret-token/fail");
  assert.equal(sent.length, 1);                        // ta sama awaria: bez powtórki
});

test("przypomnienie o awarii po REALERT_H przychodzi z crona", async (t) => {
  const { sent, advance } = setup(t);
  const env = makeEnv();
  await ping(env, "/ping/sekret-token?status=fail&msg=dysk");
  assert.equal(sent.length, 1);
  advance(5 * H + 55 * MIN);
  await ping(env, "/ping/sekret-token?status=fail&msg=dysk");     // pingi płyną, jeszcze za wcześnie na przypomnienie
  assert.equal(sent.length, 1);
  advance(5 * MIN);
  await worker.scheduled({}, env);                                // minęło REALERT_H od pierwszego alarmu
  assert.equal(sent.length, 2);
  assert.match(sent[1], /dalej zgłasza awarię: dysk/);
  advance(5 * MIN);
  await worker.scheduled({}, env);                                // i znów cisza przez kolejne 6 h
  assert.equal(sent.length, 2);
});

test("Telegram nie odpowiada: wiadomość czeka w kolejce i wychodzi przy następnym cronie", async (t) => {
  let ok = false;
  const { sent, advance } = setup(t, { telegramOk: () => ok });
  const env = makeEnv();
  await ping(env);
  advance(20 * MIN);
  await worker.scheduled({}, env);                     // alarm, ale Telegram leży
  assert.equal(sent.length, 0);
  assert.equal(JSON.parse(env.store.get("state")).pending.length, 1);
  ok = true;
  advance(5 * MIN);
  await worker.scheduled({}, env);
  assert.equal(sent.length, 1);
  assert.match(sent[0], /nie odpowiada/);
  assert.equal(JSON.parse(env.store.get("state")).pending, undefined);
});

test("bez sekretów Telegrama Worker nie wysypuje się", async (t) => {
  setup(t);
  const env = makeEnv({ TELEGRAM_BOT_TOKEN: undefined, TELEGRAM_CHAT_ID: undefined });
  assert.equal((await ping(env, "/ping/sekret-token?status=fail")).status, 200);
});

test("cron bez żadnego stanu nic nie robi", async (t) => {
  const { sent } = setup(t);
  const env = makeEnv();
  await worker.scheduled({}, env);
  assert.equal(sent.length, 0);
  assert.equal(env.store.size, 0);
});
