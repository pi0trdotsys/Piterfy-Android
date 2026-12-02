/* Tryb nauki języków: wyznaczanie słowa, odpowiedzi serwera, oceny i pętla A–B (lang-core.js). */
const test = require('node:test');
const assert = require('node:assert/strict');
const lc = require('./lang-core.js');

const wordIn = (text, needle, lang, delta = 0) => {
  const at = text.indexOf(needle) + delta;
  const found = lc.wordAt(text, at, lang);
  return found && found.word;
};

test('wordAt: zwykłe słowa w PL, ES, DE i FR (znaki diakrytyczne zostają)', () => {
  assert.equal(wordIn('Zażółć gęślą jaźń, proszę.', 'gęślą', 'pl', 2), 'gęślą');
  assert.equal(wordIn('¿Dónde está la biblioteca?', 'biblioteca', 'es', 3), 'biblioteca');
  assert.equal(wordIn('Das Mädchen trägt einen Mantel.', 'Mädchen', 'de'), 'Mädchen');
  assert.equal(wordIn('Où est la bibliothèque ?', 'bibliothèque', 'fr', 8), 'bibliothèque');
  assert.equal(wordIn('Straße', 'Straße', 'de', 5), 'Straße');
});

test('wordAt: zwraca granice w indeksach tekstu', () => {
  const r = lc.wordAt('Hola, amigo mío', 8, 'es');
  assert.deepEqual([r.word, r.start, r.end], ['amigo', 6, 11]);
  assert.equal('Hola, amigo mío'.slice(r.start, r.end), 'amigo');
});

test('wordAt: klik na spacji, interpunkcji albo poza tekstem nie daje słowa; tuż za słowem je daje', () => {
  const text = 'Hola, amigo';
  assert.equal(lc.wordAt(text, 4, 'es').word, 'Hola');             // przecinek: słowo z lewej (brzeg po ostatniej literze)
  assert.equal(lc.wordAt(text, 5, 'es'), null);                    // spacja po przecinku: nic
  assert.equal(lc.wordAt('a  b', 1, 'en').word, 'a');
  assert.equal(lc.wordAt('  ', 0, 'en'), null);
  assert.equal(lc.wordAt('— —', 1, 'en'), null);
  assert.equal(lc.wordAt('', 0, 'en'), null);
  assert.equal(lc.wordAt('abc', -1, 'en'), null);
  assert.equal(lc.wordAt('abc', NaN, 'en'), null);
  assert.equal(lc.wordAt('abc', 3, 'en').word, 'abc');            // brzeg tuż za słowem
});

test('wordAt: sama liczba nie jest słowem, ale liczba wewnątrz słowa zostaje', () => {
  assert.equal(lc.wordAt('Mamy 2026 rok', 6, 'pl'), null);
  assert.equal(wordIn('covid19 wrócił', 'covid19', 'pl', 2), 'covid19');
});

test('wordAt: apostrof w angielskim łączy (don\'t, it\'s, O\'Brien), także typograficzny', () => {
  assert.equal(wordIn("I don't know", "don't", 'en', 4), "don't");
  assert.equal(wordIn('It’s fine', 'It’s', 'en', 2), 'It’s');
  assert.equal(wordIn("Mr O'Brien", "O'Brien", 'en', 5), "O'Brien");
});

test('wordAt: elizja we francuskim i włoskim dzieli „l\'homme” na cząstkę i słowo', () => {
  const fr = "Je vois l'homme qu'il aime";
  assert.equal(wordIn(fr, "homme", 'fr', 1), 'homme');
  assert.equal(wordIn(fr, "l'", 'fr', 0), "l'");
  assert.equal(wordIn(fr, "qu'il", 'fr', 0), "qu'");
  assert.equal(wordIn(fr, "il aime", 'fr', 0), 'il');
  assert.equal(wordIn("Parlo dell'arte moderna", "dell'arte", 'it', 6), 'arte');
  assert.equal(wordIn("Parlo dell'arte moderna", "dell'arte", 'it', 2), "dell'");
  assert.equal(wordIn("Ho un'amica", "un'amica", 'it', 4), 'amica');
  // w innych językach ten sam zapis zostaje jednym słowem
  assert.equal(wordIn("l'homme", "l'homme", 'en', 3), "l'homme");
  assert.equal(wordIn("l'homme", "l'homme", '', 3), "l'homme");
});

test('wordAt: łącznik łączy słowa złożone, ale nie myślniki ani półpauzy', () => {
  assert.equal(wordIn('Il est peut-être là', 'peut-être', 'fr', 6), 'peut-être');
  assert.equal(wordIn('Baden-Württemberg liegt hier', 'Baden', 'de', 7), 'Baden-Württemberg');
  assert.equal(wordIn('słowo — drugie', 'drugie', 'pl'), 'drugie');
  assert.equal(wordIn('tak - nie', 'tak', 'pl', 1), 'tak');
  assert.equal(lc.wordAt('to-', 2, 'pl').word, 'to');             // łącznik na końcu nie należy do słowa
});

test('wordAt: znaki spoza BMP (emoji) nie przesuwają indeksów słowa', () => {
  const text = '😀 hola amigo';
  const at = text.indexOf('amigo') + 1;                           // indeks w jednostkach UTF-16, jak w DOM
  const r = lc.wordAt(text, at, 'es');
  assert.equal(r.word, 'amigo');
  assert.equal(text.slice(r.start, r.end), 'amigo');
});

test('wordAt: cyrylica, grecki i znaki łączące (NFD) też są literami', () => {
  assert.equal(wordIn('Привет, мир', 'мир', 'ru', 1), 'мир');
  assert.equal(wordIn('καλημέρα κόσμε', 'κόσμε', 'el', 1), 'κόσμε');
  assert.equal(lc.wordAt('café noir', 3, 'fr').word, 'café');
});

test('wordsOf i neighbourWord: słowa zdania po kolei, bez liczb i interpunkcji; sąsiad do przodu i do tyłu', () => {
  const text = "Il y a 3 hommes, l'un d'eux dort.";
  assert.deepEqual(lc.wordsOf(text, 'fr').map((w) => w.word), ['Il', 'y', 'a', 'hommes', "l'", 'un', "d'", 'eux', 'dort']);
  lc.wordsOf(text, 'fr').forEach((w) => assert.equal(text.slice(w.start, w.end), w.word));
  assert.deepEqual(lc.wordsOf('', 'fr'), []);
  assert.deepEqual(lc.wordsOf('... 123 ...', 'fr'), []);
  const first = lc.neighbourWord(text, null, 1, 'fr');
  assert.equal(first.word, 'Il');
  assert.equal(lc.neighbourWord(text, first, 1, 'fr').word, 'y');
  assert.equal(lc.neighbourWord(text, first, -1, 'fr'), null);
  assert.equal(lc.neighbourWord(text, null, -1, 'fr').word, 'dort');
  const last = lc.neighbourWord(text, null, -1, 'fr');
  assert.equal(lc.neighbourWord(text, last, 1, 'fr'), null);
  assert.equal(lc.neighbourWord('', null, 1, 'fr'), null);
});

test('highlightWord: zaznacza słowo w zdaniu (po miejscu albo po tekście), bez trafienia zostawia zdanie', () => {
  assert.deepEqual(lc.highlightWord('Hola amigo mío', 'amigo', 5), [{ text: 'Hola ', hit: false }, { text: 'amigo', hit: true }, { text: ' mío', hit: false }]);
  assert.deepEqual(lc.highlightWord('Hola amigo', 'AMIGO'), [{ text: 'Hola ', hit: false }, { text: 'amigo', hit: true }]);
  assert.deepEqual(lc.highlightWord('Hola', 'xyz'), [{ text: 'Hola', hit: false }]);
  assert.deepEqual(lc.highlightWord('Hola', ''), [{ text: 'Hola', hit: false }]);
});

test('lookupUrl: słowo i zdanie zakodowane, język tylko 2–3 litery, domyślnie na polski', () => {
  assert.equal(lc.lookupUrl('niño', 'El niño & yo', 'es-ES', 'pl'), '/piterfy-api/lang/lookup?word=ni%C3%B1o&sentence=El%20ni%C3%B1o%20%26%20yo&from=es&to=pl');
  assert.match(lc.lookupUrl('x', 'y', '12', ''), /from=&to=pl$/);
  assert.match(lc.lookupUrl('x', 'a   b', 'de'), /sentence=a%20b&/);
});

test('normalizeLookup: gotowe z alternatywami bez powtórek; brak tłumaczenia albo zły status to unavailable', () => {
  const ok = lc.normalizeLookup({ word: 'perro', from: 'es', to: 'pl', translation: 'pies', alternatives: ['pies', 'Piesek', 'piesek', 'suka', '', 'kundel'], status: 'ready' });
  assert.deepEqual(ok, { word: 'perro', from: 'es', to: 'pl', translation: 'pies', alternatives: ['Piesek', 'suka', 'kundel'], status: 'ready' });
  assert.equal(lc.normalizeLookup({ word: 'x', translation: '', status: 'ready' }).status, 'unavailable');
  assert.equal(lc.normalizeLookup({ word: 'x', translation: 'y', status: 'pending' }).status, 'unavailable');
  assert.equal(lc.normalizeLookup(null), null);
  assert.equal(lc.normalizeLookup('tekst'), null);
});

test('toMs: sekundy, milisekundy i ISO dają milisekundy; śmieci to null', () => {
  assert.equal(lc.toMs(1700000000), 1700000000000);
  assert.equal(lc.toMs(1700000000000), 1700000000000);
  assert.equal(lc.toMs('2026-12-02T10:00:00Z'), Date.parse('2026-12-02T10:00:00Z'));
  assert.equal(lc.toMs('1700000000'), 1700000000000);
  for (const bad of [null, undefined, '', 'jutro', 0, -5, NaN]) assert.equal(lc.toMs(bad), null);
});

test('normalizeVocab: odrzuca wpisy bez id i słowa, sortuje po terminie, liczy należne', () => {
  const now = Date.parse('2026-12-02T12:00:00Z');
  const body = {
    items: [
      { id: 'b', word: 'casa', translation: 'dom', sentence: 'Mi casa', lang: 'es', episode: 'ep1', startMs: 1500, added: '2026-12-01T10:00:00Z', due: '2026-12-05T00:00:00Z', interval: 4, ease: 2.5, reps: 2 },
      { id: 'a', word: 'perro', translation: 'pies', due: '2026-12-01T00:00:00Z' },
      { id: 'c', word: 'gato' },                                  // bez terminu: nowa karta, jest należna
      { word: 'bez-id' }, { id: 'd', word: '' }, null, 'x',
    ],
  };
  const v = lc.normalizeVocab(body, now);
  assert.deepEqual(v.items.map((i) => i.id), ['c', 'a', 'b']);
  assert.equal(v.due, 2);
  assert.equal(v.items[2].startMs, 1500);
  assert.equal(v.items[2].lang, 'es');
  assert.equal(lc.normalizeVocab({ items: body.items, due: 7 }, now).due, 7, 'liczba z serwera ma pierwszeństwo');
  assert.deepEqual(lc.normalizeVocab(null, now), { items: [], due: 0 });
});

test('dueItems i hasWord', () => {
  const now = 1000;
  const items = [{ word: 'Casa', lang: 'es', due: 500 }, { word: 'perro', lang: 'es', due: 5000 }, { word: 'gato', lang: '', due: null }];
  assert.deepEqual(lc.dueItems(items, now).map((i) => i.word), ['Casa', 'gato']);
  assert.equal(lc.hasWord(items, 'casa', 'es'), true);
  assert.equal(lc.hasWord(items, 'casa', 'de'), false);
  assert.equal(lc.hasWord(items, 'gato', 'it'), true, 'wpis bez języka pasuje do każdego');
  assert.equal(lc.hasWord(items, 'nic', 'es'), false);
});

test('treści POST: add, remove i review z oceną 0–5', () => {
  assert.deepEqual(lc.addBody({ word: '  casa ', translation: 'dom', sentence: 'Mi  casa', lang: 'es-ES', episode: 'ep1', startMs: 1500.4 }),
    { action: 'add', word: 'casa', translation: 'dom', sentence: 'Mi casa', lang: 'es', episode: 'ep1', startMs: 1500 });
  assert.deepEqual(lc.addBody({ word: 'x' }), { action: 'add', word: 'x', translation: '', sentence: '', lang: '', episode: '', startMs: 0 });
  assert.deepEqual(lc.removeBody(12), { action: 'remove', id: '12' });
  assert.deepEqual(lc.reviewBody('7', 'good'), { action: 'review', id: '7', grade: 4 });
  assert.equal(lc.vocabUrl(), '/piterfy-api/vocab');
});

test('oceny: Znów 0, Trudne 3, Dobrze 4, Łatwe 5; liczby są przycinane do 0–5', () => {
  assert.deepEqual(lc.GRADES.map((g) => [g.label, g.grade]), [['Znów', 0], ['Trudne', 3], ['Dobrze', 4], ['Łatwe', 5]]);
  assert.equal(lc.gradeValue('again'), 0);
  assert.equal(lc.gradeValue('Łatwe'), 5);
  assert.equal(lc.gradeValue(9), 5);
  assert.equal(lc.gradeValue(-3), 0);
  assert.equal(lc.gradeValue('śmieci'), 0);
});

test('modeOn: tylko „1” włącza', () => {
  assert.equal(lc.modeOn('1'), true);
  for (const v of ['0', '', null, undefined, 'true']) assert.equal(lc.modeOn(v), false);
});

// ── pętla ──

const segs = [{ s: 0, e: 3, t: 'a' }, { s: 3.2, e: null, t: 'b' }, { s: 10, e: 9, t: 'c' }, { s: 20, e: 25, t: 'd' }, { s: null, e: null, t: 'e' }];

test('sentenceRegion: koniec z segmentu, z początku następnego albo z długości odcinka', () => {
  assert.deepEqual(lc.sentenceRegion(segs, 0, 100), { kind: 'sentence', n: 1, start: 0, end: 3 });
  assert.deepEqual(lc.sentenceRegion(segs, 1, 100), { kind: 'sentence', n: 2, start: 3.2, end: 10 });     // bez końca: początek następnego
  assert.deepEqual(lc.sentenceRegion(segs, 2, 100), { kind: 'sentence', n: 3, start: 10, end: 20 });      // błędny koniec (< początku)
  assert.deepEqual(lc.sentenceRegion(segs, 3, 100), { kind: 'sentence', n: 4, start: 20, end: 25 });
  assert.equal(lc.sentenceRegion(segs, 4, 100), null, 'bez czasu nie ma pętli');
  assert.equal(lc.sentenceRegion(segs, 9, 100), null);
  assert.deepEqual(lc.sentenceRegion([{ s: 50, e: null }], 0, 53), { kind: 'sentence', n: 1, start: 50, end: 53 });
  assert.deepEqual(lc.sentenceRegion([{ s: 50 }], 0, NaN), { kind: 'sentence', n: 1, start: 50, end: 56 });
  assert.equal(lc.sentenceRegion([{ s: 5, e: 5.1 }, { s: 5.2 }], 0, 60), null, 'zbyt krótkie zdanie');
});

const chapters = [{ start: 0, end: 300, title: 'Wstęp' }, { start: 300, end: null, title: 'Temat' }, { start: 900, end: null, title: 'Koniec' }];

test('chapterRegion: rozdział z pozycji, koniec z następnego rozdziału albo długości odcinka', () => {
  assert.deepEqual(lc.chapterRegion(chapters, 10, 1200), { kind: 'chapter', n: 1, start: 0, end: 300, title: 'Wstęp' });
  assert.deepEqual(lc.chapterRegion(chapters, 450, 1200), { kind: 'chapter', n: 2, start: 300, end: 900, title: 'Temat' });
  assert.deepEqual(lc.chapterRegion(chapters, 1000, 1200), { kind: 'chapter', n: 3, start: 900, end: 1200, title: 'Koniec' });
  assert.equal(lc.chapterRegion(chapters, 1000, NaN), null, 'ostatni rozdział bez znanej długości');
  assert.equal(lc.chapterRegion([], 10, 100), null);
  assert.equal(lc.chapterRegion(null, 10, 100), null);
  assert.equal(lc.chapterRegion(chapters, NaN, 100), null);
});

test('pętla: koniec przebiegu wraca na początek i liczy ×2, ×3', () => {
  const region = { kind: 'sentence', n: 3, start: 10, end: 14 };
  let state = lc.startLoop(region, 0);
  assert.equal(lc.loopLabel(state), 'Pętla: zdanie 3 ×1');
  let r = lc.loopStep(state, 11, 100, true);                              // w środku: nic
  assert.equal(r.action, null);
  state = r.state;
  r = lc.loopStep(state, 13.95, 3000, true);                              // tuż przed końcem: skok
  assert.deepEqual(r.action, { type: 'seek', to: 10 });
  state = r.state;
  assert.equal(lc.loopLabel(state), 'Pętla: zdanie 3 ×2');
  // odtwarzacz jeszcze nie dojechał na początek: stara pozycja przy końcu nie liczy się drugi raz
  r = lc.loopStep(state, 13.98, 3200, true);
  assert.equal(r.action, null);
  assert.equal(r.state.plays, 2);
  r = lc.loopStep(r.state, 10.2, 3600, true);                             // dojechał: pending znika
  assert.equal(r.state.pending, null);
  r = lc.loopStep(r.state, 14.0, 7000, true);
  assert.equal(r.action.type, 'seek');
  assert.equal(lc.loopLabel(r.state), 'Pętla: zdanie 3 ×3');
});

test('pętla: pending wygasa po czasie, więc zawieszony skok nie blokuje jej na zawsze', () => {
  const region = { kind: 'sentence', n: 1, start: 10, end: 14 };
  let state = lc.loopStep(lc.startLoop(region, 0), 13.99, 5000, true).state;    // skok, pending do 5900
  assert.ok(state.pending);
  const stuck = lc.loopStep(state, 13.99, 5500, true);
  assert.equal(stuck.action, null);
  const later = lc.loopStep(stuck.state, 13.99, 6200, true);                    // pending wygasł: znów skok
  assert.equal(later.action.type, 'seek');
});

test('pętla: ręczne przewinięcie poza zdanie kończy pętlę, tolerancja ±1,5 s nie', () => {
  const region = { kind: 'sentence', n: 1, start: 10, end: 14 };
  let state = lc.loopStep(lc.startLoop(region, 0), 11, 5000, true).state;       // pending zdjęty po wejściu w region
  assert.equal(state.pending, null);
  assert.equal(lc.loopStep(state, 8.7, 5100, true).action, null);               // 1,3 s przed początkiem: w tolerancji
  assert.deepEqual(lc.loopStep(state, 40, 5200, true).action, { type: 'exit', reason: 'outside' });
  assert.deepEqual(lc.loopStep(state, 2, 5200, true).action, { type: 'exit', reason: 'outside' });
});

test('pętla: zaraz po starcie pozycja spoza regionu nie kończy pętli (odtwarzacz jeszcze przewija), po czasie już tak', () => {
  const region = { kind: 'chapter', n: 2, start: 300, end: 900 };
  const state = lc.startLoop(region, 1000);
  assert.equal(lc.loopStep(state, 40, 1500, true).action, null);
  assert.equal(lc.loopStep(state, 40, 2000, true).action, null);
  assert.deepEqual(lc.loopStep(state, 40, 3000, true).action, { type: 'exit', reason: 'outside' });
});

test('pętla: pauza niczego nie zmienia; brak pętli i śmieciowa pozycja są ignorowane', () => {
  const region = { kind: 'sentence', n: 1, start: 10, end: 14 };
  const state = lc.loopStep(lc.startLoop(region, 0), 11, 100, true).state;
  assert.equal(lc.loopStep(state, 14.5, 200, false).action, null);
  assert.equal(lc.loopStep(null, 5, 0, true).action, null);
  assert.equal(lc.loopStep(state, NaN, 0, true).action, null);
  assert.equal(lc.loopLabel(null), '');
  assert.equal(lc.loopLabel(lc.startLoop({ kind: 'chapter', n: 2, start: 1, end: 9 }, 0)), 'Pętla: rozdział 2 ×1');
});

test('playArgs: odcinek zdania z lekkim wyprzedzeniem', () => {
  assert.deepEqual(lc.playArgs('ep9', 125000), { songs: [{ id: 'ep9' }], index: 0, position: 124 });
  assert.equal(lc.playArgs('ep9', 300).position, 0);
  assert.equal(lc.playArgs('ep9', null).position, 0);
});
