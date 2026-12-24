/* hub.js w udawanej przeglądarce (bez jsdom): „Teraz dla Ciebie” (układ sekcji, Kontynuuj, Nowe odcinki, Miks dnia, Więcej, „Układ”), „Poranny przegląd”,
 * Podcasty (siatka ze znaczkami), strona audycji (filtry, sortowanie, szczegóły, opis tylko jako tekst) oraz podłączenie w piterfy.js i zasady Safari 15 / Lite. */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = (f) => fs.readFileSync(path.join(__dirname, f), 'utf8');
const HUBCORE = read('hub-core.js');
const CONTCORE = read('continue-core.js');
const UXCORE = read('podcast-ux-core.js');
const TRCORE = read('transcript-core.js');
const SOURCE = read('hub.js');

// ── mały udawany DOM ──
class Text {
  constructor(value) { this.nodeType = 3; this.nodeValue = String(value); this.parentNode = null; }
  get textContent() { return this.nodeValue; }
}
const matchOne = (node, sel) => {
  if (!node || node.nodeType !== 1) return false;
  const m = /^([a-z0-9]+)?((?:\.[\w-]+)*)((?:\[[^\]]+\])*)$/i.exec(sel.trim());
  if (!m) return false;
  if (m[1] && node.tag !== m[1].toLowerCase()) return false;
  for (const c of (m[2] || '').split('.').filter(Boolean)) if (!node.classList.contains(c)) return false;
  for (const a of (m[3] || '').match(/\[[^\]]+\]/g) || []) {
    const [, name, value] = /^\[([\w-]+)(?:="([^"]*)")?\]$/.exec(a);
    const got = node.getAttribute(name);
    if (got === null || (value !== undefined && got !== value)) return false;
  }
  return true;
};
class El {
  constructor(tag) {
    this.nodeType = 1; this.tag = tag; this.tagName = tag.toUpperCase(); this.children = []; this.parentNode = null; this.attrs = {}; this.listeners = [];
    this.hidden = false; this.className = ''; this.style = {}; this.value = ''; this.disabled = false; this.open = false; this.isConnected = true; this.checked = false;
    const self = this;
    this.classList = {
      add: (c) => { if (!self.classList.contains(c)) self.className = (self.className + ' ' + c).trim(); },
      remove: (c) => { self.className = self.className.split(/\s+/).filter((x) => x && x !== c).join(' '); },
      toggle: (c, force) => { const on = force === undefined ? !self.classList.contains(c) : !!force; if (on) self.classList.add(c); else self.classList.remove(c); return on; },
      contains: (c) => self.className.split(/\s+/).includes(c),
    };
  }
  get textContent() { return this.children.map((c) => c.textContent).join(''); }
  set textContent(v) { this.children = []; if (v) this.appendChild(new Text(v)); }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; }
  removeAttribute(k) { delete this.attrs[k]; }
  appendChild(c) { if (c.parentNode) c.parentNode.children.splice(c.parentNode.children.indexOf(c), 1); c.parentNode = this; this.children.push(c); return c; }
  append(...cs) { cs.forEach((c) => this.appendChild(typeof c === 'string' ? new Text(c) : c)); }
  insertBefore(c, ref) { if (c.parentNode) c.parentNode.children.splice(c.parentNode.children.indexOf(c), 1); c.parentNode = this; const i = this.children.indexOf(ref); if (i < 0) this.children.push(c); else this.children.splice(i, 0, c); return c; }
  replaceChildren(...cs) { this.children.forEach((c) => { c.parentNode = null; }); this.children = []; cs.forEach((c) => this.appendChild(c)); }
  replaceWith(n) { const p = this.parentNode; if (!p) return; const i = p.children.indexOf(this); if (n.parentNode) n.parentNode.children.splice(n.parentNode.children.indexOf(n), 1); n.parentNode = p; p.children.splice(p.children.indexOf(this), 1, n); this.parentNode = null; }
  remove() { if (this.parentNode) this.parentNode.children.splice(this.parentNode.children.indexOf(this), 1); this.parentNode = null; this.isConnected = false; }
  closest(sel) { for (let x = this; x; x = x.parentNode) if (matchOne(x, sel)) return x; return null; }
  matches(sel) { return matchOne(this, sel); }
  querySelectorAll(sel) { const out = []; const walk = (n) => n.children.forEach((c) => { if (c.nodeType === 1) { if (matchOne(c, sel)) out.push(c); walk(c); } }); walk(this); return out; }
  querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
  addEventListener(type, fn) { this.listeners.push({ type, fn }); }
  showModal() { this.open = true; }
  close() { this.open = false; this.listeners.filter((l) => l.type === 'close').forEach((l) => l.fn({})); }
  click() { dispatch(this, 'click', {}); }
}
function dispatch(target, type, init) {
  const ev = Object.assign({ type, target, defaultPrevented: false, stopped: false, preventDefault() { this.defaultPrevented = true; }, stopPropagation() { this.stopped = true; } }, init || {});
  for (let x = target; x && !ev.stopped; x = x.parentNode) x.listeners.filter((l) => l.type === type).forEach((l) => { if (!ev.stopped) l.fn(ev); });
  return ev;
}

const NOW = Date.now();
const H = 3600000, D = 86400000;
const iso = (ms) => new Date(ms).toISOString();
const ep = (id, albumId, extra) => Object.assign({ id: String(id), title: 'Odcinek ' + id, artist: 'Audycja ' + albumId, album: 'Audycja ' + albumId, albumId, coverArt: 'al-' + albumId, duration: 1800, createdAt: iso(NOW - 2 * H), playCount: 0 }, extra || {});
const SONGS = [
  ep(1, 'A', { duration: 1800, createdAt: iso(NOW - 3 * H) }),
  ep(2, 'A', { duration: 600, createdAt: iso(NOW - 2 * D), comment: '<p>Opis <b>pogrubiony</b> i <a href="https://example.com/x">link</a></p><script>window.evil=1</script><p><a href="javascript:window.evil=2">zły</a></p>' }),
  ep(3, 'B', { duration: 1200, createdAt: iso(NOW - 1 * D) }),
  ep(4, 'B', { duration: 1200, createdAt: iso(NOW - 30 * D), playCount: 1 }),
  ep(5, 'C', { duration: 3000, createdAt: iso(NOW - 1 * H) }),
];
const SHOWS = [{ id: 'A', name: 'Audycja A', coverArt: 'al-A', songCount: 2 }, { id: 'B', name: 'Audycja B', coverArt: 'al-B', songCount: 2 }, { id: 'C', name: 'Audycja C', coverArt: 'al-C', songCount: 1 }];

function makeEnv(options) {
  const opts = options || {};
  const storage = new Map(Object.entries(Object.assign({ username: 'ala', token: 'tok' }, opts.storage || {})));
  const calls = { fetch: [], plays: [], toast: [], transcriptOpen: 0, queued: [] };
  const intervals = [];
  const routes = Object.assign({
    'POST /piterfy-api/connect/library': { episodes: opts.episodes || {}, subscriptions: opts.subscriptions || ['A', 'B'] },
  }, opts.routes || {});
  const root = new El('html');
  root.hasAttribute = (k) => k in (opts.rootAttrs || {});
  const body = new El('body'), head = new El('head');
  const document = {
    documentElement: root, body, head, currentScript: null,
    createElement: (tag) => new El(tag), createTextNode: (t) => new Text(t),
    getElementById: (id) => { const f = (n) => { if (n.nodeType === 1 && n.id === id) return n; for (const c of n.children || []) { const r = c.nodeType === 1 ? f(c) : null; if (r) return r; } return null; }; return f(head) || f(body); },
    querySelector: (sel) => body.querySelector(sel), querySelectorAll: (sel) => body.querySelectorAll(sel), addEventListener() {},
  };
  const ctx = {
    document, console, URL, URLSearchParams, AbortController, Promise, setImmediate, Date, Math, JSON, Array, Set, Map, Number, String, Object, location: { href: 'https://x/', hash: opts.hash || '' },
    innerWidth: opts.width || 1280,
    AbortSignal: { timeout: () => undefined },
    localStorage: { getItem: (k) => (storage.has(k) ? storage.get(k) : null), setItem: (k, v) => { storage.set(k, String(v)); }, removeItem: (k) => { storage.delete(k); } },
    fetch: (url, init) => {
      const method = (init && init.method) || 'GET';
      calls.fetch.push({ url: String(url), method, body: init && init.body ? JSON.parse(init.body) : null });
      let reply = routes[method + ' ' + String(url)];
      if (typeof reply === 'function') reply = reply(calls.fetch[calls.fetch.length - 1]);
      if (reply === undefined) return Promise.resolve({ ok: false, status: 404, json: () => Promise.reject(new Error('404')) });
      return Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve(reply) });
    },
    setTimeout: () => 1, clearTimeout: () => {}, setInterval: (fn, ms) => { intervals.push({ fn, ms }); return intervals.length; },
    PiterfyFeel: { toast: (o) => { calls.toast.push(o); return null; } },
    PiterfyStatus: { toast: (o) => { calls.toast.push(o); return null; } },   // jedno wspólne wejście komunikatów (status.js)
    PiterfyLibrary: { play: (songs, index, position) => { calls.plays.push({ ids: JSON.parse(JSON.stringify(songs.map((s) => s.id))), index, position }); return Promise.resolve(); } },
    PiterfyListen: { add: (songs) => { calls.queued.push(JSON.parse(JSON.stringify(songs.map((s) => s.id)))); return songs.length; } },
    PiterfyTranscript: { open: () => { calls.transcriptOpen += 1; } },
    PiterfyPlayback: { current: () => (opts.playingId ? { id: opts.playingId } : null) },
    PiterfyPodcastData: {
      songs: () => Promise.resolve(opts.songs || SONGS), shows: () => opts.shows || SHOWS, ready: () => Promise.resolve(),
      cover: (id, size) => '/rest/getCoverArt?id=' + id + '&size=' + size, subsonic: () => Promise.resolve({}),
    },
    PiterfyContinue: { entries: () => opts.entries || [] },
    __pfHour: opts.hour == null ? 8 : opts.hour,
  };
  ctx.window = ctx;
  vm.createContext(ctx);
  vm.runInContext(HUBCORE, ctx);
  vm.runInContext(CONTCORE, ctx);
  vm.runInContext(UXCORE, ctx);
  vm.runInContext(TRCORE, ctx);
  vm.runInContext(SOURCE, ctx);
  const flush = async () => { for (let i = 0; i < 8; i++) await new Promise((r) => setImmediate(r)); };
  return { ctx, document, calls, storage, routes, intervals, flush, hub: ctx.PiterfyHub, root };
}

const card = (title, href) => {
  const a = new El('a'); a.className = 'pf-card'; a.setAttribute('href', href || '#/playlist/' + title);
  const t = new El('span'); t.className = 'pf-card-title'; t.textContent = title; a.appendChild(t);
  return a;
};
function section(title, cards, cls) {
  const s = new El('section'); s.className = 'pf-sec' + (cls ? ' ' + cls : '');
  const head = new El('div'); head.className = 'pf-sec-head'; const left = new El('div'); const h = new El('h2'); h.textContent = title; left.appendChild(h); head.appendChild(left); s.appendChild(head);
  const row = new El('div'); row.className = 'pf-row'; (cards || []).forEach((c) => row.appendChild(c)); s.appendChild(row);
  return s;
}
function homeBox(env, extra) {
  const box = new El('div'); box.className = 'pf-home'; box.setAttribute('data-pf-page', 'start');
  const head = new El('header'); head.className = 'pf-home-head'; const h1 = new El('h1'); h1.className = 'pf-hello'; h1.textContent = 'Dzień dobry'; head.appendChild(h1); box.appendChild(head);
  const tiles = new El('div'); tiles.className = 'pf-tiles'; box.appendChild(tiles);
  box.appendChild(section('Twoje miksy', [card('Dark Mix'), card('Chill Mix'), card('Happy Mix')]));
  box.appendChild(section('Odkryte dla Ciebie', [card('Odkrywaj')]));
  box.appendChild(section('Świeże odkrycia', [card('Nowy utwór')]));
  box.appendChild(section('Najczęściej słuchane', [card('Album 1')]));
  box.appendChild(section('Nowe w bibliotece', [card('Album 2')]));
  if (extra) extra(box);
  env.document.body.appendChild(box);
  return box;
}
const hubOf = (box) => box.children.find((n) => n.classList && n.classList.contains('pf-hub'));
const secs = (wrap) => wrap.children.filter((n) => n.nodeType === 1).map((n) => n.getAttribute('data-hub'));
const texts = (node, sel) => node.querySelectorAll(sel).map((n) => n.textContent);
const hrefOf = (n) => n.getAttribute('href') || n.href;
const plain = (v) => JSON.parse(JSON.stringify(v));
const entryEp = { key: 'ep:9', kind: 'episode', title: 'Zaczęty odcinek', sub: 'Audycja A', coverId: '9', items: ['9'], index: 0, position: 600, duration: 1800, at: NOW, source: 'local' };
const entryAlbum = { key: 'al:7', kind: 'album', title: 'Album siedem', sub: 'Utwór 2 z 10', coverId: '70', items: ['70', '71', '72'], index: 1, position: 30, duration: 200, at: NOW - H, source: 'local' };

// ── strona startowa ──
test('Teraz dla Ciebie: sekcje w stałej kolejności, półki przeniesione (nie skopiowane), reszta w „Więcej”', async () => {
  const env = makeEnv({ entries: [entryEp, entryAlbum] });
  const box = homeBox(env);
  env.hub.paintHome(box);
  await env.flush();
  const wrap = hubOf(box);
  assert.ok(wrap, 'jest kontener');
  assert.deepEqual(secs(wrap), ['continue', 'episodes', 'mix', 'discover', 'more']);
  // poza nagłówkiem w pudełku nie zostały luźne półki
  assert.deepEqual(box.children.filter((n) => n.nodeType === 1).map((n) => n.className.split(' ')[0]), ['pf-home-head', 'pf-hub']);
  const discover = wrap.querySelector('.pf-hub-discover');
  assert.deepEqual(texts(discover, 'h2'), ['Odkryte dla Ciebie', 'Świeże odkrycia']);
  const more = wrap.querySelector('.pf-hub-more');
  assert.deepEqual(texts(more, 'h2'), ['Najczęściej słuchane', 'Nowe w bibliotece']);
  assert.ok(more.querySelector('.pf-tiles'), 'kafelki skrótów trafiły do „Więcej”');
  assert.equal(box.querySelectorAll('.pf-hub-layout-btn').length, 1, 'przycisk „Układ”');
});
test('Kontynuuj: wyróżniona karta z paskiem postępu i mniejsza drugiego rodzaju; stuknięcie wznawia od pozycji', async () => {
  const env = makeEnv({ entries: [entryEp, entryAlbum] });
  const box = homeBox(env);
  env.hub.paintHome(box);
  const wrap = hubOf(box);
  const cont = wrap.querySelector('.pf-hub-continue');
  const cards = cont.querySelectorAll('.pf-hub-cont');
  assert.equal(cards.length, 2);
  assert.ok(cards[0].classList.contains('pf-hub-cont-big'));
  assert.match(cards[0].textContent, /Zaczęty odcinek/);
  assert.match(cards[0].textContent, /zostało 20 min/);
  assert.equal(cards[0].querySelectorAll('.pf-hub-bar-fill')[0].style.width, '33%');
  assert.match(cards[1].textContent, /Album siedem/);
  dispatch(cards[1], 'click', {});
  assert.deepEqual(plain(env.calls.plays[0]), { ids: ['70', '71', '72'], index: 1, position: 30 });
  dispatch(cards[0], 'click', {});
  assert.deepEqual(plain(env.calls.plays[1]), { ids: ['9'], index: 0, position: 600 });
});
test('Kontynuuj nie pojawia się, gdy nie ma czego wznowić, a pozostałe sekcje zostają', async () => {
  const env = makeEnv({ entries: [] });
  const box = homeBox(env);
  env.hub.paintHome(box);
  assert.ok(!secs(hubOf(box)).includes('continue'));
});
test('Miks dnia: rano wyróżniony spokojny miks, reszta jako chipy z linkami; oryginalna półka znika', async () => {
  const env = makeEnv({ hour: 8 });
  const box = homeBox(env);
  env.hub.paintHome(box);
  const mix = hubOf(box).querySelector('.pf-hub-mix');
  const feature = mix.querySelector('.pf-hub-mix-feature');
  assert.match(feature.textContent, /Chill Mix/);
  assert.equal(hrefOf(feature), '#/playlist/Chill Mix');
  const chips = mix.querySelectorAll('.pf-hub-chip');
  assert.equal(chips.length, 2);
  assert.ok(chips.every((c) => hrefOf(c).indexOf('#/playlist/') === 0));
  assert.ok(!box.querySelectorAll('h2').some((h) => h.textContent === 'Twoje miksy' && !hubOf(box).contains(h)), 'bez duplikatu półki');
  const evening = makeEnv({ hour: 21 });
  const box2 = homeBox(evening);
  evening.hub.paintHome(box2);
  assert.match(hubOf(box2).querySelector('.pf-hub-mix-feature').textContent, /Dark Mix/);
});
test('Nowe odcinki: wiersze z ulubionych audycji i karta „Poranny przegląd” z podsumowaniem', async () => {
  const env = makeEnv({ storage: { 'pf-digest-limit': '60' } });
  const box = homeBox(env);
  env.hub.paintHome(box);
  await env.flush();
  const sec = hubOf(box).querySelector('.pf-hub-episodes');
  assert.equal(sec.hidden, false);
  const rows = sec.querySelectorAll('.pf-hub-ep');
  assert.deepEqual(rows.map((r) => r.getAttribute('data-ep')), ['1', '3', '2'], 'ulubione A i B, najnowsze pierwsze; odsłuchany 4 i nieulubione C pominięte');
  assert.ok(rows.every((r) => !r.classList.contains('pf-hub-ep-done')));
  const digest = sec.querySelector('.pf-digest');
  assert.equal(digest.hidden, false);
  assert.match(digest.querySelector('.pf-digest-summary').textContent, /^2 odcinki · ok\. 50 min/);
  // wiersz: ▶ gra odcinek
  dispatch(rows[0].querySelectorAll('button')[0], 'click', {});
  await env.flush();
  assert.deepEqual(plain(env.calls.plays[0]), { ids: ['1'], index: 0, position: 0 });
});
test('Poranny przegląd: kolejka od najkrótszych, limit z zapamiętanego wyboru, wznowienie pierwszego od pozycji', async () => {
  const env = makeEnv({ episodes: { 2: { position: 300000, duration: 600000, completed: false, updatedAt: NOW - H } } });
  const box = homeBox(env);
  env.hub.paintHome(box);
  await env.flush();
  const digest = hubOf(box).querySelector('.pf-digest');
  const play = digest.querySelector('.pf-digest-play');
  dispatch(play, 'click', {});
  await env.flush();
  assert.equal(env.calls.plays.length, 1);
  assert.deepEqual(plain(env.calls.plays[0].ids), ['2', '3'], 'A: zaczęty 2 (zostało 5 min), B: 3 (20 min)');
  assert.equal(env.calls.plays[0].position, 300);
  assert.ok(env.calls.toast.some((x) => /odcinki · ok\. 25 min/.test(x.text)));
  // limit 20 min
  const select = digest.querySelector('.pf-digest-limit');
  select.value = '20';
  select.listeners.filter((l) => l.type === 'change').forEach((l) => l.fn({}));
  assert.equal(env.storage.get('pf-digest-limit'), '20');
  assert.match(digest.querySelector('.pf-digest-summary').textContent, /^1 odcinek · ok\. 5 min/);
});
test('Poranny przegląd bez kandydatów mówi o tym i niczego nie gra', async () => {
  const env = makeEnv({ songs: [ep(4, 'B', { playCount: 1 })] });
  const box = homeBox(env);
  env.hub.paintHome(box);
  await env.flush();
  const sec = hubOf(box).querySelector('.pf-hub-episodes');
  assert.equal(sec.hidden, true, 'bez nowych odcinków sekcja się chowa');
  assert.equal(env.calls.plays.length, 0);
});
test('Układ: wyłączenie i zmiana kolejności sekcji zapisują się i przebudowują stronę bez gubienia półek', async () => {
  const env = makeEnv({ entries: [entryEp] });
  const box = homeBox(env);
  env.hub.paintHome(box);
  await env.flush();
  const layoutBtn = box.querySelector('.pf-hub-layout-btn');
  dispatch(layoutBtn, 'click', {});
  const dialog = env.document.body.querySelector('dialog');
  assert.ok(dialog && dialog.open, 'okno układu');
  assert.equal(dialog.querySelectorAll('[data-layout-toggle]').length, 5);
  // wyłącz „Odkrycia”
  const toggle = dialog.querySelector('[data-layout-toggle="discover"]');
  toggle.checked = false;
  toggle.listeners.filter((l) => l.type === 'change').forEach((l) => l.fn({}));
  let wrap = hubOf(box);
  assert.equal(wrap.querySelector('.pf-hub-discover').hidden, true);
  assert.deepEqual(JSON.parse(env.storage.get('pf-hub-layout:ala')).find((s) => s.id === 'discover'), { id: 'discover', on: false });
  // przesuń „Miks dnia” wyżej niż „Nowe odcinki”
  const up = dialog.querySelector('[data-layout-up="mix"]');
  dispatch(up, 'click', {});
  wrap = hubOf(box);
  assert.deepEqual(secs(wrap), ['continue', 'mix', 'episodes', 'discover', 'more']);
  assert.deepEqual(texts(wrap.querySelector('.pf-hub-more'), 'h2'), ['Najczęściej słuchane', 'Nowe w bibliotece'], 'półki z „Więcej” wciąż są');
  // domyślne
  dispatch(dialog.querySelector('[data-layout="reset"]'), 'click', {});
  assert.deepEqual(secs(hubOf(box)), ['continue', 'episodes', 'mix', 'discover', 'more']);
  assert.equal(env.storage.has('pf-hub-layout:ala') ? env.storage.get('pf-hub-layout:ala') : null, null);
});
test('nowa półka dołożona później (np. przez inny moduł) trafia do „Więcej”, a ponowne rysowanie nie dubluje sekcji', async () => {
  const env = makeEnv({});
  const box = homeBox(env);
  env.hub.paintHome(box);
  box.appendChild(section('Nowości od Twoich artystów', [card('X')]));    // „Odkrycia”
  box.appendChild(section('Własna półka', [card('Y')]));                 // „Więcej”
  env.hub.paintHome(box);
  env.hub.paintHome(box);
  const wrap = hubOf(box);
  assert.equal(box.children.filter((n) => n.classList && n.classList.contains('pf-hub')).length, 1);
  assert.ok(texts(wrap.querySelector('.pf-hub-discover'), 'h2').includes('Nowości od Twoich artystów'));
  assert.ok(texts(wrap.querySelector('.pf-hub-more'), 'h2').includes('Własna półka'));
});
test('szkielet i błąd strony startowej nie są przestawiane', () => {
  const env = makeEnv({});
  const box = homeBox(env, (b) => { const sk = new El('div'); sk.className = 'pf-skeleton'; b.appendChild(sk); });
  env.hub.paintHome(box);
  assert.equal(hubOf(box), undefined);
});

// ── Podcasty ──
test('Podcasty: siatka audycji ze znaczkiem nieodsłuchanych, podpisem „nowe” i kartą przeglądu', async () => {
  const env = makeEnv({});
  const box = new El('div'); env.document.body.appendChild(box);
  env.hub.renderPodcasts(box, { shows: SHOWS });
  assert.equal(box.querySelectorAll('.pf-card').length, 3);
  assert.ok(box.querySelectorAll('.pf-card').every((c) => hrefOf(c).indexOf('#/audycja/') === 0));
  assert.ok(box.querySelector('.pf-listen-slot'), 'miejsce na „Do posłuchania” z podcast.js');
  await env.flush();
  const badges = box.querySelectorAll('.pf-hub-badge');
  const byShow = Object.fromEntries(badges.map((b) => [b.getAttribute('data-badge'), b]));
  assert.equal(byShow.A.textContent, '2'); assert.equal(byShow.A.hidden, false);
  assert.equal(byShow.B.textContent, '1');
  assert.equal(byShow.C.textContent, '1');
  assert.match(box.querySelectorAll('.pf-card')[0].textContent, /2 nowe/);
  assert.equal(box.querySelectorAll('.pf-digest').length, 1);
});
test('Podcasty bez audycji pokazują wyjaśnienie', () => {
  const env = makeEnv({});
  const box = new El('div');
  env.hub.renderPodcasts(box, { shows: [] });
  assert.match(box.textContent, /Brak podcastów/);
});

// ── strona audycji ──
async function showPage(env, id) {
  const d = await env.hub.loadShow('#/audycja/' + id);
  const box = new El('div'); box.className = 'pf-home'; env.document.body.appendChild(box);
  env.hub.renderShow(box, d);
  return { box, d };
}
test('loadShow: audycja z odcinkami i stanem; nieznana audycja daje błąd po polsku', async () => {
  const env = makeEnv({});
  const d = await env.hub.loadShow('#/audycja/A');
  assert.equal(d.show.name, 'Audycja A');
  assert.equal(d.songs.length, 2);
  assert.ok(d.sig.indexOf('A|2|2') === 0);
  await assert.rejects(() => env.hub.loadShow('#/audycja/NIE_MA'), /Nie znaleziono audycji/);
  await assert.rejects(() => env.hub.loadShow('#/inne'), /Nie znaleziono audycji/);
});
test('strona audycji: filtry z licznikami, sortowanie i przycisk „Odtwórz” zapamiętane per audycja', async () => {
  const env = makeEnv({ episodes: { 2: { position: 300000, duration: 600000, completed: false, updatedAt: 1 } }, width: 700 });
  const { box } = await showPage(env, 'A');
  const chips = box.querySelectorAll('.pf-hub-chip-btn');
  assert.match(chips[0].textContent, /Wszystkie \(2\)/);
  assert.match(chips[1].textContent, /Nieodsłuchane \(2\)/);
  assert.equal(chips.length, 4);
  // „Odtwórz”/„Wznów”: zaczęty odcinek 2
  const play = box.querySelector('.pf-hub-show-actions').querySelectorAll('button')[0];
  assert.equal(play.textContent, '▶ Wznów');
  assert.equal(play.getAttribute('data-ep'), '2');
  // wiersze: pasek postępu przy zaczętym, podpis „Zostało”
  const rows = box.querySelectorAll('.pf-hub-ep');
  assert.deepEqual(rows.map((r) => r.getAttribute('data-ep')), ['1', '2']);
  assert.match(rows[1].textContent, /Zostało 5 min/);
  assert.equal(rows[1].querySelectorAll('.pf-hub-bar-fill')[0].style.width, '50%');
  // sortowanie najstarsze
  const sort = box.querySelector('.pf-hub-sort');
  sort.value = 'old';
  sort.listeners.filter((l) => l.type === 'change').forEach((l) => l.fn({}));
  assert.deepEqual(JSON.parse(env.storage.get('pf-show-prefs:A')), { filter: 'all', order: 'old' });
  assert.deepEqual(box.querySelectorAll('.pf-hub-ep').map((r) => r.getAttribute('data-ep')), ['2', '1']);
  // filtr „Nieodsłuchane” zapamiętany osobno dla audycji
  dispatch(box.querySelectorAll('.pf-hub-chip-btn')[1], 'click', {});
  assert.equal(JSON.parse(env.storage.get('pf-show-prefs:A')).filter, 'unplayed');
  assert.equal(env.storage.has('pf-show-prefs:B'), false);
});
test('strona audycji: ukończone odcinki są przygaszone z ✓, a filtr bez wyników ma „Wyczyść filtry”', async () => {
  const env = makeEnv({ episodes: { 1: { position: 1790000, duration: 1800000, completed: true } }, width: 700 });
  const { box } = await showPage(env, 'A');
  const done = box.querySelector('.pf-hub-ep-done');
  assert.equal(done.getAttribute('data-ep'), '1');
  assert.match(done.textContent, /✓/);
  env.storage.set('pf-show-prefs:A', JSON.stringify({ filter: 'transcript', order: 'new' }));
  const { box: box2 } = await showPage(env, 'A');
  assert.equal(box2.querySelectorAll('.pf-hub-ep').length, 0);
  const clear = box2.querySelectorAll('button').find((b) => b.textContent === 'Wyczyść filtry');
  assert.ok(clear, 'jest „Wyczyść filtry”');
  dispatch(clear, 'click', {});
  assert.equal(JSON.parse(env.storage.get('pf-show-prefs:A')).filter, 'all');
});
test('szczegóły odcinka na wąskim ekranie: okno z opisem jako TEKST (bez skryptów i javascript:), spisem treści i podglądem transkrypcji', async () => {
  const env = makeEnv({
    width: 700,
    routes: {
      'GET /piterfy-api/podcast/2/chapters': { chapters: [{ start: 0, title: 'Wstęp' }, { start: 120, title: 'Temat', source: 'notes' }] },
      'GET /piterfy-api/transcript/2': { v: 1, language: 'pl', timed: true, segments: [{ s: 0, e: 4, t: 'Dzień dobry państwu.' }, { s: 4, e: 9, t: 'Zaczynamy.' }] },
    },
  });
  const { box } = await showPage(env, 'A');
  dispatch(box.querySelectorAll('.pf-hub-ep-main')[1], 'click', {});
  await env.flush();
  const dialog = env.document.body.querySelector('dialog');
  assert.ok(dialog && dialog.open, 'okno szczegółów');
  const desc = dialog.querySelector('.pf-hub-desc');
  assert.match(desc.textContent, /Opis pogrubiony i link/);
  assert.ok(!/script|evil/.test(desc.textContent.replace(/zły/, '')), 'skrypt nie trafił do tekstu');
  const links = desc.querySelectorAll('a');
  assert.deepEqual(plain(links.map((a) => a.getAttribute('href') || a.href)), ['https://example.com/x']);
  assert.equal(env.ctx.evil, undefined);
  const chapters = dialog.querySelector('.pf-hub-chapters');
  assert.equal(chapters.hidden, false);
  assert.deepEqual(texts(chapters, '.pf-hub-chapter-title'), ['Wstęp', 'Temat']);
  assert.match(chapters.textContent, /automatyczny/);
  // stuknięcie rozdziału: odtwarza od jego początku
  dispatch(chapters.querySelectorAll('.pf-hub-chapter')[1], 'click', {});
  await env.flush();
  assert.deepEqual(plain(env.calls.plays[0]), { ids: ['2'], index: 0, position: 120 });
  const tr = dialog.querySelector('.pf-hub-transcript');
  assert.equal(tr.hidden, false);
  assert.equal(tr.querySelectorAll('.pf-hub-tr-line').length, 2);
  // „Otwórz pełną”: gra odcinek i otwiera transkrypcję bieżącego odcinka
  env.ctx.PiterfyPlayback.current = () => ({ id: '2' });
  dispatch(tr.querySelectorAll('button').find((b) => b.textContent === 'Otwórz pełną'), 'click', {});
  await env.flush();
  assert.equal(env.calls.transcriptOpen, 1);
});
test('szczegóły na szerokim ekranie: panel obok listy zamiast okna', async () => {
  const env = makeEnv({ width: 1280 });
  const { box } = await showPage(env, 'A');
  assert.ok(box.querySelector('.pf-hub-show-wide'));
  const panel = box.querySelector('.pf-hub-show-detail');
  assert.equal(panel.hidden, false);
  dispatch(box.querySelectorAll('.pf-hub-ep-main')[0], 'click', {});
  await env.flush();
  assert.equal(env.document.body.querySelector('dialog'), null, 'bez okna');
  assert.match(panel.querySelector('.pf-hub-detail-title').textContent, /Odcinek 1/);
});
test('filtr „Z rozdziałami” sprawdza najnowsze odcinki partiami i pokazuje tylko te, które mają rozdziały', async () => {
  const env = makeEnv({
    width: 700, storage: { 'pf-show-prefs:A': JSON.stringify({ filter: 'chapters', order: 'new' }) },
    routes: { 'GET /piterfy-api/podcast/2/chapters': { chapters: [{ start: 0, title: 'Wstęp' }] }, 'GET /piterfy-api/podcast/1/chapters': { chapters: [] } },
  });
  const { box } = await showPage(env, 'A');
  await env.flush();
  assert.deepEqual(box.querySelectorAll('.pf-hub-ep').map((r) => r.getAttribute('data-ep')), ['2']);
  assert.ok(env.calls.fetch.some((c) => c.url === '/piterfy-api/podcast/1/chapters'));
});
test('„Oznacz jako odsłuchany” zapisuje na serwerze; gdy serwer tego nie odwzorował, mówi o tym uczciwie', async () => {
  let saved = null;
  const env = makeEnv({ width: 1280, routes: { 'POST /piterfy-api/connect/library': (call) => { if (call.body.action === 'progress') { saved = call.body; return { ok: true }; } return { episodes: {}, subscriptions: ['A'] }; } } });
  const { box } = await showPage(env, 'A');
  dispatch(box.querySelectorAll('.pf-hub-ep-main')[0], 'click', {});
  await env.flush();
  const panel = box.querySelector('.pf-hub-show-detail');
  dispatch(panel.querySelectorAll('button').find((b) => b.textContent === 'Oznacz jako odsłuchany'), 'click', {});
  await env.flush();
  assert.equal(saved.action, 'progress');
  assert.equal(saved.id, '1');
  assert.equal(saved.position, 1800000);
  assert.ok(env.calls.toast.some((t) => /Serwer nie oznaczył/.test(t.text)), 'stan z serwera nie pokazał odsłuchania → komunikat');
});

// ── podłączenie ──
test('piterfy.js: loader hub, eksport PiterfyPodcastData, strona audycji z kluczem, podcasty przez hub, tytuł i menu', () => {
  const src = read('piterfy.js');
  assert.match(src, /\/\/ piterfy-hub-loader\n[\s\S]*hub-core\.js[\s\S]*hub\.js[\s\S]*\/\/ piterfy-hub-loader-end/);
  assert.match(src, /window\.PiterfyPodcastData = \{[\s\S]*songs: async \(\)[\s\S]*cover: cover/);
  assert.match(src, /audycja: hubShowPage\(\)/);
  assert.match(src, /PiterfyHub\.renderPodcasts\(box, d\)/);
  assert.match(src, /page\.key \? page\.key\(\)/);
  assert.match(src, /audycja: tr\("Podcasty", "Podcasts"\)/);
  assert.match(src, /root\.dataset\.pfRoute === "audycja" \? "podcasty"/);
  const loader = src.slice(src.indexOf('// piterfy-hub-loader\n'), src.indexOf('// piterfy-hub-loader-end'));
  assert.ok(!/data-pf-lite/.test(loader), 'hub działa także w trybie Lite');
});
test('hub.css: płaski, bez nowszych funkcji niż Safari 15, a tryb Lite ma duże cele i brak przejść', () => {
  const css = read('hub.css').replace(/\/\*[\s\S]*?\*\//g, '');
  [/color-mix\(/, /:has\(/, /\d(d|s|l)vh\b/, /@container/, /@layer/, /@scope/, /text-wrap/, /@property/, /oklch|oklab|lab\(|lch\(/, /\bsubgrid\b/].forEach((re) => assert.doesNotMatch(css, re, String(re)));
  assert.match(css, /html\[data-pf-route="audycja"\] #main-content > :not\(\.pf-home\)/);
  assert.match(css, /html\[data-pf-lite\] \.pf-hub-btn[\s\S]*min-height: 48px/);
  assert.match(css, /html\[data-pf-lite\] \.pf-hub \*[\s\S]*transition: none/);
});
test('hub.js nie używa innerHTML ani eval (dane z serwera trafiają tylko przez textContent)', () => {
  const code = SOURCE.replace(/\/\*[\s\S]*?\*\//g, '').split('\n').filter((l) => !/^\s*\/\//.test(l)).join('\n');
  assert.doesNotMatch(code, /innerHTML|insertAdjacentHTML|outerHTML|\beval\(|new Function/);
  assert.doesNotMatch(code, /\.at\(\s*-?\d|\.toSorted\(|structuredClone|findLast/);
});
