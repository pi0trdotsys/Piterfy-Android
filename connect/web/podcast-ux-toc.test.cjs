/* Spis treści (rozdziały z etykietą źródła), przełącznik reklam per podcast i wybór rozdziału (podcast-ux-core.js). */
const test = require('node:test');
const assert = require('node:assert/strict');
const ux = require('./podcast-ux-core.js');

const seg = (start, end, kind = 'sponsor', confidence = 0.9) => ({ start, end, kind, confidence, source: 'transcript' });
const norm = (list) => ux.normalizeSkips({ status: 'ready', segments: list }, 3600).segments;

test('rozdziały: źródło id3/rss zostaje bez etykiety, notes/transcript są „automatyczne”, nieznane źródło znika', () => {
  const c = ux.normalizeChapters({ chapters: [
    { start: 0, title: 'Od autora', source: 'id3' }, { start: 60, title: 'Z RSS', source: 'rss' },
    { start: 120, title: 'Z opisu', source: 'notes' }, { start: 180, title: 'Z transkrypcji', source: 'transcript' },
    { start: 240, title: 'Dziwne', source: 'cos-innego' }, { start: 300, title: 'Bez pola' }] }, null);
  assert.deepEqual(c.map((x) => [x.title, x.source, x.auto]), [
    ['Od autora', 'id3', false], ['Z RSS', 'rss', false], ['Z opisu', 'notes', true], ['Z transkrypcji', 'transcript', true], ['Dziwne', '', false], ['Bez pola', '', false]]);
});

test('Spis treści pokazujemy od jednego rozdziału; bez rozdziałów lista jest pusta (UI nie rysuje pustego bloku)', () => {
  assert.equal(ux.normalizeChapters({ chapters: [{ start: 0, title: 'Jedyny' }] }, 600).length, 1);
  assert.deepEqual(ux.normalizeChapters({ chapters: [] }, 600), []);
  assert.deepEqual(ux.normalizeChapters({ chapters: [{ start: 5, title: '' }] }, 600), []);
});

test('przełącznik per podcast: klucz z audycji, wyłączenie tylko wartością „1”, skuteczne ustawienie to ogólne ORAZ nie-wyłączone', () => {
  assert.equal(ux.showAdsKey('raport o stanie swiata'), 'pf-podcast-adskip-off:raport o stanie swiata');
  assert.equal(ux.showAdsKey(''), '');
  assert.equal(ux.showAdsKey(null), '');
  assert.equal(ux.showAdsOff('1'), true);
  assert.equal(ux.showAdsOff(''), false);
  assert.equal(ux.showAdsOff('0'), false);
  assert.equal(ux.adsEffective('', ''), true, 'domyślnie pomijamy');
  assert.equal(ux.adsEffective('0', ''), false, 'ogólne wyłączone');
  assert.equal(ux.adsEffective('', '1'), false, 'wyłączone dla tego podcastu');
  assert.equal(ux.adsEffective('1', '0'), true);
});

test('markAround: wybór miejsca w odcinku nie wywołuje natychmiastowego pomijania segmentu, który tam zaczyna się lub trwa', () => {
  const s = norm([seg(100, 160), seg(500, 560)]);
  const state = ux.markAround(ux.freshState(), s, 100);                    // użytkownik wybrał rozdział „Sponsor” startujący w 100 s
  let st = state, jumps = 0;
  for (const p of [100.1, 100.6, 101.1, 130]) { const r = ux.step(st, p, s, { ads: true, intro: false }); st = r.state; if (r.action) jumps++; }
  assert.equal(jumps, 0);
  const later = ux.step(st, 499.8, s, { ads: true, intro: false });         // inny segment dalej nadal działa
  const next = ux.step(later.state, 500.3, s, { ads: true, intro: false });
  assert.deepEqual(next.action && next.action.to, 560);
});

test('markAround: wybór miejsca w środku segmentu i tuż przed nim; dalekie miejsce nic nie oznacza; NaN nic nie psuje', () => {
  const s = norm([seg(100, 160)]);
  assert.equal(ux.markAround(ux.freshState(), s, 130).done['sponsor:100:160'], true);
  assert.equal(ux.markAround(ux.freshState(), s, 99.8).done['sponsor:100:160'], true);
  assert.deepEqual(ux.markAround(ux.freshState(), s, 50).done, {});
  assert.deepEqual(ux.markAround(ux.freshState(), s, 200).done, {});
  const keep = ux.markAround(ux.freshState(), s, NaN);
  assert.deepEqual(keep.done, {});
  assert.ok(Number.isNaN(ux.markAround(null, s, 10).last), 'po wyborze miejsca następny odczyt nie jest „naturalny” względem starej pozycji');
});
