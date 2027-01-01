const test = require("node:test"), assert = require("node:assert/strict"), fs = require("node:fs"), path = require("node:path");
const core = require("./canvas-clips-core.js"), canvas = require("./canvas-core.js");
const data = JSON.parse(fs.readFileSync(path.join(__dirname, "canvas-clips.json"), "utf8"));
const D = core.create(data);
const t = (s) => D.themesOf(s).map((x) => x.theme);
const L = (...rows) => rows.map(([at, value]) => ({ start: at * 1000, value }));

test("słownik: każdy klip ma nazwę i plik, każdy motyw istniejące klipy, a żaden klip nie leży odłogiem", () => {
  const used = new Set([data.calm, ...Object.values(data.themes)].flatMap((x) => x.clips));
  assert.deepEqual([...used].sort(), Object.keys(data.clips).sort());
  for (const [id, c] of Object.entries(data.clips)) { assert.ok(c.n && c.en, id); assert.match(c.f, new RegExp("^" + id + "\\.[0-9a-f]{8}$")); }
  for (const [id, x] of Object.entries(data.themes)) { assert.ok(x.name && x.en, id); assert.equal(new Set(x.clips).size, x.clips.length, id); for (const s of [...x.stems, ...(x.words || [])]) assert.equal(s, s.toLowerCase()); }
});
test("słownik zgadza się z listą źródeł do budowy klipów", () => {
  const rows = fs.readFileSync(path.join(__dirname, "../canvas/clips.txt"), "utf8").split("\n").filter((l) => l && l[0] !== "#").map((l) => l.split(" "));
  assert.deepEqual(rows.map((r) => r[0]).sort(), Object.keys(data.clips).sort());
  rows.forEach((r) => assert.equal(r.length, 6, r[0]));
});
test("motywy z odmianą, po polsku i angielsku", () => {
  for (const [w, x] of [["w kałużach", ["deszcz"]], ["SŁOŃCEM", ["slonce"]], ["driving in the rain", ["droga", "deszcz"]], ["serce", ["milosc"]], ["ognisko", ["ogien"]], ["róża", ["kwiat"]], ["zimno", ["zima"]],
    ["pociągiem", ["kolej"]], ["lasem", ["las"]], ["midnight", ["noc"]], ["gitarze", ["muzyka"]], ["umieram", ["strach"]], ["oczach", ["twarz"]], ["window", ["okno"]]]) assert.deepEqual(t(w), x, w);
});
test("dodatkowe języki: rozpoznanie i motywy", () => {
  const known = new Set(Object.keys(data.langs));
  for (const [id, x] of Object.entries(data.themes)) for (const [l, d] of Object.entries(x.more || {})) { assert.ok(known.has(l), id + l); for (const s of [...(d.stems || []), ...(d.words || [])]) { assert.ok(s); assert.equal(s, s.toLowerCase()); } }
  for (const [text, lang, theme] of [["Hoy que llueve en la calle", "es", "deszcz"], ["Je vois la pluie dans la rue", "fr", "deszcz"], ["Ich höre den Regen und dich", "de", "deszcz"], ["Você não vê a chuva", "pt", "deszcz"],
    ["Non sento più la pioggia", "it", "deszcz"], ["Я слышу дождь", "ru", "deszcz"], ["ふたりの雨のなか", "ja", "deszcz"], ["창밖에 빗소리", "ko", "okno"], ["Je pense à l'amour", "fr", "milosc"]]) {
    const lines = [{ start: 0, value: text }];
    assert.equal(D.langOf(lines), lang, text); assert.ok(D.themesOf(text, lang).some((x) => x.theme === theme), text); assert.equal(D.dominant(lines) === "spokoj", false, text);
  }
  for (const text of ["Nie wiem, co się dzieje w tym lesie", "I don't know where you are", "", "♪"]) assert.equal(D.langOf([{ start: 0, value: text }]), "", text);
  assert.deepEqual(D.themesOf("las noches", "es").map((x) => x.theme), ["noc"]);
  assert.deepEqual(D.themesOf("die Welt", "de"), []);
});
test("fałszywi znajomi nie dają obrazu", () => {
  for (const w of ["wrong", "marzec", "sens", "impressed", "oczywiście", "zabawki", "tłumaczę", "partyzant", "żarcie", "drogie", "słony", "niebezpieczny", "blokada", "drogi", "I care", "season", "samo", "mistake", "Sunday", "różnica", "świeci", "wolno", "laser", "last", "lata", "single", "training", "started", "diet", "żarty", "szybko", "wodzu", "metropolia", "nice", "carry", "", null]) assert.deepEqual(t(w), [], String(w));
});
test("plan: ciągły, trzyma najkrótszy czas, powtarzalny", () => {
  const rows = L([10, "deszcz"], [12, "słońce"], [20, "słońce"], [30, "okno"], [50, ""], [70, "droga"]);
  const a = D.plan(rows, 100000, { seed: "x" });
  assert.deepEqual(a, D.plan(rows, 100000, { seed: "x" }));
  assert.equal(a[0].start, 0); assert.equal(a[a.length - 1].end, 100000);
  a.forEach((s, i) => { if (i) { assert.equal(s.start, a[i - 1].end); assert.notEqual(s.clip, a[i - 1].clip); assert.ok(s.start - a[i - 1].start >= core.INTRO_HOLD_MS); } });
  assert.deepEqual(a.map((s) => s.theme), ["spokoj", "deszcz", "slonce", "okno", "spokoj", "droga"]);
  assert.equal(a[1].start, 10000 - core.LEAD_MS);
});
test("brak tekstu, tekst bez czasów i jedna pętla dają jedno ujęcie", () => {
  for (const lines of [[], null]) { const p = D.plan(lines, 30000, {}); assert.equal(p.length, 1); assert.equal(p[0].theme, "spokoj"); }
  const plain = D.plan([{ value: "tańcz" }, { value: "tańczę" }, { value: "noc" }], 30000); assert.equal(plain.length, 1); assert.equal(plain[0].theme, "taniec");
  const one = D.plan(L([1, "deszcz"], [9, "deszcz"], [20, "noc"]), 40000, { single: true }); assert.equal(one.length, 1); assert.equal(one[0].theme, "deszcz");
  assert.equal(D.plan(L([1, "deszcz"]), 0).at(-1).end, 16000);
});
test("ręczny wybór dotyczy tylko tego momentu; nieznany klip jest pomijany", () => {
  const rows = L([10, "deszcz"], [30, "taniec"], [50, "deszcz"]), a = D.plan(rows, 80000), b = D.plan(rows, 80000, { picks: { "deszcz#0": "konie", "taniec#0": "constructor" } });
  assert.equal(b[1].clip, "konie"); assert.deepEqual(a.map((s) => s.id), ["spokoj#0", "deszcz#0", "taniec#0", "deszcz#1"]); assert.equal(b[2].clip, a[2].clip);
  const same = D.plan(rows, 80000, { picks: { "deszcz#0": "konie", "taniec#0": "konie" } }); assert.deepEqual(same.map((s) => s.id), a.map((s) => s.id));
});
test("różne utwory dostają różne ujęcia, a motyw nie powtarza ich od razu", () => {
  const rows = L(...Array.from({ length: 10 }, (_, i) => [10 + i * 20, i % 2 ? "zima" : "noc"])), first = new Set();
  for (const seed of ["a", "b", "c", "d", "e"]) { const p = D.plan(rows, 230000, { seed }); first.add(p[1].clip); const n = p.filter((s) => s.theme === "noc").map((s) => s.clip); assert.equal(new Set(n).size, n.length); }
  assert.ok(first.size > 2);
});
test("zmiana ujęcia krąży po motywie i wychodzi z klipu spoza motywu", () => {
  const list = D.clipsOf("noc"); let c = list[0];
  for (let i = 0; i < list.length; i++) c = D.nextClip({ theme: "noc", clip: c });
  assert.equal(c, list[0]); assert.equal(D.nextClip({ theme: "noc", clip: "konie" }), list[0]);
});
test("linijka tekstu: bieżący wers, cisza w przerwach i bez czasów", () => {
  const lines = L([5, " Pada deszcz "], [8, "nad miastem"], [30, "♪"], [40, "koniec"]);
  const at = (s) => { const c = core.caption(lines, s * 1000); return [c.text, c.until]; };
  assert.deepEqual([0, 5, 8, 18, 31, 40, 50].map(at), [["", 5000], ["Pada deszcz", 8000], ["nad miastem", 18000], ["", 30000], ["", 40000], ["koniec", 50000], ["", null]]);
  assert.deepEqual(core.caption([{ value: "bez czasów" }], 1000), { text: "", until: null }); assert.deepEqual(core.caption(null, 0), { text: "", until: null });
});
test("zapis wyborów: osobno na utwór, czyszczenie, limit, bez zmiany oryginału", () => {
  let s = core.withPick({}, "1", "noc#0", "konie"); const before = JSON.stringify(s);
  const two = core.withPick(s, "1", "noc#1", "ptak"); assert.equal(JSON.stringify(s), before); assert.deepEqual(two, { 1: { "noc#0": "konie", "noc#1": "ptak" } });
  assert.deepEqual(core.withPick(two, "1", "", null), {});
  for (let i = 0; i < 320; i++) s = core.withPick(s, "s" + i, "noc#0", "ptak");
  assert.equal(Object.keys(s).length, 300); assert.ok(s.s319); assert.ok(!s.s0);
});
test("ustawienie tła, oszczędne łącze i wspólny skrót z canvas-core", () => {
  assert.equal(core.background(null, null), "anim"); assert.equal(core.background(null, "0"), "off"); assert.equal(core.background("film", "0"), "film"); assert.equal(core.background("x", "1"), "anim");
  assert.equal(core.metered(undefined), false); assert.equal(core.metered({ type: "cellular" }), true); assert.equal(core.metered({ saveData: true }), true); assert.equal(core.metered({ type: "wifi" }), false);
  if (canvas.hash32) for (const x of ["", "abc", "żółć"]) assert.equal(core.hash32(x), canvas.hash32(x));
});
test("wzorce dla aplikacji są aktualne", () => {
  const file = path.join(__dirname, "../../app/src/test/resources/piterfy_canvas_clips_vectors.json");
  assert.deepEqual(JSON.parse(fs.readFileSync(file, "utf8")), JSON.parse(JSON.stringify(require("../../tools/canvas_clips_vectors.cjs").vectors())));
});
