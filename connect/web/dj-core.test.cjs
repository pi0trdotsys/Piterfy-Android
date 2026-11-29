const { test } = require('node:test');
const assert = require('node:assert/strict');
const dj = require('./dj-core.js');

const f = (bpm, key, energy, extra = {}) => ({ bpm, bpm_conf: 0.9, key, key_conf: 0.8, energy, ...extra });

test('parseKey i relacje na kole Camelot', () => {
  assert.deepEqual(dj.parseKey('8a'), { n: 8, l: 'A' });
  assert.deepEqual(dj.parseKey(' 12B '), { n: 12, l: 'B' });
  for (const bad of ['13A', '0A', '8C', '', null, undefined, 'A8', 8]) assert.equal(dj.parseKey(bad), null, String(bad));
  assert.equal(dj.keyRelation('8A', '8A'), 'same');
  assert.equal(dj.keyRelation('8A', '8B'), 'relative');
  assert.equal(dj.keyRelation('8A', '9A'), 'adjacent');
  assert.equal(dj.keyRelation('8A', '7A'), 'adjacent');
  assert.equal(dj.keyRelation('12A', '1A'), 'adjacent');           // koło zawija się
  assert.equal(dj.keyRelation('1B', '12B'), 'adjacent');
  assert.equal(dj.keyRelation('8A', '9B'), 'clash');               // sąsiad w innym trybie to nie zgodność
  assert.equal(dj.keyRelation('8A', '3A'), 'clash');
  assert.equal(dj.keyRelation('8A', null), null);
  assert.ok(dj.keysCompatible('same') && dj.keysCompatible('adjacent') && dj.keysCompatible('relative'));
  assert.ok(!dj.keysCompatible('clash') && !dj.keysCompatible(null));
});

test('bpmRelation: ±6 %, połowa i podwójne', () => {
  assert.equal(dj.bpmRelation(128, 128), 'match');
  assert.equal(dj.bpmRelation(128, 133), 'match');                 // +3,9 %
  assert.equal(dj.bpmRelation(128, 136.5), 'far');                 // +6,6 %
  assert.equal(dj.bpmRelation(70, 140), 'half');
  assert.equal(dj.bpmRelation(140, 72), 'half');                   // 140/2 = 70, 72 jest w 2,9 %
  assert.equal(dj.bpmRelation(100, 128), 'far');
  assert.equal(dj.bpmRelation(0, 128), null);
  assert.equal(dj.bpmRelation(null, 128), null);
});

test('normalize ignoruje niepewne albo nieprawdopodobne cechy', () => {
  assert.equal(dj.normalize(null), null);
  assert.equal(dj.normalize('x'), null);
  assert.equal(dj.normalize({ bpm: 128, bpm_conf: 0.3 }).bpm, null);       // niska pewność
  assert.equal(dj.normalize({ bpm: 128 }).bpm, null);                      // brak pewności = nieużyteczne
  assert.equal(dj.normalize({ bpm: 300, bpm_conf: 1 }).bpm, null);         // poza 60–200
  assert.equal(dj.normalize({ bpm: 128, bpm_conf: 0.59 }).bpm, null);
  assert.equal(dj.normalize({ bpm: 128, bpm_conf: 0.6 }).bpm, 128);        // granica włącznie (zalecenie serwera: ≥ 0,6)
  assert.equal(dj.normalize({ key: '8A', key_conf: 0.59 }).key, null);
  assert.deepEqual(dj.normalize({ key: '8A', key_conf: 0.6 }).key, { n: 8, l: 'A' });
  assert.equal(dj.normalize({ energy: 1.7 }).energy, 1);                   // przycięte do 0–1
  assert.equal(dj.normalize({ energy: null }).energy, null);
  assert.equal(dj.normalize({ outro_s: -3 }).outro, null);
});

test('label pokazuje tylko to, co pewne', () => {
  assert.equal(dj.label(f(127.6, '8A', 0.5)), '128 BPM · 8A');
  assert.equal(dj.label({ bpm: 128, bpm_conf: 0.2, key: '8A', key_conf: 0.9 }), '8A');
  assert.equal(dj.label({ bpm: 128, bpm_conf: 0.2 }), '');
  assert.equal(dj.label(null), '');
});

test('planTransition: brak cech albo niska pewność = dokładnie dzisiejsze przejście', () => {
  for (const base of [1, 5, 10]) {
    for (const [from, to] of [[null, null], [f(128, '8A', 0.5), null], [null, f(128, '8A', 0.5)], [{}, {}],
      [{ bpm: 128, bpm_conf: 0.1, key: '8A', key_conf: 0.1 }, { bpm: 90, bpm_conf: 0.1, key: '3B', key_conf: 0.1 }]]) {
      const plan = dj.planTransition({ from, to, base });
      assert.equal(plan.kind, 'default');
      assert.equal(plan.seconds, base);
    }
  }
  // niepoprawne ustawienie jest przycinane tak jak w silniku (1–10 s)
  assert.equal(dj.planTransition({ from: null, to: null, base: 99 }).seconds, 10);
  assert.equal(dj.planTransition({ from: null, to: null, base: undefined }).seconds, 5);
});

test('planTransition: zgodne tempo → przejście na uderzeniach (największy blok 16/8/4 w ustawieniu)', () => {
  // 120 BPM: uderzenie = 0,5 s; 16 uderzeń = 8 s, 8 = 4 s, 4 = 2 s
  const a = f(120, '8A', 0.6), b = f(121, '8A', 0.62);
  assert.deepEqual(pick(dj.planTransition({ from: a, to: b, base: 10 })), { kind: 'beat', seconds: 8, beats: 16 });
  assert.deepEqual(pick(dj.planTransition({ from: a, to: b, base: 7 })), { kind: 'beat', seconds: 4, beats: 8 });
  assert.deepEqual(pick(dj.planTransition({ from: a, to: b, base: 3 })), { kind: 'beat', seconds: 2, beats: 4 });
  // ustawienie krótsze niż 4 uderzenia: bez wyrównania, ale nadal w ustawieniu
  const slow = f(60, '8A', 0.6);                                     // uderzenie = 1 s; 4 uderzenia = 4 s
  const plan = dj.planTransition({ from: slow, to: f(61, '8A', 0.6), base: 3 });
  assert.equal(plan.kind, 'beat');
  assert.equal(plan.seconds, 3);
  assert.equal(plan.beats, undefined);
  // połowa tempa też jest zgodna
  assert.equal(dj.planTransition({ from: f(70, null, 0.5), to: f(140, null, 0.5), base: 10 }).kind, 'beat');
});

test('planTransition: outro poprzedniego utworu ogranicza nakładanie (min. 2 s)', () => {
  const a = f(120, '8A', 0.6, { outro_s: 4 }), b = f(120, '8A', 0.6);
  assert.deepEqual(pick(dj.planTransition({ from: a, to: b, base: 10 })), { kind: 'beat', seconds: 4, beats: 8 });
  const tiny = f(120, '8A', 0.6, { outro_s: 0.5 });
  assert.deepEqual(pick(dj.planTransition({ from: tiny, to: b, base: 10 })), { kind: 'beat', seconds: 2, beats: 4 });
  // bez wiedzy o tempie (tylko zgodna tonacja) też trzyma się outro
  const k = dj.planTransition({ from: { key: '8A', key_conf: 1, outro_s: 3 }, to: { key: '9A', key_conf: 1 }, base: 10 });
  assert.equal(k.kind, 'key'); assert.equal(k.seconds, 3);
});

test('planTransition: kolizja tonacji albo skok energii → krótkie cięcie', () => {
  const cut = dj.planTransition({ from: f(120, '8A', 0.5), to: f(121, '3A', 0.5), base: 8 });   // tempo zgodne, ale tonacje się gryzą
  assert.deepEqual(pick(cut), { kind: 'cut', seconds: 1.5, beats: undefined });
  const jump = dj.planTransition({ from: f(120, '8A', 0.2), to: f(120, '8A', 0.7), base: 8 });  // zgodne wszystko, ale skok 0,5
  assert.equal(jump.kind, 'cut');
  assert.equal(dj.planTransition({ from: f(120, '8A', 0.2), to: f(120, '8A', 0.64), base: 8 }).kind, 'beat');  // 0,44 < 0,45
  // cięcie nie jest dłuższe niż ustawienie
  assert.equal(dj.planTransition({ from: f(120, '8A', 0), to: f(120, '8A', 1), base: 1 }).seconds, 1);
  // sama energia (bez tempa i tonacji) wystarczy do cięcia, ale nie do zmiany długości
  assert.equal(dj.planTransition({ from: { energy: 0.1 }, to: { energy: 0.9 }, base: 6 }).kind, 'cut');
  assert.equal(dj.planTransition({ from: { energy: 0.5 }, to: { energy: 0.6 }, base: 6 }).kind, 'default');
});

test('planTransition: zgodne tonacje przy niezgodnym tempie → pełna długość; różne tempa bez tonacji → krócej', () => {
  const key = dj.planTransition({ from: f(100, '8A', 0.5), to: f(128, '9A', 0.5), base: 8 });
  assert.deepEqual(pick(key), { kind: 'key', seconds: 8, beats: undefined });
  const relative = dj.planTransition({ from: f(100, '8A', 0.5), to: f(128, '8B', 0.5), base: 8 });
  assert.equal(relative.kind, 'key');
  const tempo = dj.planTransition({ from: { bpm: 100, bpm_conf: 1 }, to: { bpm: 128, bpm_conf: 1 }, base: 8 });
  assert.deepEqual(pick(tempo), { kind: 'tempo', seconds: 4, beats: undefined });
  const tempoShort = dj.planTransition({ from: { bpm: 100, bpm_conf: 1 }, to: { bpm: 128, bpm_conf: 1 }, base: 2 });
  assert.equal(tempoShort.seconds, 2);                                // min. 2 s, ale nie więcej niż ustawienie
  const tempoOne = dj.planTransition({ from: { bpm: 100, bpm_conf: 1 }, to: { bpm: 128, bpm_conf: 1 }, base: 1 });
  assert.equal(tempoOne.seconds, 1);
});

test('planTransition nigdy nie przekracza ustawienia ani nie schodzi poniżej 1 s', () => {
  const pairs = [[f(120, '8A', 0.5), f(120, '8A', 0.5)], [f(100, '8A', 0.5), f(128, '9A', 0.5)], [f(100, null, 0.5), f(128, null, 0.5)],
    [f(120, '8A', 0.1), f(120, '3A', 0.9)], [{ energy: 0 }, { energy: 1 }], [null, null]];
  for (let base = 1; base <= 10; base++) {
    for (const [from, to] of pairs) {
      const { seconds } = dj.planTransition({ from, to, base });
      assert.ok(seconds <= base + 1e-9, `${seconds} > ${base}`);
      assert.ok(seconds >= 1 - 1e-9, `${seconds} < 1`);
    }
  }
});

test('flowFactor: bliskie energia, tempo i tonacja dostają premię, dalekie — karę; brak danych = 1', () => {
  const last = f(124, '8A', 0.6);
  assert.equal(dj.flowFactor(last, null), 1);
  assert.equal(dj.flowFactor(null, last), 1);
  assert.equal(dj.flowFactor({}, {}), 1);
  const close = dj.flowFactor(last, f(125, '9A', 0.62));
  const far = dj.flowFactor(last, f(90, '3B', 0.05));
  assert.ok(close > 1.3, String(close));
  assert.ok(far < 0.85, String(far));
  assert.ok(close > dj.flowFactor(last, f(125, '9A', 0.35)));            // dalsza energia = niższy czynnik
  assert.ok(dj.flowFactor(last, f(125, '9A', 0.6)) > dj.flowFactor(last, f(125, '3B', 0.6)));   // zgodna tonacja ważniejsza od kolizji
  // energia waży więcej niż tonacja
  const energyGap = dj.flowFactor(last, f(124, '8A', 0.05)) , keyGap = dj.flowFactor(last, f(124, '3B', 0.6));
  assert.ok(energyGap < keyGap);
  for (const cand of [f(60, '1A', 0), f(200, '12B', 1), f(124, '8A', 0.6)]) {
    const v = dj.flowFactor(last, cand);
    assert.ok(v >= 0.7 && v <= 1.6, String(v));
  }
  // tylko energia po obu stronach też działa
  assert.ok(dj.flowFactor({ energy: 0.5 }, { energy: 0.5 }) > dj.flowFactor({ energy: 0.5 }, { energy: 0.95 }));
});

test('energyOrder: gładsza ścieżka niż wejście, te same utwory, bieżący jako punkt wyjścia', () => {
  const items = [['a', 0.9], ['b', 0.2], ['c', 0.7], ['d', 0.3], ['e', 0.8], ['f', 0.1], ['g', 0.5]]
    .map(([id, e]) => ({ id, features: { energy: e } }));
  const current = { energy: 0.15 };
  const order = dj.energyOrder(current, items);
  assert.deepEqual([...order].sort(), items.map((x) => x.id).sort());
  const by = new Map(items.map((x) => [x.id, x]));
  const ordered = order.map((id) => by.get(id));
  assert.ok(dj.pathCost(current, ordered) < dj.pathCost(current, items), 'koszt powinien spaść');
  assert.equal(order[0], 'f');                                          // najbliżej bieżącego (0,15 → 0,1)
  // idempotencja: ponowne ułożenie niczego nie psuje
  const again = dj.energyOrder(current, ordered);
  assert.ok(dj.pathCost(current, again.map((id) => by.get(id))) <= dj.pathCost(current, ordered) + 1e-9);
});

test('energyOrder: przypięte i bez energii zostają na swoich miejscach', () => {
  const items = [
    { id: 'p', features: { energy: 0.9 }, pinned: true },
    { id: 'x', features: { energy: 0.8 } },
    { id: 'u1', features: null },
    { id: 'y', features: { energy: 0.1 } },
    { id: 'z', features: { energy: 0.5 } },
    { id: 'u2', features: { bpm: 120 } },                                 // ma tylko tempo, brak energii
    { id: 'w', features: { energy: 0.3 } },
  ];
  const order = dj.energyOrder({ energy: 0.1 }, items);
  assert.equal(order[0], 'p'); assert.equal(order[2], 'u1'); assert.equal(order[5], 'u2');
  assert.deepEqual([...order].sort(), items.map((x) => x.id).sort());
  // ruszyć można tylko x, y, z, w (sloty 1, 3, 4, 6)
  assert.deepEqual([order[1], order[3], order[4], order[6]].sort(), ['w', 'x', 'y', 'z']);
});

test('energyOrder: mało danych albo puste wejście nic nie zmienia', () => {
  assert.deepEqual(dj.energyOrder(null, []), []);
  assert.deepEqual(dj.energyOrder(null, null), []);
  const two = [{ id: 'a', features: { energy: 0.9 } }, { id: 'b', features: { energy: 0.1 } }];
  assert.deepEqual(dj.energyOrder({ energy: 0.1 }, two), ['a', 'b']);
  const none = [{ id: 'a' }, { id: 'b' }, { id: 'c' }, { id: 'd' }];
  assert.deepEqual(dj.energyOrder({ energy: 0.1 }, none), ['a', 'b', 'c', 'd']);
});

test('energyOrder bez bieżącego utworu zaczyna od najspokojniejszego', () => {
  const items = [['a', 0.9], ['b', 0.4], ['c', 0.1], ['d', 0.6]].map(([id, e]) => ({ id, features: { energy: e } }));
  assert.equal(dj.energyOrder(null, items)[0], 'c');
});

test('energyOrder uwzględnia tempo i tonacje przy remisie energii', () => {
  const current = f(124, '8A', 0.5);
  const items = [
    { id: 'far', features: f(90, '3B', 0.5) },
    { id: 'near', features: f(125, '8A', 0.5) },
    { id: 'mid', features: f(124, '3B', 0.5) },
  ];
  assert.equal(dj.energyOrder(current, items)[0], 'near');
});

function pick(plan) { return { kind: plan.kind, seconds: plan.seconds, beats: plan.beats }; }
