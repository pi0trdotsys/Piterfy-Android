const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("./audit-core.js");

const NOW = Date.parse("2026-11-29T12:00:00Z");
const DAY = 86400000;

const track = (id, over = {}) => Object.assign({ id, path: "/music/A/" + id + ".mp3", format: "mp3", bitrate: 128, size: 4e6, plays: 0, starred: false, rating: 0 }, over);

const RAW = {
  v: 1, generated: "2026-11-29T10:00:00Z", summary: { duplicates: 2, no_cover: 1, tag_issues: 2, fixable: 4 },
  duplicates: [
    { id: "d1", keep: "b", tracks: [track("a", { size: 4e6 }), track("b", { format: "flac", bitrate: 900, size: 30e6 })] },
    { id: "d2", keep: "x", tracks: [track("x", { size: 9e6 }), track("y", { size: 9e6 }), track("z", { size: 9e6 })] },
  ],
  no_cover: [{ id: "c1", album: "Żółć", artist: "Zespół", albumId: "al1", tracks: 9, suggest: "fetchart" }],
  tag_issues: [
    { id: "t1", type: "artist_variant", detail: "Taco Hemingway / taco hemingway", items: ["1", "2"], suggest: { field: "artist", from: "taco hemingway", to: "Taco Hemingway" } },
    { id: "t2", type: "unknown_tag", detail: "Pusty album", items: ["3"], suggest: null },
  ],
};

test("formatSize i formatBitrate", () => {
  assert.equal(core.formatSize(0), "0 B");
  assert.equal(core.formatSize(1536), "1,50 KB");
  assert.equal(core.formatSize(30e6), "28,6 MB");
  assert.equal(core.formatSize(5 * 1024 ** 3), "5,00 GB");
  assert.equal(core.formatSize(null), "—");
  assert.equal(core.formatSize(-4), "—");
  assert.equal(core.formatBitrate(320, "mp3"), "320 kb/s");
  assert.equal(core.formatBitrate(900, "FLAC"), "bezstratny");
  assert.equal(core.formatBitrate(null, "mp3"), "—");
});

test("formatAgo po polsku, także dla złych dat", () => {
  assert.equal(core.formatAgo("2026-11-29T11:59:00Z", NOW), "przed chwilą");
  assert.equal(core.formatAgo("2026-11-29T11:30:00Z", NOW), "30 minut temu");
  assert.equal(core.formatAgo("2026-11-29T11:00:00Z", NOW), "1 godzinę temu");
  assert.equal(core.formatAgo("2026-11-29T08:00:00Z", NOW), "4 godziny temu");
  assert.equal(core.formatAgo("2026-11-26T12:00:00Z", NOW), "3 dni temu");
  assert.equal(core.formatAgo("nie data", NOW), "");
  assert.equal(core.formatAgo("", NOW), "");
});

test("quality: bezstratny > bitrate > rozmiar", () => {
  assert.ok(core.quality(track("f", { format: "flac", bitrate: 0 })) > core.quality(track("m", { bitrate: 320 })));
  assert.ok(core.quality(track("h", { bitrate: 320 })) > core.quality(track("l", { bitrate: 128 })));
  assert.ok(core.quality(track("big", { size: 9e6 })) > core.quality(track("small", { size: 1e6 })));
  assert.equal(core.bestTrack([track("a"), track("b", { bitrate: 320 })]).id, "b");
  assert.equal(core.bestTrack([]), null);
});

test("parse: normalizuje model, sortuje i liczy", () => {
  const m = core.parse(RAW);
  assert.equal(m.duplicates.length, 2);
  assert.equal(m.duplicates[0].id, "d2");                       // więcej marnowanego miejsca na początku (2 × 9 MB > 4 MB)
  assert.equal(m.duplicates[1].keep, "b");
  assert.equal(m.duplicates[1].tracks[0].id, "b");              // „Zostaw” pierwszy
  assert.equal(m.duplicates[1].wasted, 4e6);
  assert.equal(m.no_cover[0].tracks, 9);
  assert.equal(m.tag_issues.length, 2);
  assert.equal(m.tag_issues[1].suggest, null);
  assert.equal(m.generated, "2026-11-29T10:00:00Z");
  assert.deepEqual(core.counts(m), { duplicates: 2, no_cover: 1, tag_issues: 2, fixable: 4 });
});

test("parse: braki, śmieci i podpowiedź keep spoza grupy", () => {
  assert.equal(core.parse(null), null);
  assert.equal(core.parse("tekst"), null);
  assert.equal(core.parse({ x: 1 }), null);
  const empty = core.parse({ v: 1, generated: "2026-11-29T10:00:00Z" });
  assert.deepEqual(core.counts(empty), { duplicates: 0, no_cover: 0, tag_issues: 0, fixable: 0 });
  const odd = core.parse({ duplicates: [{ id: "g", keep: "nie-ma", tracks: [track("p", { bitrate: 64 }), track("q", { bitrate: 256 })] }, { id: "mało", tracks: [track("solo")] }, null, "x"] });
  assert.equal(odd.duplicates.length, 1);                       // grupa z jednym plikiem odpada
  assert.equal(odd.duplicates[0].keep, "q");                    // zły keep → najlepszy plik
  const noSummary = core.parse({ duplicates: RAW.duplicates, tag_issues: RAW.tag_issues });
  assert.equal(core.counts(noSummary).fixable, 3);              // 2 grupy + 1 tag z podpowiedzią
});

test("counts: liczby serwera (pełne) mają pierwszeństwo, gdy lista jest przycięta", () => {
  const m = core.parse(Object.assign({}, RAW, { summary: { duplicates: 120, no_cover: 1, tag_issues: 2, fixable: 50 } }));
  assert.equal(core.counts(m).duplicates, 120);
  assert.equal(m.duplicates.length, 2);
});

test("view: filtr tekstu bez polskich znaków i typ tagu", () => {
  const m = core.parse(RAW);
  assert.equal(core.view(m, "no_cover", "zolc").length, 1);
  assert.equal(core.view(m, "no_cover", "ŻÓŁĆ").length, 1);
  assert.equal(core.view(m, "no_cover", "inny").length, 0);
  assert.equal(core.view(m, "tag_issues", "", "unknown_tag").length, 1);
  assert.equal(core.view(m, "tag_issues", "taco").length, 1);
  assert.equal(core.view(m, "duplicates", "x.mp3").length, 1);
  assert.equal(core.view(m, "zla_zakladka", "").length, 0);
  assert.equal(core.view(null, "duplicates", "").length, 0);
  assert.deepEqual(core.issueTypes(m).sort(), ["artist_variant", "unknown_tag"]);
});

test("automat: Zastosuj tylko po podglądzie i tylko z potwierdzeniem", () => {
  let s = core.reduce(null, { type: "apply", confirmed: true });
  assert.equal(s.status, "idle");                                // bez podglądu nic się nie dzieje
  s = core.reduce(s, { type: "preview" });
  assert.equal(s.status, "previewing");
  assert.equal(core.reduce(s, { type: "apply", confirmed: true }).status, "previewing");
  s = core.reduce(s, { type: "preview_ok", actions: ["Przeniesie plik do kosza.", "  "] });
  assert.equal(s.status, "previewed");
  assert.deepEqual(s.actions, ["Przeniesie plik do kosza."]);
  assert.equal(core.reduce(s, { type: "apply" }).status, "previewed");                      // brak confirmed
  assert.equal(core.reduce(s, { type: "apply", confirmed: false }).status, "previewed");
  s = core.reduce(s, { type: "apply", confirmed: true });
  assert.equal(s.status, "applying");
  s = core.reduce(s, { type: "apply_ok", undo: "tok1", done: ["Zrobione"] });
  assert.equal(s.status, "done");
  assert.equal(s.undo, "tok1");
  s = core.reduce(s, { type: "undo" });
  assert.equal(s.status, "undoing");
  s = core.reduce(s, { type: "undo_ok" });
  assert.equal(s.status, "idle");
  assert.equal(s.undone, true);
});

test("automat: błędy (403, sieć, 409) i powrót", () => {
  let s = core.reduce(core.reduce(null, { type: "preview" }), { type: "preview_fail", status: 0 });
  assert.equal(s.status, "error");
  assert.match(s.error, /Brak połączenia/);
  s = core.reduce(s, { type: "preview" });                       // ponowna próba z błędu
  assert.equal(s.status, "previewing");
  s = core.reduce(s, { type: "preview_ok", actions: ["x"] });
  s = core.reduce(core.reduce(s, { type: "apply", confirmed: true }), { type: "apply_fail", status: 403 });
  assert.equal(s.status, "error");
  assert.equal(s.error, "Tylko administrator może stosować poprawki.");
  assert.equal(core.failText(409), "Pozycja zmieniła się na serwerze — odśwież audyt i zobacz podgląd jeszcze raz.");
  assert.match(core.failText(500, "Zepsute"), /Zepsute/);
  assert.match(core.failText(500), /500/);
  s = core.reduce(s, { type: "cancel" });
  assert.equal(s.status, "idle");
  // nieudane cofnięcie zostawia możliwość ponowienia
  let d = { status: "done", undo: "t", actions: [], done: [] };
  d = core.reduce(core.reduce(d, { type: "undo" }), { type: "undo_fail", status: 404 });
  assert.equal(d.status, "done");
  assert.ok(d.error);
});

test("automat: obce zdarzenia w złym stanie są ignorowane", () => {
  const idle = core.reduce(null, { type: "reset" });
  for (const type of ["preview_ok", "preview_fail", "apply_ok", "apply_fail", "undo_ok", "undo_fail", "undo", "nieznane"]) {
    assert.equal(core.reduce(idle, { type }).status, "idle", type);
  }
});

test("Zostaw: zmiana wyboru unieważnia podgląd, a serwer musi go potwierdzić", () => {
  let s = core.reduce(core.reduce(null, { type: "choose_keep", keep: "a" }), { type: "preview" });
  s = core.reduce(s, { type: "preview_ok", actions: ["ok"], keep: "a" });
  assert.equal(s.status, "previewed");
  s = core.reduce(s, { type: "choose_keep", keep: "b" });
  assert.equal(s.status, "idle");                                // podgląd przestał być prawdziwy
  assert.equal(s.keep, "b");
  s = core.reduce(s, { type: "preview" });
  assert.equal(core.reduce(s, { type: "preview_ok", actions: ["ok"] }).status, "error");              // serwer nie odesłał keep
  assert.equal(core.reduce(s, { type: "preview_ok", actions: ["ok"], keep: "c" }).status, "error");   // inny plik
  assert.equal(core.reduce(s, { type: "preview_ok", actions: ["ok"], keep: "b" }).status, "previewed");
  const busy = core.reduce(core.reduce(null, { type: "preview" }), { type: "choose_keep", keep: "z" });
  assert.equal(busy.status, "previewing");                       // w trakcie żądania wybór się nie zmienia
  assert.equal(core.keepMismatch(null, null), "");               // wybór domyślny nie wymaga potwierdzenia
});

test("treści żądań: keep tylko, gdy inny niż rekomendacja", () => {
  const issue = { id: "d1", keep: "b" };
  assert.deepEqual(core.previewBody(issue, null), { id: "d1" });
  assert.deepEqual(core.previewBody(issue, "b"), { id: "d1" });
  assert.deepEqual(core.previewBody(issue, "a"), { id: "d1", keep: "a" });
  assert.deepEqual(core.fixBody(issue, "a"), { id: "d1", keep: "a", confirm: true });
  assert.deepEqual(core.fixBody({ id: "c1" }, null), { id: "c1", confirm: true });
  assert.deepEqual(core.undoBody(12), { undo: "12" });
  assert.equal(core.keepOverride(issue, "a"), "a");
  assert.equal(core.keepOverride(issue, "b"), null);
  // ponowny wybór polecanego pliku to brak nadpisania: podgląd nie wymaga wtedy potwierdzenia keep przez serwer
  assert.equal(core.chooseKeep(issue, "b"), null);
  let s = core.reduce(core.reduce(null, { type: "choose_keep", keep: core.chooseKeep(issue, "a") }), { type: "choose_keep", keep: core.chooseKeep(issue, "b") });
  s = core.reduce(s, { type: "preview" });
  assert.equal(core.reduce(s, { type: "preview_ok", actions: ["ok"] }).status, "previewed");
});

test("adminHint z roli Navidrome", () => {
  assert.equal(core.adminHint("admin"), "admin");
  assert.equal(core.adminHint(" Admin "), "admin");
  assert.equal(core.adminHint("regular"), "regular");
  assert.equal(core.adminHint(""), "unknown");
  assert.equal(core.adminHint(null), "unknown");
});

test("cofnięcia: zapis, kolejność, limit i wygasanie po 7 dniach", () => {
  let rows = core.undoParse("nie json", NOW);
  assert.deepEqual(rows, []);
  rows = core.undoAdd(rows, { token: "t1", id: "d1", label: "Duplikaty: a.mp3" }, NOW - 8 * DAY);
  assert.deepEqual(core.undoPrune(rows, NOW), []);                                   // wygasło
  rows = core.undoAdd([], { token: "t1", id: "d1", label: "A" }, NOW - 6 * DAY);
  rows = core.undoAdd(rows, { token: "t2", id: "c1", label: "B" }, NOW - DAY);
  assert.deepEqual(rows.map((r) => r.token), ["t2", "t1"]);
  assert.equal(core.undoDaysLeft(rows[1], NOW), 1);
  assert.equal(core.undoDaysLeft(rows[0], NOW), 6);
  assert.deepEqual(core.undoPrune(rows, NOW).map((r) => r.token), ["t2", "t1"]);
  assert.deepEqual(core.undoPrune(rows, NOW + 2 * DAY).map((r) => r.token), ["t2"]);      // t1 ma ponad 7 dni
  rows = core.undoAdd(rows, { token: "t2", id: "c1", label: "B2" }, NOW);               // ten sam token: odświeżony, bez duplikatu
  assert.equal(rows.length, 2);
  assert.equal(rows[0].label, "B2");
  assert.deepEqual(core.undoRemove(rows, "t2").map((r) => r.token), ["t1"]);
  assert.equal(core.undoAdd(rows, { token: "" }, NOW).length, 2);                       // pusty token ignorowany
  const back = core.undoParse(core.undoSerialize(rows), NOW);
  assert.deepEqual(back, rows);
  let many = [];
  for (let i = 0; i < 30; i++) many = core.undoAdd(many, { token: "k" + i }, NOW + i);
  assert.equal(many.length, core.UNDO_CAP);
  assert.equal(many[0].token, "k29");
  assert.deepEqual(core.undoParse(JSON.stringify([{ token: "ok", at: NOW }, { token: "", at: NOW }, { at: NOW }, "x", null, { token: "z", at: "nie" }]), NOW).map((r) => r.token), ["ok"]);
  assert.deepEqual(core.undoPrune([{ token: "z", at: NOW + 40 * DAY }], NOW), []);       // data z przyszłości (zepsuty zegar)
});

test("etykiety i fixable", () => {
  const m = core.parse(RAW);
  assert.match(core.labelFor("duplicates", m.duplicates[1]), /^Duplikaty: b\.mp3$/);
  assert.match(core.labelFor("no_cover", m.no_cover[0]), /Okładka: Żółć — Zespół/);
  assert.match(core.labelFor("tag_issues", m.tag_issues[0]), /Różne zapisy wykonawcy: taco hemingway → Taco Hemingway/);
  assert.equal(core.fixable("tag_issues", m.tag_issues[1]), false);
  assert.equal(core.fixable("tag_issues", m.tag_issues[0]), true);
  assert.equal(core.fixable("duplicates", m.duplicates[0]), true);
  assert.equal(core.baseName("C:\\muzyka\\a\\b.flac"), "b.flac");
});
