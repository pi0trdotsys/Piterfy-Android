/* notify-core.js: normalizacja odpowiedzi serwera, okno „since”, przeczytane, licznik, wyciszenia, czas względny, grupowanie, trasy. */
const test = require('node:test');
const assert = require('node:assert/strict');
const c = require('./notify-core.js');

const item = (over) => Object.assign({ id: 'a', group: 'episode', title: 'Nowy odcinek', text: 'Raport o stanie świata', at: 1000, target: { type: 'episode', id: 'e1', show: 'Raport o stanie świata' } }, over || {});

test('normalizeItem: poprawna pozycja zachowuje pola, a cel dostaje tylko znane typy', () => {
  const n = c.normalizeItem(item());
  assert.deepEqual(n, { id: 'a', group: 'episode', title: 'Nowy odcinek', text: 'Raport o stanie świata', at: 1000, target: { type: 'episode', id: 'e1', show: 'Raport o stanie świata' } });
  assert.equal(c.normalizeItem(item({ target: { type: 'artist', id: 'x' } })).target, null);
  assert.equal(c.normalizeItem(item({ target: { type: 'album' } })).target, null);
  assert.equal(c.normalizeItem(item({ target: undefined })).target, null);
});

test('normalizeItem: odrzuca brak id, nieznaną grupę i pozycję bez tytułu i tekstu; sam tekst staje się tytułem', () => {
  assert.equal(c.normalizeItem(null), null);
  assert.equal(c.normalizeItem(item({ id: '' })), null);
  assert.equal(c.normalizeItem(item({ group: 'news' })), null);
  assert.equal(c.normalizeItem(item({ title: '', text: '' })), null);
  const only = c.normalizeItem(item({ title: '', text: 'Sam tekst' }));
  assert.equal(only.title, 'Sam tekst');
  assert.equal(only.text, '');
});

test('normalizeItem: ucina długie pola, zwija białe znaki, zły czas daje 0', () => {
  const n = c.normalizeItem(item({ title: 'x'.repeat(500), text: 'a \n  b', at: 'nie' }));
  assert.equal(n.title.length, 160);
  assert.equal(n.text, 'a b');
  assert.equal(n.at, 0);
});

test('normalizeFeed: now, sortowanie od najnowszej i brak powtórzeń po id', () => {
  const feed = c.normalizeFeed({ now: 5000.9, items: [item({ id: 'a', at: 100 }), item({ id: 'b', at: 300 }), item({ id: 'a', at: 200, title: 'nowsza' }), { zly: 1 }] });
  assert.equal(feed.now, 5000);
  assert.deepEqual(feed.items.map((i) => i.id), ['b', 'a']);
  assert.equal(feed.items[1].title, 'nowsza');
  assert.deepEqual(c.normalizeFeed(null), { now: null, items: [] });
  assert.deepEqual(c.normalizeFeed({ items: 'x' }).items, []);
});

test('mergeItems: suma po id, nowsza wersja wygrywa, limit pozycji', () => {
  const merged = c.mergeItems([item({ id: 'a', at: 1 }), item({ id: 'b', at: 2 })], [item({ id: 'a', at: 9, title: 'v2' })], 10);
  assert.deepEqual(merged.map((i) => i.id), ['a', 'b']);
  assert.equal(merged[0].title, 'v2');
  const many = Array.from({ length: 150 }, (_, i) => item({ id: 'x' + i, at: i + 1 }));
  assert.equal(c.mergeItems([], many).length, c.MAX_ITEMS);
  assert.equal(c.mergeItems([], many)[0].id, 'x149');
});

test('normalizeSettings: domyślnie wszystko włączone i nic wyciszone; wartości nie-bool są ignorowane', () => {
  assert.deepEqual(c.normalizeSettings(null), { groups: { episode: true, album: true, discovery: true }, muted: { shows: [], artists: [] } });
  const s = c.normalizeSettings({ groups: { album: false, episode: 'nie', discovery: true }, muted: { shows: ['A', ' a ', 'B', ''], artists: ['X'] } });
  assert.equal(s.groups.album, false);
  assert.equal(s.groups.episode, true);
  assert.deepEqual(s.muted.shows, ['A', 'B']);                 // bez powtórzeń niezależnych od wielkości liter
  assert.deepEqual(s.muted.artists, ['X']);
});

test('muteInfo: odcinek → audycja, album → wykonawca, odkrycie → nic', () => {
  assert.deepEqual(c.muteInfo(item()), { type: 'show', name: 'Raport o stanie świata' });
  assert.deepEqual(c.muteInfo(item({ group: 'album', target: { type: 'album', id: 'al', artist: 'Daft Punk' } })), { type: 'artist', name: 'Daft Punk' });
  assert.equal(c.muteInfo(item({ group: 'discovery', target: { type: 'playlist', id: 'p' } })), null);
  assert.equal(c.muteInfo(item({ target: { type: 'episode', id: 'e1' } })), null);       // bez nazwy audycji nie ma czego wyciszyć
});

test('visibleItems: wyłączona grupa i wyciszona audycja/wykonawca znikają (wielkość liter bez znaczenia)', () => {
  const items = [item({ id: '1' }), item({ id: '2', group: 'album', target: { type: 'album', id: 'al', artist: 'Daft Punk' } }), item({ id: '3', group: 'discovery', target: { type: 'playlist', id: 'p' } })];
  assert.equal(c.visibleItems(items, null).length, 3);
  assert.deepEqual(c.visibleItems(items, c.normalizeSettings({ groups: { album: false } })).map((i) => i.id), ['1', '3']);
  assert.deepEqual(c.visibleItems(items, c.normalizeSettings({ muted: { shows: ['raport o stanie świata'] } })).map((i) => i.id), ['2', '3']);
  assert.deepEqual(c.visibleItems(items, c.normalizeSettings({ muted: { artists: ['DAFT PUNK'] } })).map((i) => i.id), ['1', '3']);
});

test('applyPatch i łatki: przełączenie grupy, wyciszenie i odwołanie', () => {
  let s = c.normalizeSettings(null);
  s = c.applyPatch(s, c.togglePatch('album', false));
  assert.equal(s.groups.album, false);
  s = c.applyPatch(s, c.mutePatch('show', 'Raport', true));
  s = c.applyPatch(s, c.mutePatch('show', 'raport', true));            // to samo, bez powtórzenia
  assert.deepEqual(s.muted.shows, ['raport']);
  s = c.applyPatch(s, c.mutePatch('show', 'RAPORT', false));
  assert.deepEqual(s.muted.shows, []);
  assert.equal(c.togglePatch('nie-ma', true), null);
  assert.equal(c.mutePatch('album', 'X', true), null);
  assert.equal(c.mutePatch('show', '  ', true), null);
  assert.deepEqual(c.mutePatch('artist', 'X', 1), { mute: { type: 'artist', name: 'X', on: true } });
});

test('mutedEntries: audycje przed wykonawcami, z etykietami', () => {
  const e = c.mutedEntries(c.normalizeSettings({ muted: { shows: ['A'], artists: ['B'] } }));
  assert.deepEqual(e.map((x) => x.label), ['Audycja: A', 'Wykonawca: B']);
  assert.deepEqual(c.mutedEntries(null), []);
});

test('przeczytane: markRead, pruneRead (30 dni) i isRead', () => {
  const now = 2_000_000_000;
  let map = c.markRead({}, ['a', 'b', ''], now);
  assert.deepEqual(Object.keys(map).sort(), ['a', 'b']);
  map = c.markRead(map, ['c'], now + 10);
  assert.equal(c.isRead(map, 'c'), true);
  const old = { z: now - c.READ_KEEP_S - 5, y: now - 10, bad: 'x' };
  assert.deepEqual(Object.keys(c.pruneRead(old, now)), ['y']);
});

test('unreadCount i badgeText: licznik tylko widocznych i nieprzeczytanych, znacznik „9+”', () => {
  const items = [item({ id: '1' }), item({ id: '2' }), item({ id: '3', group: 'album', target: { type: 'album', id: 'al', artist: 'X' } })];
  assert.equal(c.unreadCount(items, { 1: 5 }, null), 2);
  assert.equal(c.unreadCount(items, {}, c.normalizeSettings({ groups: { album: false } })), 2);
  assert.equal(c.unreadCount([], {}, null), 0);
  assert.equal(c.badgeText(0), '');
  assert.equal(c.badgeText(7), '7');
  assert.equal(c.badgeText(10), '9+');
});

test('okno since: pierwsze użycie = ostatnie 3 dni; przyszłość i śmieci są odrzucane; zakładka z zapasem', () => {
  const now = 1_800_000_000;
  assert.equal(c.sinceFor('', now), now - c.INITIAL_WINDOW_S);
  assert.equal(c.sinceFor('abc', now), now - c.INITIAL_WINDOW_S);
  assert.equal(c.sinceFor(String(now + 999999), now), now - c.INITIAL_WINDOW_S);
  assert.equal(c.sinceFor('1799990000', now), 1799990000);
  assert.equal(c.nextSince(1799990000, { now: 1800000100 }, now + 100), 1800000100 - c.OVERLAP_S);
  assert.equal(c.nextSince(1799990000, { now: null }, now), 1799990000);                       // bez czasu serwera bez zmian
  assert.equal(c.nextSince(1800000500, { now: 1800000100 }, now + 100), 1800000500);          // zakładka nie cofa się
  assert.equal(c.nextSince(0, { now: now + 10 * 86400 }, now) <= now + 3600, true);            // zły zegar serwera nie ucieka w przyszłość
});

test('feedUrl: since i limit w zakresie; settingsUrl', () => {
  assert.equal(c.feedUrl(1700000000.7, 500), '/piterfy-api/notify/feed?since=1700000000&limit=50');
  assert.equal(c.feedUrl('x', 0), '/piterfy-api/notify/feed?since=0&limit=50');
  assert.equal(c.feedUrl(5, 10), '/piterfy-api/notify/feed?since=5&limit=10');
  assert.equal(c.settingsUrl(), '/piterfy-api/notify/settings');
});

test('klucze w localStorage są osobne dla kont', () => {
  assert.equal(c.sinceKey('anna'), 'pf-nf-since:anna');
  assert.notEqual(c.readKey('anna'), c.readKey('jan'));
  assert.equal(c.cacheKey(''), 'pf-nf-cache:_');
});

test('pamięć lokalna: serializeCache mieści się w limicie, parseCache toleruje śmieci, parseRead zwraca obiekt', () => {
  const items = Array.from({ length: 100 }, (_, i) => item({ id: 'x' + i, at: i + 1, text: 't'.repeat(390), title: 'T'.repeat(150) }));
  const text = c.serializeCache(items);
  assert.ok(text.length <= c.CACHE_BYTES);
  assert.ok(c.parseCache(text).length >= 5);
  assert.deepEqual(c.parseCache('nie json'), []);
  assert.deepEqual(c.parseCache('{"a":1}'), []);
  assert.deepEqual(c.parseRead('[1]'), {});
  assert.deepEqual(c.parseRead('{"a":5}'), { a: 5 });
  assert.deepEqual(c.parseRead(null), {});
});

test('odpytywanie: 5 min, w Lite 10 min; powrót na kartę odświeża po minucie', () => {
  assert.equal(c.pollInterval(false), 300000);
  assert.equal(c.pollInterval(true), 600000);
  assert.ok(c.firstDelay(true) > c.firstDelay(false));
  assert.equal(c.shouldRefreshOnFocus(0, 1000), true);
  assert.equal(c.shouldRefreshOnFocus(1000, 1000 + 30000), false);
  assert.equal(c.shouldRefreshOnFocus(1000, 1000 + 60000), true);
});

test('relativeTime po polsku', () => {
  const now = 1_800_000_000;
  assert.equal(c.relativeTime(now - 20, now), 'teraz');
  assert.equal(c.relativeTime(now - 5 * 60, now), '5 min temu');
  assert.equal(c.relativeTime(now - 2 * 3600 - 10, now), '2 godz. temu');
  assert.equal(c.relativeTime(now - 86400 - 10, now), 'wczoraj');
  assert.equal(c.relativeTime(now - 3 * 86400 - 10, now), '3 dni temu');
  assert.match(c.relativeTime(now - 9 * 86400, now), /^\d{2}\.\d{2}\.\d{4}$/);
  assert.equal(c.relativeTime(0, now), '');
  assert.equal(c.relativeTime(now + 500, now), 'teraz');                    // zegar serwera przed zegarem przeglądarki
});

test('groupItems: stała kolejność grup, tylko niepuste', () => {
  const items = [item({ id: '1', group: 'discovery', target: { type: 'playlist', id: 'p' } }), item({ id: '2' }), item({ id: '3' })];
  const g = c.groupItems(items);
  assert.deepEqual(g.map((s) => s.group), ['episode', 'discovery']);
  assert.equal(g[0].label, 'Nowe odcinki');
  assert.equal(g[0].items.length, 2);
  assert.deepEqual(c.groupItems([]), []);
});

test('routeFor: album i playlista → trasa Navidrome, odcinek → odtwarzanie, reszta null', () => {
  assert.deepEqual(c.routeFor({ type: 'album', id: 'al 1' }), { hash: '#/album/al%201/show' });
  assert.deepEqual(c.routeFor({ type: 'playlist', id: 'p1' }), { hash: '#/playlist/p1/show' });
  assert.deepEqual(c.routeFor({ type: 'episode', id: 'e1' }), { play: 'e1', hash: '#/podcasty' });
  assert.equal(c.routeFor(null), null);
  assert.equal(c.routeFor({ type: 'artist', id: 'x' }), null);
  assert.equal(c.routeFor({ type: 'album' }), null);
});
