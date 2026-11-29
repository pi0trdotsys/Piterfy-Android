const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("./cover-core.js");

test("paleta: biały tekst ma kontrast ≥ 4,5 : 1 na ciemniejszym i ≥ 3 : 1 na jaśniejszym kolorze każdej pary", () => {
  assert.ok(core.PALETTE.length >= 12);
  core.PALETTE.forEach(([dark, light]) => {
    assert.match(dark, /^#[0-9a-f]{6}$/);
    assert.match(light, /^#[0-9a-f]{6}$/);
    assert.ok(core.contrast("#ffffff", dark) >= 4.5, dark + " ma za mały kontrast z bielą: " + core.contrast("#ffffff", dark).toFixed(2));
    assert.ok(core.contrast("#ffffff", light) >= 3, light + " ma za mały kontrast z bielą: " + core.contrast("#ffffff", light).toFixed(2));
  });
});

test("kontrast i luminancja: wartości wzorcowe WCAG", () => {
  assert.equal(core.contrast("#000000", "#ffffff").toFixed(1), "21.0");
  assert.equal(core.contrast("#ffffff", "#ffffff").toFixed(1), "1.0");
  assert.equal(core.luminance("nie-kolor"), 0);
});

test("ten sam tytuł zawsze daje ten sam kolor i obrazek; wielkość liter i spacje nie mają znaczenia dla koloru", () => {
  const a = core.paletteFor("Komputer Świat Podcast", "podcast");
  const b = core.paletteFor("  komputer świat podcast ", "podcast");
  assert.deepEqual(a, b);
  assert.equal(core.svg({ title: "Abbey Road" }), core.svg({ title: "Abbey Road" }));
  assert.notEqual(core.svg({ title: "Abbey Road" }), core.svg({ title: "Let It Be" }));
});

test("kolory rozkładają się po palecie (a nie tylko na kilku pierwszych polach)", () => {
  const seen = new Set();
  for (let i = 0; i < 300; i++) seen.add(core.paletteFor("Album numer " + i).from);
  assert.ok(seen.size >= 14, "użyte kolory: " + seen.size);
});

test("wzór zależy od rodzaju: muzyka i podcast nie używają tych samych wzorów", () => {
  const music = new Set(), podcast = new Set();
  for (let i = 0; i < 200; i++) { music.add(core.paletteFor("x" + i, "music").pattern); podcast.add(core.paletteFor("x" + i, "podcast").pattern); }
  assert.deepEqual([...music].sort(), ["arcs", "dots", "rings", "stripes"]);
  assert.deepEqual([...podcast].sort(), ["bars", "radio", "ripple", "wave"]);
  // nieznany rodzaj to muzyka
  assert.equal(core.paletteFor("abc", "coś").pattern, core.paletteFor("abc", "music").pattern);
});

test("monogram: pierwsze litery dwóch znaczących słów, jedna litera dla jednego słowa, bez przedimków", () => {
  assert.equal(core.monogram("Komputer Świat Podcast"), "KŚ");
  assert.equal(core.monogram("Radiohead"), "R");
  assert.equal(core.monogram("The Beatles"), "B");
  assert.equal(core.monogram("Łódź Kaliska"), "ŁK");
  assert.equal(core.monogram("  --  "), "");
  assert.equal(core.monogram(""), "");
  assert.equal(core.monogram(null), "");
  assert.equal(core.monogram("2Pac"), "2");
  assert.equal(core.monogram("The A"), "TA");          // same słowa pomijane: bierzemy wszystkie
  assert.equal(core.monogram("ąę ćś"), "ĄĆ");
  assert.equal(core.monogram("日本語の歌"), "日");
});

test("svg: poprawna struktura, ikona rodzaju, monogram w napisie, a tytuł jest bezpieczny (znaczniki zamienione na encje)", () => {
  const music = core.svg({ title: "Abbey Road", kind: "music" });
  assert.match(music, /^<svg xmlns="http:\/\/www\.w3\.org\/2000\/svg" viewBox="0 0 200 200"/);
  assert.match(music, /<\/svg>$/);
  assert.match(music, /linearGradient/);
  assert.match(music, />AR<\/text>/);
  assert.ok(music.includes("M12 3v10.55A4 4 0 1 0 14 17V7h4V3h-6z"), "ikona nuty");
  const podcast = core.svg({ title: "Futura Podcast", kind: "podcast" });
  assert.ok(podcast.includes("M12 14a3 3 0 0 0 3-3V5"), "ikona mikrofonu");
  const evil = core.svg({ title: '<script>alert(1)</script> & "x"' });
  assert.doesNotMatch(evil, /<script/i);
  assert.doesNotMatch(evil, /<\/script/i);
  // nawiasy ostre mogą być tylko w znacznikach SVG
  const tags = evil.match(/<\/?([a-zA-Z]+)/g).map((t) => t.replace(/[</]/g, ""));
  tags.forEach((t) => assert.ok(["svg", "defs", "linearGradient", "stop", "radialGradient", "rect", "circle", "g", "path", "text"].includes(t), "obcy znacznik: " + t));
});

test("artysta (okrągła karta) nie ma ikony w rogu, tylko monogram; podcast i muzyka mają", () => {
  assert.doesNotMatch(core.svg({ title: "Metallica", kind: "artist" }), /M12 12a4 4 0 1 0 0-8/);
  assert.match(core.svg({ title: "Metallica", kind: "artist" }), />M<\/text>/);
  assert.match(core.svg({ title: "Metallica", kind: "music" }), /M12 3v10\.55/);
});

test("bez tytułu: sama duża ikona rodzaju w środku, bez tekstu", () => {
  const out = core.svg({ kind: "podcast" });
  assert.doesNotMatch(out, /<text/);
  assert.match(out, /scale\(3\.5\)/);
  assert.match(core.svg({ kind: "artist" }), /M12 12a4 4 0 1 0 0-8/);
});

test("ziarno (seed) decyduje o kolorze, a tytuł o napisie: ten sam album w różnych miejscach wygląda tak samo", () => {
  const a = core.paletteFor("Abbey Road");
  const withSeed = core.svg({ seed: "Abbey Road", title: "Come Together" });
  const plain = core.svg({ title: "Abbey Road" });
  assert.ok(withSeed.includes(a.from) && plain.includes(a.from));
  assert.match(withSeed, />CT<\/text>/);
});

test("tryb flat (Lite): jeden kolor i sam monogram, bez gradientu, wzoru i ikony", () => {
  const out = core.svg({ title: "Abbey Road", flat: true });
  assert.doesNotMatch(out, /Gradient/);
  assert.doesNotMatch(out, /circle|stripes/);
  assert.doesNotMatch(out, /M12 3v10\.55/);
  assert.match(out, /<rect width="200" height="200" fill="#[0-9a-f]{6}"\/>/);
  assert.match(out, />AR<\/text>/);
  assert.ok(out.length < core.svg({ title: "Abbey Road" }).length / 2);
});

test("compact (miniatura w wierszu): gradient i monogram bez wzoru i ikony", () => {
  const out = core.svg({ title: "Abbey Road", compact: true });
  assert.match(out, /linearGradient/);
  assert.match(out, />AR<\/text>/);
  assert.doesNotMatch(out, /<circle|M12 3v10\.55/);
  assert.notEqual(core.dataUri({ title: "Abbey Road", compact: true }), core.dataUri({ title: "Abbey Road" }));
});

test("dataUri: poprawny adres do CSS (bez surowych # i cudzysłowów), odwracalny i z podręcznym zbiorem", () => {
  const uri = core.dataUri({ title: "Abbey Road", kind: "music" });
  assert.match(uri, /^data:image\/svg\+xml,%3Csvg/);
  assert.equal(/["<> #]/.test(uri), false, "adres zawiera znak, który psuje url(\"…\")");
  assert.equal(decodeURIComponent(uri.slice("data:image/svg+xml,".length)), core.svg({ title: "Abbey Road", kind: "music" }));
  assert.equal(core.dataUri({ title: "Abbey Road", kind: "music" }), uri);
  assert.notEqual(core.dataUri({ title: "Abbey Road", kind: "podcast" }), uri);
  assert.notEqual(core.dataUri({ title: "Abbey Road", flat: true }), uri);
  // zbiór nie rośnie bez końca
  for (let i = 0; i < 400; i++) core.dataUri({ title: "T" + i });
  assert.ok(core.dataUri({ title: "T399" }).length > 100);
});

test("rozmiar okładki: najmniejszy wystarczający z przyjętych, z gęstością pikseli i limitem", () => {
  assert.equal(core.snapSize(40, 2), 80);
  assert.equal(core.snapSize(40, 1), 64);
  assert.equal(core.snapSize(190, 1), 240);
  assert.equal(core.snapSize(190, 2), 480);
  assert.equal(core.snapSize(190, 3), 640);
  assert.equal(core.snapSize(190, 5), 640, "gęstość ponad 3 nie ma sensu");
  assert.equal(core.snapSize(190, 2, { max: 160 }), 160, "Lite: do 160");
  assert.equal(core.snapSize(1000, 2), 640);
  assert.equal(core.snapSize(0, 0), 160, "brak danych: rozsądna wartość");
  assert.equal(core.snapSize(56, 2, { max: 160 }), 120);
});
