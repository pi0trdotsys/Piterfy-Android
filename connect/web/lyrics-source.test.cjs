const test = require("node:test"), assert = require("node:assert/strict"), fs = require("node:fs"), path = require("node:path"), vm = require("node:vm");
const read = (f) => fs.readFileSync(path.join(__dirname, f), "utf8");

function setup(routes, store = {}) {
  const calls = [], data = new Map(Object.entries({ username: "ala", token: "tajny", ...store }));
  const localStorage = new Proxy({ getItem: (k) => (data.has(k) ? data.get(k) : null), setItem: (k, v) => data.set(k, String(v)), removeItem: (k) => data.delete(k) },
    { ownKeys: () => [...data.keys()], getOwnPropertyDescriptor: () => ({ enumerable: true, configurable: true }) });
  const fetch = async (url, options) => { calls.push({ url, options }); const r = Object.entries(routes).find(([k]) => url.startsWith(k)); const body = r && r[1]; return body === undefined ? { ok: false, status: 404 } : { ok: true, status: 200, text: async () => JSON.stringify(body) }; };
  const context = vm.createContext({ localStorage, fetch, URLSearchParams, Date, Number, JSON, console }); context.window = context; context.globalThis = context;
  vm.runInContext(read("lyrics-core.js"), context); vm.runInContext(read("lyrics-source.js"), context);
  return { api: context.PiterfyLyricsSource, calls, data };
}
const RECORD = { title: "Tytuł", artist: "Zespół", album: "Płyta", duration: 100, genre: "Rock", path: "a/b.mp3" };
const LRC = "https://lrclib.net/api/get?", SYNCED = { duration: 101, syncedLyrics: "[00:01.00]raz\n[00:02.00]dwa" };

test("biblioteka ma pierwszeństwo i nie pyta LRCLIB", async () => {
  const env = setup({ "/api/song/1": { ...RECORD, lyrics: JSON.stringify([{ lang: "pl", synced: true, line: [{ start: 0, value: "z pliku" }] }]) }, [LRC]: SYNCED });
  const found = await env.api.load({ id: "1" });
  assert.equal(found.result.lines[0].value, "z pliku"); assert.equal(found.result.status, "Tekst z Twojej biblioteki"); assert.equal(env.calls.length, 1);
});
test("LRCLIB dostaje tylko tytuł, wykonawcę, album i długość, bez tokenu i ciasteczek; drugi raz czytamy z pamięci", async () => {
  const env = setup({ "/api/song/1": RECORD, [LRC]: SYNCED }); let seen;
  const found = await env.api.load({ id: "1" }, { onRecord: (r) => { seen = r.title; } });
  assert.equal(found.result.synced, true); assert.equal(seen, "Tytuł");
  const call = env.calls[1]; assert.deepEqual([...new URL(call.url).searchParams.keys()], ["track_name", "artist_name", "album_name", "duration"]);
  assert.equal(call.options.credentials, "omit"); assert.equal(Object.keys(call.options.headers).length, 0);
  await env.api.load({ id: "1" }); assert.equal(env.calls.length, 2);
  await env.api.load({ id: "1" }, { refresh: true }); assert.equal(env.calls.length, 4);
});
test("powody braku tekstu: podcast, zła długość, instrumentalny, brak wpisu", async () => {
  const get = async (record, lrclib) => { const env = setup({ "/api/song/1": { ...RECORD, ...record }, [LRC]: lrclib }); return [await env.api.load({ id: "1" }), env]; };
  let [f, env] = await get({ genre: "Podcast" }); assert.equal(f.podcast, true); assert.equal(env.calls.length, 1);
  [f] = await get({}, { ...SYNCED, duration: 140 }); assert.equal(f.result, null); assert.equal(f.retry, true);
  [f] = await get({}, { duration: 100, instrumental: true }); assert.match(f.status, /instrumentalny/); assert.equal(f.retry, false);
  [f] = await get({}, undefined); assert.equal(f.retry, true);
  [f] = await get({}, { duration: 100, plainLyrics: "raz\ndwa" }); assert.equal(f.result.synced, false); assert.equal(f.result.lines.length, 2);
});
test("zmiana konta w trakcie i błąd serwera nie zostawiają wyniku", async () => {
  const env = setup({ "/api/song/1": RECORD, [LRC]: SYNCED });
  await assert.rejects(env.api.load({ id: "1" }, { onRecord: () => env.data.set("username", "ola") }), { name: "AbortError" });
  assert.ok(![...env.data.keys()].some((k) => k.startsWith("pf-lyrics:")));
  await assert.rejects(setup({}).api.load({ id: "1" }), /Nie udało się/);
});
test("poprawka synchronizacji jest osobna dla konta i utworu", () => {
  const env = setup({}, { "pf-lyrics:ala:1:offset": "-500" }); assert.equal(env.api.correction("1"), -500); assert.equal(env.api.correction("2"), 0);
});
test("loader ładuje źródło tekstu przed oknem tekstu, a dobór klipów przed Canvasem", () => {
  const source = read("piterfy.js");
  assert.match(source, /\['lyrics-source\.js', 'lyrics\.js'\]/); assert.match(source, /\['canvas-clips-core\.js', 'canvas\.js'\]/);
});
