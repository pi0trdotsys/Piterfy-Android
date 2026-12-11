/* notify.js w udawanej przeglądarce (bez jsdom): dzwonek, odpytywanie tylko przy widocznej karcie, lista i przeczytane, przejścia do celów,
 * wyciszanie z „Cofnij”, przełączniki grup, błędy po polsku. Plus podłączenie: loader, pozycja menu, hak w pętli piterfy.js, CSS (Lite, Safari 15). */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = (f) => fs.readFileSync(path.join(__dirname, f), 'utf8');
const CORE = read('notify-core.js');
const SOURCE = read('notify.js');
const NOW = Math.floor(Date.now() / 1000);

// ── mały udawany DOM: tylko to, czego używa lang.js ──
class Text {
  constructor(value) { this.nodeType = 3; this.nodeValue = String(value); this.parentNode = null; }
  get previousSibling() { const p = this.parentNode; const i = p ? p.children.indexOf(this) : -1; return i > 0 ? p.children[i - 1] : null; }
  get textContent() { return this.nodeValue; }
}
const matchOne = (node, sel) => {
  if (!node || node.nodeType !== 1) return false;
  const re = /^([a-z0-9]+)?((?:\.[\w-]+)*)((?:\[[^\]]+\])*)$/i;
  const m = re.exec(sel.trim());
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
    this.hidden = false; this.className = ''; this.style = {}; this.value = ''; this.disabled = false; this.open = false; this.isConnected = true;
    const self = this;
    this.classList = {
      add: (c) => { if (!self.classList.contains(c)) self.className = (self.className + ' ' + c).trim(); },
      remove: (c) => { self.className = self.className.split(/\s+/).filter((x) => x && x !== c).join(' '); },
      toggle: (c, force) => { const on = force === undefined ? !self.classList.contains(c) : !!force; if (on) self.classList.add(c); else self.classList.remove(c); return on; },
      contains: (c) => self.className.split(/\s+/).includes(c),
    };
  }
  get childNodes() { return this.children; }
  get previousSibling() { const p = this.parentNode; const i = p ? p.children.indexOf(this) : -1; return i > 0 ? p.children[i - 1] : null; }
  get previousElementSibling() { const p = this.parentNode; if (!p) return null; const els = p.children.filter((c) => c.nodeType === 1); const i = els.indexOf(this); return i > 0 ? els[i - 1] : null; }
  get textContent() { return this.children.map((c) => c.textContent).join(''); }
  set textContent(v) { this.children = []; if (v) this.appendChild(new Text(v)); }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; }
  removeAttribute(k) { delete this.attrs[k]; }
  appendChild(c) { if (c.parentNode) c.parentNode.children.splice(c.parentNode.children.indexOf(c), 1); c.parentNode = this; this.children.push(c); return c; }
  append(...cs) { cs.forEach((c) => this.appendChild(typeof c === 'string' ? new Text(c) : c)); }
  insertBefore(c, ref) { if (c.parentNode) c.parentNode.children.splice(c.parentNode.children.indexOf(c), 1); c.parentNode = this; const i = this.children.indexOf(ref); if (i < 0) this.children.push(c); else this.children.splice(i, 0, c); return c; }
  replaceChildren(...cs) { this.children.forEach((c) => { c.parentNode = null; }); this.children = []; cs.forEach((c) => this.appendChild(c)); }
  remove() { if (this.parentNode) this.parentNode.children.splice(this.parentNode.children.indexOf(this), 1); this.parentNode = null; }
  contains(n) { for (let x = n; x; x = x.parentNode) if (x === this) return true; return false; }
  closest(sel) { for (let x = this; x; x = x.parentNode) if (matchOne(x, sel)) return x; return null; }
  matches(sel) { return matchOne(this, sel); }
  querySelectorAll(sel) { const out = []; const walk = (n) => n.children.forEach((c) => { if (c.nodeType === 1) { if (matchOne(c, sel)) out.push(c); walk(c); } }); walk(this); return out; }
  querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
  addEventListener(type, fn, capture) { this.listeners.push({ type, fn, capture: capture === true }); }
  focus() { this.focused = true; }
  showModal() { this.open = true; }
  close() { this.open = false; this.listeners.filter((l) => l.type === 'close').forEach((l) => l.fn({})); }
  click() { dispatch(this, 'click', {}); }
}
/** Zdarzenie: faza przechwytywania od korzenia do celu, potem bąbelkowanie (z zatrzymaniem po stopPropagation). */
function dispatch(target, type, init) {
  const ev = Object.assign({ type, target, defaultPrevented: false, stopped: false, preventDefault() { this.defaultPrevented = true; }, stopPropagation() { this.stopped = true; } }, init || {});
  const path = []; for (let x = target; x; x = x.parentNode) path.unshift(x);
  for (const n of path) { n.listeners.filter((l) => l.type === type && l.capture).forEach((l) => { if (!ev.stopped) l.fn(ev); }); if (ev.stopped) return ev; }
  for (const n of path.slice().reverse()) { n.listeners.filter((l) => l.type === type && !l.capture).forEach((l) => { if (!ev.stopped) l.fn(ev); }); if (ev.stopped) return ev; }
  return ev;
}


function makeEnv(options) {
  const opts = options || {};
  const storage = new Map(Object.entries(Object.assign({ token: 'tok', username: 'anna' }, opts.storage || {})));
  const calls = { fetch: [], toast: [], plays: [] };
  const timers = [], docListeners = [], winListeners = [];
  const routes = Object.assign({}, opts.routes || {});
  const root = new El('html');
  root.hasAttribute = (k) => k in (opts.rootAttrs || {});
  const body = new El('body'), head = new El('head');
  const toolbar = new El('div'); toolbar.className = 'MuiToolbar-root';
  const gust = new El('a'); gust.className = 'pf-gust';
  const userMenu = new El('div'); const userBtn = new El('button'); userBtn.setAttribute('aria-haspopup', 'true'); userMenu.appendChild(userBtn);
  toolbar.append(gust, userMenu);
  const document = {
    documentElement: root, body, head, currentScript: null, hidden: false,
    createElement: (tag) => new El(tag), createTextNode: (t) => new Text(t),
    getElementById: (id) => { const f = (n) => { if (n.attrs && n.id === id) return n; for (const c of n.children || []) { const r = c.nodeType === 1 ? f(c) : null; if (r) return r; } return null; }; return f(head) || f(body); },
    querySelector: (sel) => (sel === 'header.MuiAppBar-root .MuiToolbar-root' ? (opts.noToolbar ? null : toolbar) : body.querySelector(sel)),
    querySelectorAll: (sel) => body.querySelectorAll(sel),
    addEventListener: (type, fn) => docListeners.push({ type, fn }),
  };
  const location = { href: 'https://x/', hash: '' };
  const ctx = {
    document, console, URL, AbortController, Promise, setImmediate, location, Date, Array, Object, JSON, Math,
    localStorage: {
      getItem: (k) => (storage.has(k) ? storage.get(k) : null),
      setItem: (k, v) => { if (opts.quotaFull) throw new Error('QuotaExceededError'); storage.set(k, String(v)); },
    },
    fetch: (url, init) => {
      const method = (init && init.method) || 'GET';
      const rec = { url: String(url), method, headers: (init && init.headers) || {}, body: init && init.body ? JSON.parse(init.body) : null };
      calls.fetch.push(rec);
      const key = method + ' ' + String(url).split('?')[0];
      let reply = routes[key];
      if (typeof reply === 'function') reply = reply(rec);
      if (reply === undefined) return Promise.resolve({ ok: false, status: 404, json: () => Promise.reject(new Error('404')) });
      if (reply && reply.__status) return Promise.resolve({ ok: false, status: reply.__status, json: () => Promise.resolve({}) });
      return Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve(reply) });
    },
    setTimeout: (fn, ms) => { timers.push({ fn, ms, live: true }); return timers.length; },
    clearTimeout: (id) => { if (timers[id - 1]) timers[id - 1].live = false; },
    PiterfyFeel: { toast: (o) => { calls.toast.push(o); return { dismiss() {} }; } },
    PiterfyStatus: { toast: (o) => { calls.toast.push(o); return { dismiss() {} }; }, failLine: require('./status-core.js').failLine },   // jedno wspólne wejście komunikatów (status.js)
    PiterfyLibrary: { play: (songs, index) => { calls.plays.push({ songs, index }); return Promise.resolve(); } },
    addEventListener: (type, fn) => winListeners.push({ type, fn }),
  };
  if (opts.status) ctx.PiterfyStatus = Object.assign({ toast: ctx.PiterfyStatus.toast }, opts.status);
  ctx.window = ctx;
  vm.createContext(ctx);
  vm.runInContext(CORE, ctx);
  vm.runInContext(SOURCE, ctx);
  const flush = async () => { for (let i = 0; i < 8; i++) await new Promise((r) => setImmediate(r)); };
  const poll = () => timers.filter((t) => t.live && t.ms !== 15000);        // 15000 = limit czasu pojedynczego zapytania
  return { ctx, document, calls, storage, routes, timers, poll, flush, toolbar, gust, userMenu, location, docListeners, winListeners, notify: ctx.PiterfyNotify };
}

const ep = (id, at, over) => Object.assign({ id, group: 'episode', title: 'Nowy odcinek', text: 'Raport o stanie świata', at, target: { type: 'episode', id: 'song-' + id, show: 'Raport o stanie świata' } }, over || {});
const al = (id, at, over) => Object.assign({ id, group: 'album', title: 'Nowy album', text: 'Daft Punk — Random Access Memories', at, target: { type: 'album', id: 'album-' + id, artist: 'Daft Punk' } }, over || {});
const di = (id, at) => ({ id, group: 'discovery', title: 'Odkrycie gotowe', text: 'Nowa playlista Odkrywaj', at, target: { type: 'playlist', id: 'pl-' + id } });
const FEED = () => ({ now: NOW, items: [ep('e1', NOW - 300), al('a1', NOW - 7200), di('d1', NOW - 90000), ep('e2', NOW - 100000)] });
const SETTINGS = { groups: { episode: true, album: true, discovery: true }, muted: { shows: [], artists: [] } };
const feedRoute = (feed) => ({ 'GET /piterfy-api/notify/feed': feed || FEED(), 'GET /piterfy-api/notify/settings': SETTINGS });
const buttonByText = (root, text) => root.querySelectorAll('button').find((b) => b.textContent === text || b.textContent.indexOf(text) === 0);
const buttonByLabel = (root, label) => root.querySelectorAll('button').find((b) => (b.getAttribute('aria-label') || '').indexOf(label) === 0);
/** Uruchamia pierwszy zegar odpytywania i czeka na wynik. */
const fire = (env) => { const t = env.poll()[0]; t.live = false; t.fn(); };       // zegar odpala się raz
async function firstPoll(env) { env.notify.ensureBell(); fire(env); await env.flush(); }
const dialogOf = (env) => env.document.getElementById('pf-nf-dialog');
const bellOf = (env) => env.toolbar.children.find((c) => c.classList.contains('pf-nf-bell'));

test('dzwonek wchodzi do paska tuż przed menu użytkownika, tylko raz, a bez tokenu i bez paska nic nie robi', () => {
  const env = makeEnv();
  assert.equal(env.notify.ensureBell(), true);
  assert.equal(env.notify.ensureBell(), true);
  const kids = env.toolbar.children;
  assert.equal(kids.filter((c) => c.classList.contains('pf-nf-bell')).length, 1);
  assert.ok(kids.indexOf(env.userMenu) === kids.length - 1 && kids[kids.length - 2].classList.contains('pf-nf-bell'));
  assert.equal(makeEnv({ storage: { token: '' } }).notify.ensureBell(), false);
  assert.equal(makeEnv({ noToolbar: true }).notify.ensureBell(), false);
});

test('pierwsze zapytanie dopiero po chwili od startu; potem co 5 minut (w Lite 10 minut, pierwsze później)', async () => {
  const env = makeEnv({ routes: feedRoute() });
  env.notify.ensureBell();
  assert.equal(env.calls.fetch.length, 0);
  assert.equal(env.poll().length, 1);
  assert.equal(env.poll()[0].ms, 3000);
  fire(env); await env.flush();
  assert.equal(env.calls.fetch.length, 1);
  assert.equal(env.poll().length, 1);
  assert.equal(env.poll()[0].ms, 5 * 60 * 1000);
  const lite = makeEnv({ rootAttrs: { 'data-pf-lite': '' }, routes: feedRoute() });
  lite.notify.ensureBell();
  assert.ok(lite.poll()[0].ms > 3000);
  fire(lite); await lite.flush();
  assert.equal(lite.poll()[0].ms, 10 * 60 * 1000);
});

test('zapytanie niesie token i zakładkę since z ostatnich 3 dni; wynik daje znacznik na dzwonku', async () => {
  const env = makeEnv({ routes: feedRoute() });
  await firstPoll(env);
  const call = env.calls.fetch[0];
  assert.equal(call.method, 'GET');
  assert.equal(call.headers['X-ND-Authorization'], 'Bearer tok');
  const m = /since=(\d+)&limit=50$/.exec(call.url);
  assert.ok(m, call.url);
  assert.ok(Math.abs(Number(m[1]) - (NOW - 3 * 86400)) < 5);
  const badge = bellOf(env).querySelector('.pf-nf-badge');
  assert.equal(badge.textContent, '4');
  assert.equal(badge.hidden, false);
  assert.match(bellOf(env).getAttribute('aria-label'), /4 nieprzeczytanych/);
  assert.equal(env.notify.unread(), 4);
});

test('znacznik „9+” przy dużej liczbie, a kolejne zapytanie zaczyna od czasu serwera z zapasem i nie dubluje pozycji', async () => {
  const items = Array.from({ length: 12 }, (_, i) => ep('x' + i, NOW - 60 - i));
  const env = makeEnv({ routes: feedRoute({ now: NOW + 10, items }) });
  await firstPoll(env);
  assert.equal(bellOf(env).querySelector('.pf-nf-badge').textContent, '9+');
  fire(env); await env.flush();
  const second = env.calls.fetch[1];
  assert.equal(Number(/since=(\d+)/.exec(second.url)[1]), NOW + 10 - 120);
  assert.equal(env.notify.unread(), 12);                       // te same id: bez powtórzeń
});

test('gdy karta jest ukryta, nic nie leci; po powrocie odświeża od razu, a drugi powrót zaraz potem już nie', async () => {
  const env = makeEnv({ routes: feedRoute() });
  env.notify.ensureBell();
  env.document.hidden = true;
  fire(env); await env.flush();
  assert.equal(env.calls.fetch.length, 0);
  assert.equal(env.poll().length, 0);                          // zegar nie jest planowany, dopóki karta jest ukryta
  env.document.hidden = false;
  env.docListeners.filter((l) => l.type === 'visibilitychange').forEach((l) => l.fn());
  await env.flush();
  assert.equal(env.calls.fetch.length, 1);
  assert.equal(env.poll().length, 1);
  env.docListeners.filter((l) => l.type === 'visibilitychange').forEach((l) => l.fn());
  await env.flush();
  assert.equal(env.calls.fetch.length, 1);
});

test('pamięć: zakładka, lista i przeczytane są per konto i przeżywają odświeżenie strony', async () => {
  const env = makeEnv({ routes: feedRoute() });
  await firstPoll(env);
  assert.ok(env.storage.has('pf-nf-since:anna'));
  assert.ok(env.storage.has('pf-nf-cache:anna'));
  assert.ok(!env.storage.has('pf-nf-cache:jan'));
  const again = makeEnv({ storage: Object.fromEntries(env.storage) });
  again.notify.ensureBell();
  assert.equal(bellOf(again).querySelector('.pf-nf-badge').textContent, '4');       // od razu z pamięci, jeszcze przed zapytaniem
  assert.equal(again.calls.fetch.length, 0);
});

test('bez zapisu w localStorage (pełny limit) wszystko działa do odświeżenia strony', async () => {
  const env = makeEnv({ routes: feedRoute(), quotaFull: true });
  await firstPoll(env);
  assert.equal(env.notify.unread(), 4);
});

test('okno: grupy z nagłówkami, czas względny i kropki nieprzeczytanych', async () => {
  const env = makeEnv({ routes: feedRoute() });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  const dialog = dialogOf(env);
  assert.equal(dialog.open, true);
  assert.deepEqual(dialog.querySelectorAll('h3').map((h) => h.textContent), ['Nowe odcinki', 'Nowe albumy', 'Odkrycia']);
  assert.equal(dialog.querySelectorAll('.pf-nf-item').length, 4);
  assert.equal(dialog.querySelectorAll('.pf-nf-dot').length, 4);
  const times = dialog.querySelectorAll('.pf-nf-time').map((t) => t.textContent);
  assert.ok(times.includes('5 min temu') && times.includes('2 godz. temu') && times.includes('wczoraj'));
});

test('klik w album oznacza jako przeczytane, przechodzi na stronę albumu i zamyka okno', async () => {
  const env = makeEnv({ routes: feedRoute() });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  const albumRow = dialogOf(env).querySelectorAll('.pf-nf-item').find((li) => li.textContent.indexOf('Nowy album') >= 0);
  albumRow.querySelector('.pf-nf-main').click(); await env.flush();
  assert.equal(env.location.hash, '#/album/album-a1/show');
  assert.equal(dialogOf(env).open, false);
  assert.equal(env.notify.unread(), 3);
  assert.equal(JSON.parse(env.storage.get('pf-nf-read:anna')).a1 > 0, true);
});

test('klik w odcinek odtwarza go i pokazuje stronę „Podcasty”; klik w odkrycie otwiera playlistę', async () => {
  const env = makeEnv({ routes: feedRoute() });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  const rows = dialogOf(env).querySelectorAll('.pf-nf-item');
  rows.find((li) => li.textContent.indexOf('Nowy odcinek') >= 0).querySelector('.pf-nf-main').click(); await env.flush();
  assert.deepEqual(JSON.parse(JSON.stringify(env.calls.plays)), [{ songs: [{ id: 'song-e1' }], index: 0 }]);
  assert.equal(env.location.hash, '#/podcasty');
  env.notify.open(); await env.flush();
  dialogOf(env).querySelectorAll('.pf-nf-item').find((li) => li.textContent.indexOf('Odkrycie gotowe') >= 0).querySelector('.pf-nf-main').click(); await env.flush();
  assert.equal(env.location.hash, '#/playlist/pl-d1/show');
});

test('„Oznacz wszystkie jako przeczytane” zeruje licznik i wyłącza przycisk', async () => {
  const env = makeEnv({ routes: feedRoute() });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  buttonByText(dialogOf(env), 'Oznacz wszystkie').click(); await env.flush();
  assert.equal(env.notify.unread(), 0);
  assert.equal(bellOf(env).querySelector('.pf-nf-badge').hidden, true);
  assert.equal(dialogOf(env).querySelectorAll('.pf-nf-dot').length, 0);
  assert.equal(buttonByText(dialogOf(env), 'Oznacz wszystkie').disabled, true);
});

test('wyciszenie audycji: POST, pozycje znikają, toast „Cofnij” przywraca', async () => {
  const post = (req) => (req.body.mute && req.body.mute.on ? { groups: SETTINGS.groups, muted: { shows: ['Raport o stanie świata'], artists: [] } } : SETTINGS);
  const env = makeEnv({ routes: Object.assign(feedRoute(), { 'POST /piterfy-api/notify/settings': post }) });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  buttonByLabel(dialogOf(env), 'Wycisz tę audycję').click(); await env.flush();
  const first = env.calls.fetch.find((c) => c.method === 'POST');
  assert.deepEqual(first.body, { mute: { type: 'show', name: 'Raport o stanie świata', on: true } });
  assert.equal(dialogOf(env).querySelectorAll('.pf-nf-item').filter((li) => li.textContent.indexOf('Nowy odcinek') >= 0).length, 0);
  assert.equal(env.notify.unread(), 2);                        // zostały album i odkrycie
  const t = env.calls.toast[env.calls.toast.length - 1];
  assert.match(t.text, /Wyciszono audycję „Raport o stanie świata”/);
  assert.equal(t.action, 'Cofnij');
  t.onAction(); await env.flush();
  assert.deepEqual(env.calls.fetch.filter((c) => c.method === 'POST')[1].body, { mute: { type: 'show', name: 'Raport o stanie świata', on: false } });
  assert.equal(env.notify.unread(), 4);
});

test('wyciszenie wykonawcy przy albumie i brak przycisku wyciszenia przy odkryciu', async () => {
  const env = makeEnv({ routes: Object.assign(feedRoute(), { 'POST /piterfy-api/notify/settings': SETTINGS }) });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  const rows = dialogOf(env).querySelectorAll('.pf-nf-item');
  assert.equal(rows.find((li) => li.textContent.indexOf('Odkrycie gotowe') >= 0).querySelector('.pf-nf-mute'), null);
  buttonByLabel(dialogOf(env), 'Wycisz tego wykonawcę').click(); await env.flush();
  assert.deepEqual(env.calls.fetch.find((c) => c.method === 'POST').body, { mute: { type: 'artist', name: 'Daft Punk', on: true } });
});

test('nieudane wyciszenie wraca do poprzedniego stanu i pokazuje błąd po polsku', async () => {
  const env = makeEnv({ routes: Object.assign(feedRoute(), { 'POST /piterfy-api/notify/settings': { __status: 500 } }) });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  buttonByLabel(dialogOf(env), 'Wycisz tę audycję').click(); await env.flush();
  assert.equal(dialogOf(env).querySelectorAll('.pf-nf-item').filter((li) => li.textContent.indexOf('Nowy odcinek') >= 0).length, 2);
  assert.equal(env.notify.unread(), 4);
  buttonByText(dialogOf(env), 'Ustawienia').click(); await env.flush();
  assert.match(dialogOf(env).querySelector('.pf-nf-error').textContent, /Nie udało się zapisać ustawień/);
});

test('ustawienia: przełączniki trzech grup z serwera; wyłączenie grupy wysyła łatkę i chowa pozycje', async () => {
  const post = (req) => ({ groups: Object.assign({}, SETTINGS.groups, req.body.groups), muted: SETTINGS.muted });
  const env = makeEnv({ routes: Object.assign(feedRoute(), { 'POST /piterfy-api/notify/settings': post }) });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  buttonByText(dialogOf(env), 'Ustawienia').click(); await env.flush();
  const boxes = dialogOf(env).querySelectorAll('input');
  assert.equal(boxes.length, 3);
  assert.ok(boxes.every((b) => b.checked && !b.disabled));
  assert.deepEqual(dialogOf(env).querySelectorAll('.pf-nf-switch-title').map((n) => n.textContent), ['Nowe odcinki', 'Nowe albumy', 'Odkrycia']);
  boxes[1].checked = false;
  dispatch(boxes[1], 'change', {}); await env.flush();
  assert.deepEqual(env.calls.fetch.find((c) => c.method === 'POST').body, { groups: { album: false } });
  assert.equal(env.notify.unread(), 3);
  buttonByText(dialogOf(env), 'Wróć do listy').click(); await env.flush();
  assert.equal(dialogOf(env).querySelectorAll('h3').filter((h) => h.textContent === 'Nowe albumy').length, 0);
});

test('ustawienia: lista wyciszonych z odwołaniem', async () => {
  const muted = { groups: SETTINGS.groups, muted: { shows: ['Raport o stanie świata'], artists: ['Daft Punk'] } };
  const env = makeEnv({ routes: Object.assign(feedRoute(), { 'GET /piterfy-api/notify/settings': muted, 'POST /piterfy-api/notify/settings': SETTINGS }) });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  buttonByText(dialogOf(env), 'Ustawienia').click(); await env.flush();
  const names = dialogOf(env).querySelectorAll('.pf-nf-muted-name').map((n) => n.textContent);
  assert.deepEqual(names, ['Audycja: Raport o stanie świata', 'Wykonawca: Daft Punk']);
  buttonByLabel(dialogOf(env), 'Odwołaj wyciszenie: Daft Punk').click(); await env.flush();
  assert.deepEqual(env.calls.fetch.find((c) => c.method === 'POST').body, { mute: { type: 'artist', name: 'Daft Punk', on: false } });
});

test('starszy serwer (404) dostaje czytelny komunikat zamiast pustej listy; inne błędy idą przez PiterfyStatus', async () => {
  const old = makeEnv({ routes: {} });
  await firstPoll(old);
  old.notify.open(); await old.flush();
  assert.match(dialogOf(old).querySelector('.pf-nf-error').textContent, /Serwer nie ma jeszcze Nowości/);
  const seen = [];
  const down = makeEnv({ routes: { 'GET /piterfy-api/notify/feed': { __status: 503 } }, status: { failLine: (e, what) => { seen.push(e.status); return what + ': serwer nie odpowiada.'; } } });
  await firstPoll(down);
  down.notify.open(); await down.flush();
  assert.match(dialogOf(down).querySelector('.pf-nf-error').textContent, /Nie udało się pobrać Nowości: serwer nie odpowiada/);
  assert.ok(seen.includes(503));
  assert.ok(buttonByText(dialogOf(down), 'Spróbuj ponownie'));
});

test('pusta lista pokazuje wyjaśnienie, a okno zamyka się przyciskiem i kliknięciem w tło', async () => {
  const env = makeEnv({ routes: feedRoute({ now: NOW, items: [] }) });
  await firstPoll(env);
  env.notify.open(); await env.flush();
  assert.match(dialogOf(env).querySelector('.pf-nf-empty').textContent, /Brak nowości/);
  buttonByText(dialogOf(env), 'Zamknij').click();
  assert.equal(dialogOf(env).open, false);
  env.notify.open(); await env.flush();
  dispatch(dialogOf(env), 'click', {});
  assert.equal(dialogOf(env).open, false);
});

// ── podłączenie: loader, menu, hak w pętli, CSS, CI ──
test('piterfy.js ładuje notify-core i notify (także w Lite), ma pozycję menu i woła ensureBell w pętli', () => {
  const js = read('piterfy.js');
  assert.match(js, /\/\/ piterfy-notify-loader[\s\S]*notify-core\.js[\s\S]*notify\.js[\s\S]*\/\/ piterfy-notify-loader-end/);
  const loader = js.slice(js.indexOf('// piterfy-notify-loader'), js.indexOf('// piterfy-notify-loader-end'));
  assert.ok(!/data-pf-lite/.test(loader), 'loader nie może wyłączać Nowości w Lite');
  assert.match(js, /PiterfyNotify\.open\(\)/);
  assert.match(js, /PiterfyNotify\.ensureBell\(\)/);
});

test('CSS: Lite ma duże cele dotykowe i brak przejść, bez color-mix; kod bez API nowszych niż Safari 15', () => {
  const css = read('notify.css');
  assert.match(css, /html\[data-pf-lite\] \.pf-nf-bell\{[^}]*min-height:48px/);
  assert.match(css, /html\[data-pf-lite\] \.pf-nf-dialog \*\{[^}]*transition:none/);
  assert.ok(!/color-mix/.test(css.replace(/\/\*[\s\S]*?\*\//g, '')));
  const code = SOURCE.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
  assert.ok(!/\.at\(|AbortSignal\.timeout|structuredClone|replaceAll|findLast|Object\.hasOwn/.test(code));
});

test('workflow wydania uruchamia testy Nowości', () => {
  const yml = fs.readFileSync(path.join(__dirname, '..', '..', '.github', 'workflows', 'github_release.yml'), 'utf8');
  assert.match(yml, /node --test connect\/web\/notify-core\.test\.cjs connect\/web\/notify\.test\.cjs/);
  assert.match(yml, /node --check connect\/web\/notify\.js/);
});
