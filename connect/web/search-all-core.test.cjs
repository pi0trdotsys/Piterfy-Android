/* Wyszukiwanie zunifikowane na stronie „Podcasty”: logika (search-all-core.js), karta w udawanej przeglądarce (search-all.js) i podłączenie
 * (loader w piterfy.js, wyłączenie w trybie Lite, zasady Safari 15). */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = (f) => fs.readFileSync(path.join(__dirname, f), 'utf8');
const core = require('./search-all-core.js');
const CORE_SRC = read('search-all-core.js');
const SOURCE = read('search-all.js');

// ── składanie tekstu i zapytania ──

test('fold: bez wielkości liter i diakrytyków, znaki inne niż litery i cyfry to spacje', () => {
  assert.equal(core.fold('  Łódź — Kaliska!  '), 'lodz kaliska');
  assert.equal(core.fold('Señor MAÑANA'), 'senor manana');
  assert.equal(core.fold(null), '');
});

test('tokens i validQuery: co najmniej dwa znaki', () => {
  assert.deepEqual(core.tokens(' Łódź  Kaliska '), ['lodz', 'kaliska']);
  assert.deepEqual(core.tokens('a'), []);
  assert.equal(core.validQuery('ab'), true);
  assert.equal(core.validQuery(' a '), false);
  assert.equal(core.validQuery('!!'), false);
});

// ── biblioteka (search3) ──

test('searchUrl: dane sesji w zapytaniu, bez nich albo przy krótkim zapytaniu null', () => {
  const url = core.searchUrl({ user: 'ola', token: 'tok', salt: 'sól' }, '  raport  ');
  assert.ok(url.startsWith('/rest/search3?'));
  const params = new URLSearchParams(url.split('?')[1]);
  assert.equal(params.get('query'), 'raport');
  assert.equal(params.get('u'), 'ola');
  assert.equal(params.get('artistCount'), '0');
  assert.equal(params.get('f'), 'json');
  assert.equal(core.searchUrl({ user: '', token: 't', salt: 's' }, 'raport'), null);
  assert.equal(core.searchUrl({ user: 'ola', token: 't', salt: 's' }, 'a'), null);
  assert.equal(core.searchUrl(null, 'raport'), null);
});

const search3 = (song, album) => ({ 'subsonic-response': { status: 'ok', searchResult3: { song, album } } });

test('normalizeSearch: odcinki odcięte od muzyki, audycje z albumów i z odcinków', () => {
  const body = search3([
    { id: 'm1', title: 'Piosenka', album: 'Płyta', genre: 'Rock', albumId: 'al1' },
    { id: 'e1', title: 'Odcinek 1', album: 'Raport', genre: 'Podcast', albumId: 'sh1', duration: 3600 },
    { id: 'e2', title: 'Bez gatunku', album: 'Inna', path: 'Podcasty/Inna/x.mp3', albumId: 'sh2' },
  ], [
    { id: 'al1', name: 'Płyta' },
    { id: 'sh1', name: 'Raport o stanie świata' },
    { id: 'sh3', name: 'Z gatunkiem', genre: 'Podcast' },
  ]);
  const found = core.normalizeSearch(body);
  assert.deepEqual(found.episodes.map((e) => e.id), ['e1', 'e2']);
  assert.equal(found.episodes[0].duration, 3600);
  assert.deepEqual(found.shows.map((s) => s.id), ['sh1', 'sh3', 'sh2']);       // albumy najpierw, potem audycje tylko z odcinków
  assert.equal(found.shows[2].name, 'Inna');
});

test('normalizeSearch: pojedynczy obiekt zamiast listy, zepsuta odpowiedź i limit odcinków', () => {
  const one = core.normalizeSearch(search3({ id: 'e1', title: 'T', genre: 'Podcast' }, undefined));
  assert.equal(one.episodes.length, 1);
  assert.deepEqual(core.normalizeSearch(null), { episodes: [], shows: [] });
  assert.deepEqual(core.normalizeSearch({ 'subsonic-response': { status: 'failed' } }), { episodes: [], shows: [] });
  const many = core.normalizeSearch(search3(Array.from({ length: 30 }, (_, i) => ({ id: 'e' + i, title: 'T' + i, genre: 'Podcast' })), []));
  assert.equal(many.episodes.length, core.MAX_EPISODES);
});

// ── słówka ──

const word = (id, w, translation = '', sentence = '', extra = {}) => Object.assign({ id, word: w, translation, sentence, lang: 'es', episode: 'O ' + id, startMs: 0, due: null, added: null }, extra);

test('normalizeVocab: pola, odrzucanie wpisów bez słowa i zepsutej odpowiedzi', () => {
  const items = core.normalizeVocab({ items: [{ id: 'a', word: ' casa ', translation: 'dom', sentence: 'Mi casa', lang: 'es', episode: 'O', startMs: 1500, due: 100, added: 50 }, { id: 'b' }, null] });
  assert.equal(items.length, 1);
  assert.equal(items[0].word, 'casa');
  assert.equal(items[0].startMs, 1500);
  assert.deepEqual(core.normalizeVocab(null), []);
  assert.deepEqual(core.normalizeVocab({ items: 'x' }), []);
});

test('matchWords: dokładne, początek, początek wyrazu, fragment; słowo przed tłumaczeniem przed zdaniem', () => {
  const items = [word('contains', 'descasar'), word('start', 'la casa grande'), word('prefix', 'casaca'), word('exact', 'casa')];
  assert.deepEqual(core.matchWords(items, 'casa').map((h) => h.item.id), ['exact', 'prefix', 'start', 'contains']);
  const fields = core.matchWords([word('s', 'perro', 'pies', 'Mi casa es tu casa'), word('t', 'hogar', 'casa'), word('w', 'casa', 'dom')], 'casa');
  assert.deepEqual(fields.map((h) => h.item.id + ':' + h.field), ['w:word', 't:translation', 's:sentence']);
});

test('matchWords: diakrytyki, limit, krótkie zapytanie i remis (do powtórki, potem nowsze)', () => {
  assert.deepEqual(core.matchWords([word('1', 'señor', 'Pan'), word('2', 'mañana')], 'SENOR').map((h) => h.item.id), ['1']);
  assert.equal(core.matchWords(Array.from({ length: 20 }, (_, i) => word('' + i, 'casa' + i)), 'casa').length, core.MAX_WORDS);
  assert.deepEqual(core.matchWords([word('1', 'casa')], 'c'), []);
  const now = 1_800_000_000_000;
  const tie = [
    word('later', 'casa', '', '', { due: now + 86_400_000, added: 3 }),
    word('old', 'casa', '', '', { due: (now - 1000) / 1000, added: 1 }),         // due w sekundach też działa
    word('new', 'casa', '', '', { due: now - 1000, added: 2 }),
  ];
  assert.deepEqual(core.matchWords(tie, 'casa', 6, now).map((h) => h.item.id), ['new', 'old', 'later']);
});

// ── podświetlenie ──

test('highlightRanges: fraza, osobne słowa, scalanie, pozycje w oryginale z diakrytykami', () => {
  assert.deepEqual(core.highlightRanges('Ala stan świata ma kota', 'stan swiata'), [[4, 15]]);
  assert.deepEqual(core.highlightRanges('stan świata: raport', 'raport stan'), [[0, 4], [13, 19]]);
  assert.deepEqual(core.highlightRanges('abcdef', 'abc cde'), [[0, 5]]);
  assert.deepEqual(core.highlightRanges('nic', 'xyz'), []);
  assert.deepEqual(core.highlightRanges('Łódź', 'lodz'), [[0, 4]]);
  assert.deepEqual(core.highlightRanges('tekst', ''), []);
});

test('parts: kawałki z flagą trafienia składają się z powrotem w oryginał', () => {
  const parts = core.parts('Ala stan świata ma kota', 'stan swiata');
  assert.deepEqual(parts.map((p) => p.hit), [false, true, false]);
  assert.equal(parts.map((p) => p.text).join(''), 'Ala stan świata ma kota');
  assert.deepEqual(core.parts('abc', 'zz'), [{ text: 'abc', hit: false }]);
});

// ── karta w udawanej przeglądarce ──

class Node_ {
  constructor(tag) { this.tag = tag; this.children = []; this.parentNode = null; this.attrs = {}; this.listeners = {}; this.className = ''; this.style = {}; this.value = ''; this._text = ''; this.nodeType = 1; }
  set textContent(v) { this._text = String(v); this.children = []; }
  get textContent() { return this._text + this.children.map((c) => c.textContent).join(''); }
  appendChild(c) { c.parentNode = this; this.children.push(c); return c; }
  insertBefore(c, ref) { c.parentNode = this; const i = ref ? this.children.indexOf(ref) : -1; if (i < 0) this.children.push(c); else this.children.splice(i, 0, c); return c; }
  replaceChildren() { this.children = []; this._text = ''; }
  get nextSibling() { const p = this.parentNode; if (!p) return null; const i = p.children.indexOf(this); return p.children[i + 1] || null; }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; }
  hasAttribute(k) { return k in this.attrs; }
  addEventListener(name, fn) { (this.listeners[name] = this.listeners[name] || []).push(fn); }
  dispatch(name) { (this.listeners[name] || []).forEach((fn) => fn({ preventDefault() {} })); }
  matches(sel) {
    const m = /^([a-z0-9]+)?((?:\.[\w-]+)*)(?:\[([\w-]+)="([^"]*)"\])?$/i.exec(sel);
    if (!m) return false;
    if (m[1] && this.tag !== m[1].toLowerCase()) return false;
    for (const c of (m[2] || '').split('.').filter(Boolean)) if (!this.className.split(' ').includes(c)) return false;
    if (m[3] && this.attrs[m[3]] !== m[4] && !(m[3] === 'type' && this.type === m[4])) return false;
    return true;
  }
  all(sel, out = []) { for (const c of this.children) { if (c.nodeType === 1) { if (c.matches(sel)) out.push(c); c.all(sel, out); } } return out; }
  querySelector(sel) { return this.all(sel)[0] || null; }
  querySelectorAll(sel) { return this.all(sel); }
}

function build({ lite = false, fetchImpl } = {}) {
  const calls = [];
  const document = {
    documentElement: { hasAttribute: (k) => lite && k === 'data-pf-lite' },
    head: new Node_('head'), body: new Node_('body'), currentScript: { src: 'https://x.test/piterfy-ui/search-all.js?v=7' },
    createElement: (tag) => new Node_(tag), createTextNode: (t) => { const n = new Node_('#text'); n.nodeType = 3; n._text = t; return n; },
    getElementById: (id) => document.head.all('link').find((l) => l.id === id) || null,
    querySelectorAll: (sel) => document.body.all(sel),
  };
  const store = { username: 'ola', token: 'jwt', 'subsonic-token': 'tok', 'subsonic-salt': 'salt' };
  const timers = [];
  const win = {
    document, localStorage: { getItem: (k) => store[k] || null }, AbortController, Promise, URLSearchParams, console, Date, Math, encodeURIComponent,
    setInterval: (fn) => { timers.push(fn); return timers.length; }, setTimeout: () => 0,
    fetch: (url, options) => { calls.push({ url, options }); return fetchImpl(url, options); },
  };
  win.window = win;
  vm.createContext(win);
  vm.runInContext(CORE_SRC, win);
  win.PiterfySearchAllCore = win.PiterfySearchAllCore || vm.runInContext('typeof PiterfySearchAllCore !== "undefined" ? PiterfySearchAllCore : undefined', win);
  vm.runInContext(SOURCE, win, { filename: 'search-all.js' });
  const card = new Node_('section'); card.className = 'pf-tr-search';
  const heading = card.appendChild(new Node_('h2')); heading.textContent = 'Szukaj w transkrypcjach';
  const form = card.appendChild(new Node_('form'));
  const input = form.appendChild(new Node_('input')); input.type = 'search';
  const results = card.appendChild(new Node_('ul')); results.className = 'pf-tr-results';
  document.body.appendChild(card);
  return { win, document, card, form, input, results, heading, calls, timers };
}

const json = (body, status = 200) => Promise.resolve({ ok: status >= 200 && status < 300, status, json: () => Promise.resolve(body) });
const vocabBody = { items: [{ id: 'v1', word: 'casa', translation: 'dom', sentence: 'Mi casa es tu casa', lang: 'es', episode: 'Hiszpański 1', startMs: 1000, due: 0, added: 5 }] };
const libraryBody = search3(
  [{ id: 'e1', title: 'Raport o casa', album: 'Raport', genre: 'Podcast', albumId: 'sh1', duration: 3725 }, { id: 'm1', title: 'Casa blanca', genre: 'Rock' }],
  [{ id: 'sh1', name: 'Raport o stanie świata' }],
);
const okFetch = (url) => (url.startsWith('/rest/search3') ? json(libraryBody) : json(vocabBody));
const settle = async () => { for (let i = 0; i < 12; i++) await new Promise((r) => setImmediate(r)); };
const texts = (node) => node.all('h3').map((h) => h.textContent);

test('karta: jednorazowe podpięcie, nowy nagłówek i miejsce pod listą transkrypcji', () => {
  const t = build({ fetchImpl: okFetch });
  t.win.PiterfySearchAll.mountAll(); t.win.PiterfySearchAll.mountAll();
  assert.equal(t.card.hasAttribute('data-pf-all'), true);
  assert.equal(t.heading.textContent, 'Szukaj w podcastach i słówkach');
  assert.equal(t.card.all('.pf-all').length, 1);
  assert.equal(t.card.children[t.card.children.indexOf(t.results) + 1].className, 'pf-all');
  assert.equal(t.form.listeners.submit.length, 1);
  assert.ok(t.document.head.all('link').some((l) => l.id === 'pf-search-all-css' && l.href.endsWith('search-all.css?v=7')));
});

test('karta: zapytanie pokazuje audycje, odcinki (muzyka pominięta) i słówka z podświetleniem', async () => {
  const t = build({ fetchImpl: okFetch });
  t.win.PiterfySearchAll.mountAll();
  t.input.value = 'casa';
  t.form.dispatch('submit');
  await settle();
  const box = t.card.querySelector('.pf-all');
  assert.deepEqual(texts(box), ['Audycje', 'Odcinki', 'Słówka']);
  const text = box.textContent;
  assert.ok(text.includes('Raport o stanie świata') && text.includes('Raport o casa') && text.includes('1:02:05'), text);
  assert.ok(!text.includes('Casa blanca'), 'muzyka nie trafia do sekcji odcinków');
  assert.ok(text.includes('dom') && text.includes('Hiszpański 1'));
  assert.equal(box.all('mark').length, 2);     // fraza w tytule odcinka i w słowie (tłumaczenie i zdanie bez zaznaczenia, bo trafiło słowo)
  const search = t.calls.find((c) => c.url.startsWith('/rest/search3'));
  assert.ok(search.url.includes('query=casa') && search.url.includes('t=tok'));
  const vocabCall = t.calls.find((c) => c.url === '/piterfy-api/vocab');
  assert.equal(vocabCall.options.headers['X-ND-Authorization'], 'Bearer jwt');
  assert.equal(box.all('.pf-all-note').length, 0);
});

test('karta: krótkie zapytanie nie pyta sieci i czyści sekcje', async () => {
  const t = build({ fetchImpl: okFetch });
  t.win.PiterfySearchAll.mountAll();
  t.input.value = 'casa'; t.form.dispatch('submit'); await settle();
  const before = t.calls.length;
  t.input.value = 'c'; t.form.dispatch('submit'); await settle();
  assert.equal(t.calls.length, before);
  assert.equal(t.card.querySelector('.pf-all').children.length, 0);
});

test('karta: błąd biblioteki to uwaga, a słówka dalej się pokazują', async () => {
  const t = build({ fetchImpl: (url) => (url.startsWith('/rest/search3') ? json({}, 500) : json(vocabBody)) });
  t.win.PiterfySearchAll.mountAll();
  t.input.value = 'casa'; t.form.dispatch('submit'); await settle();
  const box = t.card.querySelector('.pf-all');
  assert.deepEqual(texts(box), ['Słówka']);
  assert.ok(box.querySelector('.pf-all-note').textContent.includes('bibliotekę'));
});

test('karta: brak trybu nauki (404) to cicho pominięte słówka, bez uwagi', async () => {
  const t = build({ fetchImpl: (url) => (url.startsWith('/rest/search3') ? json(libraryBody) : json({}, 404)) });
  t.win.PiterfySearchAll.mountAll();
  t.input.value = 'casa'; t.form.dispatch('submit'); await settle();
  const box = t.card.querySelector('.pf-all');
  assert.deepEqual(texts(box), ['Audycje', 'Odcinki']);
  assert.equal(box.all('.pf-all-note').length, 0);
});

test('karta: nowsze zapytanie unieważnia starsze, nawet gdy starsze odpowie później', async () => {
  let release;
  const slow = new Promise((resolve) => { release = () => resolve({ ok: true, status: 200, json: () => Promise.resolve(search3([{ id: 'old', title: 'Stary wynik', genre: 'Podcast' }], [])) }); });
  const t = build({
    fetchImpl: (url, options) => {
      if (url === '/piterfy-api/vocab') return json({ items: [] });
      return url.includes('query=stare') ? slow : json(search3([{ id: 'new', title: 'Nowy wynik', genre: 'Podcast' }], []));
    },
  });
  t.win.PiterfySearchAll.mountAll();
  t.input.value = 'stare'; t.form.dispatch('submit');
  t.input.value = 'nowe'; t.form.dispatch('submit');
  await settle();
  release(); await settle();
  const text = t.card.querySelector('.pf-all').textContent;
  assert.ok(text.includes('Nowy wynik') && !text.includes('Stary wynik'), text);
});

test('karta: przycisk odtwarzania woła PiterfyLibrary.play z id odcinka', async () => {
  const t = build({ fetchImpl: okFetch });
  const played = [];
  t.win.PiterfyLibrary = { play: (songs, index, position) => { played.push([songs, index, position]); return Promise.resolve(); } };
  t.win.PiterfySearchAll.mountAll();
  t.input.value = 'casa'; t.form.dispatch('submit'); await settle();
  t.card.all('button')[0].dispatch('click');
  assert.equal(JSON.stringify(played), JSON.stringify([[[{ id: 'e1' }], 0, 0]]));
});

test('tryb Lite: moduł się nie uruchamia', () => {
  const t = build({ lite: true, fetchImpl: okFetch });
  assert.equal(t.win.PiterfySearchAll, undefined);
  assert.equal(t.timers.length, 0);
});

// ── podłączenie ──

test('loader: moduły ładują się po transkrypcjach i trybie nauki, tylko poza Lite', () => {
  const loader = read('piterfy.js').split('// piterfy-flow-loader')[1].split('// piterfy-flow-loader-end')[0];
  assert.ok(/if \(lite\) load\("transcript-core\.js"\);\s*else load\("transcript-core\.js"\)/.test(loader));
  const order = ['transcript.js', 'lang-core.js', 'lang.js', 'search-all-core.js', 'search-all.js'].map((f) => loader.indexOf('load("' + f + '")'));
  assert.ok(order.every((i) => i > 0), 'brakuje ładowania: ' + order);
  assert.deepEqual(order, order.slice().sort((a, b) => a - b));
  assert.ok(loader.indexOf('search-all') > loader.indexOf('else load('), 'search-all tylko w gałęzi bez Lite');
});

test('zasady Safari 15: bez lookbehind, AbortSignal.timeout, replaceAll, at() i operatora ??=', () => {
  for (const [name, src] of [['search-all-core.js', CORE_SRC], ['search-all.js', SOURCE]]) {
    assert.ok(!/\(\?<[=!]/.test(src), name + ': lookbehind');
    assert.ok(!/AbortSignal\.timeout/.test(src.replace(/\/\/.*$/gm, '')), name + ': AbortSignal.timeout');
    assert.ok(!/\.replaceAll\(|\.at\(-?\d|\?\?=|structuredClone/.test(src), name + ': API nowsze niż Safari 15');
    assert.doesNotThrow(() => new vm.Script(src, { filename: name }));
  }
});
