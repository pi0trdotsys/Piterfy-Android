/* hub-core.js: układ strony startowej, wybór „Kontynuuj” i miksu, stan odcinków, „Poranny przegląd”, filtry audycji, etykiety i opis bez HTML. */
const test = require('node:test');
const assert = require('node:assert/strict');
const core = require('./hub-core.js');
const cont = require('./continue-core.js');

const NOW = Date.UTC(2026, 11, 4, 8, 0, 0);          // 4 grudnia 2026, 08:00 UTC
const H = 3600000, D = 86400000;
const ep = (id, extra) => Object.assign({ id: String(id), title: 'Odcinek ' + id, artist: 'Audycja A', album: 'Audycja A', albumId: 'A', duration: 1800, createdAt: new Date(NOW - H).toISOString(), playCount: 0 }, extra || {});

// ── układ ──
test('układ domyślny ma pięć sekcji w stałej kolejności, wszystkie włączone', () => {
  assert.deepEqual(core.defaultLayout().map((s) => s.id), ['continue', 'episodes', 'mix', 'discover', 'more']);
  assert.ok(core.defaultLayout().every((s) => s.on));
});
test('normalizeLayout: nieznane i powtórzone znikają, brakujące wracają na koniec, wyłączenie zostaje', () => {
  const out = core.normalizeLayout([{ id: 'mix', on: false }, { id: 'zzz' }, { id: 'mix', on: true }, { id: 'continue' }, null, 5]);
  assert.deepEqual(out.map((s) => s.id), ['mix', 'continue', 'episodes', 'discover', 'more']);
  assert.equal(out[0].on, false);
  assert.equal(out[1].on, true);
  assert.deepEqual(core.normalizeLayout('śmieci').map((s) => s.id), core.SECTIONS);
});
test('parseLayout: zepsuty zapis daje układ domyślny', () => {
  assert.deepEqual(core.parseLayout('{nie json'), core.defaultLayout());
  assert.deepEqual(core.parseLayout(null), core.defaultLayout());
  assert.deepEqual(core.parseLayout(JSON.stringify([{ id: 'more', on: false }])).map((s) => s.id)[0], 'more');
});
test('moveSection przesuwa o jedno miejsce i nie wychodzi poza listę; toggleSection przełącza', () => {
  const l = core.defaultLayout();
  assert.deepEqual(core.moveSection(l, 'mix', -1).map((s) => s.id), ['continue', 'mix', 'episodes', 'discover', 'more']);
  assert.deepEqual(core.moveSection(l, 'continue', -1).map((s) => s.id), core.SECTIONS);
  assert.deepEqual(core.moveSection(l, 'more', 1).map((s) => s.id), core.SECTIONS);
  assert.deepEqual(core.moveSection(l, 'nie-ma', 1).map((s) => s.id), core.SECTIONS);
  const off = core.toggleSection(l, 'discover');
  assert.equal(off.find((s) => s.id === 'discover').on, false);
  assert.deepEqual(core.visibleOrder(off), ['continue', 'episodes', 'mix', 'more']);
  assert.equal(core.layoutKey('ala'), 'pf-hub-layout:ala');
});
test('sectionOfTitle: miksy, odkrycia i reszta do „Więcej”', () => {
  assert.equal(core.sectionOfTitle('Twoje miksy'), 'mix');
  assert.equal(core.sectionOfTitle('Odkryte dla Ciebie'), 'discover');
  assert.equal(core.sectionOfTitle(' Świeże odkrycia '), 'discover');
  assert.equal(core.sectionOfTitle('Najczęściej słuchane'), 'more');
  assert.equal(core.sectionOfTitle(''), 'more');
});
test('kolumny i szeroki układ: progi 900 i 1400 px, Lite zawsze jedna kolumna', () => {
  assert.equal(core.columns(768), 1);
  assert.equal(core.columns(1024), 2);
  assert.equal(core.columns(1500), 3);
  assert.equal(core.columns(1500, true), 1);
  assert.equal(core.isWide(1024), true);
  assert.equal(core.isWide(768), false);
});

// ── Kontynuuj i miks ──
const entry = (key, kind, at) => ({ key, kind, items: ['x'], at, position: 10, duration: 100 });
test('pickContinue: wyróżniona to pierwsza, mniejsza jest innego rodzaju (podcast kontra muzyka)', () => {
  const r = core.pickContinue([entry('a', 'album', 5), entry('b', 'album', 4), entry('c', 'episode', 3)]);
  assert.equal(r.featured.key, 'a');
  assert.equal(r.secondary.key, 'c');
  const same = core.pickContinue([entry('a', 'episode', 5), entry('b', 'episode', 4)]);
  assert.equal(same.secondary.key, 'b');
  assert.deepEqual(core.pickContinue([]), { featured: null, secondary: null });
  assert.equal(core.pickContinue([entry('a', 'album', 1)]).secondary, null);
  assert.equal(core.pickContinue([{ key: 'z', items: [] }]).featured, null);
});
test('splitMixes używa kolejności wg pory dnia z continue-core', () => {
  const names = ['Dark Mix', 'Chill Mix', 'Happy Mix'];
  const morning = core.splitMixes(names, 'morning', cont.orderMixes);
  assert.equal(morning.main, 'Chill Mix');
  assert.equal(morning.others.length, 2);
  const evening = core.splitMixes(names, 'evening', cont.orderMixes);
  assert.equal(evening.main, 'Dark Mix');
  assert.deepEqual(core.splitMixes([], 'morning', cont.orderMixes), { main: '', others: [] });
  assert.equal(core.splitMixes(names, 'morning', () => { throw new Error('x'); }).main, 'Dark Mix');
});
test('entryProgress', () => {
  assert.equal(core.entryProgress({ position: 25, duration: 100 }), 0.25);
  assert.equal(core.entryProgress({ position: 25, duration: 0 }), 0);
  assert.equal(core.entryProgress(null), 0);
});

// ── stan odcinków ──
test('episodeState: zaczęty, ukończony, odsłuchany wg playCount, nowy', () => {
  const state = { episodes: { 1: { position: 600000, duration: 1800000, completed: false }, 2: { position: 1790000, duration: 1800000, completed: false }, 3: { position: 0, completed: true } } };
  const a = core.episodeState(ep(1), state);
  assert.equal(a.started, true); assert.equal(a.played, false); assert.equal(Math.round(a.progress * 100), 33); assert.equal(a.position, 600);
  const b = core.episodeState(ep(2), state);
  assert.equal(b.completed, true); assert.equal(b.played, true); assert.equal(b.progress, 1);
  assert.equal(core.episodeState(ep(3), state).played, true);
  assert.equal(core.episodeState(ep(4, { playCount: 2 }), state).played, true);
  const fresh = core.episodeState(ep(5), state);
  assert.equal(fresh.played, false); assert.equal(fresh.started, false); assert.equal(fresh.progress, 0);
  assert.equal(core.episodeState(ep(6, { playCount: 1 }), { episodes: { 6: { position: 900000, duration: 1800000 } } }).started, true, 'zaczęty wygrywa z playCount');
  assert.equal(core.episodeState(ep(7), null).played, false);
});
test('unplayedCount, newCount i badgeLabel', () => {
  const songs = [ep(1), ep(2, { playCount: 1 }), ep(3, { createdAt: new Date(NOW - 20 * D).toISOString() })];
  assert.equal(core.unplayedCount(songs, null), 2);
  assert.equal(core.newCount(songs, null, NOW, 7), 1);
  assert.equal(core.badgeLabel(0), '');
  assert.equal(core.badgeLabel(7), '7');
  assert.equal(core.badgeLabel(100), '99+');
  assert.equal(core.badgeLabel(99), '99');
});
test('favoriteShows: subskrybowane i audycje z co najmniej dwoma odsłuchanymi odcinkami', () => {
  const songs = [ep(1, { albumId: 'A', playCount: 1 }), ep(2, { albumId: 'A', playCount: 1 }), ep(3, { albumId: 'B', playCount: 1 }), ep(4, { albumId: 'C' })];
  const fav = core.favoriteShows(songs, { subscriptions: ['C'] });
  assert.deepEqual([...fav].sort(), ['A', 'C']);
  assert.equal(core.favoriteShows([], null).size, 0);
});

// ── nowe odcinki ──
test('newEpisodes: nieodsłuchane z tygodnia, po dwa na audycję, najnowsze pierwsze, z ulubionych', () => {
  const songs = [
    ep(1, { albumId: 'A', createdAt: new Date(NOW - 1 * D).toISOString() }),
    ep(2, { albumId: 'A', createdAt: new Date(NOW - 2 * D).toISOString() }),
    ep(3, { albumId: 'A', createdAt: new Date(NOW - 3 * D).toISOString() }),
    ep(4, { albumId: 'B', createdAt: new Date(NOW - 4 * D).toISOString() }),
    ep(5, { albumId: 'B', createdAt: new Date(NOW - 10 * D).toISOString() }),
    ep(6, { albumId: 'A', createdAt: new Date(NOW - 1 * H).toISOString(), playCount: 1 }),
  ];
  const all = core.newEpisodes(songs, { now: NOW, state: null, favorites: new Set() });
  assert.deepEqual(all.map((s) => s.id), ['1', '2', '4']);
  const fav = core.newEpisodes(songs, { now: NOW, state: null, favorites: new Set(['B']) });
  assert.deepEqual(fav.map((s) => s.id), ['4']);
  assert.equal(core.newEpisodes(songs, { now: NOW, favorites: new Set() }, { limit: 1 }).length, 1);
});

// ── Poranny przegląd ──
function sample() {
  return [
    ep(1, { albumId: 'A', artist: 'Audycja A', duration: 1800, createdAt: new Date(NOW - 5 * H).toISOString() }),
    ep(2, { albumId: 'A', artist: 'Audycja A', duration: 600, createdAt: new Date(NOW - 2 * D).toISOString() }),
    ep(3, { albumId: 'B', artist: 'Audycja B', duration: 1200, createdAt: new Date(NOW - 1 * D).toISOString() }),
    ep(4, { albumId: 'C', artist: 'Audycja C', duration: 3600, createdAt: new Date(NOW - 1 * H).toISOString() }),
    ep(5, { albumId: 'D', artist: 'Audycja D', duration: 900, createdAt: new Date(NOW - 10 * D).toISOString() }),      // za stary
    ep(6, { albumId: 'E', artist: 'Audycja E', duration: 700, createdAt: new Date(NOW - 1 * H).toISOString() }),        // nieulubiona
  ];
}
const FAV = new Set(['A', 'B', 'C', 'D']);
test('morningDigest: po jednym najnowszym na audycję z 3 dni, od najkrótszych, tylko ulubione', () => {
  const d = core.morningDigest(sample(), { now: NOW, state: null, favorites: FAV }, { limitMin: 0 });
  assert.deepEqual(d.items.map((x) => x.id), ['3', '1', '4']);      // A→najnowszy (1, 30 min), B 20 min, C 60 min
  assert.equal(d.count, 3);
  assert.equal(d.totalSec, 1200 + 1800 + 3600);
  assert.equal(d.fallback, false);
});
test('morningDigest: limit czasu odcina dłuższe, ale pierwszy wchodzi zawsze', () => {
  const d = core.morningDigest(sample(), { now: NOW, state: null, favorites: FAV }, { limitMin: 60 });
  assert.deepEqual(d.items.map((x) => x.id), ['3', '1']);       // 20 + 30 min = 50 ≤ 60, a 60-minutowy trzeci się nie mieści
  assert.equal(d.cut, 1);
  assert.deepEqual(core.morningDigest(sample(), { now: NOW, state: null, favorites: FAV }, { limitMin: 45 }).items.map((x) => x.id), ['3']);
  const tiny = core.morningDigest(sample(), { now: NOW, state: null, favorites: FAV }, { limitMin: 20 });
  assert.deepEqual(tiny.items.map((x) => x.id), ['3']);
  const none = core.morningDigest(sample(), { now: NOW, state: null, favorites: FAV }, { limitMin: 1 });
  assert.equal(none.count, 1, 'pierwszy wchodzi nawet ponad limit');
});
test('morningDigest: zaczęty odcinek ma pierwszeństwo przed nowszym i liczy się to, co zostało', () => {
  const state = { episodes: { 2: { position: 300000, duration: 600000, completed: false, updatedAt: NOW - H } } };
  const d = core.morningDigest(sample(), { now: NOW, state, favorites: FAV }, { limitMin: 0 });
  const a = d.items.find((x) => x.albumId === 'A');
  assert.equal(a.id, '2');
  assert.equal(a.started, true);
  assert.equal(a.position, 300);
  assert.equal(a.remaining, 300);
  assert.equal(d.items[0].id, '2', 'zostało 5 min — najkrótszy');
});
test('morningDigest: odsłuchane pomija, a bez znanych ulubionych bierze wszystkie audycje (fallback)', () => {
  const songs = sample().map((s) => (s.id === '3' ? Object.assign({}, s, { playCount: 1 }) : s));
  const d = core.morningDigest(songs, { now: NOW, state: null, favorites: new Set() }, { limitMin: 0 });
  assert.ok(!d.items.some((x) => x.id === '3'));
  assert.equal(d.fallback, true);
  assert.ok(d.items.some((x) => x.id === '6'));
  assert.equal(core.morningDigest([], { now: NOW }, {}).count, 0);
});
test('digestSummary i limity', () => {
  assert.equal(core.digestSummary({ count: 3, totalSec: 38 * 60 }), '3 odcinki · ok. 38 min');
  assert.equal(core.digestSummary({ count: 1, totalSec: 20 * 60 }), '1 odcinek · ok. 20 min');
  assert.equal(core.digestSummary({ count: 5, totalSec: 95 * 60 }), '5 odcinków · ok. 1 godz. 35 min');
  assert.equal(core.digestSummary({ count: 2, totalSec: 120 * 60 }), '2 odcinki · ok. 2 godz.');
  assert.equal(core.digestSummary({ count: 0, totalSec: 0 }), '');
  assert.equal(core.normalizeDigestLimit('30'), 30);
  assert.equal(core.normalizeDigestLimit('0'), 0);
  assert.equal(core.normalizeDigestLimit('999'), 45);
  assert.equal(core.normalizeDigestLimit(null), 45);
  assert.equal(core.digestLimitLabel(0), 'bez limitu');
  assert.equal(core.digestLimitLabel(30), '30 min');
});

// ── strona audycji ──
test('normalizeShowPrefs: poprawne wartości zostają, reszta wraca do domyślnych', () => {
  assert.deepEqual(core.normalizeShowPrefs('{"filter":"unplayed","order":"old"}'), { filter: 'unplayed', order: 'old' });
  assert.deepEqual(core.normalizeShowPrefs('{"filter":"x","order":"y"}'), { filter: 'all', order: 'new' });
  assert.deepEqual(core.normalizeShowPrefs('śmieci'), { filter: 'all', order: 'new' });
  assert.deepEqual(core.normalizeShowPrefs(null), { filter: 'all', order: 'new' });
  assert.equal(core.showPrefsKey('abc'), 'pf-show-prefs:abc');
});
test('filterEpisodes: nieodsłuchane, z rozdziałami i z transkrypcją (tylko znane)', () => {
  const songs = [ep(1), ep(2, { playCount: 1 }), ep(3)];
  assert.deepEqual(core.filterEpisodes(songs, 'all', null).map((s) => s.id), ['1', '2', '3']);
  assert.deepEqual(core.filterEpisodes(songs, 'unplayed', null).map((s) => s.id), ['1', '3']);
  const known = { chapters: { 1: true, 2: false }, transcript: { 3: true } };
  assert.deepEqual(core.filterEpisodes(songs, 'chapters', null, known).map((s) => s.id), ['1']);
  assert.deepEqual(core.filterEpisodes(songs, 'transcript', null, known).map((s) => s.id), ['3']);
  assert.deepEqual(core.filterEpisodes(songs, 'chapters', null, null), []);
});
test('sortEpisodes: najnowsze/najstarsze; probeCandidates: najnowsze niesprawdzone z limitem', () => {
  const songs = [ep(1, { createdAt: new Date(NOW - 3 * D).toISOString() }), ep(2, { createdAt: new Date(NOW - 1 * D).toISOString() }), ep(3, { createdAt: new Date(NOW - 2 * D).toISOString() })];
  assert.deepEqual(core.sortEpisodes(songs, 'new').map((s) => s.id), ['2', '3', '1']);
  assert.deepEqual(core.sortEpisodes(songs, 'old').map((s) => s.id), ['1', '3', '2']);
  assert.deepEqual(core.probeCandidates(songs, { chapters: { 2: true } }, 'chapters', 5), ['3', '1']);
  assert.deepEqual(core.probeCandidates(songs, null, 'transcript', 2), ['2', '3']);
  assert.equal(songs[0].id, '1', 'nie zmienia wejścia');
});
test('playTarget: zaczęty, inaczej najstarszy nieodsłuchany, inaczej najnowszy', () => {
  const songs = [ep(1, { createdAt: new Date(NOW - 3 * D).toISOString(), playCount: 1 }), ep(2, { createdAt: new Date(NOW - 2 * D).toISOString() }), ep(3, { createdAt: new Date(NOW - 1 * D).toISOString() })];
  assert.equal(core.playTarget(songs, null).id, '2');
  const started = { episodes: { 3: { position: 120000, duration: 1800000, updatedAt: 5 } } };
  assert.equal(core.playTarget(songs, started).id, '3');
  const allPlayed = songs.map((s) => Object.assign({}, s, { playCount: 1 }));
  assert.equal(core.playTarget(allPlayed, null).id, '3');
  assert.equal(core.playTarget([], null), null);
});

// ── etykiety ──
test('dayLabel: dziś, wczoraj, dni temu, data', () => {
  const noon = new Date(2026, 11, 4, 12, 0, 0).getTime();
  assert.equal(core.dayLabel(new Date(2026, 11, 4, 6, 0, 0).getTime(), noon), 'Dziś');
  assert.equal(core.dayLabel(new Date(2026, 11, 3, 23, 0, 0).getTime(), noon), 'Wczoraj');
  assert.equal(core.dayLabel(new Date(2026, 11, 1, 9, 0, 0).getTime(), noon), '3 dni temu');
  assert.equal(core.dayLabel(new Date(2026, 10, 20, 9, 0, 0).getTime(), noon), '20 lis');
  assert.equal(core.dayLabel(new Date(2025, 10, 20, 9, 0, 0).getTime(), noon), '20 lis 2025');
  assert.equal(core.dayLabel(0, noon), '');
});
test('durationLabel, remainingLabel, showSubtitle, countLabel', () => {
  assert.equal(core.durationLabel(45 * 60), '45 min');
  assert.equal(core.durationLabel(65 * 60), '1 godz. 5 min');
  assert.equal(core.durationLabel(120 * 60), '2 godz.');
  assert.equal(core.durationLabel(0), '');
  assert.equal(core.remainingLabel({ started: true, position: 600, duration: 1800 }), 'Zostało 20 min');
  assert.equal(core.remainingLabel({ started: true, position: 1790, duration: 1800 }), 'Zostało poniżej minuty');
  assert.equal(core.remainingLabel({ started: false, position: 0, duration: 1800 }), '');
  assert.equal(core.showSubtitle(40, 3), '3 nowe');
  assert.equal(core.showSubtitle(40, 1), '1 nowy');
  assert.equal(core.showSubtitle(40, 5), '5 nowych');
  assert.equal(core.showSubtitle(40, 0), '40 odcinków');
  assert.equal(core.showSubtitle(1, 0), '1 odcinek');
  assert.equal(core.countLabel(3), '3 odcinki');
});

// ── opis bez HTML ──
const text = (paragraphs) => paragraphs.map((p) => p.map((x) => x.v).join('')).join('\n');
test('descriptionParts: akapity, linki http(s) i gołe adresy; znaczniki znikają', () => {
  const html = '<p>Pierwszy <b>akapit</b> z <a href="https://example.com/a?x=1&amp;y=2">linkiem</a>.</p><p>Drugi:<br>wiersz po br &amp; &quot;cytat&quot;</p><ul><li>punkt</li></ul>Goły https://example.org/x. Koniec';
  const p = core.descriptionParts(html);
  assert.equal(text(p), 'Pierwszy akapit z linkiem.\nDrugi:\nwiersz po br & "cytat"\n• punkt\nGoły https://example.org/x. Koniec');
  const link = p[0].find((x) => x.t === 'link');
  assert.equal(link.href, 'https://example.com/a?x=1&y=2');
  assert.equal(link.v, 'linkiem');
  const bare = p[p.length - 1].find((x) => x.t === 'link');
  assert.equal(bare.href, 'https://example.org/x');
});
test('descriptionParts: skrypty, style, zdarzenia i adresy javascript: nie przechodzą', () => {
  const html = '<script>alert(1)</script><style>p{x:y}</style><p onclick="evil()">Tekst <a href="javascript:alert(1)">zły</a> <a href="data:text/html,x">dane</a> <img src=x onerror=alert(1)></p>';
  const p = core.descriptionParts(html);
  assert.equal(text(p), 'Tekst zły dane');
  assert.ok(p.every((para) => para.every((x) => x.t === 'text' || /^https?:/.test(x.href))));
  assert.equal(core.safeHref('javascript:alert(1)'), '');
  assert.equal(core.safeHref('https://a.b/c'), 'https://a.b/c');
});
test('descriptionParts: puste wejście i limity', () => {
  assert.deepEqual(core.descriptionParts(''), []);
  assert.deepEqual(core.descriptionParts(null), []);
  assert.deepEqual(core.descriptionParts('<p> </p>'), []);
  const big = Array.from({ length: 100 }, (_, i) => '<p>akapit ' + i + '</p>').join('');
  assert.ok(core.descriptionParts(big).length <= 40);
  assert.equal(core.decodeEntities('&#322;&#x142;&nbsp;&unknown;'), 'łł &unknown;');
});
