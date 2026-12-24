/* Piterfy — wyszukiwanie zunifikowane na stronie „Podcasty” (strona; logika: search-all-core.js, testy: search-all-core.test.cjs).
 *
 * Dokłada do karty „Szukaj w transkrypcjach” (transcript.js) odcinki i audycje z biblioteki oraz słówka z trybu nauki, więc jedno pole
 * obejmuje wszystko jak ekran wyszukiwania w aplikacji. Nie zmienia kodu karty: nasłuchuje jej formularza i rysuje własne sekcje pod
 * listą trafień z transkrypcji. Każde zapytanie anuluje poprzednie; brak sesji, serwera albo trybu nauki to ciche pominięcie źródła
 * (uwaga pod wynikami, nigdy błąd całej karty). Tylko poza trybem Lite (loader w piterfy.js), bez API nowszych niż Safari 15. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfySearchAll) return;
  const core = window.PiterfySearchAllCore;
  if (!core || document.documentElement.hasAttribute('data-pf-lite')) return;
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];
  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const session = () => ({ user: read('username'), token: read('subsonic-token'), salt: read('subsonic-salt') });
  const el = (tag, text, parent, cls) => {
    const node = document.createElement(tag);
    if (text) node.textContent = text;
    if (cls) node.className = cls;
    if (parent) parent.appendChild(node);
    return node;
  };
  const timeoutSignal = (ms) => { const c = new AbortController(); setTimeout(() => c.abort(), ms); return c.signal; };   // AbortSignal.timeout dopiero od Safari 16
  const clock = (seconds) => {
    const total = Math.max(0, Math.floor(seconds || 0)), h = Math.floor(total / 3600), m = Math.floor((total % 3600) / 60), s = total % 60;
    return (h ? h + ':' + String(m).padStart(2, '0') : String(m)) + ':' + String(s).padStart(2, '0');
  };

  function ensureStyles() {
    if (document.getElementById('pf-search-all-css')) return;
    const link = document.createElement('link');
    link.id = 'pf-search-all-css'; link.rel = 'stylesheet'; link.href = '/piterfy-ui/search-all.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(link);
  }

  function marked(parent, value, query) {
    for (const part of core.parts(value, query)) {
      if (part.hit) el('mark', part.text, parent, 'pf-tr-hit'); else parent.appendChild(document.createTextNode(part.text));
    }
    return parent;
  }

  let vocabCache = null;      // {items, at}: słowniczek zmienia się rzadko, więc kolejne zapytania nie pytają serwera za każdym razem
  async function vocab(signal) {
    if (vocabCache && Date.now() - vocabCache.at < 5 * 60 * 1000) return vocabCache.items;
    const response = await fetch('/piterfy-api/vocab', { cache: 'no-store', signal, headers: { 'X-ND-Authorization': 'Bearer ' + read('token') } });
    if (response.status === 404 || response.status === 501 || response.status === 403) return null;      // brak trybu nauki na serwerze
    if (!response.ok) throw new Error('http');
    const items = core.normalizeVocab(await response.json());
    vocabCache = { items, at: Date.now() };
    return items;
  }

  async function library(query, signal) {
    const url = core.searchUrl(session(), query);
    if (!url) return null;                                           // bez sesji nie ma czego pytać
    const response = await fetch(url, { cache: 'no-store', signal });
    if (!response.ok) throw new Error('http');
    return core.normalizeSearch(await response.json(), window.PiterfyMediaKinds);
  }

  function section(box, title) {
    const wrap = el('div', '', box);
    el('h3', title, wrap);
    return el('ul', '', wrap);
  }

  function render(box, query, found) {
    box.replaceChildren();
    const { lib, words, failed } = found;
    if (lib && lib.shows.length) {
      const list = section(box, tr('Audycje', 'Shows'));
      lib.shows.forEach((show) => {
        const li = el('li', '', list);
        const link = el('a', '', li);
        link.href = '#/album/' + encodeURIComponent(show.id) + '/show';
        marked(link, show.name, query);
      });
    }
    if (lib && lib.episodes.length) {
      const list = section(box, tr('Odcinki', 'Episodes'));
      lib.episodes.forEach((episode) => {
        const li = el('li', '', list);
        marked(el('strong', '', li), episode.title, query);
        const meta = [episode.show, episode.duration ? clock(episode.duration) : ''].filter(Boolean).join(' · ');
        if (meta) el('em', meta, li);
        const play = el('button', tr('▶ Odtwórz', '▶ Play'), li);
        play.type = 'button';
        play.addEventListener('click', () => {
          const player = window.PiterfyLibrary;
          if (player && player.play) Promise.resolve(player.play([{ id: episode.id }], 0, 0)).catch(() => {});
        });
      });
    }
    if (words && words.length) {
      const list = section(box, tr('Słówka', 'Words'));
      words.forEach((hit) => {
        const item = hit.item, li = el('li', '', list);
        marked(el('strong', '', li), item.word, hit.field === 'word' ? query : '');
        if (item.translation) marked(el('em', '', li), item.translation, hit.field === 'translation' ? query : '');
        if (item.sentence) marked(el('p', '', li), item.sentence, hit.field === 'sentence' ? query : '');
        if (item.episode) el('small', item.episode, li);
      });
    }
    if (failed.length) el('p', tr('Nie udało się przeszukać: ' + failed.join(', ') + '. Wyniki mogą być niepełne.', 'Could not search: ' + failed.join(', ') + '. Results may be incomplete.'), box, 'pf-all-note');
  }

  const requests = new WeakMap();      // karta → {abort, id}: nowe zapytanie unieważnia poprzednie
  async function run(card, box, query) {
    const previous = requests.get(card);
    if (previous) previous.abort();
    const controller = new AbortController();
    const mine = { abort: () => controller.abort(), id: (previous ? previous.id : 0) + 1 };
    requests.set(card, mine);
    box.replaceChildren();
    if (!core.validQuery(query)) return;
    let timedOut = false;
    timeoutSignal(15000).addEventListener('abort', () => { timedOut = true; controller.abort(); });
    const failed = [];
    // przerwanie przez nowsze zapytanie jest ciche (wynik i tak odrzucimy niżej), przerwanie przez limit czasu to porażka źródła
    const oops = (what) => (e) => { if (timedOut || !(e && e.name === 'AbortError')) failed.push(what); return null; };
    const [lib, items] = await Promise.all([
      library(query, controller.signal).catch(oops(tr('bibliotekę', 'library'))),
      vocab(controller.signal).catch(oops(tr('słówka', 'words'))),
    ]);
    if (requests.get(card) !== mine) return;
    render(box, query, { lib, words: items ? core.matchWords(items, query) : [], failed });
  }

  function mount(card) {
    if (card.hasAttribute('data-pf-all')) return;
    const form = card.querySelector('form'), input = card.querySelector('input[type="search"]'), results = card.querySelector('.pf-tr-results');
    if (!form || !input || !results) return;
    card.setAttribute('data-pf-all', '1');
    ensureStyles();
    const heading = card.querySelector('h2');
    if (heading) heading.textContent = tr('Szukaj w podcastach i słówkach', 'Search podcasts and words');
    const box = document.createElement('div');
    box.className = 'pf-all';
    box.setAttribute('aria-live', 'polite');
    results.parentNode.insertBefore(box, results.nextSibling);
    form.addEventListener('submit', () => { run(card, box, input.value.trim()).catch(() => {}); });
  }

  function mountAll() { document.querySelectorAll('.pf-tr-search').forEach(mount); }
  setInterval(() => { try { mountAll(); } catch (_) { /* dodatek nigdy nie psuje strony */ } }, 1500);
  window.PiterfySearchAll = { mountAll, core };
})();
