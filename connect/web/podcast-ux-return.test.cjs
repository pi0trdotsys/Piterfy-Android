/* Powrót do ostatniego momentu po przypadkowym przewinięciu (podcast-ux-core.js: watchStep, watchSwap, zapis w pamięci). */
const test = require('node:test');
const assert = require('node:assert/strict');
const ux = require('./podcast-ux-core.js');

const LONG = 3600;                                           // odcinek godzinny
let clockMs;
/** Symulator odczytów odtwarzacza: co `tick` ms; `play(from, to)` odtwarza naturalnie, `jump(to)` to przewinięcie użytkownika. */
function sim(options) {
  const o = Object.assign({ id: 'ep', duration: LONG, enabled: true, rate: 1, playing: true }, options || {});
  const events = [];
  let state = ux.freshWatch(), position = 0, t = 1000000;
  const feed = () => {
    const r = ux.watchStep(state, { id: o.id, position, now: t, duration: o.duration, playing: o.playing, rate: o.rate, enabled: o.enabled });
    state = r.state;
    if (r.event) events.push(Object.assign({ at: t }, r.event));
  };
  return {
    events, get state() { return state; }, get position() { return position; },
    set(id) { o.id = id; },
    start(p) { position = p; feed(); },
    play(seconds, step = 0.5) { for (let s = 0; s < seconds; s += step) { t += step * 1000; position += step * o.rate; feed(); } },
    jump(to, wait = 500) { t += wait; position = to; feed(); },
    wait(ms) { t += ms; feed(); },
    swap() { const r = ux.watchSwap(state, t); state = r.state; return r.target; },
    expect(to) { state = ux.watchExpect(state, to, t); },
    opts: o,
  };
}

test('przewinięcie o ≥ 30 s w długim odcinku zapamiętuje pozycję sprzed skoku i zgłasza zdarzenie', () => {
  const s = sim();
  s.start(723); s.play(10);                                 // 12:03 + 10 s
  s.jump(2710);                                             // 45:10
  assert.equal(s.events.length, 1);
  assert.equal(s.events[0].type, 'jump');
  assert.ok(Math.abs(s.events[0].back - 733) < 0.6, 'pozycja sprzed skoku');
  assert.equal(s.events[0].here, 2710);
  assert.deepEqual(ux.returnLabels(s.state.anchor), { chip: 'Wróć do 12:13', toast: 'Przewinięto do 45:10', action: 'Wróć do 12:13', chipTitle: 'Wróć do miejsca sprzed przewinięcia (12:13)' });
});

test('przewinięcie wstecz też się liczy', () => {
  const s = sim();
  s.start(2000); s.play(5);
  s.jump(900);
  assert.equal(s.events[0].type, 'jump');
  assert.ok(Math.abs(s.events[0].back - 2005) < 0.6);
});

test('mały skok (< 30 s), krótki odcinek (≤ 10 min) i wyłączona podpowiedź nic nie zapamiętują', () => {
  const small = sim(); small.start(100); small.play(3); small.jump(125); small.jump(100);
  assert.deepEqual(small.events, []);
  const short = sim({ duration: 600 }); short.start(10); short.play(2); short.jump(400);
  assert.deepEqual(short.events, []);
  const unknown = sim({ duration: NaN }); unknown.start(10); unknown.play(2); unknown.jump(1500);
  assert.deepEqual(unknown.events, []);
  const off = sim({ enabled: false }); off.start(10); off.play(2); off.jump(1500);
  assert.deepEqual(off.events, []);
});

test('zwykłe odtwarzanie, także przy 3×, nie jest przewinięciem', () => {
  const s = sim({ rate: 3 });
  s.start(100); s.play(120);                                // 120 s z prędkością 3× = 360 s treści
  assert.deepEqual(s.events, []);
  const paused = sim({ playing: false }); paused.start(100); paused.play(30);
  assert.deepEqual(paused.events, []);
});

test('skok zlecony przez nas (pomijanie reklamy, „Cofnij”) nie zapamiętuje pozycji', () => {
  const s = sim();
  s.start(300); s.play(5);
  s.expect(520);                                            // pomijamy reklamę 305–520
  s.jump(520); s.play(3);
  assert.deepEqual(s.events, []);
  s.expect(305); s.jump(305); s.play(2);                    // „Cofnij”
  assert.deepEqual(s.events, []);
  assert.equal(s.state.anchor, null);
});

test('skok zlecony, ale odtwarzacz jeszcze nie dojechał: stare odczyty też nie są przewinięciem', () => {
  const s = sim();
  s.start(300); s.play(5);
  s.expect(520);
  s.jump(305.5); s.jump(306);                               // seek jeszcze nie zadziałał
  s.jump(520.1); s.play(2);
  assert.deepEqual(s.events, []);
  s.jump(1500);                                             // a to już użytkownik
  assert.equal(s.events.length, 1);
});

test('seria szybkich przewinięć w ciągu 15 s zachowuje ORYGINALNĄ pozycję sprzed serii', () => {
  const s = sim();
  s.start(723); s.play(2);
  s.jump(1500); s.jump(2200, 3000); s.jump(2710, 4000);     // trzy skoki, odstępy 3 s i 4 s
  const jumps = s.events.filter((e) => e.type === 'jump');
  assert.equal(jumps.length, 3);
  jumps.forEach((e) => assert.ok(Math.abs(e.back - 725) < 0.6, 'wszystkie podpowiedzi wskazują pozycję sprzed serii'));
  assert.equal(s.state.anchor.here, 2710);
  assert.ok(Math.abs(s.state.anchor.back - 725) < 0.6);
});

test('przewinięcie po przerwie dłuższej niż 15 s to nowa podpowiedź z nową pozycją „sprzed”', () => {
  const s = sim();
  s.start(723); s.play(2);
  s.jump(1500);
  s.play(20);                                               // słuchamy 20 s (< 60 s)
  s.jump(2700);
  const jumps = s.events.filter((e) => e.type === 'jump');
  assert.equal(jumps.length, 2);
  assert.ok(Math.abs(jumps[1].back - 1520) < 1, 'poprzednia pozycja, nie oryginalna');
});

test('powrót w okolice pozycji sprzed serii kasuje podpowiedź (nie ma do czego wracać)', () => {
  const s = sim();
  s.start(723); s.play(2);
  s.jump(2000);
  s.jump(740, 4000);                                        // użytkownik sam wrócił w okolice 725 s
  assert.equal(s.state.anchor, null);
  assert.deepEqual(s.events.map((e) => e.type), ['jump', 'cleared']);
});

test('podpowiedź znika, gdy nowe miejsce zagra ≥ 60 s albo zmieni się odcinek', () => {
  const s = sim();
  s.start(723); s.play(2); s.jump(2000);
  s.play(50);
  assert.ok(s.state.anchor, '50 s to jeszcze za mało');
  s.play(12);
  assert.equal(s.state.anchor, null);
  assert.equal(s.events[s.events.length - 1].type, 'cleared');
  const other = sim();
  other.start(723); other.play(2); other.jump(2000);
  other.set('inny'); other.start(10);
  assert.equal(other.state.anchor, null);
  assert.equal(other.events[other.events.length - 1].type, 'cleared');
});

test('pauza nie liczy się do 60 s odsłuchu', () => {
  const s = sim();
  s.start(723); s.play(2); s.jump(2000);
  s.opts.playing = false; s.play(120);
  assert.ok(s.state.anchor);
});

test('„Wróć” skacze na zapamiętaną pozycję, a ponowne „Do …” z powrotem; żaden z tych skoków nie jest nowym przewinięciem', () => {
  const s = sim();
  s.start(723); s.play(2); s.jump(2710);
  const back = s.swap();
  assert.ok(Math.abs(back - 725) < 0.6);
  assert.deepEqual(ux.returnLabels(s.state.anchor).chip, 'Do 45:10');
  s.jump(back); s.play(3);                                  // odtwarzacz dojechał
  assert.equal(s.events.filter((e) => e.type === 'jump').length, 1, 'powrót nie tworzy nowej podpowiedzi');
  const again = s.swap();
  assert.equal(again, 2710);
  assert.equal(ux.returnLabels(s.state.anchor).chip, 'Wróć do 12:05');
  s.jump(again); s.play(3);
  assert.equal(s.events.filter((e) => e.type === 'jump').length, 1);
  assert.ok(s.state.anchor, 'podpowiedź dalej jest, aż nowe miejsce zagra 60 s');
});

test('watchSwap bez podpowiedzi nic nie robi; wejścia bez sensu nie psują stanu', () => {
  const r = ux.watchSwap(ux.freshWatch(), 1);
  assert.equal(r.target, null);
  const st = ux.freshWatch('x');
  assert.equal(ux.watchStep(st, null).state, st);
  assert.equal(ux.watchStep(st, { id: 'x', position: NaN, now: 1 }).state, st);
  assert.equal(ux.watchStep(null, { id: 'x', position: 5, now: 1, duration: 3600, enabled: true }).state.id, 'x');
});

test('długa przerwa między odczytami (uśpiona karta) nie jest przewinięciem', () => {
  const s = sim();
  s.start(723); s.play(2);
  s.wait(5 * 60000);                                        // karta spała 5 minut, a pozycja jest ta sama
  s.jump(2000, 30000);                                      // po przebudzeniu pozycja daleko, ale przerwa > 20 s: tylko nowy punkt odniesienia
  assert.deepEqual(s.events, []);
});

// ── zapis w localStorage ──
test('zapis: kilka ostatnich odcinków, nowszy wypiera najstarszy, usunięcie po wygaśnięciu podpowiedzi', () => {
  const now = 5e9;
  let text = '';
  for (let i = 0; i < 7; i++) text = ux.packReturns(text, 'ep' + i, { back: 100 + i, here: 2000 + i, at: now - (7 - i) * 1000, swapped: false }, now);
  const map = ux.unpackReturns(text, now);
  assert.deepEqual(Object.keys(map).sort(), ['ep2', 'ep3', 'ep4', 'ep5', 'ep6']);
  text = ux.packReturns(text, 'ep6', null, now);
  assert.equal(ux.unpackReturns(text, now).ep6, undefined);
  assert.equal(ux.packReturns('', '', null, now), '{}');
});

test('zapis: śmieci i stare wpisy odpadają, JSON uszkodzony nic nie psuje', () => {
  const now = 5e9;
  for (const bad of ['', 'x', 'null', '[]', '5', '{"a":null,"b":"x","c":{"back":"q","here":1,"at":1}}']) assert.deepEqual(ux.unpackReturns(bad, now), {});
  const old = JSON.stringify({ ep: { back: 1, here: 2, at: now - 13 * 3600 * 1000 } });
  assert.deepEqual(ux.unpackReturns(old, now), {}, 'starsze niż 12 h');
  const text = ux.packReturns('', 'ep', { back: 100.04, here: 2000.06, at: now, swapped: true }, now);
  assert.deepEqual(ux.unpackReturns(text, now).ep, { back: 100, here: 2000.1, at: now, swapped: true });
});

test('wznowienie odcinka: podpowiedź wraca tylko, gdy zaczynamy w okolicy miejsca, do którego przewinięto', () => {
  const now = 5e9;
  const text = ux.packReturns('', 'ep', { back: 723, here: 2710, at: now - 60000, swapped: false }, now);
  const hit = ux.pickReturn(text, 'ep', 2712, now);
  assert.deepEqual([hit.back, hit.here, hit.swapped, hit.listened], [723, 2710, false, 0]);
  assert.equal(ux.pickReturn(text, 'ep', 100, now), null, 'zaczynamy gdzie indziej');
  assert.equal(ux.pickReturn(text, 'inny', 2710, now), null);
  assert.equal(ux.pickReturn(text, 'ep', NaN, now), null);
  const state = ux.watchWith(ux.freshWatch('ep'), hit);
  assert.equal(ux.returnLabels(state.anchor).chip, 'Wróć do 12:03');
});

test('przełącznik: domyślnie włączony, wyłącza go tylko „0”', () => {
  assert.equal(ux.returnOn(''), true);
  assert.equal(ux.returnOn(null), true);
  assert.equal(ux.returnOn('1'), true);
  assert.equal(ux.returnOn('0'), false);
  assert.equal(ux.RETURN_PREF_KEY, 'pf-podcast-returnhint');
});

test('returnLabels: bez podpowiedzi null; po powrocie w drugą stronę „Do 45:10” i komunikat „Wróciłeś do …”', () => {
  assert.equal(ux.returnLabels(null), null);
  const l = ux.returnLabels({ back: 2710, here: 723, swapped: true });
  assert.equal(l.chip, 'Do 45:10');
  assert.equal(l.toast, 'Wróciłeś do 12:03');
});
