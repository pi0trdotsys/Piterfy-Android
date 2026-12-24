/* Piterfy — odtwarzacz podcastów (strona): prędkość per audycja i wspólna kolejka „Do posłuchania”.
 * Logika: podcast-core.js (testy: podcast-core.test.cjs).
 *
 *  • Prędkość 0,8×–3,0× (−/+ co 0,05 i ustawienia 1 / 1,25 / 1,5 / 1,75 / 2×) zapamiętana osobno dla każdej audycji
 *    (localStorage `pf-podcast-speed:<audycja>`), stosowana przez audio.playbackRate z zachowaniem wysokości dźwięku. Muzyka gra zawsze 1×.
 *    Odtwarzacz Navidrome przy każdym nowym utworze może wrócić do 1×, więc prędkość nakładamy na zdarzeniach audio i co sekundę.
 *  • „Do posłuchania”: jedna lista odcinków z różnych audycji (do 100, localStorage `pf-listen:<login>`). Panel otwiera przycisk
 *    w odtwarzaczu (przy odcinku podcastu) i karta na stronie „Podcasty”. Odcinki dodasz z panelu (wybór audycji → najnowsze odcinki)
 *    albo przyciskiem „＋ Następny odcinek” przy graniu. „Zagraj od tego” przekazuje całą listę do PiterfyLibrary.play, więc kolejne
 *    odcinki grają dalej same; zagrane (do końca albo ≥ 90%) znikają z listy. Gdy odcinek spoza listy skończy się, a nic nie gra dalej,
 *    zaczyna się lista.
 *  • Rozdziały i pomijanie reklam: podcast-ux.js (dane liczy serwer, bo <audio> nie udostępnia ramek rozdziałów ID3 CHAP, a wykrywanie
 *    reklam w przeglądarce jest zawodne). Dokłada przyciski do paska zbudowanego tu; pozostałe zdarzenia (data-pod) obsługuje ten plik.
 *    Pomijania ciszy nadal nie ma.
 * Wszystko jest ciche przy błędach i działa też w trybie Lite (zwykłe duże przyciski, bez animacji). */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyListen) return;
  const core = window.PiterfyPodcastCore;
  if (!core) return;
  const root = document.documentElement;
  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const failText = (e, what, own) => (window.PiterfyStatus ? window.PiterfyStatus.failLine(e, what, own) : ((own !== false && e && e.message) || what + tr('. Spróbuj ponownie.', '. Try again.')));
  const write = (key, value) => { try { if (value == null) localStorage.removeItem(key); else localStorage.setItem(key, value); } catch (_) { /* bez zapisu działa do odświeżenia */ } };
  const audio = () => document.querySelector('audio.music-player-audio, .react-jinke-music-player-main audio');
  const store = () => { try { return window.PiterfyLibrary && window.PiterfyLibrary.store && window.PiterfyLibrary.store(); } catch (_) { return null; } };
  const currentSong = () => { try { const s = store(); const p = s && s.getState().player; return (p && p.current && p.current.song) || null; } catch (_) { return null; } };
  const isPodcast = (song) => !!(song && window.PiterfyMediaKinds && window.PiterfyMediaKinds.isPodcast(song));
  const feel = () => window.PiterfyFeel;

  function idOf(el) {
    const src = el && el.getAttribute && el.getAttribute('src');
    if (!src) return '';
    try { const url = new URL(src, location.href); return url.searchParams.get('id') || url.searchParams.get('mediaId') || ''; } catch (_) { return ''; }
  }
  const trackId = () => idOf(audio());

  function subsonic(command, extra) {
    const params = new URLSearchParams(Object.assign({
      u: read('username'), t: read('subsonic-token'), s: read('subsonic-salt'), v: '1.16.1', c: 'PiterfyPodcast', f: 'json',
    }, extra));
    return fetch('/rest/' + command + '?' + params, { cache: 'no-store', signal: AbortSignal.timeout(12000) })
      .then((response) => response.json())
      .then((json) => { const res = json['subsonic-response']; if (!res || res.status !== 'ok') throw Object.assign(new Error('subsonic'), { subsonic: res && res.error }); return res; });
  }

  function notify(options) {
    const s = window.PiterfyStatus;   // jedno wspólne miejsce komunikatów: status.js → PiterfyStatus.toast
    return s && typeof s.toast === 'function' ? s.toast(options) : null;
  }
  const buzz = (kind) => { const f = feel(); try { if (f && typeof f[kind] === 'function') f[kind](); } catch (_) { /* bez haptyki */ } };
  const plural = (n) => tr(n === 1 ? 'odcinek' : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 10 || n % 100 >= 20) ? 'odcinki' : 'odcinków', n === 1 ? 'episode' : 'episodes');

  // ── kolejka „Do posłuchania” (localStorage per login) ───────────────────────
  const QKEY = () => 'pf-listen:' + read('username');
  let queue = [];
  function load() { try { queue = core.normalizeQueue(JSON.parse(read(QKEY()) || '[]')); } catch (_) { queue = []; } }
  function save() {
    write(QKEY(), JSON.stringify(queue));
    try { window.dispatchEvent(new CustomEvent('pf-listen-changed', { detail: { count: queue.length } })); } catch (_) { /* stare przeglądarki */ }
    schedule();
  }
  load();

  function addEpisodes(songs, options) {
    const items = (songs || []).map((s) => core.entry(s, Date.now())).filter(Boolean);
    const result = core.addMany(queue, items, options);
    if (result.added) { queue = result.queue; save(); }
    return result.added;
  }

  async function playFrom(startId) {
    const plan = core.playPlan(queue, startId);
    if (!plan) return false;
    const lib = window.PiterfyLibrary;
    if (!lib || !lib.play) throw new Error(tr('Odtwarzacz nie jest jeszcze gotowy — spróbuj za chwilę.', 'The player is not ready yet — try again in a moment.'));
    await lib.play(plan.ids.map((id) => ({ id })), plan.index);
    return true;
  }

  // ── prędkość ──────────────────────────────────────────────────────────────────
  let touched = false, applying = false;
  const showSpeed = (song) => core.parseSpeed(read(core.speedKey(core.showKey(song))));
  function applyRate(el, rate) {
    applying = true;
    try {
      if (el.playbackRate !== rate) el.playbackRate = rate;
      el.defaultPlaybackRate = rate;                         // nowy utwór w tym samym elemencie zaczyna od tej prędkości
      for (const key of ['preservesPitch', 'webkitPreservesPitch', 'mozPreservesPitch']) if (key in el) el[key] = true;
    } catch (_) { /* element bez playbackRate */ }
    setTimeout(() => { applying = false; }, 0);
  }
  function syncRate() {
    const el = audio();
    if (!el) return;
    const id = idOf(el), song = currentSong();
    const known = !!(song && String(song.id) === id);       // magazyn Navidrome nadąża za elementem audio
    if (known && isPodcast(song)) { applyRate(el, showSpeed(song)); touched = true; }
    else if (touched && (known || !id)) { applyRate(el, 1); touched = false; }   // muzyka zawsze 1×
  }
  // „emptied” przychodzi, gdy element dostaje nowy adres: wtedy przeglądarka sama ustawia prędkość z defaultPlaybackRate,
  // więc od razu poprawiamy ją pod nowy utwór (muzyka po podcaście nie startuje z prędkością audycji)
  for (const type of ['emptied', 'loadstart', 'loadedmetadata', 'durationchange', 'canplay', 'play', 'playing']) document.addEventListener(type, syncRate, true);
  document.addEventListener('ratechange', () => {
    if (applying) return;
    const el = audio(), song = currentSong();
    if (el && song && isPodcast(song) && String(song.id) === idOf(el) && Math.abs(el.playbackRate - showSpeed(song)) > 0.001) syncRate();   // ktoś go zresetował
  }, true);

  function setSpeed(value) {
    const song = currentSong();
    if (!song || !isPodcast(song)) return;
    const rate = core.clampSpeed(value), key = core.speedKey(core.showKey(song));
    write(key, rate === 1 ? null : String(rate));
    const el = audio();
    if (el) { applyRate(el, rate); touched = true; }
    schedule();
  }

  // ── zagrane znikają z listy; po odcinku spoza listy zaczyna się lista ─────────────
  const track = { id: '', ratio: 0, ended: false };
  function finishTrack() {
    const { id, ratio, ended } = track;
    track.id = ''; track.ratio = 0; track.ended = false;
    if (id && core.isPlayed(ratio, ended) && queue.some((x) => x.id === id)) { queue = core.remove(queue, id); save(); }
  }
  document.addEventListener('timeupdate', (event) => {
    try {
      const el = event.target;
      if (!el || el.tagName !== 'AUDIO') return;
      const id = idOf(el);
      if (!id) return;
      if (id !== track.id) { finishTrack(); track.id = id; }
      if (el.duration && isFinite(el.duration)) track.ratio = el.currentTime / el.duration;
    } catch (_) { /* śledzenie nigdy nie psuje strony */ }
  }, true);
  document.addEventListener('ended', (event) => {
    try {
      const el = event.target;
      if (!el || el.tagName !== 'AUDIO') return;
      const id = idOf(el);
      if (id === track.id) track.ended = true;
      finishTrack();
      const song = currentSong();
      if (!song || !isPodcast(song) || String(song.id) !== id) return;
      setTimeout(() => {       // odtwarzacz nie ruszył dalej? zacznij listę
        const now = audio();
        if (!now || !now.ended || idOf(now) !== id || !queue.length) return;
        playFrom(queue[0].id).catch(() => {});
      }, 1500);
    } catch (_) { /* jw. */ }
  }, true);

  // ── pasek w odtwarzaczu (tylko przy odcinku podcastu) ──────────────────────────
  const HOSTS = [
    { key: 'lite', find: () => document.querySelector('.pf-lite-sheet .pf-lite-info'), place: (host, node) => host.after(node) },
    { key: 'mobile', find: () => document.querySelector('.react-jinke-music-player-mobile .react-jinke-music-player-mobile-progress'), place: (host, node) => host.before(node) },
    { key: 'desktop', find: () => document.querySelector('.react-jinke-music-player-main .songArtist'), place: (host, node) => host.after(node) },
  ];

  function button(parent, label, attrs) {
    const b = document.createElement('button');
    b.type = 'button';
    b.textContent = label;
    for (const k of Object.keys(attrs || {})) b.setAttribute(k, attrs[k]);
    parent.append(b);
    return b;
  }

  function buildStrip(key) {
    const node = document.createElement('div');
    node.className = 'pf-pod';
    node.setAttribute('data-host', key);
    node.setAttribute('role', 'group');
    node.setAttribute('aria-label', tr('Odtwarzanie podcastu', 'Podcast playback'));
    const speed = document.createElement('span');
    speed.className = 'pf-pod-speed';
    button(speed, '−', { 'data-pod': 'slower', 'aria-label': tr('Wolniej', 'Slower'), class: 'pf-pod-btn' });
    const rate = document.createElement('output');
    rate.className = 'pf-pod-rate';
    rate.setAttribute('aria-live', 'polite');
    speed.append(rate);
    button(speed, '+', { 'data-pod': 'faster', 'aria-label': tr('Szybciej', 'Faster'), class: 'pf-pod-btn' });
    const presets = document.createElement('span');
    presets.className = 'pf-pod-presets';
    for (const preset of core.PRESETS) button(presets, core.speedLabel(preset), { 'data-pod': 'preset', 'data-v': String(preset), class: 'pf-pod-btn pf-pod-preset' });
    const lists = document.createElement('span');
    lists.className = 'pf-pod-lists';
    button(lists, tr('＋ Następny odcinek', '＋ Next episode'), { 'data-pod': 'next-episode', class: 'pf-pod-btn' });
    button(lists, tr('Do posłuchania', 'Listen later'), { 'data-pod': 'open', class: 'pf-pod-btn pf-pod-open' });
    node.append(speed, presets, lists);
    return node;
  }

  function clearStrips() { document.querySelectorAll('.pf-pod').forEach((n) => n.remove()); }

  function renderStrips() {
    const id = trackId(), song = currentSong();
    if (!id || !song || String(song.id) !== id || !isPodcast(song)) { clearStrips(); return; }
    const rate = showSpeed(song);
    const sig = id + '|' + rate + '|' + queue.length;
    for (const host of HOSTS) {
      const anchor = host.find();
      let node = document.querySelector('.pf-pod[data-host="' + host.key + '"]');
      if (!anchor) { if (node) node.remove(); continue; }
      if (!node) node = buildStrip(host.key);
      const placed = host.key === 'mobile' ? node.nextElementSibling === anchor : node.previousElementSibling === anchor;
      if (!placed || !node.isConnected) host.place(anchor, node);
      if (node.getAttribute('data-sig') !== sig) {
        node.setAttribute('data-sig', sig);
        node.querySelector('.pf-pod-rate').textContent = core.speedLabel(rate);
        node.querySelectorAll('.pf-pod-preset').forEach((b) => b.setAttribute('aria-pressed', String(Math.abs(Number(b.getAttribute('data-v')) - rate) < 0.001)));
        node.querySelector('.pf-pod-open').textContent = tr('Do posłuchania', 'Listen later') + (queue.length ? ' (' + queue.length + ')' : '');
      }
    }
  }

  async function addNextEpisode(btn) {
    const song = currentSong();
    if (!song || !song.albumId) return;
    if (btn) btn.disabled = true;
    try {
      const res = await subsonic('getAlbum', { id: song.albumId });
      const picks = core.nextEpisodes((res.album && res.album.song) || [], song.id, 1);
      if (!picks.length) { notify({ text: tr('Brak kolejnych nieodsłuchanych odcinków tej audycji.', 'This show has no more unplayed episodes.'), ms: 4000 }); return; }
      const added = addEpisodes(picks);
      buzz(added ? 'success' : 'tick');
      const first = picks[0];
      notify({
        text: added ? tr('Dodano do „Do posłuchania”: ', 'Added to “Listen later”: ') + (first.title || tr('odcinek', 'episode')) : tr('Ten odcinek jest już na liście.', 'This episode is already on the list.'),
        action: added ? tr('Cofnij', 'Undo') : '',
        onAction: () => { queue = core.remove(queue, first.id); save(); },
      });
    } catch (e) {
      notify({ text: failText(e, tr('Nie udało się pobrać odcinków audycji', 'Could not load the episodes of this show'), false), ms: 4000 });
    } finally { if (btn) btn.disabled = false; }
  }

  document.addEventListener('click', (event) => {
    const target = event.target && event.target.closest ? event.target.closest('[data-pod]') : null;
    if (!target) return;
    event.preventDefault();
    event.stopPropagation();
    const act = target.getAttribute('data-pod'), song = currentSong();
    if (act === 'slower') setSpeed(core.nudge(song ? showSpeed(song) : 1, -1));
    else if (act === 'faster') setSpeed(core.nudge(song ? showSpeed(song) : 1, 1));
    else if (act === 'preset') setSpeed(Number(target.getAttribute('data-v')));
    else if (act === 'next-episode') addNextEpisode(target);
    else if (act === 'open') openPanel();
  }, true);

  // ── panel „Do posłuchania” ──────────────────────────────────────────────────────
  let dialog = null, statusNode = null, shows = null;
  const say = (text) => { if (statusNode) statusNode.textContent = text || ''; };

  function renderList() {
    if (!dialog) return;
    const list = dialog.querySelector('.pf-listen-list');
    list.replaceChildren();
    if (!queue.length) {
      const empty = document.createElement('p');
      empty.className = 'pf-listen-empty';
      empty.textContent = tr('Lista jest pusta. Dodaj odcinki poniżej albo przyciskiem „＋ Następny odcinek” podczas słuchania.', 'The list is empty. Add episodes below or with the “＋ Next episode” button while listening.');
      list.append(empty);
    }
    queue.forEach((item, index) => {
      const row = document.createElement('article');
      row.className = 'pf-listen-row';
      const info = document.createElement('div');
      info.className = 'pf-listen-info';
      const title = document.createElement('strong');
      title.textContent = item.title;
      const show = document.createElement('span');
      show.textContent = item.show;
      info.append(title, show);
      const actions = document.createElement('div');
      actions.className = 'pf-listen-actions';
      const play = button(actions, tr('▶ Zagraj od tego', '▶ Play from here'), { class: 'pf-listen-btn' });
      play.addEventListener('click', () => { say(tr('Włączam…', 'Starting…')); playFrom(item.id).then(() => dialog.close()).catch((e) => say(failText(e, tr('Nie udało się odtworzyć', 'Could not play this')))); });
      const up = button(actions, '↑', { class: 'pf-listen-btn', 'aria-label': tr('Przesuń wyżej: ', 'Move up: ') + item.title });
      up.disabled = index === 0;
      up.addEventListener('click', () => { queue = core.move(queue, item.id, -1); save(); renderList(); });
      const down = button(actions, '↓', { class: 'pf-listen-btn', 'aria-label': tr('Przesuń niżej: ', 'Move down: ') + item.title });
      down.disabled = index === queue.length - 1;
      down.addEventListener('click', () => { queue = core.move(queue, item.id, 1); save(); renderList(); });
      const del = button(actions, tr('Usuń', 'Remove'), { class: 'pf-listen-btn' });
      del.addEventListener('click', () => {
        const before = queue;
        queue = core.remove(queue, item.id); save(); renderList();
        notify({ text: tr('Usunięto z „Do posłuchania”.', 'Removed from “Listen later”.'), action: tr('Cofnij', 'Undo'), onAction: () => { queue = before; save(); renderList(); } });
      });
      row.append(info, actions);
      list.append(row);
    });
    const count = dialog.querySelector('.pf-listen-count');
    if (count) count.textContent = queue.length + ' ' + plural(queue.length);
    const playAll = dialog.querySelector('[data-listen="play"]');
    if (playAll) playAll.disabled = !queue.length;
    const clear = dialog.querySelector('[data-listen="clear"]');
    if (clear) clear.disabled = !queue.length;
  }

  async function loadShows() {
    if (shows) return shows;
    const res = await subsonic('getAlbumList2', { type: 'alphabeticalByName', size: 500 });
    const albums = (res.albumList2 && res.albumList2.album) || [];
    const genreOf = (a) => a.genre || (Array.isArray(a.genres) ? a.genres.map((g) => g.name).join(';') : '');
    shows = albums.filter((a) => isPodcast({ genre: genreOf(a) })).map((a) => ({ id: a.id, name: a.name || a.title || '', songCount: a.songCount || 0 }));
    return shows;
  }

  function renderEpisodes(box, songs) {
    box.replaceChildren();
    if (!songs.length) { const p = document.createElement('p'); p.className = 'pf-listen-empty'; p.textContent = tr('Brak odcinków.', 'No episodes.'); box.append(p); return; }
    const unplayed = core.allUnplayed(songs);
    if (unplayed.length) {
      const all = button(box, tr('Dodaj wszystkie nieodsłuchane (', 'Add all unplayed (') + unplayed.length + ')', { class: 'pf-listen-btn pf-listen-wide' });
      all.addEventListener('click', () => {
        const before = queue, added = addEpisodes(unplayed);
        say(added ? tr('Dodano ', 'Added ') + added + ' ' + plural(added) + '.' : tr('Wszystkie są już na liście.', 'They are all on the list already.'));
        renderList(); renderEpisodes(box, songs);
        if (added) notify({ text: tr('Dodano ', 'Added ') + added + ' ' + plural(added) + tr(' do „Do posłuchania”.', ' to “Listen later”.'), action: tr('Cofnij', 'Undo'), onAction: () => { queue = before; save(); renderList(); } });
      });
    }
    for (const song of core.newest(songs, 15)) {
      const row = document.createElement('article');
      row.className = 'pf-listen-row';
      const info = document.createElement('div');
      info.className = 'pf-listen-info';
      const title = document.createElement('strong');
      title.textContent = song.title || tr('Odcinek', 'Episode');
      const sub = document.createElement('span');
      sub.textContent = Number(song.playCount) > 0 ? tr('odsłuchany', 'played') : tr('nieodsłuchany', 'unplayed');
      info.append(title, sub);
      const actions = document.createElement('div');
      actions.className = 'pf-listen-actions';
      const queued = queue.some((x) => x.id === song.id);
      const add = button(actions, queued ? tr('Na liście', 'On the list') : tr('＋ Dodaj', '＋ Add'), { class: 'pf-listen-btn' });
      add.disabled = queued;
      add.addEventListener('click', () => {
        if (addEpisodes([song])) { add.textContent = tr('Na liście', 'On the list'); add.disabled = true; renderList(); say(tr('Dodano: ', 'Added: ') + (song.title || tr('odcinek', 'episode'))); }
      });
      row.append(info, actions);
      box.append(row);
    }
  }

  function openPanel() {
    if (dialog && dialog.open) return;
    if (dialog) dialog.remove();
    load();
    dialog = document.createElement('dialog');
    dialog.className = 'pf-library-dialog pf-listen-dialog';
    dialog.setAttribute('aria-label', tr('Do posłuchania', 'Listen later'));
    const head = document.createElement('header');
    head.className = 'pf-library-heading';
    const h = document.createElement('h2');
    h.textContent = tr('Do posłuchania', 'Listen later');
    head.append(h);
    const close = button(head, tr('Zamknij', 'Close'), { class: 'pf-listen-btn' });
    close.addEventListener('click', () => dialog.close());
    dialog.append(head);
    const intro = document.createElement('p');
    intro.className = 'pf-listen-note';
    intro.innerHTML = '<span class="pf-listen-count"></span>' + tr(' · jedna lista odcinków ze wszystkich audycji; zagrane znikają.', ' · one list of episodes from all shows; played ones disappear.');
    dialog.append(intro);
    const bar = document.createElement('div');
    bar.className = 'pf-listen-actions pf-listen-bar';
    const playAll = button(bar, tr('▶ Odtwarzaj listę', '▶ Play the list'), { 'data-listen': 'play', class: 'pf-listen-btn' });
    playAll.addEventListener('click', () => { say(tr('Włączam…', 'Starting…')); playFrom(queue[0] && queue[0].id).then(() => dialog.close()).catch((e) => say(failText(e, tr('Nie udało się odtworzyć', 'Could not play this')))); });
    const clear = button(bar, tr('Wyczyść listę', 'Clear the list'), { 'data-listen': 'clear', class: 'pf-listen-btn' });
    clear.addEventListener('click', () => {
      const before = queue;
      queue = []; save(); renderList();
      notify({ text: tr('Wyczyszczono „Do posłuchania”.', '“Listen later” cleared.'), action: tr('Cofnij', 'Undo'), onAction: () => { queue = before; save(); renderList(); } });
    });
    dialog.append(bar);
    const list = document.createElement('div');
    list.className = 'pf-listen-list';
    dialog.append(list);

    const add = document.createElement('section');
    add.className = 'pf-listen-add';
    const addTitle = document.createElement('h3');
    addTitle.textContent = tr('Dodaj odcinki', 'Add episodes');
    add.append(addTitle);
    const pick = document.createElement('select');
    pick.className = 'pf-listen-select';
    pick.setAttribute('aria-label', tr('Audycja', 'Show'));
    pick.disabled = true;
    const placeholder = document.createElement('option');
    placeholder.value = '';
    placeholder.textContent = tr('Wczytuję audycje…', 'Loading shows…');
    pick.append(placeholder);
    add.append(pick);
    const episodes = document.createElement('div');
    episodes.className = 'pf-listen-episodes';
    add.append(episodes);
    dialog.append(add);
    statusNode = document.createElement('p');
    statusNode.className = 'pf-listen-note';
    statusNode.setAttribute('role', 'status');
    dialog.append(statusNode);

    pick.addEventListener('change', () => {
      episodes.replaceChildren();
      if (!pick.value) return;
      say(tr('Pobieram odcinki…', 'Loading episodes…'));
      subsonic('getAlbum', { id: pick.value }).then((res) => { say(''); renderEpisodes(episodes, (res.album && res.album.song) || []); })
        .catch((e) => say(failText(e, tr('Nie udało się pobrać odcinków', 'Could not load the episodes'), false)));
    });
    loadShows().then((list2) => {
      pick.replaceChildren();
      const first = document.createElement('option');
      first.value = '';
      first.textContent = list2.length ? tr('Wybierz audycję…', 'Choose a show…') : tr('Nie znaleziono audycji', 'No shows found');
      pick.append(first);
      for (const show of list2) { const o = document.createElement('option'); o.value = show.id; o.textContent = show.name + (show.songCount ? ' (' + show.songCount + ')' : ''); pick.append(o); }
      pick.disabled = !list2.length;
    }).catch((e) => { placeholder.textContent = failText(e, tr('Nie udało się wczytać audycji', 'Could not load the shows'), false); });

    dialog.addEventListener('close', () => { dialog.remove(); dialog = null; statusNode = null; });
    document.body.append(dialog);
    try { dialog.showModal(); } catch (_) { dialog.setAttribute('open', ''); }
    renderList();
  }

  // ── karta na stronie „Podcasty” (#/podcasty): <div class="pf-listen-slot"> ───────────
  function renderSlot(slot) {
    slot.replaceChildren();
    const box = document.createElement('section');
    box.className = 'pf-listen-card';
    const head = document.createElement('div');
    head.className = 'pf-listen-card-head';
    const h = document.createElement('h2');
    h.textContent = tr('Do posłuchania', 'Listen later') + (queue.length ? ' (' + queue.length + ')' : '');
    head.append(h);
    const open = button(head, queue.length ? tr('Otwórz listę', 'Open the list') : tr('Dodaj odcinki', 'Add episodes'), { class: 'pf-listen-btn' });
    open.addEventListener('click', openPanel);
    if (queue.length) {
      const play = button(head, tr('▶ Odtwarzaj', '▶ Play'), { class: 'pf-listen-btn' });
      play.addEventListener('click', () => { playFrom(queue[0].id).catch((e) => notify({ text: failText(e, tr('Nie udało się odtworzyć', 'Could not play this')), ms: 4000 })); });
    }
    box.append(head);
    if (queue.length) {
      const ul = document.createElement('ul');
      ul.className = 'pf-listen-preview';
      for (const item of queue.slice(0, 3)) {
        const li = document.createElement('li');
        const t = document.createElement('span');
        t.textContent = item.title;
        const s = document.createElement('em');
        s.textContent = item.show;
        li.append(t, s);
        ul.append(li);
      }
      box.append(ul);
    } else {
      const p = document.createElement('p');
      p.className = 'pf-listen-note';
      p.textContent = tr('Jedna lista odcinków ze wszystkich audycji. Zagrane znikają, a kolejne grają same.', 'One list of episodes from all shows. Played ones disappear and the next ones start on their own.');
      box.append(p);
    }
    slot.append(box);
  }
  function mountSlots() {
    document.querySelectorAll('.pf-listen-slot:not([data-mounted])').forEach((slot) => { slot.setAttribute('data-mounted', '1'); renderSlot(slot); });
  }
  window.addEventListener('pf-listen-changed', () => document.querySelectorAll('.pf-listen-slot[data-mounted]').forEach(renderSlot));
  window.addEventListener('storage', (event) => { if (event.key === QKEY()) { load(); schedule(); document.querySelectorAll('.pf-listen-slot[data-mounted]').forEach(renderSlot); if (dialog) renderList(); } });

  // ── odświeżanie ─────────────────────────────────────────────────────────────────
  let scheduled = 0;
  function tick() {
    scheduled = 0;
    try { renderStrips(); mountSlots(); } catch (_) { /* pasek nigdy nie psuje strony */ }
  }
  function schedule() { if (!scheduled) scheduled = setTimeout(tick, 60); }
  document.addEventListener('loadedmetadata', schedule, true);
  document.addEventListener('emptied', schedule, true);
  setInterval(() => { schedule(); syncRate(); }, 1000);
  window.PiterfyListen = { open: openPanel, add: (songs, options) => addEpisodes(songs, options), list: () => queue.slice(), setSpeed, mountSlot: renderSlot, core };
  schedule();
})();
