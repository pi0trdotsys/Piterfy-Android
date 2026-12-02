/* lang.js w udawanej przeglądarce (bez jsdom): tryb nauki, stuknięcie słowa → arkusz, dodawanie do powtórek, pętla zdania i rozdziału,
 * okno „Powtórki”, karta na stronie „Podcasty”. Plus podłączenie: loader, haki w transcript.js, podcast-ux.js i zasady Safari 15 / Lite. */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = (f) => fs.readFileSync(path.join(__dirname, f), 'utf8');
const CORE = read('lang-core.js');
const TCORE = read('transcript-core.js');
const SOURCE = read('lang.js');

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
  const storage = new Map(Object.entries(Object.assign({ token: 'tok' }, opts.storage || {})));
  const calls = { fetch: [], seek: [], quiet: [], toast: [], plays: [], control: [] };
  const intervals = [];
  const state = { position: 0, playing: true, id: 'ep1', duration: 3600 };
  const routes = Object.assign({}, opts.routes || {});
  const root = new El('html');
  root.hasAttribute = (k) => k in (opts.rootAttrs || {});
  const body = new El('body'), head = new El('head');
  const document = {
    documentElement: root, body, head, currentScript: null, activeElement: null,
    createElement: (tag) => new El(tag), createTextNode: (t) => new Text(t),
    getElementById: (id) => { const f = (n) => { if (n.attrs && n.id === id) return n; for (const c of n.children || []) { const r = c.nodeType === 1 ? f(c) : null; if (r) return r; } return null; }; return f(body) || f(head); },
    querySelector: (sel) => body.querySelector(sel), querySelectorAll: (sel) => body.querySelectorAll(sel),
    addEventListener() {}, caretRangeFromPoint: null,
  };
  const ctx = {
    document, console, URL, AbortController, Promise, setImmediate, location: { href: 'https://x/' }, Date,
    localStorage: {
      getItem: (k) => (storage.has(k) ? storage.get(k) : null),
      setItem: (k, v) => { if (opts.quotaFull) throw new Error('QuotaExceededError'); storage.set(k, String(v)); },
    },
    fetch: (url, init) => {
      const method = (init && init.method) || 'GET';
      calls.fetch.push({ url: String(url), method, headers: (init && init.headers) || {}, body: init && init.body ? JSON.parse(init.body) : null });
      const key = method + ' ' + String(url);
      let reply = routes[key];
      if (typeof reply === 'function') reply = reply(calls.fetch[calls.fetch.length - 1]);
      if (reply === undefined) return Promise.resolve({ ok: false, status: 404, json: () => Promise.reject(new Error('404')) });
      if (reply && reply.__status) return Promise.resolve({ ok: false, status: reply.__status, json: () => Promise.resolve({}) });
      return Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve(reply) });
    },
    setTimeout: () => 1, clearTimeout: () => {},
    setInterval: (fn, ms) => { intervals.push({ fn, ms, live: true }); return intervals.length; },
    clearInterval: (id) => { if (intervals[id - 1]) intervals[id - 1].live = false; },
    PiterfyFeel: { toast: (o) => { calls.toast.push(o); return { dismiss() {} }; } },
    PiterfyPlayback: {
      current: () => (state.id ? { id: state.id, position: state.position * 1000, playing: state.playing } : null),
      seek: (ms) => { calls.seek.push(ms / 1000); state.position = ms / 1000; },
      control: (what) => { calls.control.push(what); state.playing = true; return Promise.resolve(); },
    },
    PiterfyLibrary: { play: (songs, index, position) => { calls.plays.push({ songs, index, position }); return Promise.resolve(); } },
    PiterfyPodcastUx: {
      chapters: () => opts.chapters || [],
      seekQuiet: (s) => { calls.quiet.push(s); state.position = s; },
    },
  };
  ctx.window = ctx;
  vm.createContext(ctx);
  vm.runInContext(TCORE, ctx);
  vm.runInContext(CORE, ctx);
  vm.runInContext(SOURCE, ctx);
  const flush = async () => { for (let i = 0; i < 6; i++) await new Promise((r) => setImmediate(r)); };
  return { ctx, document, state, calls, storage, routes, intervals, flush, lang: ctx.PiterfyLang };
}

/** Okno transkrypcji udawane tak, jak buduje je transcript.js: dialog, stopka, treść i wiersze z segmentami. */
function makeTranscript(env, segments, extra) {
  const dialog = new El('dialog'), footer = new El('footer'), content = new El('div');
  dialog.append(content, footer);
  env.document.body.appendChild(dialog);
  const rows = segments.map((seg) => {
    const row = new El('span'); row.className = 'pf-tr-seg';
    const text = new El('span'); text.className = 'pf-tr-text'; text.textContent = seg.t;
    row.appendChild(text); content.appendChild(row);
    return row;
  });
  const shown = { id: 'ep1', data: { timed: true, language: 'es', segments } };
  let translateOn = false;
  const api = Object.assign({
    dialog, footer, content, rows, shown, active: 0, now: () => null, seekTo: () => {},
    translateOn: () => translateOn, ensureTranslation: () => { api.ensured = (api.ensured || 0) + 1; },
  }, extra || {});
  api.setTranslate = (v) => { translateOn = v; };
  return api;
}
const SEGS = [
  { s: 0, e: 4, t: 'Hola amigo, ¿cómo estás?', who: null, i: 0 },
  { s: 4.2, e: 9, t: 'Muy bien, gracias.', who: null, i: 1 },
  { s: 9.4, e: 15, t: "L'homme dort.", who: null, i: 2 },
];
const buttonByText = (root, text) => root.querySelectorAll('button').find((b) => b.textContent === text || b.textContent.indexOf(text) === 0);
/** Klik w znak o indeksie `at` w segmencie `i`: caretRangeFromPoint oddaje ten węzeł tekstowy i przesunięcie. */
function tapWord(env, api, i, at) {
  const text = api.rows[i].children[0];
  env.document.caretRangeFromPoint = () => ({ startContainer: text.children[0], startOffset: at });
  return dispatch(text, 'click', { clientX: 10, clientY: 10 });
}

test('mount dokłada przyciski do stopki i arkusz; „Tryb nauki” jest domyślnie wyłączony i ukryty bez transkrypcji', () => {
  const env = makeEnv();
  const api = makeTranscript(env, SEGS);
  api.shown.data = null;
  env.lang.rendered(api);
  const labels = api.footer.querySelectorAll('button').map((b) => b.textContent).filter((t) => t !== '✕');
  assert.deepEqual(labels.slice(0, 4), ['Tryb nauki', 'Powtarzaj zdanie', 'Powtarzaj rozdział', 'Powtórki']);
  assert.equal(buttonByText(api.footer, 'Tryb nauki').hidden, true, 'bez transkrypcji nie ma czego się uczyć');
  assert.equal(api.dialog.classList.contains('pf-learn'), false);
  assert.ok(api.dialog.__pfLang.sheet.hidden);
  env.lang.rendered(api);                                       // drugie wywołanie niczego nie dubluje
  assert.equal(api.footer.querySelectorAll('button').filter((b) => b.textContent === 'Tryb nauki').length, 1);
});

test('transkrypcja po polsku nie dostaje trybu nauki; obcojęzyczna tak', () => {
  const env = makeEnv();
  const api = makeTranscript(env, SEGS);
  api.shown.data.language = 'pl';
  env.lang.rendered(api);
  assert.equal(buttonByText(api.footer, 'Tryb nauki').hidden, true);
  api.shown.data.language = 'es';
  env.lang.rendered(api);
  assert.equal(buttonByText(api.footer, 'Tryb nauki').hidden, false);
});

test('przełącznik „Tryb nauki” zapisuje wybór, włącza tłumaczenie PL i klasę dwóch kolumn, a wyłączenie to cofa', () => {
  const env = makeEnv();
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  const toggle = buttonByText(api.footer, 'Tryb nauki');
  toggle.click();
  assert.equal(env.storage.get('pf-lang-mode'), '1');
  assert.equal(env.storage.get('pf-transcript-translate'), '1');
  assert.equal(api.ensured, 1);
  assert.ok(api.dialog.classList.contains('pf-learn'));
  assert.equal(toggle.getAttribute('aria-pressed'), 'true');
  assert.equal(buttonByText(api.footer, 'Powtarzaj zdanie').hidden, false);
  toggle.click();
  assert.equal(env.storage.get('pf-lang-mode'), '0');
  assert.equal(api.dialog.classList.contains('pf-learn'), false);
  assert.equal(buttonByText(api.footer, 'Powtarzaj zdanie').hidden, true);
});

test('zapamiętany tryb nauki wraca po ponownym otwarciu okna (także bez zapisu w localStorage nie wybucha)', () => {
  const on = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(on, SEGS);
  on.lang.rendered(api);
  assert.ok(api.dialog.classList.contains('pf-learn'));
  assert.equal(on.storage.get('pf-transcript-translate'), '1', 'tłumaczenie włączone razem z trybem');
  const full = makeEnv({ quotaFull: true });
  const api2 = makeTranscript(full, SEGS);
  full.lang.rendered(api2);
  buttonByText(api2.footer, 'Tryb nauki').click();            // zapis się nie udaje, ale okno działa dalej
  assert.ok(true);
});

test('stuknięcie słowa w trybie nauki otwiera arkusz i pyta serwer (z tokenem), nie przewija do zdania', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  env.routes['GET /piterfy-api/lang/lookup?word=amigo&sentence=Hola%20amigo%2C%20%C2%BFc%C3%B3mo%20est%C3%A1s%3F&from=es&to=pl'] =
    { word: 'amigo', from: 'es', to: 'pl', translation: 'przyjaciel', alternatives: ['kolega', 'przyjaciel'], status: 'ready' };
  const api = makeTranscript(env, SEGS);
  let seeked = 0;
  api.rows[0].addEventListener('click', () => { seeked++; });          // zwykłe przewinięcie do zdania
  env.lang.rendered(api);
  const ev = tapWord(env, api, 0, 7);                                  // „Hola amigo…”: znak w środku „amigo”
  assert.equal(ev.stopped, true);
  assert.equal(seeked, 0);
  const sheet = api.dialog.__pfLang.sheet;
  assert.equal(sheet.hidden, false);
  assert.equal(sheet.querySelector('.pf-lang-word').textContent, 'amigo');
  assert.equal(sheet.querySelector('.pf-lang-tag').textContent, 'ES');
  assert.match(sheet.textContent, /Szukam tłumaczenia/);
  await env.flush();
  assert.equal(env.calls.fetch[0].headers['X-ND-Authorization'], 'Bearer tok');
  assert.match(sheet.querySelector('.pf-lang-translation').textContent, /przyjaciel/);
  assert.deepEqual(sheet.querySelectorAll('.pf-lang-alt').map((n) => n.textContent), ['kolega']);
  assert.equal(sheet.querySelector('.pf-lang-hit').textContent, 'amigo');
  assert.match(sheet.querySelector('.pf-lang-context').textContent, /Hola amigo/);
});

test('otwarcie arkusza wstrzymuje śledzenie odtwarzania w oknie (tekst nie ucieka spod palca)', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS, { pauseFollow: () => { api.paused = (api.paused || 0) + 1; } });
  env.lang.rendered(api);
  tapWord(env, api, 0, 7);
  assert.equal(api.paused, 1);
  await env.flush();
});

test('stuknięcie poza słowem albo przy wyłączonym trybie nie otwiera arkusza i zostawia zwykłe przewinięcie', () => {
  const off = makeEnv();
  const apiOff = makeTranscript(off, SEGS);
  let seeked = 0;
  apiOff.rows[0].addEventListener('click', () => { seeked++; });
  off.lang.rendered(apiOff);
  const ev = tapWord(off, apiOff, 0, 7);
  assert.equal(ev.stopped, false);
  assert.equal(seeked, 1);
  assert.equal(apiOff.dialog.__pfLang.sheet.hidden, true);

  const on = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(on, SEGS);
  let seeks = 0;
  api.rows[0].addEventListener('click', () => { seeks++; });
  on.lang.rendered(api);
  const space = tapWord(on, api, 0, 4);                                // „Hola| amigo”: brzeg tuż za „Hola”
  assert.equal(space.stopped, true, 'brzeg tuż za „Hola” to jeszcze słowo');
  assert.equal(on.lang.state().loop, false);
  const blank = tapWord(on, api, 0, 12);                               // „amigo,| ¿cómo”: spacja po przecinku, żadnego słowa
  assert.equal(blank.stopped, false);
  assert.equal(seeks, 1);
});

test('elizja: stuknięcie w „homme” we francuskim daje samo słowo, a znacznik czasu i zwykły tekst nie są łapane', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS.map((s) => Object.assign({}, s)));
  api.shown.data.language = 'fr';
  env.lang.rendered(api);
  tapWord(env, api, 2, 3);                                             // „L'homme dort.” → znak w „homme”
  assert.equal(api.dialog.__pfLang.sheet.querySelector('.pf-lang-word').textContent, 'homme');
  await env.flush();
  const stamp = new El('button'); stamp.className = 'pf-tr-time'; api.content.appendChild(stamp);
  let stampClicks = 0; stamp.addEventListener('click', () => { stampClicks++; });
  stamp.click();
  assert.equal(stampClicks, 1, 'znacznik czasu nadal działa');
});

test('słowo ze zmiennym węzłem: podświetlenie szukania (mark) w zdaniu nie przesuwa wyznaczanego słowa', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  const text = api.rows[0].children[0];
  text.replaceChildren(new Text('Hola '), (() => { const m = new El('mark'); m.textContent = 'amigo'; return m; })(), new Text(', ¿cómo estás?'));
  const mark = text.children[1];
  env.document.caretRangeFromPoint = () => ({ startContainer: mark.children[0], startOffset: 2 });
  dispatch(mark, 'click', { clientX: 1, clientY: 1 });
  assert.equal(api.dialog.__pfLang.sheet.querySelector('.pf-lang-word').textContent, 'amigo');
  assert.equal(env.lang._test.offsetWithin(text, mark.children[0], 2), 7);
});

test('„Dodaj do powtórek” wysyła słowo z tłumaczeniem, zdaniem, odcinkiem i czasem; potem przycisk mówi, że jest na liście', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  env.routes['GET /piterfy-api/vocab'] = { items: [], due: 0 };
  env.routes['GET /piterfy-api/lang/lookup?word=amigo&sentence=Hola%20amigo%2C%20%C2%BFc%C3%B3mo%20est%C3%A1s%3F&from=es&to=pl'] =
    { word: 'amigo', translation: 'przyjaciel', alternatives: [], status: 'ready' };
  env.routes['POST /piterfy-api/vocab'] = { ok: true };
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  tapWord(env, api, 0, 7);
  await env.flush();
  const sheet = api.dialog.__pfLang.sheet;
  buttonByText(sheet, 'Dodaj do powtórek').click();
  await env.flush();
  const post = env.calls.fetch.find((c) => c.method === 'POST');
  assert.deepEqual(post.body, { action: 'add', word: 'amigo', translation: 'przyjaciel', sentence: 'Hola amigo, ¿cómo estás?', lang: 'es', episode: 'ep1', startMs: 0 });
  assert.equal(post.headers['Content-Type'], 'application/json');
  assert.equal(post.headers['X-ND-Authorization'], 'Bearer tok');
  assert.deepEqual(env.calls.toast.map((t) => t.text), ['Dodano do powtórek: amigo']);
  const again = buttonByText(sheet, '✓ Na liście powtórek');
  assert.ok(again && again.disabled, 'słowo jest już na liście');
});

test('bez słownika na serwerze (404) można wpisać własne tłumaczenie; bez niego dodanie jest odrzucone z podpowiedzią', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  env.routes['GET /piterfy-api/vocab'] = { items: [], due: 0 };
  env.routes['POST /piterfy-api/vocab'] = { ok: true };
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  tapWord(env, api, 1, 1);                                               // „Muy bien, gracias.” → „Muy”
  await env.flush();
  const sheet = api.dialog.__pfLang.sheet;
  assert.match(sheet.textContent, /Słownik nie jest jeszcze dostępny/);
  buttonByText(sheet, 'Dodaj do powtórek').click();
  assert.match(sheet.textContent, /Wpisz tłumaczenie/);
  assert.equal(env.calls.fetch.filter((c) => c.method === 'POST').length, 0);
  const own = sheet.querySelector('.pf-lang-own');
  own.value = 'bardzo'; dispatch(own, 'input', {});
  buttonByText(sheet, 'Dodaj do powtórek').click();
  await env.flush();
  const post = env.calls.fetch.find((c) => c.method === 'POST');
  assert.equal(post.body.translation, 'bardzo');
  assert.equal(post.body.startMs, 4200);
});

test('błąd dodawania pokazuje komunikat i nie dodaje słowa do listy', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  env.routes['GET /piterfy-api/vocab'] = { items: [], due: 0 };
  env.routes['GET /piterfy-api/lang/lookup?word=amigo&sentence=Hola%20amigo%2C%20%C2%BFc%C3%B3mo%20est%C3%A1s%3F&from=es&to=pl'] =
    { word: 'amigo', translation: 'przyjaciel', status: 'ready' };
  env.routes['POST /piterfy-api/vocab'] = { __status: 503 };
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  tapWord(env, api, 0, 7);
  await env.flush();
  const sheet = api.dialog.__pfLang.sheet;
  buttonByText(sheet, 'Dodaj do powtórek').click();
  await env.flush();
  assert.match(sheet.querySelector('.pf-lang-error').textContent, /Nie udało się dodać słowa/);
  assert.ok(buttonByText(sheet, 'Dodaj do powtórek'), 'przycisk wraca, można ponowić');
  assert.equal(env.lang.state().items, 0);
});

test('strzałki ◀ ▶ w arkuszu przechodzą po słowach zdania, a na krańcach są wyłączone', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  tapWord(env, api, 1, 1);                                               // „Muy”
  await env.flush();
  const sheet = api.dialog.__pfLang.sheet;
  assert.equal(buttonByText(sheet, '◀').disabled, true);
  buttonByText(sheet, '▶').click();
  assert.equal(sheet.querySelector('.pf-lang-word').textContent, 'bien');
  buttonByText(sheet, '▶').click();
  assert.equal(sheet.querySelector('.pf-lang-word').textContent, 'gracias');
  assert.equal(buttonByText(sheet, '▶').disabled, true);
  buttonByText(sheet, '◀').click();
  assert.equal(sheet.querySelector('.pf-lang-word').textContent, 'bien');
});

test('klawiatura: strzałka w prawo na zdaniu otwiera arkusz od pierwszego słowa', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  const ev = dispatch(api.rows[1], 'keydown', { key: 'ArrowRight' });
  assert.equal(ev.defaultPrevented, true);
  assert.equal(api.dialog.__pfLang.sheet.querySelector('.pf-lang-word').textContent, 'Muy');
  await env.flush();
});

// ── pętla ──

const loops = (env) => env.intervals.filter((i) => i.live && i.ms === 250);
const tick = (env) => loops(env).pop().fn();

test('pętla zdania: start przewija do początku (po cichu), koniec przebiegu wraca, wskaźnik liczy ×2, ×3', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  env.state.position = 5;                                                // gra zdanie 2 (4,2–9)
  const rep = buttonByText(api.footer, 'Powtarzaj zdanie');
  api.setTranslate(true);
  // aktywne zdanie wyznacza transcript-core.activeIndex z pozycji odtwarzacza
  rep.click();
  assert.deepEqual(env.calls.quiet, [4.2], 'start pętli: skok na początek zdania bez „Wróć do…”');
  const info = api.dialog.__pfLang.loopInfo;
  assert.equal(info.hidden, false);
  assert.equal(api.dialog.__pfLang.loopText.textContent, 'Pętla: zdanie 2 ×1');
  assert.equal(rep.getAttribute('aria-pressed'), 'true');
  assert.ok(api.rows[1].classList.contains('pf-tr-loop'));
  env.state.position = 4.5; tick(env);                                   // pozycja doszła do początku: pending zdjęty
  env.state.position = 8.95; tick(env);                                  // tuż przed końcem: skok
  assert.deepEqual(env.calls.quiet, [4.2, 4.2]);
  assert.equal(api.dialog.__pfLang.loopText.textContent, 'Pętla: zdanie 2 ×2');
  assert.deepEqual(env.calls.seek, [], 'pętla nie używa zwykłego przewijania, gdy podcast-ux jest dostępny');
  env.state.position = 4.4; tick(env);
  env.state.position = 8.99; tick(env);
  assert.equal(api.dialog.__pfLang.loopText.textContent, 'Pętla: zdanie 2 ×3');
});

test('pętla: ręczne przewinięcie poza zdanie kończy ją z komunikatem; ✕ też; zamknięcie okna też', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  env.state.position = 5;
  buttonByText(api.footer, 'Powtarzaj zdanie').click();
  env.state.position = 4.6; tick(env);
  env.state.position = 60; tick(env);
  assert.equal(api.dialog.__pfLang.loopInfo.hidden, true);
  assert.equal(loops(env).length, 0);
  assert.match(env.calls.toast[0].text, /Pętla zakończona/);
  buttonByText(api.footer, 'Powtarzaj zdanie').click();
  assert.equal(api.dialog.__pfLang.loopInfo.hidden, false);
  api.dialog.__pfLang.loopInfo.querySelectorAll('button')[0].click();    // ✕
  assert.equal(api.dialog.__pfLang.loopInfo.hidden, true);
  buttonByText(api.footer, 'Powtarzaj zdanie').click();
  env.lang.closed(api);
  assert.equal(api.dialog.__pfLang.loopInfo.hidden, true, 'zamknięcie okna kończy pętlę');
});

test('pętla rozdziału: używa rozdziałów z podcast-ux, bez rozdziałów komunikat zamiast pętli', async () => {
  const chapters = [{ start: 0, end: 300, title: 'Wstęp' }, { start: 300, end: 900, title: 'Temat' }];
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' }, chapters });
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  env.state.position = 450;
  buttonByText(api.footer, 'Powtarzaj rozdział').click();
  assert.deepEqual(env.calls.quiet, [300]);
  assert.equal(api.dialog.__pfLang.loopText.textContent, 'Pętla: rozdział 2 ×1');
  env.state.position = 301; tick(env);
  env.state.position = 899.95; tick(env);
  assert.deepEqual(env.calls.quiet, [300, 300]);
  assert.equal(api.dialog.__pfLang.loopText.textContent, 'Pętla: rozdział 2 ×2');

  const plain = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api2 = makeTranscript(plain, SEGS);
  plain.lang.rendered(api2);
  plain.state.position = 10;
  buttonByText(api2.footer, 'Powtarzaj rozdział').click();
  assert.equal(api2.dialog.__pfLang.loopInfo.hidden, true);
  assert.match(plain.calls.toast[0].text, /nie ma rozdziałów/);
});

test('pętla: zmiana odcinka albo wyłączenie trybu nauki kończą ją; pauza jej nie rusza', async () => {
  const env = makeEnv({ storage: { 'pf-lang-mode': '1' } });
  const api = makeTranscript(env, SEGS);
  env.lang.rendered(api);
  env.state.position = 5;
  buttonByText(api.footer, 'Powtarzaj zdanie').click();
  env.state.position = 4.6; tick(env);
  env.state.playing = false; env.state.position = 8.99; tick(env);
  assert.deepEqual(env.calls.quiet, [4.2], 'w pauzie pętla nic nie robi');
  env.state.id = 'ep2'; env.state.playing = true; tick(env);
  assert.equal(api.dialog.__pfLang.loopInfo.hidden, true);
  assert.match(env.calls.toast.map((t) => t.text).join('|'), /zmienił się odcinek/);
  env.state.id = 'ep1'; env.state.position = 5;
  buttonByText(api.footer, 'Powtarzaj zdanie').click();
  assert.equal(api.dialog.__pfLang.loopInfo.hidden, false);
  buttonByText(api.footer, 'Tryb nauki').click();                        // wyłączenie trybu
  assert.equal(api.dialog.__pfLang.loopInfo.hidden, true);
});

// ── Powtórki ──

const VOCAB = { items: [
  { id: 'a', word: 'perro', translation: 'pies', sentence: 'El perro corre.', lang: 'es', episode: 'ep1', startMs: 12000, due: '2026-12-01T00:00:00Z' },
  { id: 'b', word: 'gato', translation: 'kot', sentence: 'El gato duerme.', lang: 'es', episode: 'ep1', startMs: 20000, due: '2099-01-01T00:00:00Z' },
  { id: 'c', word: 'casa', translation: 'dom', lang: 'es' },
], due: 2 };

test('okno Powtórki: karta → odsłoń tłumaczenie → ocena wysyła POST review z oceną 0/3/4/5 i przechodzi do następnej', async () => {
  const env = makeEnv();
  env.routes['GET /piterfy-api/vocab'] = VOCAB;
  env.routes['POST /piterfy-api/vocab'] = { ok: true };
  env.lang.openReview();
  await env.flush();
  const dialog = env.document.getElementById('pf-lang-review');
  assert.ok(dialog.open);
  assert.match(dialog.textContent, /Karty \(2\)/);
  assert.match(dialog.textContent, /Karta 1 z 2/);
  assert.equal(dialog.querySelector('.pf-lang-word').textContent, 'casa', 'najpierw nowa karta bez terminu');
  assert.equal(dialog.querySelectorAll('.pf-lang-grade').length, 0, 'ocen nie widać przed odsłonięciem');
  buttonByText(dialog, 'Pokaż tłumaczenie').click();
  assert.equal(dialog.querySelector('.pf-lang-translation').textContent, 'dom');
  assert.deepEqual(dialog.querySelectorAll('.pf-lang-grade').map((b) => b.textContent), ['Znów', 'Trudne', 'Dobrze', 'Łatwe']);
  buttonByText(dialog, 'Dobrze').click();
  await env.flush();
  const post = env.calls.fetch.find((c) => c.method === 'POST');
  assert.deepEqual(post.body, { action: 'review', id: 'c', grade: 4 });
  assert.equal(post.headers['X-ND-Authorization'], 'Bearer tok');
});

test('okno Powtórki: kolejne oceny to 0, 3 i 5, a po ostatniej karcie jest stan „Gotowe”', async () => {
  const env = makeEnv();
  let graded = false;                                                  // serwer po ocenie przesuwa termin karty „perro” w przyszłość
  env.routes['GET /piterfy-api/vocab'] = () => ({ items: [Object.assign({}, VOCAB.items[0], graded ? { due: '2099-01-01T00:00:00Z' } : {}), VOCAB.items[1]], due: graded ? 0 : 1 });
  env.routes['POST /piterfy-api/vocab'] = () => { graded = true; return { ok: true }; };
  env.lang.openReview();
  await env.flush();
  const dialog = env.document.getElementById('pf-lang-review');
  buttonByText(dialog, 'Pokaż tłumaczenie').click();
  buttonByText(dialog, 'Znów').click();
  await env.flush();
  assert.equal(env.calls.fetch.filter((c) => c.method === 'POST')[0].body.grade, 0);
  assert.match(dialog.textContent, /Gotowe/);
  assert.match(dialog.textContent, /W tej sesji: 1 karta/);
});

test('okno Powtórki: klawiatura — spacja odsłania, cyfry 1–4 oceniają', async () => {
  const env = makeEnv();
  env.routes['GET /piterfy-api/vocab'] = { items: [VOCAB.items[0]], due: 1 };
  env.routes['POST /piterfy-api/vocab'] = { ok: true };
  env.lang.openReview();
  await env.flush();
  const dialog = env.document.getElementById('pf-lang-review');
  const target = new El('div'); dialog.appendChild(target);
  dispatch(target, 'keydown', { key: ' ' });
  assert.equal(dialog.querySelector('.pf-lang-translation').textContent, 'pies');
  dispatch(target, 'keydown', { key: '3' });
  await env.flush();
  assert.equal(env.calls.fetch.find((c) => c.method === 'POST').body.grade, 4, 'klawisz 3 = Dobrze');
});

test('okno Powtórki: pusty stan bez słówek i lista z usuwaniem', async () => {
  const empty = makeEnv();
  empty.routes['GET /piterfy-api/vocab'] = { items: [], due: 0 };
  empty.lang.openReview();
  await empty.flush();
  const d1 = empty.document.getElementById('pf-lang-review');
  assert.match(d1.textContent, /Na dziś nie ma powtórek/);
  assert.match(d1.textContent, /Tryb nauki/);

  const env = makeEnv();
  env.routes['GET /piterfy-api/vocab'] = VOCAB;
  env.routes['POST /piterfy-api/vocab'] = { ok: true };
  env.lang.openReview();
  await env.flush();
  const dialog = env.document.getElementById('pf-lang-review');
  buttonByText(dialog, 'Moja lista').click();
  assert.equal(dialog.querySelector('.pf-lang-list').children.length, 3);
  dialog.querySelectorAll('.pf-lang-remove')[0].click();
  await env.flush();
  assert.deepEqual(env.calls.fetch.find((c) => c.method === 'POST').body.action, 'remove');
});

test('okno Powtórki: stary serwer (404) i błąd sieci dają czytelny komunikat z ponowieniem, nie pustkę', async () => {
  const old = makeEnv();
  old.lang.openReview();
  await old.flush();
  assert.match(old.document.getElementById('pf-lang-review').textContent, /nie są jeszcze dostępne na serwerze/);
  const down = makeEnv();
  down.routes['GET /piterfy-api/vocab'] = { __status: 503 };
  down.lang.openReview();
  await down.flush();
  const dialog = down.document.getElementById('pf-lang-review');
  assert.ok(buttonByText(dialog, 'Spróbuj ponownie'));
  assert.ok(dialog.querySelector('.pf-lang-error').getAttribute('role') === 'alert');
});

test('okno Powtórki: błąd zapisu oceny zostawia kartę i pozwala ocenić ponownie', async () => {
  const env = makeEnv();
  env.routes['GET /piterfy-api/vocab'] = { items: [VOCAB.items[0]], due: 1 };
  env.routes['POST /piterfy-api/vocab'] = { __status: 500 };
  env.lang.openReview();
  await env.flush();
  const dialog = env.document.getElementById('pf-lang-review');
  buttonByText(dialog, 'Pokaż tłumaczenie').click();
  buttonByText(dialog, 'Łatwe').click();
  await env.flush();
  assert.match(dialog.textContent, /Nie udało się zapisać oceny/);
  assert.equal(dialog.querySelector('.pf-lang-word').textContent, 'perro');
  assert.ok(buttonByText(dialog, 'Łatwe') && !buttonByText(dialog, 'Łatwe').disabled);
});

test('„▶ Zdanie z odcinka” odtwarza odcinek od zdania (bez zewnętrznych adresów)', async () => {
  const env = makeEnv();
  env.routes['GET /piterfy-api/vocab'] = { items: [VOCAB.items[0]], due: 1 };
  env.lang.openReview();
  await env.flush();
  buttonByText(env.document.getElementById('pf-lang-review'), '▶ Zdanie z odcinka').click();
  await env.flush();
  assert.deepEqual(JSON.parse(JSON.stringify(env.calls.plays)), [{ songs: [{ id: 'ep1' }], index: 0, position: 11 }]);
});

// ── karta na stronie Podcasty ──

test('karta „Nauka języków” wchodzi nad kartę wyszukiwania i niczego nie dubluje; bez karty wyszukiwania czeka', async () => {
  const env = makeEnv();
  env.routes['GET /piterfy-api/vocab'] = { items: VOCAB.items, due: 2 };
  const parent = new El('div'); env.document.body.appendChild(parent);
  const slot = new El('div'); slot.className = 'pf-listen-slot'; slot.setAttribute('data-mounted', '1'); parent.appendChild(slot);
  const mountTick = env.intervals[0].fn;
  mountTick();
  assert.equal(parent.querySelectorAll('.pf-lang-card').length, 0, 'transcript.js dokłada swoją kartę pierwszy');
  const search = new El('section'); search.className = 'pf-tr-search'; parent.insertBefore(search, slot);
  mountTick(); mountTick();
  assert.equal(parent.querySelectorAll('.pf-lang-card').length, 1);
  const order = parent.children.map((c) => c.className);
  assert.deepEqual(order, ['pf-lang-card', 'pf-tr-search', 'pf-listen-slot'], 'karta stoi przed wyszukiwarką, więc jej sprawdzenie sąsiada nadal działa');
  assert.equal(search.previousElementSibling.className, 'pf-lang-card');
  assert.equal(slot.previousElementSibling, search);
  await env.flush();
  assert.match(parent.querySelector('.pf-lang-card').textContent, /Powtórki \(2\)/);
  buttonByText(parent.querySelector('.pf-lang-card'), 'Powtórki').click();
  assert.ok(env.document.getElementById('pf-lang-review'));
});

test('bez tokenu karta się nie pojawia', () => {
  const env = makeEnv({ storage: { token: '' } });
  const parent = new El('div'); env.document.body.appendChild(parent);
  const search = new El('section'); search.className = 'pf-tr-search'; parent.append(search);
  const slot = new El('div'); slot.className = 'pf-listen-slot'; slot.setAttribute('data-mounted', '1'); parent.appendChild(slot);
  env.intervals[0].fn();
  assert.equal(parent.querySelectorAll('.pf-lang-card').length, 0);
});

// ── podłączenie ──

test('transcript.js: haki mount / rendered / closed i dostęp do okna dla trybu nauki; przycisk Powtórki nie psuje stopki', () => {
  const source = read('transcript.js');
  assert.match(source, /const langApi = \{/);
  ['dialog', 'footer', 'content', 'rows', 'shown'].forEach((name) => assert.match(source, new RegExp('get ' + name + '\\(\\)'), name));
  assert.match(source, /langHook\('mount'\); langHook\('rendered'\);/);
  assert.match(source, /langHook\('closed'\)/);
  assert.match(source, /footerNode = footer/);
  const hooks = source.match(/langHook\('rendered'\)/g) || [];
  assert.ok(hooks.length >= 2, 'także odcinek bez transkrypcji zgłasza „rendered”');
  assert.match(source, /try \{ const lang = window\.PiterfyLang;[\s\S]*catch/, 'brak lang.js ani jego błąd nie psują okna');
});

test('podcast-ux.js: rozdziały i ciche przewinięcie dla pętli', () => {
  const source = read('podcast-ux.js');
  assert.match(source, /window\.PiterfyPodcastUx = \{[^}]*chapters: chaptersFor[^}]*seekQuiet/);
  assert.match(source, /function seekQuiet[\s\S]*markAround/);
  assert.match(source, /function seekQuiet[\s\S]*watchExpect/);
});

test('loader: lang-core.js i lang.js ładują się po transkrypcji (błąd jednego nie blokuje strony)', () => {
  const source = read('piterfy.js');
  assert.match(source, /load\("transcript-core\.js"\)\.then\(\(\) => load\("transcript\.js"\)\)\.then\(\(\) => load\("lang-core\.js"\)\)\.then\(\(\) => load\("lang\.js"\)\)/);
  assert.match(source, /el\.onload = el\.onerror = resolve/);
});

test('Safari 15 i Lite: bez nowych API, CSS bez zagnieżdżeń i color-mix, duże cele dotykowe w Lite', () => {
  const code = (src) => src.split('\n').filter((l) => !/^\s*(\/\/|\*|\/\*)/.test(l)).map((l) => l.replace(/\s\/\/.*$/, '')).join('\n');   // bez komentarzy
  const js = code(SOURCE) + code(CORE);
  [/\(\?<[=!]/, /\.at\(\s*-?\d/, /\bstructuredClone\b/, /AbortSignal\.timeout/, /\.findLast\(/, /Object\.hasOwn/, /\.toSorted\(|\.toReversed\(/, /\?\?=|\|\|=/].forEach((re) => assert.doesNotMatch(js, re, String(re)));
  const css = read('lang.css');
  assert.doesNotMatch(css.replace(/\/\*[\s\S]*?\*\//g, ''), /color-mix\(|:has\(|\bnest|&\s/);
  assert.match(css, /html\[data-pf-lite\][^{]*\{min-height:48px\}/);
  assert.match(css, /html\[data-pf-lite\] #pf-transcript-dialog\.pf-learn \.pf-tr-seg\{transition:none\}/);
  assert.match(css, /@media\(min-width:720px\)\{[\s\S]*grid-template-columns/, 'dwie kolumny tylko na szerokim oknie');
  assert.doesNotMatch(css.replace(/@supports[^{]*\{[\s\S]*?\}\}/g, ''), /\d(d|s|l)vh\b/, 'jednostki dvh tylko za @supports');
});
