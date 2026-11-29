/* Podłączenie status.js do reszty strony: loader, strony z zapamiętanymi danymi, wspólne błędy w panelach, zasady trybu Lite i Safari 15. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const read = (f) => fs.readFileSync(path.join(__dirname, f), "utf8");
const piterfy = read("piterfy.js");

test("loader statusu: najpierw rdzeń, potem status.js, także w trybie Lite, błąd jednego pliku nie blokuje reszty strony", () => {
  const start = piterfy.indexOf("// piterfy-status-loader\n");
  const end = piterfy.indexOf("// piterfy-status-loader-end");
  assert.ok(start > 0 && end > start);
  const block = piterfy.slice(start, end);
  assert.match(block, /status-core\.js"\)\.then\(\(\) => load\("status\.js"\)\)/);
  assert.match(block, /el\.onload = el\.onerror = resolve/);
  assert.doesNotMatch(block, /data-pf-lite.*return/, "belka połączenia jest potrzebna także w trybie Lite");
  // ładuje się przed pozostałymi dodatkami, żeby zapamiętane dane były gotowe możliwie wcześnie
  assert.ok(start < piterfy.indexOf("// piterfy-connect-loader\n"));
});

test("strony z zapamiętanymi danymi: start, podcasty, statystyki, Wrapped i audyt — nie listy tysięcy utworów", () => {
  const pages = piterfy.slice(piterfy.indexOf("const PAGES = {"), piterfy.indexOf("// Szkielety pozostałych stron"));
  const flagged = Array.from(pages.matchAll(/^\s{4}(\w+):/gm)).map((m) => m[1]);
  assert.ok(flagged.length >= 7, "kontrola testu: rozpoznano wpisy PAGES");
  ["start", "podcasty"].forEach((name) => assert.match(pages, new RegExp(name + ":[\\s\\S]*?snapshot: true")));
  const stats = piterfy.slice(piterfy.indexOf("function statsPage"), piterfy.indexOf("function auditPage"));
  assert.match(stats, /snapshot: true, ready: .*valid:/);
  const audit = piterfy.slice(piterfy.indexOf("function auditPage"), piterfy.indexOf("const PAGES = {"));
  assert.match(audit, /snapshot: true, ready: .*valid:/);
  // ulubione i utwory trzymają tysiące rekordów: serializacja na iPadzie mini 4 byłaby zauważalna, więc bez zapamiętywania
  const liked = pages.match(/ulubione:[^\n]*\n?/)[0];
  const tracks = pages.match(/utwory:[^\n]*\n?/)[0];
  assert.doesNotMatch(liked, /snapshot/);
  assert.doesNotMatch(tracks, /snapshot/);
});

test("błędy stron: stats.js i audit.js zwracają { error, info }, a strona traktuje je jak odrzucone zapytanie (blok błędu albo zapamiętane dane)", () => {
  assert.match(piterfy, /const failOnError = \(d\) => \{ if \(d && d\.error\) throw d\.info \|\| \{ kind: "unknown" \}; return d; \};/);
  assert.match(piterfy, /PiterfyStats\.load\(\)\.then\(failOnError\)/);
  assert.match(piterfy, /PiterfyAudit\.load\(\)\.then\(failOnError\)/);
  ["stats.js", "audit.js"].forEach((f) => {
    const s = read(f);
    assert.match(s, /PiterfyStatus\.describe|status\(\)\.describe/, f);
    assert.match(s, /\{ error: info\.title, info \}/, f);
  });
});

test("customPage: zapamiętane dane tylko dla stron z flagą, po nieudanym odświeżeniu zostają, a bez nich jest blok błędu z ponowieniem", () => {
  const fn = piterfy.slice(piterfy.indexOf("function customPage()"), piterfy.indexOf("function refreshCurrentPage()"));
  assert.match(fn, /!st\.data && page\.snapshot && box\.dataset\.pfSnap !== "1" && statusApi\(\) && \(!page\.ready \|\| page\.ready\(\)\)/);
  assert.match(fn, /showSnapshot\(route, page, box\)/);
  assert.match(piterfy, /ready: \(\) => !!window\.PiterfyStats/, "statystyki czekają z zapamiętanymi danymi na stats.js (to on je rysuje)");
  assert.match(piterfy, /ready: \(\) => !!window\.PiterfyAudit/);
  assert.match(fn, /staleHtml\(Date\.now\(\) - \(st\.snapAt \|\| Date\.now\(\)\), err\)/);
  assert.match(fn, /renderPageError\(current, route, err\)/);
  assert.match(fn, /status\.snapshot\.save\(route, data\)/);
  assert.match(fn, /valid\(data\)/, "do pamięci trafiają tylko poprawne dane");
  const refresh = piterfy.slice(piterfy.indexOf("function refreshCurrentPage()"), piterfy.indexOf("function refreshCurrentPage()") + 700);
  ["pf-status-up", "pf-status-retry", "pf-status-ready"].forEach((e) => assert.ok(piterfy.includes('"' + e + '"'), e));
  assert.match(refresh, /page\.state\.at = 0/);
});

test("strona startowa i Ulubione: brak odpowiedzi serwera to błąd z ponowieniem, a nie „Pusto”", () => {
  assert.match(piterfy, /const subsonicFail = \{ n: 0, err: null \};/);
  assert.match(piterfy, /if \(!recent\.albumList2 && !lists\.playlists\) \{[\s\S]*?throw subsonicFail\.err;/);
  assert.match(piterfy, /throw \{ subsonic: recent\.error \|\| lists\.error \|\| \{\} \}/);
  assert.match(piterfy, /if \(!Array\.isArray\(songs\) && !starredResponse\.starred2 && subsonicFail\.n > failedBefore\) throw subsonicFail\.err;/);
});

test("panele używają wspólnych komunikatów (PiterfyStatus.failLine), a nie surowego e.message z fetch", () => {
  const withHelper = ["why.js", "podcast.js", "transcript.js", "radar.js", "artist.js", "radio.js", "continue.js", "lyrics.js"];
  withHelper.forEach((f) => {
    const s = read(f);
    assert.match(s, /PiterfyStatus\.failLine\(e, what, own\)/, f + ": brak pomocnika");
    assert.match(s, /failText\(/, f + ": pomocnik nieużyty");
  });
  assert.doesNotMatch(read("podcast.js"), /say\(e\.message \|\| /);
  assert.doesNotMatch(read("radar.js"), /sprawdź połączenie/);
  assert.match(read("library.js"), /PiterfyStatus\?*\.?failLine|PiterfyStatus\.failLine/);
});

test("status.css: bez nowości CSS (Safari 15), reguły Lite i szkieletów w miejscu", () => {
  const css = read("status.css").replace(/\/\*[\s\S]*?\*\//g, "");
  [/color-mix\(/, /:has\(/, /\d(d|s|l)vh\b/, /@container/, /@layer/, /\binset\s*:/, /text-wrap/, /:popover-open/, /oklch|oklab|lab\(|lch\(/, /\bsubgrid\b/].forEach((re) => assert.doesNotMatch(css, re, String(re)));
  assert.match(css, /html\[data-pf-skel="static"\] \.pf-skeleton/);
  assert.match(css, /html\[data-pf-lite\] \.pf-status-btn \{[^}]*min-height: 4[48]px/);
  assert.match(css, /html\[data-pf-skel="static"\] \.pf-skeleton \{[^}]*animation: none !important/);
});

test("status.js nie sięga po nic nowszego niż Safari 15 i nie używa service workera", () => {
  const code = (read("status.js") + read("status-core.js")).replace(/\/\*[\s\S]*?\*\//g, "").replace(/\s\/\/ .*$/gm, "");
  assert.doesNotMatch(code, /serviceWorker|structuredClone|requestIdleCallback|\.at\(\s*-?\d|Object\.hasOwn|replaceAll|AbortSignal\.(timeout|any)/);
});
