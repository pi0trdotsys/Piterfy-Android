/* Układ transkrypcji: akapity, rozmiar tekstu i tłumaczenie PL (transcript-core.js). */
const test = require('node:test');
const assert = require('node:assert/strict');
const tc = require('./transcript-core.js');

const body = (segments, extra) => Object.assign({ v: 1, language: 'es', timed: true, segments }, extra || {});
const sg = (s, e, t, who = null) => ({ s, e, t, who });

test('normalize zachowuje indeks segmentu z odpowiedzi serwera (tłumaczenie odwołuje się do niego)', () => {
  const n = tc.normalize(body([{ s: 9, e: 10, t: 'trzeci' }, { s: 1, t: '' }, { s: 2, t: 'drugi' }, { s: 0, t: 'pierwszy' }]));
  assert.deepEqual(n.segments.map((x) => [x.i, x.t]), [[3, 'pierwszy'], [2, 'drugi'], [0, 'trzeci']]);   // posortowane po czasie, i = oryginalny indeks
  const plain = tc.normalize(body([{ t: 'a' }, { t: '' }, { t: 'c' }], { timed: false }));
  assert.deepEqual(plain.segments.map((x) => x.i), [0, 2]);
});

test('paragraphs: ciągła wypowiedź jednego mówcy to jeden akapit, pauza i zmiana mówcy tną', () => {
  const segs = [sg(0, 3, 'a'), sg(3.2, 6, 'b'), sg(20, 23, 'c'), sg(23, 25, 'd', 'Ala'), sg(25, 27, 'e', 'Ala'), sg(27, 30, 'f', 'Ola')];
  const p = tc.paragraphs(segs);
  assert.deepEqual(p.map((x) => [x.from, x.to]), [[0, 1], [2, 2], [3, 4], [5, 5]]);
  assert.deepEqual(p.map((x) => x.who), [null, null, 'Ala', 'Ola']);
  assert.deepEqual(p.map((x) => x.s), [0, 20, 23, 27]);
});

test('paragraphs: limit znaków i segmentów, brak końca segmentu, tekst bez czasów i puste dane', () => {
  const long = Array.from({ length: 20 }, (_, i) => sg(i, i + 1, 'zdanie numer ' + i));
  const p = tc.paragraphs(long);
  assert.ok(p.every((x) => x.to - x.from < 8), 'najwyżej 8 segmentów w akapicie');
  assert.equal(p.reduce((n, x) => n + (x.to - x.from + 1), 0), 20, 'żaden segment nie ginie');
  const chars = tc.paragraphs([sg(0, 1, 'x'.repeat(400)), sg(1, 2, 'y'.repeat(400))]);
  assert.equal(chars.length, 2);
  const noEnd = [sg(0, null, 'a'), sg(5, null, 'b'), sg(40, null, 'c')];
  assert.deepEqual(tc.paragraphs(noEnd).map((x) => [x.from, x.to]), [[0, 1], [2, 2]]);
  const untimed = [{ s: null, e: null, t: 'a', who: null }, { s: null, e: null, t: 'b', who: null }];
  assert.deepEqual(tc.paragraphs(untimed).map((x) => [x.from, x.to]), [[0, 0], [1, 1]]);
  assert.deepEqual(tc.paragraphs([]), []);
  assert.deepEqual(tc.paragraphs(null), []);
});

test('rozmiar tekstu: poziomy 0–4, śmieci wracają do domyślnego, skala rośnie', () => {
  assert.equal(tc.clampSize('3'), 3);
  assert.equal(tc.clampSize(9), 4);
  assert.equal(tc.clampSize(-2), 0);
  for (const bad of ['', null, undefined, 'abc', NaN]) assert.equal(tc.clampSize(bad), 1);
  const scales = [0, 1, 2, 3, 4].map(tc.sizeScale);
  assert.deepEqual(scales, scales.slice().sort((a, b) => a - b));
  assert.equal(tc.sizeScale(1), 1);
});

test('needsTranslation: po polsku nie tłumaczymy, nieznany język zostawia decyzję serwerowi', () => {
  assert.equal(tc.needsTranslation('pl'), false);
  assert.equal(tc.needsTranslation('PL-pl'), false);
  assert.equal(tc.needsTranslation('es'), true);
  assert.equal(tc.needsTranslation(''), true);
  assert.equal(tc.needsTranslation(undefined), true);
  assert.equal(tc.needsTranslation('plt'), true);   // nie „pl” (np. plautdietsch)
});

test('translateUrl: id zakodowane, język tylko 2–3 litery', () => {
  assert.equal(tc.translateUrl('a/b c'), '/piterfy-api/transcript/a%2Fb%20c/translate?lang=pl');
  assert.equal(tc.translateUrl('x', 'de'), '/piterfy-api/transcript/x/translate?lang=de');
  assert.equal(tc.translateUrl('x', 'pl&evil=1'), '/piterfy-api/transcript/x/translate?lang=pl');
});

test('normalizeTranslation: poprawne linie, odrzucone śmieci, nieznany status to unavailable', () => {
  const ok = tc.normalizeTranslation({ lang: 'pl', status: 'ready', lines: [{ i: 0, text: ' Cześć  świat ' }, { i: 2, text: 'Trzy' }, { i: 9, text: 'poza' }, { i: -1, text: 'x' }, { i: 1.5, text: 'x' }, { i: 1, text: '  ' }, null, 'x'] }, 3);
  assert.equal(ok.status, 'ready');
  assert.deepEqual(ok.map, { 0: 'Cześć świat', 2: 'Trzy' });
  assert.equal(ok.count, 2);
  assert.equal(tc.normalizeTranslation({ status: 'ready', lines: [] }, 3).status, 'unavailable', 'ready bez linii nie jest gotowe');
  assert.equal(tc.normalizeTranslation({ status: 'dziwny', lines: [{ i: 0, text: 'a' }] }, 3).status, 'unavailable');
  assert.equal(tc.normalizeTranslation({ status: 'pending' }, 3).status, 'pending');
  for (const bad of [null, undefined, 'x', 5]) assert.equal(tc.normalizeTranslation(bad, 3), null);
  const last = tc.normalizeTranslation({ status: 'ready', lines: [{ i: 0, text: 'a' }, { i: 0, text: 'b' }] }, 3);
  assert.equal(last.map[0], 'b');
  assert.equal(last.count, 1);
});

test('nextPollMs: rosnący odstęp, na końcu null', () => {
  const all = [];
  for (let n = 0; tc.nextPollMs(n) !== null; n++) all.push(tc.nextPollMs(n));
  assert.ok(all.length >= 8 && all.length <= 14);
  assert.deepEqual(all, all.slice().sort((a, b) => a - b));
  assert.equal(tc.nextPollMs(-1), null);
});
