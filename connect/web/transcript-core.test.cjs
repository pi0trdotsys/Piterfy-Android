const { test } = require('node:test');
const assert = require('node:assert/strict');
const tc = require('./transcript-core.js');

const body = (segments, extra = {}) => ({ v: 1, id: 'e1', language: 'es', source: 'rss', type: 'text/vtt', timed: true, segments, ...extra });
const seg = (s, t, extra = {}) => ({ s, e: null, t, who: null, ...extra });

test('normalize: poprawna odpowiedź, sortowanie czasów, czyszczenie tekstu', () => {
  const n = tc.normalize(body([seg(5, '  Hola   mundo '), seg(1, 'Primero'), seg(9, '', {}), { s: 12, t: 'x'.repeat(5000) }, null, 'zły']));
  assert.equal(n.timed, true);
  assert.equal(n.language, 'es');
  assert.deepEqual(n.segments.map((x) => x.s), [1, 5, 12]);
  assert.equal(n.segments[1].t, 'Hola mundo');
  assert.equal(n.segments[2].t.length, 2000);
});

test('normalize: tekst bez czasów albo z częścią czasów jest nieczasowy', () => {
  const plain = tc.normalize(body([{ t: 'Akapit pierwszy' }, { t: 'Akapit drugi' }], { timed: false }));
  assert.equal(plain.timed, false);
  assert.deepEqual(plain.segments.map((x) => x.s), [null, null]);
  const mixed = tc.normalize(body([seg(1, 'a'), { t: 'b' }]));                  // jeden segment bez czasu → całość nieczasowa
  assert.equal(mixed.timed, false);
  const flagged = tc.normalize(body([seg(1, 'a'), seg(2, 'b')], { timed: false }));   // serwer mówi „nieczasowy” → nie ufamy czasom
  assert.equal(flagged.timed, false);
});

test('normalize: śmieci dają null', () => {
  for (const bad of [null, undefined, 'x', 5, {}, { segments: 'x' }, { segments: [] }, { segments: [{ t: '' }, { t: '  ' }] }]) assert.equal(tc.normalize(bad), null);
  assert.equal(tc.normalize(body(Array.from({ length: 9000 }, (_, i) => seg(i, 'x' + i)))).segments.length, tc.MAX_SEGMENTS);
  assert.equal(tc.normalize(body([seg(-3, 'x')])).timed, false);                  // ujemny czas = brak czasu
});

test('activeIndex: wyszukiwanie binarne po pozycji', () => {
  const segs = [seg(0, 'a'), seg(4, 'b'), seg(9.5, 'c'), seg(30, 'd')];
  assert.equal(tc.activeIndex(segs, -1), -1);                                       // przed początkiem (lead 0,15 s: -0,85 < 0)
  assert.equal(tc.activeIndex(segs, 0), 0);
  assert.equal(tc.activeIndex(segs, 3.7), 0);                                       // lead 0,15 s: 3,85 < 4
  assert.equal(tc.activeIndex(segs, 3.9), 1);                                       // 3,9 + 0,15 ≥ 4
  assert.equal(tc.activeIndex(segs, 9.4), 2);
  assert.equal(tc.activeIndex(segs, 9999), 3);
  assert.equal(tc.activeIndex([seg(5, 'a')], 1), -1);                               // przed pierwszym
  assert.equal(tc.activeIndex([], 3), -1);
  assert.equal(tc.activeIndex([{ s: null, t: 'a' }], 3), -1);                       // bez czasów
  assert.equal(tc.activeIndex(segs, NaN), -1);
  // duży transkrypt: poprawność na całym zakresie
  const big = Array.from({ length: 3000 }, (_, i) => seg(i * 2, 't' + i));
  for (const p of [0, 1.9, 2, 1999, 5998, 5999, 6001]) {
    const want = Math.min(2999, Math.floor((p + 0.15) / 2));
    assert.equal(tc.activeIndex(big, p), want, String(p));
  }
});

test('fold: bez wielkości liter i znaków diakrytycznych (polski, hiszpański, niemiecki, francuski)', () => {
  assert.equal(tc.fold('Żółć GĘŚLA'), 'zolc gesla');
  assert.equal(tc.fold('¿Cómo estás? Año'), '¿como estas? ano');
  assert.equal(tc.fold('Straße Müller'), 'strasse muller');
  assert.equal(tc.fold('Café déjà-vu œuvre'), 'cafe deja-vu oeuvre');
  assert.equal(tc.fold(null), '');
});

test('findInText: zakresy wskazują ORYGINALNY tekst, także po złożeniu znaków', () => {
  const text = 'Żółw jedzie do Łodzi, a żółw śpi.';
  const ranges = tc.findInText(text, 'zolw');
  assert.equal(ranges.length, 2);
  assert.deepEqual(ranges.map(([a, b]) => text.slice(a, b)), ['Żółw', 'żółw']);
  assert.deepEqual(tc.findInText('Straße', 'strasse').map(([a, b]) => 'Straße'.slice(a, b)), ['Straße']);
  assert.deepEqual(tc.findInText('Hasta mañana', 'MAÑANA').map(([a, b]) => 'Hasta mañana'.slice(a, b)), ['mañana']);
  assert.deepEqual(tc.findInText('aaaa', 'aa'), [[0, 2], [2, 4]]);                  // bez nakładania
  assert.deepEqual(tc.findInText('abc', 'x'), []);
  assert.deepEqual(tc.findInText('abc', 'a'), []);                                  // za krótkie zapytanie
  assert.deepEqual(tc.findInText('abc', '  '), []);
  assert.deepEqual(tc.findInText('', 'abc'), []);
  const emoji = 'ok 😀 żółw 😀';
  assert.deepEqual(tc.findInText(emoji, 'zolw').map(([a, b]) => emoji.slice(a, b)), ['żółw']);   // pary zastępcze nie psują indeksów
});

test('findMatches, flatten i stepMatch (cyklicznie)', () => {
  const segs = [seg(0, 'Hola amigo'), seg(3, 'nada'), seg(6, 'AMIGO y amigo')];
  const m = tc.findMatches(segs, 'amigo');
  assert.equal(m.total, 3);
  assert.deepEqual(m.hits.map((h) => h.index), [0, 2]);
  const flat = tc.flatten(m);
  assert.deepEqual(flat.map((x) => [x.index, x.k]), [[0, 0], [2, 0], [2, 1]]);
  assert.equal(tc.stepMatch(3, -1, 1), 0);
  assert.equal(tc.stepMatch(3, -1, -1), 2);
  assert.equal(tc.stepMatch(3, 2, 1), 0);
  assert.equal(tc.stepMatch(3, 0, -1), 2);
  assert.equal(tc.stepMatch(0, 0, 1), -1);
  assert.equal(tc.findMatches(segs, 'q').total, 0);
  assert.equal(tc.findMatches(null, 'amigo').total, 0);
});

test('firstFrom: wyszukiwanie zaczyna od tego, co teraz słychać', () => {
  const segs = [seg(0, 'amigo'), seg(10, 'nada'), seg(20, 'amigo'), seg(30, 'amigo')];
  const flat = tc.flatten(tc.findMatches(segs, 'amigo'));
  assert.equal(tc.firstFrom(segs, flat, 0), 0);
  assert.equal(tc.firstFrom(segs, flat, 12), 1);                                    // pierwsze trafienie od segmentu 1 w górę → segment 2
  assert.equal(tc.firstFrom(segs, flat, 31), 2);
  assert.equal(tc.firstFrom(segs, flat, 999), 2);                                   // ostatni segment: trafienie w nim
  assert.equal(tc.firstFrom(segs, [], 0), -1);
  assert.equal(tc.firstFrom([{ s: null, t: 'amigo' }], tc.flatten(tc.findMatches([{ s: null, t: 'amigo' }], 'amigo')), 5), 0);   // nieczasowy
});

test('parts dzieli tekst na kawałki z trafieniami', () => {
  assert.deepEqual(tc.parts('Hola amigo mío', [[5, 10]]), [{ text: 'Hola ', hit: false }, { text: 'amigo', hit: true }, { text: ' mío', hit: false }]);
  assert.deepEqual(tc.parts('abc', []), [{ text: 'abc', hit: false }]);
  assert.deepEqual(tc.parts('abc', [[0, 3]]), [{ text: 'abc', hit: true }]);
  assert.deepEqual(tc.parts('abc', [[2, 9]]), [{ text: 'ab', hit: false }, { text: 'c', hit: true }]);        // przycięcie poza tekst
  assert.deepEqual(tc.parts('abcdef', [[3, 5], [0, 2]]), [{ text: 'ab', hit: true }, { text: 'c', hit: false }, { text: 'de', hit: true }, { text: 'f', hit: false }]);
  assert.equal(tc.parts('', [[0, 1]]).map((p) => p.text).join(''), '');
});

test('clock i showSpeaker', () => {
  assert.equal(tc.clock(0), '0:00');
  assert.equal(tc.clock(75.9), '1:15');
  assert.equal(tc.clock(3725), '1:02:05');
  assert.equal(tc.clock(-4), '0:00');
  assert.equal(tc.clock('x'), '0:00');
  const segs = [seg(0, 'a', { who: 'Ana' }), seg(1, 'b', { who: 'Ana' }), seg(2, 'c', { who: 'Pau' }), seg(3, 'd')];
  assert.deepEqual([0, 1, 2, 3].map((i) => tc.showSpeaker(segs, i)), [true, false, true, false]);
});

test('normalizeResults, playArgs i searchUrl', () => {
  const r = tc.normalizeResults({ v: 1, results: [{ id: 'a', title: 'Odcinek 5', show: 'Easy Spanish', s: 61.5, snippet: ' ...hola  amigo... ' }, { id: '', snippet: 'x' }, { id: 'b', snippet: '' }, null,
    { id: 'c', snippet: 'tekst', s: -2 }]});
  assert.equal(r.length, 2);
  assert.deepEqual(r[0], { id: 'a', title: 'Odcinek 5', show: 'Easy Spanish', s: 61.5, snippet: '...hola amigo...' });
  assert.equal(r[1].s, null);
  assert.equal(r[1].title, 'Odcinek');
  assert.deepEqual(tc.normalizeResults(null), []);
  assert.equal(tc.normalizeResults({ results: Array.from({ length: 80 }, (_, i) => ({ id: 'i' + i, snippet: 's' })) }).length, 30);
  assert.deepEqual(tc.playArgs(r[0]), { songs: [{ id: 'a' }], index: 0, position: 59.5 });
  assert.deepEqual(tc.playArgs({ id: 'z', s: 1 }), { songs: [{ id: 'z' }], index: 0, position: 0 });   // nie wcześniej niż od zera
  assert.deepEqual(tc.playArgs({ id: 'z', s: null }), { songs: [{ id: 'z' }], index: 0, position: 0 });
  assert.equal(tc.searchUrl('żółw & ryba'), '/piterfy-api/transcript/search?q=%C5%BC%C3%B3%C5%82w%20%26%20ryba&limit=30');
  assert.equal(tc.searchUrl('a b', 5), '/piterfy-api/transcript/search?q=a%20b&limit=5');
  assert.equal(tc.searchUrl('a', 999).endsWith('limit=30'), true);
  assert.equal(tc.validQuery('a'), false);
  assert.equal(tc.validQuery(' ą '), false);
  assert.equal(tc.validQuery('ab'), true);
});
