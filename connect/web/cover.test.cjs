/* cover.js na atrapie przeglądarki (mały model DOM z obsługą selektorów, których cover.js używa) + podłączenie do reszty strony. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const read = (f) => fs.readFileSync(path.join(__dirname, f), "utf8");
const core = require("./cover-core.js");

// ── atrapa DOM ──
class El {
  constructor(tag, cls, attrs) {
    this.tagName = tag.toUpperCase();
    this.children = [];
    this.parentNode = null;
    this.attrs = Object.assign({}, attrs || {});
    this.classes = new Set(String(cls || "").split(/\s+/).filter(Boolean));
    this.styleVars = {};
    this.textContent = "";
    this.nodeType = 1;
    this.complete = true;
    this.naturalWidth = 0;
    const self = this;
    this.classList = {
      add: (c) => self.classes.add(c), remove: (c) => self.classes.delete(c), contains: (c) => self.classes.has(c),
    };
    this.style = { setProperty: (k, v) => { self.styleVars[k] = v; } };
  }
  get className() { return [...this.classes].join(" "); }
  set className(v) { this.classes = new Set(String(v).split(/\s+/).filter(Boolean)); }
  append(...kids) { kids.forEach((k) => { k.parentNode = this; this.children.push(k); }); return this; }
  insertBefore(node, ref) { node.parentNode = this; this.children.splice(this.children.indexOf(ref), 0, node); }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; }
  hasAttr(k) { return k in this.attrs; }
  hasAttribute(k) { return k in this.attrs; }
  remove() { if (this.parentNode) { this.parentNode.children = this.parentNode.children.filter((c) => c !== this); this.parentNode = null; } }
  all() { return this.children.reduce((out, c) => out.concat([c], c.all()), []); }
  matches(sel) { return matchesSel(this, sel, null); }
  closest(sel) { for (let n = this; n && n.nodeType === 1; n = n.parentNode) if (matchesSel(n, sel, null)) return n; return null; }
  querySelectorAll(sel) { return this.all().filter((n) => matchesSel(n, sel, this)); }
  querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
  get dataset() { return {}; }
}

/** Selektor złożony: tag?, .klasy, [atrybut], :not([atrybut]), :scope. */
function compound(el, token, scope) {
  let rest = token, ok = true;
  const tag = /^[a-z][a-z0-9]*/i.exec(rest);
  if (tag) { ok = ok && el.tagName === tag[0].toUpperCase(); rest = rest.slice(tag[0].length); }
  while (rest) {
    let m;
    if ((m = /^\.([\w-]+)/.exec(rest))) { ok = ok && el.classes.has(m[1]); }
    else if ((m = /^:not\(\[([\w-]+)\]\)/.exec(rest))) { ok = ok && !el.hasAttr(m[1]); }
    else if ((m = /^\[([\w-]+)\]/.exec(rest))) { ok = ok && el.hasAttr(m[1]); }
    else if ((m = /^:scope/.exec(rest))) { ok = ok && el === scope; }
    else throw new Error("selektor spoza atrapy: " + rest);
    rest = rest.slice(m[0].length);
  }
  return ok;
}
function matchesSel(el, sel, scope) {
  return sel.split(",").some((one) => {
    const parts = one.trim().replace(/\s*>\s*/g, " > ").split(/\s+/);
    const test = (node, idx) => {
      const part = parts[idx];
      if (!compound(node, part, scope)) return false;
      if (idx === 0) return true;
      const rel = parts[idx - 1];
      if (rel === ">") return !!node.parentNode && node.parentNode.nodeType === 1 && test(node.parentNode, idx - 2);
      for (let p = node.parentNode; p && p.nodeType === 1; p = p.parentNode) if (test(p, idx - 1)) return true;
      return false;
    };
    return test(el, parts.length - 1);
  });
}

function setup(options) {
  const o = options || {};
  const html = new El("html", "", o.lite ? { "data-pf-lite": "" } : {});
  html.dataset = { pfRoute: o.route || "start" };
  Object.defineProperty(html, "dataset", { value: { pfRoute: o.route || "start" } });
  const body = new El("body");
  const main = new El("div", "", { id: "main-content" });
  body.append(main);
  html.append(body);
  const listeners = {};
  let observed = null;
  const timers = [];
  const document = {
    documentElement: html, body, getElementById: (id) => (id === "main-content" ? main : null),
    addEventListener: (type, fn, capture) => { (listeners[type] = listeners[type] || []).push({ fn, capture }); },
    createElement: (tag) => new El(tag),
  };
  const sandbox = {
    window: null, document, localStorage: { getItem: (k) => (o.storage || {})[k] || null },
    MutationObserver: function (cb) { this.observe = () => { observed = cb; }; },
    setTimeout: (fn) => { timers.push(fn); return timers.length; },
  };
  sandbox.window = sandbox;
  sandbox.PiterfyCoverCore = core;
  vm.createContext(sandbox);
  vm.runInContext(read("cover.js"), sandbox, { filename: "cover.js" });
  const flush = () => { while (timers.length) timers.shift()(); };
  return {
    sandbox, main, html, flush, trigger: () => { if (observed) observed([]); flush(); },
    fireError: (img) => (listeners.error || []).forEach((l) => l.fn({ target: img })),
  };
}

const card = (title, opts) => {
  const o = opts || {};
  const art = new El("span", "pf-card-art" + (o.round ? "" : ""), o.attrs);
  let img = null;
  if (o.img !== false) { img = new El("img", "", { src: "/rest/getCoverArt?id=al-1&size=300" }); img.complete = !!o.loaded; img.naturalWidth = o.loaded ? 300 : 0; art.append(img); }
  const t = new El("span", "pf-card-title"); t.textContent = title;
  const c = new El("a", "pf-card" + (o.round ? " pf-round" : "")).append(art, t);
  return { c, art, img };
};

test("karta bez obrazka dostaje zamiennik od razu; kolor i monogram zależą od tytułu", () => {
  const t = setup();
  const a = card("Komputer Świat Podcast", { img: false }), b = card("Abbey Road", { img: false });
  t.main.append(a.c, b.c);
  t.trigger();
  assert.ok(a.art.classes.has("pf-cv") && b.art.classes.has("pf-cv"));
  const ua = decodeURIComponent(a.art.styleVars["--pf-cv"]), ub = decodeURIComponent(b.art.styleVars["--pf-cv"]);
  assert.match(ua, /^url\("data:image\/svg\+xml,/);
  assert.match(ua, />KŚ</);
  assert.match(ub, />AR</);
  assert.ok(a.art.styleVars["--pf-cv"].endsWith('")'));
});

test("karta z obrazkiem, który się jeszcze ładuje: zamiennik na czas ładowania; załadowany obrazek zostaje bez zamiennika", () => {
  const t = setup();
  const loading = card("Ładuje się"), done = card("Gotowa", { loaded: true });
  t.main.append(loading.c, done.c);
  t.trigger();
  assert.ok(loading.art.classes.has("pf-cv"));
  assert.ok(!done.art.classes.has("pf-cv"));
});

test("znany kolor okładki (klasa pf-ph z speed.js) ma pierwszeństwo przed zamiennikiem na czas ładowania", () => {
  const t = setup();
  const known = card("Znana");
  known.art.classList.add("pf-ph");
  t.main.append(known.c);
  t.trigger();
  assert.ok(!known.art.classes.has("pf-cv"));
});

test("błąd ładowania obrazka: zamiennik przebija nawet znany kolor (pf-ph znika)", () => {
  const t = setup();
  const k = card("Uszkodzona okładka", { loaded: true });
  k.art.classList.add("pf-ph");
  t.main.append(k.c);
  t.trigger();
  t.fireError(k.img);
  assert.ok(k.art.classes.has("pf-cv"));
  assert.ok(!k.art.classes.has("pf-ph"));
  assert.match(decodeURIComponent(k.art.styleVars["--pf-cv"]), />UO</);
});

test("karty z własnym wyglądem (mix, dzienny) i szkielety nie dostają zamiennika", () => {
  const t = setup();
  const mix = card("Mix", { img: false, attrs: { "data-pf-art": "mix" } });
  const sk = card("Szkielet", { img: false });
  sk.art.classList.add("pf-skeleton");
  t.main.append(mix.c, sk.c);
  t.trigger();
  assert.ok(!mix.art.classes.has("pf-cv"));
  assert.ok(!sk.art.classes.has("pf-cv"));
});

test("rodzaj: podcast z atrybutu, z trasy #/podcasty, artysta dla okrągłych kart, w pozostałych muzyka", () => {
  const t = setup({ route: "podcasty" });
  const show = card("Futura Podcast", { img: false });
  t.main.append(show.c);
  t.trigger();
  assert.ok(decodeURIComponent(show.art.styleVars["--pf-cv"]).includes("M12 14a3 3 0 0 0 3-3V5"), "mikrofon na trasie podcastów");

  const t2 = setup();
  const tagged = card("Odcinek", { img: false, attrs: { "data-pf-kind": "podcast" } });
  const artist = card("Metallica", { img: false, round: true });
  const music = card("Abbey Road", { img: false });
  t2.main.append(tagged.c, artist.c, music.c);
  t2.trigger();
  assert.ok(decodeURIComponent(tagged.art.styleVars["--pf-cv"]).includes("M12 14a3 3 0 0 0 3-3V5"));
  const artistUri = decodeURIComponent(artist.art.styleVars["--pf-cv"]);
  assert.ok(!artistUri.includes("M12 3v10.55") && !artistUri.includes("M12 14a3 3 0 0 0 3-3V5"), "artysta: bez ikony nuty i mikrofonu");
  assert.match(artistUri, />M</);
  assert.ok(decodeURIComponent(music.art.styleVars["--pf-cv"]).includes("M12 3v10.55"));
});

test("wiersz utworu: uszkodzony obrazek zastępuje span o tym samym miejscu, kolor jak album, napis z tytułu utworu", () => {
  const t = setup();
  const row = new El("div", "pf-song");
  const main = new El("span", "pf-song-main");
  const img = new El("img", "", { src: "/rest/getCoverArt?id=x&size=80" });
  img.complete = false;   // jeszcze się ładuje: dopóki nie zawiedzie, wiersz zostaje bez zamiennika
  const text = new El("span", "pf-song-text");
  const title = new El("span", "pf-song-title"); title.textContent = "Come Together";
  text.append(title);
  main.append(img, text);
  const album = new El("span", "pf-song-album"); album.textContent = "Abbey Road";
  row.append(main, album);
  t.main.append(row);
  t.trigger();
  assert.equal(main.children.length, 2, "proaktywnie nic nie dodajemy dla wierszy");
  t.fireError(img);
  assert.equal(main.children[0].className, "pf-cv-fill");
  assert.equal(main.children[0].getAttribute("aria-hidden"), "true");
  const uri = decodeURIComponent(main.children[0].styleVars["--pf-cv"]);
  assert.match(uri, />CT</);
  assert.ok(uri.includes(core.paletteFor("Abbey Road").from), "kolor z albumu");
  t.fireError(img);
  assert.equal(main.children.filter((c) => c.className === "pf-cv-fill").length, 1, "drugi błąd nie dubluje zamiennika");
  assert.equal(main.children.filter((c) => c.tagName === "IMG").length, 0, "uszkodzony obrazek znika");
});

test("wiersz, któremu obrazek usunięto zanim cover.js się załadował, dostaje zamiennik przed tekstem (raz)", () => {
  const t = setup();
  const row = new El("div", "pf-song");
  const main = new El("span", "pf-song-main");
  const text = new El("span", "pf-song-text");
  const title = new El("span", "pf-song-title"); title.textContent = "Radio Ga Ga";
  text.append(title);
  main.append(text);
  row.append(main);
  t.main.append(row);
  t.trigger();
  assert.equal(main.children[0].className, "pf-cv-fill");
  assert.equal(main.children[1], text);
  t.trigger();
  assert.equal(main.children.length, 2, "drugi skan nie dubluje");
  assert.equal(main.getAttribute("data-pf-cvr"), "1");
});

test("Lite: płaski zamiennik i brak zamiennika na czas ładowania", () => {
  const t = setup({ lite: true });
  const loading = card("Ładuje się"), none = card("Bez okładki", { img: false });
  t.main.append(loading.c, none.c);
  t.trigger();
  assert.ok(!loading.art.classes.has("pf-cv"));
  assert.ok(none.art.classes.has("pf-cv"));
  const uri = decodeURIComponent(none.art.styleVars["--pf-cv"]);
  assert.doesNotMatch(uri, /Gradient/);
});

test("wyłączenie przez localStorage pf-cover-ph=0 i brak rdzenia: skrypt nic nie robi", () => {
  const off = setup({ storage: { "pf-cover-ph": "0" } });
  assert.equal(off.sandbox.PiterfyCover, undefined);
  const sandbox = { window: null, document: {}, localStorage: { getItem: () => null } };
  sandbox.window = sandbox;
  vm.createContext(sandbox);
  vm.runInContext(read("cover.js"), sandbox);
  assert.equal(sandbox.PiterfyCover, undefined);
});

// ── podłączenie ──
const piterfy = read("piterfy.js");

test("loader okładek: css + rdzeń (jeśli boot.js go nie załadował) + cover.js, także w trybie Lite, błąd jednego pliku nie blokuje reszty", () => {
  const start = piterfy.indexOf("// piterfy-cover-loader\n");
  const end = piterfy.indexOf("// piterfy-cover-loader-end");
  assert.ok(start > 0 && end > start);
  const block = piterfy.slice(start, end);
  assert.match(block, /cover\.css/);
  assert.match(block, /cover-core\.js/);
  assert.match(block, /load\("cover\.js"\)/);
  assert.match(block, /el\.onload = el\.onerror = resolve/);
  assert.doesNotMatch(block, /data-pf-lite.*return/);
});

test("boot.js ładuje cover-core.js zawsze (także w Lite), a rozmiar okładki w piterfy.js idzie przez snapSize z limitem 160 w Lite", () => {
  assert.match(read("boot.js"), /cover-core\.js\?v=/);
  assert.match(piterfy, /PiterfyCoverCore\.snapSize\(190, window\.devicePixelRatio, \{ max: lite \? 160 : 480 \}\)/);
  assert.match(piterfy, /const wanted = lite \? Math\.min\(size \|\| auto, 160\) : size \|\| auto;/);
});

test("podcasty i odcinki są oznaczone jako podcast (zamiennik z mikrofonem), karty mają dekodowanie poza wątkiem głównym", () => {
  assert.match(piterfy, /cover\(a\.coverArt\), \{ noPlay: true, kind: "podcast" \}/);
  assert.match(read("continue.js"), /entry\.kind === "episode" \? ' data-pf-kind="podcast"'/);
  assert.match(piterfy, /data-pf-kind="' \+ esc\(opts\.kind\)/);
  assert.equal((piterfy.match(/decoding="async"/g) || []).length >= 3, true);
});

test("cover.css: bez zagnieżdżeń i color-mix, reguły Lite pod html[data-pf-lite], zamiennik nie przebija znanego koloru okładki", () => {
  const css = read("cover.css").replace(/\/\*[\s\S]*?\*\//g, "");
  assert.doesNotMatch(css, /color-mix\(|backdrop-filter|filter:|blur\(/);
  assert.match(css, /\.pf-cv:not\(\.pf-ph\)/);
  css.split("}").forEach((rule) => {
    const sel = rule.split("{")[0].trim();
    if (/data-pf-lite/.test(sel)) sel.split(",").forEach((s) => assert.match(s.trim(), /^html\[data-pf-lite\]/));
  });
});

test("zamienniki w innych miejscach: pasek mobilny, odtwarzacz Lite (płaski) i obrazy Wrapped", () => {
  assert.match(read("library.js"), /PiterfyCoverCore\.dataUri\(\{title:song\.album\|\|song\.title/);
  assert.match(read("lite.js"), /PiterfyCoverCore\.dataUri\(\{[^}]*flat: true/);
  assert.match(read("stats-story.js"), /PiterfyCoverCore\.paletteFor\(id \|\| ""\)/);
});
