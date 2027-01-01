/* Wzorce doboru ujęć Canvasu dla portu Kotlin: node tools/canvas_clips_vectors.cjs → app/src/test/resources/piterfy_canvas_clips_vectors.json
 * Wersy są ułożone na potrzeby testu (nie pochodzą z piosenek). Słownik jest mały i osobny, żeby dodanie klipu nie zmieniało wzorców. */
const fs = require("node:fs"), path = require("node:path");
const core = require("../connect/web/canvas-clips-core.js");

const data = {
  calm: { clips: ["mgla", "zachod"] },
  langs: {
    ja: { chars: ["ぁ", "ヿ"], anywhere: true },
    es: { detect: ["que", "con", "en", "por"], skip: ["car"] },
    fr: { detect: ["que", "je", "dans"] },
  },
  themes: {
    noc: { stems: ["noc", "night"], words: ["moon"], more: { es: { stems: ["luna"] }, ja: { stems: ["夜"] }, fr: { words: ["ombre"] } }, clips: ["neon", "miasto", "bokeh"] },
    deszcz: { stems: ["deszcz", "łzy"], words: ["rain"], more: { es: { stems: ["lluvi"] }, ja: { stems: ["雨"] } }, clips: ["okno", "parasol"] },
    droga: { stems: ["drog", "jadę"], words: ["car"], not: ["drogocen"], notWords: ["drogi"], clips: ["auto"] },
    taniec: { stems: ["tańc", "danc"], more: { es: { words: ["baile"] } }, clips: ["taniec", "plaza", "neon"] },
  },
  clips: Object.fromEntries(["mgla", "zachod", "neon", "miasto", "bokeh", "okno", "parasol", "auto", "taniec", "plaza"].map((c) => [c, { n: c, f: c }])),
};
const long = Array.from({ length: 24 }, (_, i) => ({ start: 5000 + i * 7300, value: ["Nocą jadę", "w DESZCZU", "don't dance", "drogi przyjacielu", "", "moonlight, moon"][i % 6] }));
const cases = [
  { name: "zwykły", seed: "abc", duration: 200000, lines: long },
  { name: "inny utwór", seed: "zażółć", duration: 200000, lines: long },
  { name: "ręczne wybory", seed: "abc", duration: 200000, lines: long, picks: { "noc#0": "auto", "deszcz#1": "nieznany", "spokoj#0": "bokeh" } },
  { name: "jedna pętla", seed: "abc", duration: 200000, lines: long, single: true },
  { name: "bez tekstu", seed: "7", duration: 61234, lines: [] },
  { name: "bez czasów", seed: "7", duration: 61234, lines: [{ value: "Tańczę w deszczu" }, { value: "łzy" }] },
  { name: "bez długości", seed: "q", duration: 0, lines: [{ start: 0, value: "noc" }, { start: 9000, value: "drogocenny car" }, { start: 30000, value: "rain" }] },
  { name: "przerwa i koniec", seed: "q", duration: 60000, lines: [{ start: 4350, value: "noc" }, { start: 12000, value: "♪" }, { start: 30000, value: "rain" }, { start: 57000, value: "noc" }, { start: 70000, value: "car" }] },
  { name: "hiszpański", seed: "es", duration: 90000, lines: [{ start: 9000, value: "Lluvia en la ciudad" }, { start: 20000, value: "car con noc" }, { start: 40000, value: "baile que bailen" }] },
  { name: "japoński", seed: "ja", duration: 90000, lines: [{ start: 9000, value: "あの雨のなか" }, { start: 30000, value: "きっと夜は baile" }] },
  { name: "francuski z apostrofem", seed: "fr", duration: 90000, lines: [{ start: 9000, value: "je suis dans l'ombre" }, { start: 30000, value: "lluvia dans la rue" }] },
  { name: "obce słowo w polskim tekście", seed: "pl", duration: 90000, lines: [{ start: 9000, value: "luna i lluvia to dla mnie tylko jakieś dziwne obce słowa" }, { start: 30000, value: "ale noc zna je wszystkie" }] },
];
function vectors() {
  const engine = core.create(data);
  return { data, cases: cases.map((c) => ({ ...c, shots: engine.plan(c.lines, c.duration, { seed: c.seed, single: c.single, picks: c.picks }) })) };
}
module.exports = { vectors };
if (require.main === module) {
  const file = path.join(__dirname, "../app/src/test/resources/piterfy_canvas_clips_vectors.json");
  fs.writeFileSync(file, JSON.stringify(vectors(), null, 1) + "\n");
  console.log(file);
}
