/* Rozdziały i pomijanie reklam (podcast-ux-core.js). */
const test = require('node:test');
const assert = require('node:assert/strict');
const ux = require('./podcast-ux-core.js');

const seg = (start, end, kind = 'sponsor', confidence = 0.9, source = 'transcript') => ({ start, end, kind, confidence, source });
const ads = { ads: true, intro: false };

// ── ustawienia i adresy ──
test('ustawienia: reklamy domyślnie włączone, intro/outro domyślnie wyłączone', () => {
  assert.equal(ux.adsOn(''), true);
  assert.equal(ux.adsOn(null), true);
  assert.equal(ux.adsOn('1'), true);
  assert.equal(ux.adsOn('0'), false);
  assert.equal(ux.introOn(''), false);
  assert.equal(ux.introOn(null), false);
  assert.equal(ux.introOn('0'), false);
  assert.equal(ux.introOn('1'), true);
});

test('adresy: id zakodowane', () => {
  assert.equal(ux.chaptersUrl('a/b'), '/piterfy-api/podcast/a%2Fb/chapters');
  assert.equal(ux.skipsUrl('x y'), '/piterfy-api/podcast/x%20y/skips');
});

// ── rozdziały ──
test('normalizeChapters: sortuje, wyrzuca śmieci i bez tytułu, dopina końce', () => {
  const body = { chapters: [{ start: 600, title: ' Drugi ' }, { start: 0, title: 'Wstęp' }, { start: 300, title: '' }, { start: -5, title: 'x' },
    { start: 'abc', title: 'y' }, null, 'z', { start: 1500, title: 'Ostatni', end: 1800 }] };
  const c = ux.normalizeChapters(body, null);
  assert.deepEqual(c.map((x) => [x.start, x.title, x.end]), [[0, 'Wstęp', 600], [600, 'Drugi', 1500], [1500, 'Ostatni', 1800]]);
});

test('normalizeChapters: długość odcinka przycina i domyka ostatni rozdział, bliskie duplikaty się łączą', () => {
  const c = ux.normalizeChapters({ chapters: [{ start: 0, title: 'A' }, { start: 0.2, title: 'A2' }, { start: 100, title: 'B' }, { start: 5000, title: 'poza' }] }, 1000);
  assert.deepEqual(c.map((x) => [x.start, x.title, x.end]), [[0, 'A', 100], [100, 'B', 1000]]);
  for (const bad of [null, undefined, {}, { chapters: 'x' }, { chapters: [] }]) assert.deepEqual(ux.normalizeChapters(bad, 100), []);
  assert.equal(ux.normalizeChapters({ chapters: [{ start: 1, title: 'x'.repeat(500) }] }, null)[0].title.length, 120);
  const many = Array.from({ length: 500 }, (_, i) => ({ start: i * 10, title: 'r' + i }));
  assert.equal(ux.normalizeChapters({ chapters: many }, null).length, 200);
});

test('chapterAt: bieżący rozdział po pozycji, przed pierwszym -1', () => {
  const c = ux.normalizeChapters({ chapters: [{ start: 10, title: 'A' }, { start: 100, title: 'B' }, { start: 200, title: 'C' }] }, null);
  assert.equal(ux.chapterAt(c, 0), -1);
  assert.equal(ux.chapterAt(c, 9.9), 0);       // margines 0,15 s
  assert.equal(ux.chapterAt(c, 50), 0);
  assert.equal(ux.chapterAt(c, 100), 1);
  assert.equal(ux.chapterAt(c, 99.9), 1);
  assert.equal(ux.chapterAt(c, 9999), 2);
  assert.equal(ux.chapterAt([], 5), -1);
  assert.equal(ux.chapterAt(c, NaN), -1);
});

test('chapterMarks: procenty, bez znacznika na samym początku, bez długości nic', () => {
  const c = ux.normalizeChapters({ chapters: [{ start: 0, title: 'A' }, { start: 250, title: 'B' }, { start: 500, title: 'C' }] }, null);
  assert.deepEqual(ux.chapterMarks(c, 1000), [{ percent: 25, title: 'B' }, { percent: 50, title: 'C' }]);
  assert.deepEqual(ux.chapterMarks(c, 0), []);
  assert.deepEqual(ux.chapterMarks(c, NaN), []);
  assert.deepEqual(ux.chapterMarks(c, 400), [{ percent: 62.5, title: 'B' }]);   // C poza odcinkiem
});

// ── normalizacja pomijania ──
test('normalizeSkips: filtruje rodzaje i czasy, przycina do długości, usuwa nakładki', () => {
  const body = { status: 'ready', segments: [seg(100, 160), seg(50, 80, 'promo'), seg(70, 120), { start: 10, end: 5, kind: 'sponsor', confidence: 1 }, seg(-4, 3),
    { start: 1, end: 9, kind: 'dziwny', confidence: 1 }, null, seg(900, 1500, 'outro', 2)] };
  const n = ux.normalizeSkips(body, 1000);
  assert.equal(n.status, 'ready');
  assert.deepEqual(n.segments.map((s) => [s.start, s.end, s.kind]), [[50, 80, 'promo'], [100, 160, 'sponsor'], [900, 1000, 'outro']]);   // 70–120 nakłada się na 50–80? nie: 70<80 → odpada
  assert.equal(n.segments[2].confidence, 1, 'pewność ograniczona do 1');
  assert.equal(n.segments[0].key, 'promo:50:80');
});

test('normalizeSkips: statusy, brak segmentów i śmieci', () => {
  assert.equal(ux.normalizeSkips({ status: 'pending' }, 100).status, 'pending');
  assert.equal(ux.normalizeSkips({ status: 'none' }, 100).status, 'none');
  assert.equal(ux.normalizeSkips({ status: 'ready', segments: [] }, 100).status, 'none', 'ready bez segmentów nie jest gotowe');
  assert.equal(ux.normalizeSkips({ status: 'dziwny' }, 100).status, 'none');
  for (const bad of [null, undefined, 'x', 5]) assert.deepEqual(ux.normalizeSkips(bad, 100), { status: 'none', segments: [] });
  const noConf = ux.normalizeSkips({ segments: [{ start: 1, end: 9, kind: 'sponsor' }] }, null);
  assert.equal(noConf.segments[0].confidence, 0, 'brak pewności = 0, więc nie zostanie pominięty');
});

test('eligible: próg 0,8, reklamy osobno od intro/outro', () => {
  assert.equal(ux.eligible(seg(1, 9, 'sponsor', 0.8), ads), true);
  assert.equal(ux.eligible(seg(1, 9, 'sponsor', 0.79), ads), false);
  assert.equal(ux.eligible(seg(1, 9, 'promo', 0.95), ads), true);
  assert.equal(ux.eligible(seg(1, 9, 'promo', 0.95), { ads: false, intro: true }), false);
  assert.equal(ux.eligible(seg(1, 9, 'intro', 0.95), ads), false, 'intro domyślnie wyłączone');
  assert.equal(ux.eligible(seg(1, 9, 'outro', 0.95), { ads: false, intro: true }), true);
  assert.equal(ux.eligible(null, ads), false);
});

// ── silnik pomijania ──
const normalized = (list) => ux.normalizeSkips({ status: 'ready', segments: list }, 3600).segments;

/** Odtwarza ciąg pozycji (jak kolejne odczyty odtwarzacza) i zwraca zdarzenia pomijania. */
function run(segments, positions, opts = ads, state) {
  let st = state || ux.freshState();
  const jumps = [];
  for (const p of positions) {
    const r = ux.step(st, p, segments, opts);
    st = r.state;
    if (r.action) jumps.push([p, r.action.to]);
  }
  return { jumps, state: st };
}

test('silnik: naturalne wejście w reklamę → skok na jej koniec, raz', () => {
  const s = normalized([seg(100, 160)]);
  const positions = [97, 97.5, 98, 98.5, 99, 99.5, 100, 100.4, 160.5, 161];
  const r = run(s, positions);
  assert.deepEqual(r.jumps, [[100, 160]]);
});

test('silnik: przewinięcie w środek reklamy NIE pomija (i nie pomija też później)', () => {
  const s = normalized([seg(100, 160)]);
  const r = run(s, [10, 10.5, 130, 130.5, 131]);        // skok z 10 s na 130 s = ręczne przewinięcie
  assert.deepEqual(r.jumps, []);
  assert.equal(r.state.done['sponsor:100:160'], true);
});

test('silnik: przewinięcie tuż przed reklamę, a potem zwykłe odtwarzanie → pomija', () => {
  const s = normalized([seg(100, 160)]);
  const r = run(s, [10, 10.5, 98, 98.5, 99, 99.5, 100.2]);
  assert.deepEqual(r.jumps, [[100.2, 160]]);
});

test('silnik: reklama na początku odcinka (start 0) pomijana od razu, ale nie przy wznowieniu w środku', () => {
  const s = normalized([seg(0, 30)]);
  assert.deepEqual(run(s, [0.3, 0.8]).jumps, [[0.3, 30]]);
  assert.deepEqual(run(s, [12, 12.5]).jumps, [], 'wznowienie odcinka w środku reklamy: bez pomijania');
});

test('silnik: „Cofnij” i przewinięcie wstecz nie wywołują pomijania ponownie', () => {
  const s = normalized([seg(100, 160)]);
  const first = run(s, [99, 99.5, 100.1]);
  assert.equal(first.jumps.length, 1);
  const back = run(s, [160.2, 100, 100.5, 101, 130], ads, ux.markDone(first.state, s[0]));      // użytkownik cofnął do początku reklamy
  assert.deepEqual(back.jumps, []);
  const rewound = run(s, [160.5, 90, 90.5, 99, 99.5, 100.2, 101], ads, first.state);            // przewinął przed reklamę i słucha dalej
  assert.deepEqual(rewound.jumps, [], 'segment już raz pominięty zostaje w spokoju');
});

test('silnik: sąsiednie segmenty (sponsor, zaraz po nim promo) są pomijane jeden po drugim', () => {
  const s = normalized([seg(100, 160), seg(160, 190, 'promo')]);
  const r = run(s, [99, 99.5, 100.1, 160.1, 160.6]);
  assert.deepEqual(r.jumps.map((j) => j[1]), [160, 190]);
});

test('silnik: niska pewność i wyłączone ustawienia nic nie pomijają, intro/outro tylko po włączeniu', () => {
  const low = normalized([seg(100, 160, 'sponsor', 0.5)]);
  assert.deepEqual(run(low, [99, 99.5, 100.1]).jumps, []);
  const s = normalized([seg(100, 160)]);
  assert.deepEqual(run(s, [99, 99.5, 100.1], { ads: false, intro: false }).jumps, []);
  const intro = normalized([seg(0, 40, 'intro')]);
  assert.deepEqual(run(intro, [0.2, 0.7]).jumps, [], 'intro domyślnie wyłączone');
  assert.deepEqual(run(intro, [0.2, 0.7], { ads: true, intro: true }).jumps, [[0.2, 40]]);
});

test('silnik: nie mutuje stanu, ignoruje NaN i pustą listę', () => {
  const s = normalized([seg(100, 160)]);
  const st = ux.freshState();
  const frozen = Object.freeze(Object.assign({}, st, { done: Object.freeze({}) }));
  const r = ux.step(frozen, 100.1, s, ads);
  assert.deepEqual(frozen.done, {});
  assert.equal(r.state.done['sponsor:100:160'], true);
  assert.equal(ux.step(st, NaN, s, ads).action, null);
  assert.equal(ux.step(st, 100, [], ads).action, null);
  assert.equal(ux.step(null, 5, s, ads).action, null);
});

test('silnik: przy odtwarzaniu 3× (większe kroki między odczytami) wciąż wchodzi naturalnie', () => {
  const s = normalized([seg(100, 160)]);
  const r = run(s, [95, 96.5, 98, 99.5, 101]);
  assert.deepEqual(r.jumps, [[101, 160]]);
});

// ── teksty ──
test('skipLabel, adSummary, clock i nextPollMs', () => {
  assert.equal(ux.skipLabel(seg(1, 2, 'sponsor')), 'Pominięto reklamę');
  assert.equal(ux.skipLabel(seg(1, 2, 'promo')), 'Pominięto reklamę');
  assert.equal(ux.skipLabel(seg(1, 2, 'intro')), 'Pominięto intro');
  assert.equal(ux.skipLabel(seg(1, 2, 'outro')), 'Pominięto outro');
  assert.equal(ux.adSummary(normalized([seg(100, 160), seg(500, 560, 'promo'), seg(900, 940, 'intro')])), '2 reklamy · 2:00');
  assert.equal(ux.adSummary(normalized([seg(100, 160)])), '1 reklama · 1:00');
  assert.equal(ux.adSummary(normalized([seg(100, 160, 'intro')])), '');
  assert.equal(ux.adSummary(normalized([seg(100, 160, 'sponsor', 0.4)])), '');
  assert.equal(ux.clock(75), '1:15');
  assert.equal(ux.clock(3725), '1:02:05');
  const polls = [];
  for (let n = 0; ux.nextPollMs(n) !== null; n++) polls.push(ux.nextPollMs(n));
  assert.ok(polls.length >= 3 && polls.length <= 8);
  assert.equal(ux.nextPollMs(-1), null);
});
