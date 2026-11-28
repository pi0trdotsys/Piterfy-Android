const test = require('node:test');
const assert = require('node:assert/strict');
const core = require('./podcast-core.js');

const ep = (id, extra = {}) => ({ id, title: 'Odcinek ' + id, artist: 'Radio Naukowe', albumId: 'al1', created: '2026-11-0' + id + 'T10:00:00Z', ...extra });

test('showKey: nazwa audycji bez polskich znaków i wielkich liter', () => {
  assert.equal(core.showKey({ artist: 'Radio Naukowe' }), 'radio naukowe');
  assert.equal(core.showKey({ artist: 'Żółć: Łódź!' }), 'zolc lodz');
  assert.equal(core.showKey({ album: 'Easy German' }), 'easy german');
  assert.equal(core.showKey(null), '');
  assert.equal(core.showKey({}), '');
});

test('clampSpeed trzyma 0,8–3,0 w krokach 0,05 i znosi śmieci', () => {
  assert.equal(core.clampSpeed(1), 1);
  assert.equal(core.clampSpeed(0.5), 0.8);
  assert.equal(core.clampSpeed(5), 3);
  assert.equal(core.clampSpeed(1.27), 1.25);
  assert.equal(core.clampSpeed(1.28), 1.3);
  assert.equal(core.clampSpeed('1.5'), 1.5);
  assert.equal(core.clampSpeed('abc'), 1);
  assert.equal(core.clampSpeed(null), 1);
  assert.equal(core.clampSpeed(''), 1);
  assert.equal(core.clampSpeed(undefined), 1);
  assert.equal(core.clampSpeed(NaN), 1);
});

test('speedLabel i parseSpeed', () => {
  assert.equal(core.speedLabel(1), '1×');
  assert.equal(core.speedLabel(1.25), '1,25×');
  assert.equal(core.speedLabel(1.5), '1,5×');
  assert.equal(core.speedLabel(2), '2×');
  assert.equal(core.parseSpeed(''), 1);
  assert.equal(core.parseSpeed(null), 1);
  assert.equal(core.parseSpeed('1.75'), 1.75);
  assert.equal(core.parseSpeed('zepsute'), 1);
  assert.equal(core.parseSpeed('9'), 3);
  assert.equal(core.speedKey('radio naukowe'), 'pf-podcast-speed:radio naukowe');
});

test('nudge przesuwa o kroki 0,05 i nie wychodzi poza zakres', () => {
  assert.equal(core.nudge(1, 1), 1.05);
  assert.equal(core.nudge(1, -2), 0.9);
  assert.equal(core.nudge(0.8, -1), 0.8);
  assert.equal(core.nudge(3, 1), 3);
  assert.equal(core.nudge(1.45, 2), 1.55);
});

test('nextPreset przechodzi 1 → 1,25 → 1,5 → 1,75 → 2 → 1', () => {
  assert.equal(core.nextPreset(1), 1.25);
  assert.equal(core.nextPreset(1.25), 1.5);
  assert.equal(core.nextPreset(1.75), 2);
  assert.equal(core.nextPreset(2), 1);
  assert.equal(core.nextPreset(2.5), 1);
  assert.equal(core.nextPreset(0.9), 1);
  assert.equal(core.nextPreset(1.3), 1.5);
});

test('kolejka: dodawanie na koniec, jako następny, duplikaty i limit 100', () => {
  const a = core.entry(ep('1'), 10), b = core.entry(ep('2'), 20), c = core.entry(ep('3'), 30);
  let r = core.add([], a);
  assert.deepEqual([r.added, r.queue.map((x) => x.id)], [true, ['1']]);
  r = core.add(r.queue, b);
  r = core.add(r.queue, c, { next: true });
  assert.deepEqual(r.queue.map((x) => x.id), ['3', '1', '2']);
  const dup = core.add(r.queue, a);
  assert.deepEqual([dup.added, dup.reason, dup.queue.length], [false, 'exists', 3]);
  const lifted = core.add(r.queue, b, { next: true });
  assert.deepEqual([lifted.added, lifted.reason, lifted.queue.map((x) => x.id)], [false, 'moved', ['2', '3', '1']]);
  assert.equal(core.add(r.queue, null).reason, 'invalid');
  const big = core.normalizeQueue(Array.from({ length: 150 }, (_, i) => ({ id: 'e' + i })));
  assert.equal(big.length, 100);
  const full = core.add(big, core.entry(ep('999')));
  assert.deepEqual([full.added, full.reason, full.queue.length], [false, 'full', 100]);
});

test('kolejka: addMany liczy tylko nowe', () => {
  const items = ['1', '2', '3'].map((id) => core.entry(ep(id)));
  const result = core.addMany([items[0]], items);
  assert.equal(result.added, 2);
  assert.deepEqual(result.queue.map((x) => x.id), ['1', '2', '3']);
});

test('kolejka: normalizeQueue znosi śmieci i duplikaty', () => {
  assert.deepEqual(core.normalizeQueue('zepsute'), []);
  assert.deepEqual(core.normalizeQueue([null, 5, {}, { id: 'a' }, { id: 'a', title: 'dubel' }, { id: 7, title: 'Siedem' }]).map((x) => x.id), ['a', '7']);
  assert.equal(core.normalizeQueue([{ id: 'a' }])[0].title, 'Odcinek');
  assert.equal(core.entry({ id: 'x', title: 'T'.repeat(500) }, 'zle').title.length, 200);
  assert.equal(core.entry({ title: 'bez id' }), null);
});

test('kolejka: remove i move', () => {
  const q = ['1', '2', '3', '4'].map((id) => core.entry(ep(id)));
  assert.deepEqual(core.remove(q, '2').map((x) => x.id), ['1', '3', '4']);
  assert.deepEqual(core.remove(q, 'nie ma').map((x) => x.id), ['1', '2', '3', '4']);
  assert.deepEqual(core.move(q, '3', -1).map((x) => x.id), ['1', '3', '2', '4']);
  assert.deepEqual(core.move(q, '2', 1).map((x) => x.id), ['1', '3', '2', '4']);
  assert.deepEqual(core.move(q, '1', -1).map((x) => x.id), ['1', '2', '3', '4']);   // już na górze
  assert.deepEqual(core.move(q, '4', 1).map((x) => x.id), ['1', '2', '3', '4']);    // już na dole
  assert.deepEqual(core.move(q, 'x', 1).map((x) => x.id), ['1', '2', '3', '4']);
  assert.equal(q.length, 4);                                                         // nie mutuje wejścia
});

test('playPlan: od wybranego odcinka w dół, potem od początku', () => {
  const q = ['1', '2', '3', '4'].map((id) => core.entry(ep(id)));
  assert.deepEqual(core.playPlan(q, '3'), { ids: ['3', '4', '1', '2'], index: 0 });
  assert.deepEqual(core.playPlan(q, '1'), { ids: ['1', '2', '3', '4'], index: 0 });
  assert.deepEqual(core.playPlan(q, 'nie ma'), { ids: ['1', '2', '3', '4'], index: 0 });
  assert.equal(core.playPlan([], '1'), null);
});

test('isPlayed: naturalny koniec albo 90%', () => {
  assert.equal(core.isPlayed(0.5, true), true);
  assert.equal(core.isPlayed(0.9, false), true);
  assert.equal(core.isPlayed(0.89, false), false);
  assert.equal(core.isPlayed(undefined, false), false);
});

test('odcinki audycji: kolejność chronologiczna, najnowsze i następne nieodsłuchane', () => {
  const songs = [ep('3', { playCount: 1 }), ep('1', { playCount: 2 }), ep('5'), ep('4'), ep('2', { playCount: 1 })];
  assert.deepEqual(core.chronological(songs).map((s) => s.id), ['1', '2', '3', '4', '5']);
  assert.deepEqual(core.newest(songs, 2).map((s) => s.id), ['5', '4']);
  assert.deepEqual(core.nextEpisodes(songs, '3', 2).map((s) => s.id), ['4', '5']);
  assert.deepEqual(core.nextEpisodes(songs, '5', 1).map((s) => s.id), ['4']);         // po najnowszym: najstarszy nieodsłuchany
  assert.deepEqual(core.nextEpisodes(songs, '4', 3).map((s) => s.id), ['5']);
  assert.deepEqual(core.nextEpisodes([ep('1', { playCount: 1 })], '1', 1), []);
  assert.deepEqual(core.nextEpisodes(null, '1', 1), []);
  assert.deepEqual(core.allUnplayed(songs).map((s) => s.id), ['4', '5']);
  assert.deepEqual(core.allUnplayed(songs, 1).map((s) => s.id), ['4']);
});

test('odcinki bez daty są porządkowane po numerze utworu', () => {
  const songs = [{ id: 'b', track: 2 }, { id: 'a', track: 1 }, { id: 'c', track: 3 }];
  assert.deepEqual(core.chronological(songs).map((s) => s.id), ['a', 'b', 'c']);
});
