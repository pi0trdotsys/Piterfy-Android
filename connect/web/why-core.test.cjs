const test = require('node:test');
const assert = require('node:assert/strict');
const core = require('./why-core.js');

test('localReason: powody z doboru, z gatunkiem utworu', () => {
  assert.equal(core.localReason('artist', { seed: { artist: 'Taco Hemingway' }, song: { genre: 'Pop Rap' } }), 'Podobne do: Taco Hemingway · pop rap');
  assert.equal(core.localReason('artist', { seed: { artist: 'Taco Hemingway' }, song: {} }), 'Podobne do: Taco Hemingway');
  assert.equal(core.localReason('track', { seed: { artist: 'Joji', title: 'Glimpse of Us' } }), 'Podobne do: Joji — Glimpse of Us');
  assert.equal(core.localReason('track', { seed: { artist: 'Joji' } }), 'Podobne do: Joji');
  assert.equal(core.localReason('genre', { seed: { genre: 'Techno' }, song: {} }), 'Ten sam gatunek: techno');
  assert.equal(core.localReason('genre', { seed: {}, song: { genre: 'Dub' } }), 'Ten sam gatunek: dub');
  assert.equal(core.localReason('random', {}), 'Z Twojej biblioteki — coś nowego dla Ciebie');
});

test('localReason: brak danych daje pusty tekst, a długie nazwy są przycinane', () => {
  assert.equal(core.localReason('artist', {}), '');
  assert.equal(core.localReason('nieznany', { seed: { artist: 'X' } }), '');
  assert.equal(core.localReason('artist', null), '');
  const long = core.localReason('track', { seed: { artist: 'A'.repeat(200), title: 'T'.repeat(300) } });
  assert.ok(long.length <= 'Podobne do:  — '.length + 60 + 80);
});

test('firstSources: pierwszy wzór, w którego liście jest utwór, wygrywa', () => {
  const a = { id: '1' }, b = { id: '2' }, c = { id: '3' };
  const sources = [{ kind: 'artist', seed: { artist: 'X' } }, { kind: 'track', seed: { artist: 'Y', title: 'Z' } }, { kind: 'random', seed: {} }];
  const map = core.firstSources([[a, b], [b, c], [c]], sources);
  assert.equal(map.get('1').kind, 'artist');
  assert.equal(map.get('2').kind, 'artist');
  assert.equal(map.get('3').kind, 'track');
  assert.equal(map.size, 3);
});

test('firstSources: obsługuje wiersze {song}, puste listy i brak opisu źródła', () => {
  const map = core.firstSources([[{ song: { id: 'a' } }], null, [{ id: 'b' }]], [{ kind: 'genre', seed: { genre: 'x' } }, { kind: 'random', seed: {} }]);
  assert.equal(map.get('a').kind, 'genre');
  assert.equal(map.has('b'), false);           // trzecia lista nie ma opisu źródła
  assert.equal(core.firstSources(null, null).size, 0);
});

test('reasonsFor: tylko utwory ze znanym źródłem i niepustym tekstem', () => {
  const map = new Map([['1', { kind: 'artist', seed: { artist: 'X' } }], ['2', { kind: 'genre', seed: {} }]]);
  assert.deepEqual(core.reasonsFor([{ id: '1', genre: 'Rap' }, { id: '2' }, { id: '3' }], map), [['1', 'Podobne do: X · rap']]);
  assert.deepEqual(core.reasonsFor(null, map), []);
});

test('remember/lookup: nowe wypierają stare wpisy tego samego id, limit zostawia najnowsze', () => {
  let list = core.remember([], [['a', 'A'], ['b', 'B']]);
  assert.equal(core.lookup(list, 'a'), 'A');
  list = core.remember(list, [['a', 'A2']]);
  assert.equal(core.lookup(list, 'a'), 'A2');
  assert.equal(list.length, 2);
  const big = core.remember([], Array.from({ length: 10 }, (_, i) => ['id' + i, 't' + i]), 4);
  assert.deepEqual(big.map((e) => e[0]), ['id6', 'id7', 'id8', 'id9']);
  assert.equal(core.lookup(big, 'id0'), null);
  assert.equal(core.lookup(null, 'x'), null);
  assert.equal(core.lookup(big, ''), null);
});

test('remember: odrzuca śmieci w zapisanym stanie', () => {
  assert.deepEqual(core.remember('zepsute', [['a', 'A']]), [['a', 'A']]);
  assert.deepEqual(core.remember([['a', 'A'], 5, null], [['b', 'B']]), [['a', 'A'], ['b', 'B']]);
  assert.deepEqual(core.remember([], [['', 'x'], ['y', '']]), []);
});

test('classify: tylko 200 z powodem jest gotowe', () => {
  const body = { v: 1, id: 'x', source: 'discovery', reason: 'Podobne do Taco · pop rap', via: 'Taco', tags: ['pop rap', 'trap', 'a', 'b'], pool: 'new', actions: { less: 'rate1', more: 'star' } };
  const ok = core.classify(200, body);
  assert.equal(ok.state, 'ready');
  assert.equal(ok.source, 'discovery');
  assert.equal(ok.less, 'rate1');
  assert.deepEqual(ok.tags, ['pop rap', 'trap', 'a']);
  assert.deepEqual(core.classify(404, body), { state: 'none' });
  assert.deepEqual(core.classify(200, null), { state: 'none' });
  assert.deepEqual(core.classify(200, { reason: '   ' }), { state: 'none' });
  assert.deepEqual(core.classify(200, 'tekst'), { state: 'none' });
  assert.equal(core.classify(200, { reason: 'x' }).less, 'local');
});

test('lessPlan: ocena 1★ tylko dla utworów zarządzanych przez serwer', () => {
  const base = { state: 'ready', reason: 'x', less: 'rate1' };
  assert.equal(core.lessPlan({ ...base, source: 'discovery' }), 'rate1');
  assert.equal(core.lessPlan({ ...base, source: 'chart' }), 'rate1');
  assert.equal(core.lessPlan({ ...base, source: 'game' }), 'rate1');
  assert.equal(core.lessPlan({ ...base, source: 'mix' }), 'local');          // utwór z miksu to Twój utwór
  assert.equal(core.lessPlan({ ...base, source: 'podcast' }), 'local');
  assert.equal(core.lessPlan({ ...base, source: 'discovery', less: 'local' }), 'local');
  assert.equal(core.lessPlan(null), 'local');
  assert.equal(core.lessPlan({ state: 'none' }), 'local');
});

test('chipText: dokłada gatunki, których nie ma w powodzie', () => {
  assert.equal(core.chipText({ reason: 'Z listy Top 100 Polska (#12)', tags: [] }), 'Z listy Top 100 Polska (#12)');
  assert.equal(core.chipText({ reason: 'Podobne do Taco · pop rap', tags: ['pop rap', 'trap'] }), 'Podobne do Taco · pop rap · trap');
  assert.equal(core.chipText(null), '');
});
