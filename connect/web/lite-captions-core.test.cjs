const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("./lite-captions-core.js");

const rows = (times) => times.map((at, i) => ({ t: "linia " + i, tr: "", at, who: "" }));

test("clampSize: domyślny, zakres i śmieci", () => {
  assert.equal(core.clampSize(undefined), 2);
  assert.equal(core.clampSize(""), 2);
  assert.equal(core.clampSize("abc"), 2);
  assert.equal(core.clampSize(-3), 0);
  assert.equal(core.clampSize(99), 4);
  assert.equal(core.clampSize("3"), 3);
  assert.equal(core.sizePx(0), 20);
  assert.equal(core.sizePx(4), 36);
});

test("windowRange: 17 wierszy wokół bieżącego, przesuwa się przy brzegach", () => {
  assert.deepEqual(core.windowRange(100, 50), { from: 42, to: 59 });
  assert.deepEqual(core.windowRange(100, 0), { from: 0, to: 17 });
  assert.deepEqual(core.windowRange(100, 99), { from: 83, to: 100 });
  assert.deepEqual(core.windowRange(5, 2), { from: 0, to: 5 });
  assert.deepEqual(core.windowRange(0, 0), { from: 0, to: 0 });
  assert.deepEqual(core.windowRange(100, -5), { from: 0, to: 17 });
  assert.deepEqual(core.windowRange(100, 5000), { from: 83, to: 100 });
  const w = core.windowRange(6000, 3000);
  assert.equal(w.to - w.from, 17);
});

test("activeIndex: ostatnia linia ≤ pozycji, −1 przed pierwszą i bez czasów", () => {
  const r = rows([1, 5, 9, 14]);
  assert.equal(core.activeIndex(r, 0), -1);
  assert.equal(core.activeIndex(r, 0.9), 0);   // z wyprzedzeniem 0,15 s
  assert.equal(core.activeIndex(r, 5), 1);
  assert.equal(core.activeIndex(r, 13.9), 3);
  assert.equal(core.activeIndex(r, 999), 3);
  assert.equal(core.activeIndex(rows([null, null]), 3), -1);
  assert.equal(core.activeIndex([], 3), -1);
  assert.equal(core.activeIndex(r, NaN), -1);
  assert.equal(core.activeIndex(r, 4.9, 0), 0);
});

test("followAllowed: wraca po ręcznym przewinięciu dopiero po czasie", () => {
  assert.equal(core.followAllowed(true, 0, 1000), true);
  assert.equal(core.followAllowed(false, 1000, 3000), false);
  assert.equal(core.followAllowed(false, 1000, 7000), true);
  assert.equal(core.followAllowed(false, 0, 7000), true);
  assert.equal(core.followAllowed(false, 1000, 1500, 400), true);
  assert.equal(core.followAllowed(false, NaN, 1500), false);
});

test("scrollTarget i nearTarget", () => {
  assert.equal(core.scrollTarget(500, 1000, 60), Math.round(1000 + 30 - 500 * 0.36));
  assert.equal(core.scrollTarget(500, 10, 60), 0);
  assert.equal(core.nearTarget(100, 103), true);
  assert.equal(core.nearTarget(100, 110), false);
});

test("offsetOf / indexAtOffset / spacers: zmierzone wysokości wygrywają ze średnią", () => {
  const heights = [];
  heights[0] = 100; heights[2] = 40;                      // wiersz 1 nieznany → średnia
  assert.equal(core.rowHeight(heights, 50, 0), 100);
  assert.equal(core.rowHeight(heights, 50, 1), 50);
  assert.equal(core.rowHeight(heights, 0, 5), 60);          // bez średniej: 60
  assert.equal(core.offsetOf(heights, 50, 0), 0);
  assert.equal(core.offsetOf(heights, 50, 3), 190);
  assert.equal(core.indexAtOffset(heights, 50, 0, 10), 0);
  assert.equal(core.indexAtOffset(heights, 50, 99, 10), 0);
  assert.equal(core.indexAtOffset(heights, 50, 100, 10), 1);
  assert.equal(core.indexAtOffset(heights, 50, 160, 10), 2);
  assert.equal(core.indexAtOffset(heights, 50, 99999, 10), 9);
  assert.equal(core.indexAtOffset(heights, 50, -5, 10), 0);
  assert.equal(core.indexAtOffset([], 50, 10, 0), 0);
  assert.deepEqual(core.spacers([], 60, 100, 10, 27), { top: 600, bottom: 4380 });
  assert.deepEqual(core.spacers([], 60, 5, 0, 5), { top: 0, bottom: 0 });
  assert.deepEqual(core.spacers(heights, 50, 4, 1, 3), { top: 100, bottom: 50 });
});

test("nextAverage", () => {
  assert.equal(core.nextAverage(0, 80), 80);
  assert.equal(core.nextAverage(60, 0), 60);
  assert.equal(core.nextAverage(60, 100), 70);
  assert.equal(core.nextAverage(0, 0), 60);
});

test("lyricRows: czasy w sekundach z poprawką, tłumaczenie równoległe, puste linie jako ♪", () => {
  const result = { synced: true, offset: 500, lines: [{ start: 1500, value: " Hello   world " }, { start: 4000, value: "" }, { start: 100, value: "x" }] };
  const out = core.lyricRows(result, ["Witaj świecie", "", "x"]);
  assert.equal(out.length, 3);
  assert.equal(out[0].t, "Hello world");
  assert.equal(out[0].at, 1);
  assert.equal(out[0].tr, "Witaj świecie");
  assert.equal(out[1].t, "♪");
  assert.equal(out[1].at, 3.5);
  assert.equal(out[2].at, 0);            // nie schodzi poniżej 0
  assert.equal(out[2].tr, "");           // identyczne z oryginałem → bez tłumaczenia
  const plain = core.lyricRows({ synced: false, lines: [{ start: 0, value: "a" }] }, null);
  assert.equal(plain[0].at, null);
  assert.deepEqual(core.lyricRows(null), []);
  assert.equal(core.hasTiming(out), true);
  assert.equal(core.hasTiming(plain), false);
});

test("lyricRows: limit wierszy", () => {
  const lines = Array.from({ length: core.MAX_ROWS + 50 }, (_, i) => ({ start: i * 1000, value: "l" + i }));
  assert.equal(core.lyricRows({ synced: true, lines }, null).length, core.MAX_ROWS);
});

test("transcriptRows: czasy, mówcy, tłumaczenie po indeksie segmentu, brak czasów", () => {
  const data = { timed: true, segments: [{ s: 0, t: "Cześć", who: "Ola", i: 0 }, { s: 12.5, t: "Hello", i: 1 }] };
  const out = core.transcriptRows(data, { 1: "Cześć" });
  assert.equal(out[0].who, "Ola");
  assert.equal(out[0].tr, "");
  assert.equal(out[1].tr, "Cześć");
  assert.equal(out[1].at, 12.5);
  const flat = core.transcriptRows({ timed: false, segments: [{ s: 3, t: "x", i: 0 }] }, null);
  assert.equal(flat[0].at, null);
  assert.deepEqual(core.transcriptRows({}, null), []);
});

test("withTranslation dopisuje tłumaczenie bez mutowania", () => {
  const r = rows([1, 2]);
  const out = core.withTranslation(r, ["a", "b"]);
  assert.equal(out[1].tr, "b");
  assert.equal(r[1].tr, "");
  assert.equal(core.withTranslation(out, null)[0].tr, "a");
});

test("lyricsTranslateBody i normalizeLyricsTranslation", () => {
  const body = core.lyricsTranslateBody(42, [{ t: "a" }, { t: "♪" }]);
  assert.deepEqual(body, { song: "42", target: "pl", lines: ["a", ""] });
  assert.deepEqual(core.normalizeLyricsTranslation({ skipped: true }, 2), { skipped: true, lines: null });
  assert.deepEqual(core.normalizeLyricsTranslation({ lines: ["x", null] }, 2), { skipped: false, lines: ["x", ""] });
  assert.equal(core.normalizeLyricsTranslation({ lines: ["x"] }, 2), null);
  assert.equal(core.normalizeLyricsTranslation(null, 2), null);
});

test("teksty stanów są po polsku", () => {
  assert.match(core.statusText("podcast", "none"), /transkrypcji/);
  assert.match(core.statusText("song", "none"), /tekstu/);
  assert.equal(core.statusText("song", "ready"), "");
  assert.match(core.translationText("pending"), /liczy/);
  assert.match(core.translationText("off"), /skonfigurowane/);
  assert.equal(core.translationText("ok"), "");
});
