const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("./song-import-core.js");

test("nazwa playlisty z nazwy pliku", () => {
  assert.equal(core.nameFromFile("Liked_Songs (1).csv"), "Liked Songs");
  assert.equal(core.nameFromFile("C:\\x\\Lato 2026.CSV"), "Lato 2026");
  assert.equal(core.nameFromFile("YourLibrary.json"), "");
  assert.equal(core.nameFromFile("Playlist1.json"), "");
});

test("linki do sklepów: pierwszy wykonawca, znaki zakodowane, zawsze https", () => {
  for (const s of core.shops({ title: 'A & B "x"', artist: "Zespół;Gość" })) {
    const url = new URL(s.url);
    assert.equal(url.protocol, "https:");
    assert.match(decodeURIComponent(url.href), /Zespół A & B "x"/);
    assert.ok(!/["<]/.test(s.url));
  }
});

test("braki jako CSV: cudzysłowy i formuły arkusza są bezpieczne", () => {
  assert.equal(core.missingCsv([{ artist: "=1+1", title: 'A "b"', album: "" }]), '\ufeff"Artist","Title","Album"\r\n"\'=1+1","A ""b""",""\r\n');
});

test("100% tylko przy komplecie", () => {
  assert.equal(core.percent({ have: 999, total: 1000 }), 99);
  assert.equal(core.percent({ have: 10, total: 10 }), 100);
  assert.equal(core.percent({ have: 0, total: 0 }), 0);
});
