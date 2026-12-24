/* Pilnuje, że każdy tekst strony i ekranu telewizora jest po polsku i po angielsku: tr("polski", "angielski") w plikach .js,
 * data-en / data-en-aria-label w plikach .html. Dokładasz tekst? Owiń go w tr. Gdy polski tekst nie jest napisem dla użytkownika
 * (klucz, dane z serwera, wzorzec do porównania), poprzedź go komentarzem i18n:ok z powodem w nawiasie. */
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const i18n = require("./i18n.js");

const DIR = __dirname;
const read = (name) => fs.readFileSync(path.join(DIR, name), "utf8");
const SCRIPTS = fs.readdirSync(DIR).filter((f) => f.endsWith(".js")).sort();
const PAGES = fs.readdirSync(DIR).filter((f) => f.endsWith(".html")).sort();

/** Mały lekser JS: napisy i kawałki szablonów z miejscem w pliku i informacją, w którym argumencie tr(…) stoją. */
function scan(source) {
  const texts = [], calls = [], stack = [];
  let i = 0, previous = "", ok = false, line = 1;
  const call = () => { for (let k = stack.length - 1; k >= 0; k--) if (stack[k].tr) return stack[k]; return null; };
  const push = (value, at) => {
    const owner = call();
    if (owner) owner.args[owner.args.length - 1] += value;
    texts.push({ value, line: at, arg: owner ? owner.args.length : 0, ok });
  };
  const unescape = (raw) => raw.replace(/\\u\{?([0-9a-fA-F]{4})\}?/g, (_, h) => String.fromCharCode(parseInt(h, 16))).replace(/\\n/g, "\n").replace(/\\(.)/g, "$1");
  function template() {   // kawałek szablonu od bieżącej pozycji do ` albo ${
    let raw = "", at = line;
    while (i < source.length) {
      const c = source[i];
      if (c === "\\") { raw += c + source[i + 1]; i += 2; continue; }
      if (c === "`") { i++; push(unescape(raw), at); previous = "x"; ok = false; return; }
      if (c === "$" && source[i + 1] === "{") { push(unescape(raw), at); i += 2; stack.push({ open: "${", ok }); previous = "("; return; }
      if (c === "\n") line++;
      raw += c; i++;
    }
  }
  while (i < source.length) {
    const c = source[i], two = source.slice(i, i + 2);
    if (c === "\n") { line++; i++; continue; }
    if (/\s/.test(c)) { i++; continue; }
    if (two === "//") { const end = source.indexOf("\n", i); i = end < 0 ? source.length : end; continue; }
    if (two === "/*") { const end = source.indexOf("*/", i + 2) + 2, body = source.slice(i, end); if (/i18n:ok \(.+\)/.test(body)) ok = true; line += body.split("\n").length - 1; i = end; continue; }
    if (c === "'" || c === '"') {
      const at = line; let raw = ""; i++;
      while (source[i] !== c) { if (source[i] === "\\") { raw += source[i]; i++; } if (source[i] === "\n") line++; raw += source[i]; i++; }
      i++; push(unescape(raw), at); previous = "x"; ok = false; continue;
    }
    if (c === "`") { i++; template(); continue; }
    if (c === "/" && (previous === "" || /[(,=:[!&|?{};+\-*%<>~^]/.test(previous) || /^(return|typeof|case|in|of|delete|void|throw|new|else|do|await|yield)$/.test(previous))) {
      const start = i; let set = false; i++;
      while (source[i] !== "/" || set) { if (source[i] === "\\") i++; else if (source[i] === "[") set = true; else if (source[i] === "]") set = false; i++; }
      i++; while (/[a-z]/.test(source[i] || "")) i++;
      texts.push({ value: source.slice(start, i), line, arg: call() ? call().args.length : 0, ok, regex: true });
      previous = "x"; ok = false; continue;
    }
    const word = /^[\p{L}\p{N}_$]+/u.exec(source.slice(i, i + 200));
    if (word) { i += word[0].length; previous = word[0]; continue; }
    if (c === "(") {
      const frame = { open: "(", tr: previous === "tr" && source.slice(0, i).match(/(^|[^.\w$])tr\s*$/) !== null, args: [""], line };
      if (frame.tr) calls.push(frame);
      stack.push(frame);
    } else if (c === "[" || c === "{") stack.push({ open: c });
    else if (c === "}" && stack.length && stack[stack.length - 1].open === "${") { ok = !!stack.pop().ok; i++; template(); continue; }
    else if (c === ")" || c === "]" || c === "}") stack.pop();
    else if (c === "," && stack.length && stack[stack.length - 1].tr) stack[stack.length - 1].args.push("");
    // „)” kończy wyrażenie, więc ukośnik po nim to dzielenie
    previous = c === ")" || c === "]" ? "x" : c; i++;
  }
  return { texts, calls };
}

const DIACRITICS = /[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]/;
/** Tekst, który widać albo słychać: treść między znacznikami i opisy z atrybutów, bez samych znaczników. */
const visible = (text) => text.replace(/<[^>]*>|<[^>]*$/g, (tag) => " " + [...tag.matchAll(/\s(?:aria-label|title|placeholder|alt)="([^"]*)/g)].map((m) => m[1]).join(" ") + " ").replace(/&[a-z]+;/g, " ");
const words = (text) => visible(text).match(/\p{L}{3,}/gu) || [];
const all = SCRIPTS.map((file) => ({ file, ...scan(read(file)) }));

// Polskie słowa bez ogonków: słownik zbiera się sam z pierwszych argumentów tr, bez słów, które padają też po angielsku.
const english = new Set(["the", "piterfy", "connect", "offline", "podcast", "podcasts"]), polish = new Map();
all.forEach(({ calls }) => calls.forEach(({ args }) => words(args[1] || "").forEach((w) => english.add(w.toLowerCase()))));
all.forEach(({ calls }) => calls.forEach(({ args }) => words(args[0]).forEach((w) => { const key = w.toLowerCase(); if (!english.has(key)) polish.set(key, (polish.get(key) || 0) + 1); })));

/** Napis dla człowieka, a nie nazwa klasy, klucz, adres, selektor albo kod CSS. */
const readable = (text) => {
  const plain = visible(text).trim();
  return /\p{L}{3}/u.test(plain) && !/^[\p{Ll}\d_.:#/?&=%+-]+$/u.test(plain) && !/^[#./[]|[{}]|:\/\/|^pf-|^data-|^[a-z][\w-]*[A-Z]\w*$/.test(plain);
};
const looksPolish = (text) => DIACRITICS.test(text) || (readable(text) && words(text).some((w) => polish.has(w.toLowerCase())));
const LIMIT = Number(process.env.I18N_LIMIT) || 60;   // I18N_LIMIT=9999 pokazuje wszystko
const list = (problems) => "\n" + problems.slice(0, LIMIT).join("\n") + (problems.length > LIMIT ? "\n… i jeszcze " + (problems.length - LIMIT) : "");

test("każde tr(…) ma oba języki", () => {
  const problems = [];
  let count = 0;
  all.forEach(({ file, calls }) => calls.forEach(({ args, line }) => {
    count++;
    const at = file + ":" + line + " ";
    if (args.length !== 2) problems.push(at + "tr ma " + args.length + " argumenty zamiast dwóch: " + args[0].slice(0, 60));
    else if (!args[0].trim() || !args[1].trim()) problems.push(at + "brak jednego z języków: " + args.join(" | ").slice(0, 80));
    else if (DIACRITICS.test(args[1])) problems.push(at + "polskie litery w angielskim: " + args[1].slice(0, 80));
  }));
  assert.ok(count > 1500, "lekser znalazł podejrzanie mało tekstów: " + count);
  assert.deepEqual(problems, [], list(problems));
});

test("żaden polski tekst nie stoi poza tr(…)", () => {
  const problems = [];
  all.forEach(({ file, texts }) => texts.forEach(({ value, line, arg, ok, regex }) => {
    if (arg || ok || !(regex ? DIACRITICS.test(value) : looksPolish(value))) return;
    problems.push(file + ":" + line + " " + value.trim().slice(0, 100));
  }));
  assert.deepEqual(problems, [], list(problems));
});

test("strony .html: każdy polski tekst i atrybut ma angielski w data-en", () => {
  const problems = [];
  PAGES.filter((f) => f !== "playback-diagnostic.html").forEach((file) => {
    const html = read(file);   // nasze pliki; w <style> i <script> tekst pomijamy niżej, po nazwie znacznika
    for (const [, tag, attributes, text] of html.matchAll(/<([a-z][\w-]*)((?:\s+[\w-]+(?:="[^"]*")?)*)\s*\/?>([^<]*)/gi)) {
      if (tag !== "style" && tag !== "script" && looksPolish(text) && !/\sdata-en="[^"]+"/.test(attributes)) problems.push(file + " <" + tag + "> " + text.trim().slice(0, 80));
      for (const name of ["aria-label", "title", "placeholder", "alt"]) {
        const value = new RegExp("\\s" + name + '="([^"]*)"').exec(attributes);
        if (value && looksPolish(value[1]) && !new RegExp("\\sdata-en-" + name + '="[^"]+"').test(attributes)) problems.push(file + " " + name + ": " + value[1]);
      }
      for (const [, value] of attributes.matchAll(/\sdata-en(?:-[a-z-]+)?="([^"]*)"/g)) if (!value.trim() || DIACRITICS.test(value)) problems.push(file + " zły data-en: " + value);
    }
    assert.match(html, /<html[^>]*\sdata-pf-static/, file + ": bez data-pf-static i18n.js nie przetłumaczy strony");
  });
  assert.deepEqual(problems, [], list(problems));
});

test("style nie wpisują polskich słów (content: …)", () => {
  fs.readdirSync(DIR).filter((f) => f.endsWith(".css")).forEach((file) => {
    for (const [rule, text] of read(file).replace(/\/\*[\s\S]*?\*\//g, "").matchAll(/content\s*:\s*["']([^"']*)["']/g)) assert.ok(!looksPolish(text), file + ": " + rule);
  });
});

// ── plik musi dojść przed resztą, wszędzie, gdzie działają moduły ──
test("i18n.js ładuje się przed modułami: boot.js, strona offline, telewizor i service worker", () => {
  const boot = read("boot.js");
  assert.ok(boot.indexOf("/piterfy-ui/i18n.js?v=") > 0, "boot.js nie ładuje i18n.js");
  ["prefs-core.js", "speed-core.js", "cover-core.js", "lite-governor.js"].forEach((f) => assert.ok(boot.indexOf("/piterfy-ui/i18n.js?v=") < boot.indexOf("/piterfy-ui/" + f), "i18n.js musi być przed " + f));
  const files = (html) => [...read(html).matchAll(/<script[^>]*\ssrc="(?:\/piterfy-ui\/)?([\w.-]+)/g)].map((m) => m[1]);
  assert.equal(files("offline.html")[0], "i18n.js");
  assert.equal(files("cast-receiver.html").filter((f) => !/^cast_/.test(f))[0], "i18n.js");
  const worker = read("offline-sw.js"), assets = JSON.parse(/ASSETS=(\[[^\]]*\])/.exec(worker)[1].replace(/'/g, '"'));
  files("offline.html").forEach((f) => assert.ok(assets.includes("/piterfy-ui/" + f), "service worker nie zapisuje " + f + ", więc strona offline się zepsuje"));
});

test("moduły działają też bez i18n.js (stara kopia w pamięci podręcznej): zostaje polski", () => {
  all.filter(({ calls, file }) => calls.length && !["music-catalog.inc.js", "offline-sw.js"].includes(file)).forEach(({ file }) =>
    assert.match(read(file), /const tr = globalThis\.PiterfyI18n \? globalThis\.PiterfyI18n\.tr : \(pl\) => pl;/, file));
});

// ── wybór języka ──
const memory = (data = {}) => ({ data, getItem: (k) => (k in data ? data[k] : null), setItem(k, v) { data[k] = String(v); }, removeItem(k) { delete data[k]; } });

test("język: polska przeglądarka po polsku, każda inna po angielsku, wybór użytkownika ma pierwszeństwo", () => {
  [["pl", "pl"], ["pl-PL", "pl"], ["PL", "pl"], ["en-US", "en"], ["de", "en"], ["plt", "en"], ["", "en"], [undefined, "en"]].forEach(([browser, lang]) => {
    assert.equal(i18n.create(memory(), { language: browser }).lang, lang, String(browser));
  });
  assert.equal(i18n.create(memory({ "pf-language": "pl" }), { language: "de" }).tr("Kolejka", "Queue"), "Kolejka");
  assert.equal(i18n.create(memory({ "pf-language": "en" }), { language: "pl" }).tr("Kolejka", "Queue"), "Queue");
  assert.equal(i18n.create(memory({ "pf-language": "śmieci" }), { language: "pl" }).lang, "pl");
  assert.equal(i18n.create(null, { language: "pl" }).lang, "pl");
});

test("przełącznik: zapis, powrót do „jak w systemie” i język Navidrome", async () => {
  const store = memory({ token: "t" }), page = i18n.create(store, { language: "de" });
  assert.equal(page.choice(), "system");
  assert.equal(page.choose("pl"), "pl"); assert.equal(store.data["pf-language"], "pl"); assert.equal(page.choice(), "pl");
  assert.equal(page.choose("system"), "en"); assert.ok(!("pf-language" in store.data));
  const asked = [], server = async (url) => { asked.push(url); return { ok: true, json: async () => ({ id: "pl", name: "Polski", data: "{}" }) }; };
  assert.equal(await page.align("pl", server), true);
  assert.deepEqual([store.data.locale, JSON.parse(store.data.translation).id, asked], ["pl", "pl", ["/api/translation/pl"]]);
  await page.align("en", server); assert.equal(store.data.locale, "en");
  await page.align("pl", server); assert.equal(asked.length, 1, "polski jest już zapisany");
  const broken = memory({ locale: "en" });
  assert.equal(await i18n.create(broken, {}).align("pl", async () => { throw Error("sieć"); }), false);
  assert.equal(broken.data.locale, "en", "bez tłumaczenia Navidrome zostaje, jak był");
});

test("pierwsza wizyta: Navidrome po angielsku tylko w angielskiej stronie i tylko bez wcześniejszego wyboru", () => {
  const doc = { documentElement: { hasAttribute: () => false } };
  const run = (language, data) => { const store = memory(data); i18n.create(store, { language }).start(doc); return store.data.locale; };
  assert.equal(run("en-US", {}), "en");
  assert.equal(run("en-US", { locale: "pl" }), "pl");
  assert.equal(run("pl", {}), undefined);
});

test("strony statyczne: tłumaczenie przed skryptami strony, żeby nie nadpisać tytułu utworu ani stanu", () => {
  const title = { textContent: "Piterfy na TV", getAttribute: (name) => (name === "data-en" ? "Piterfy on TV" : null) };
  const events = [], html = { lang: "pl", hasAttribute: (name) => name === "data-pf-static" };
  const doc = { readyState: "loading", documentElement: html, addEventListener: (...args) => events.push(args), querySelectorAll: (q) => (q === "[data-en]" ? [title] : []) };
  i18n.create(memory(), { language: "en-US" }).start(doc);
  assert.deepEqual(events.map(([name, , options]) => [name, options]), [["readystatechange", { once: true }]]);
  events[0][1]();
  assert.deepEqual([title.textContent, html.lang], ["Piterfy on TV", "en"]);
  ["offline.html", "cast-receiver.html"].forEach((page) => read(page).split("<script").slice(1).map((rest) => rest.slice(0, rest.indexOf(">"))).filter((tag) => !tag.includes("i18n.js"))
    .forEach((tag) => assert.match(tag, /\sdefer\s/, page + ": " + tag)));
});

test("moduły po angielsku: teksty i odmiana liczb", () => {
  const load = (language) => {
    globalThis.PiterfyI18n = i18n.create(memory(), { language });
    delete require.cache[require.resolve("./undo-core.js")];
    try { return require("./undo-core.js"); } finally { delete globalThis.PiterfyI18n; delete require.cache[require.resolve("./undo-core.js")]; }
  };
  const en = load("en"), pl = load("pl");
  assert.deepEqual([1, 2, 5].map(en.songs), ["1 song", "2 songs", "5 songs"]);
  assert.deepEqual([1, 2, 5].map(pl.songs), ["1 utwór", "2 utwory", "5 utworów"]);
  assert.equal(en.message({ kind: "cleared", count: 1 }).text, "Queue cleared (1 song)");
});

// ── tytuły półek są też kluczami porównań (kolejność na Start, radar), więc każdy musi mieć wszędzie ten sam angielski ──
const SHELVES = {
  "Twoje miksy": "Your mixes", "Listy przebojów": "Charts", "Soundtracki z gier": "Game soundtracks", "Odkryte dla Ciebie": "Discovered for you",
  "Świeże odkrycia": "Fresh discoveries", "Ostatnio słuchane": "Recently played", "Twoi ulubieni wykonawcy": "Your favourite artists",
  "Twoje playlisty": "Your playlists", "Najczęściej słuchane": "Most played", "Nowe w bibliotece": "New in your library",
  "Kontynuuj": "Continue", "Nowości od Twoich artystów": "New from your artists",
};

test("tytuły półek: jeden angielski odpowiednik we wszystkich plikach", () => {
  const seen = new Set();
  all.forEach(({ file, calls }) => calls.forEach(({ args: [pl, en], line }) => {
    if (!(pl in SHELVES)) return;
    seen.add(pl);
    assert.equal(en, SHELVES[pl], file + ":" + line);
  }));
  assert.deepEqual(Object.keys(SHELVES).filter((title) => !seen.has(title)), [], "tych tytułów nie ma już w kodzie");
  const pattern = /\/Odkryte dla Ciebie[^/]*\//.exec(read("radar.js"))[0].slice(1, -1);
  ["Odkryte dla Ciebie", SHELVES["Odkryte dla Ciebie"]].forEach((title) => assert.match(title, new RegExp(pattern), "radar.js szuka półki po tytule"));
});

test("wszystkie rdzenie ładują się po angielsku i nie oddają polskich liter w stałych", () => {
  globalThis.PiterfyI18n = i18n.create(memory(), { language: "en" });
  const cores = fs.readdirSync(DIR).filter((f) => /-core\.js$/.test(f));
  const clear = () => cores.forEach((f) => delete require.cache[require.resolve("./" + f)]);
  try {
    clear();
    const problems = [];
    cores.forEach((file) => {
      const seen = new Set();
      (function walk(value, at) {
        if (typeof value === "string") { if (DIACRITICS.test(value)) problems.push(at + ": " + value.slice(0, 60)); return; }
        if (!value || typeof value !== "object" || value instanceof RegExp || seen.has(value)) return;
        seen.add(value);
        Object.keys(value).forEach((key) => walk(value[key], at + "." + key));
      })(require("./" + file), file);
    });
    assert.deepEqual(problems, [], list(problems));
  } finally { delete globalThis.PiterfyI18n; clear(); }
});

test("lekser: rozpoznaje napisy, szablony, wyrażenia regularne i argumenty tr", () => {
  const { texts, calls } = scan("const a = tr(`Masz ${n + ' x '} utwór`, 'You, have') + 'ż' + /[/'ą]/.test(b / c) + /* i18n:ok (klucz) */ 'ść'; fn.tr('ó'); // 'ć'");
  assert.equal(calls.length, 1);
  assert.deepEqual(calls[0].args, ["Masz  x  utwór", "You, have"]);
  assert.deepEqual(texts.filter((t) => !t.arg && DIACRITICS.test(t.value)).map((t) => [t.value, t.ok]), [["ż", false], ["/[/'ą]/", false], ["ść", true], ["ó", false]]);
});
