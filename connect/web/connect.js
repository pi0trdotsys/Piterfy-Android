/* Piterfy Connect adapter for Navidrome 0.64.x. Uses native queue actions and audio.
 * Each tab has its own ephemeral identity; no credentials leave this origin.
 */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.piterfyConnectLoaded) return;
  window.piterfyConnectLoaded = true;
  const id = 'web-' + crypto.randomUUID();
  const mobile = /Android|iPhone|iPad/.test(navigator.userAgent) || navigator.maxTouchPoints > 1;
  const name = mobile ? tr('Przeglądarka mobilna', 'Mobile browser') : tr('Komputer · przeglądarka', 'Computer · browser');
  const here = mobile ? tr('To urządzenie', 'This device') : tr('Ten komputer', 'This computer');
  let store, state, enabled = false, busy = false, applying = false, lastOk = 0, applied = '', stopped = '', message = '';
  let identity = '', timer, modal, button, generation = 0, takingOver = false, resume = false, passive = '';
  let moving = null, undo = null, queued = null, volumeTimer, dock, undoButton, offline = '';
  const OFF = 'pf-connect-off';
  const audio = () => document.querySelector('audio.music-player-audio, .react-jinke-music-player-main audio');
  const pauseLocal = () => { window.PiterfyDJ?.cancelNarration(); window.PiterfyCrossfade?.cancel(); audio()?.pause(); };
  const local = () => state?.owner === id;
  const safe = value => typeof value === 'string' ? value.slice(0, 512) : '';
  const errors = { session_changed: tr('Kolejka się zmieniła. Spróbuj ponownie.', 'The queue has changed. Try again.'), transfer_pending: tr('Trwa przenoszenie odtwarzania.', 'Playback is being moved.'),
    device_offline: tr('Urządzenie jest teraz niedostępne.', 'The device is unavailable right now.'), choose_device: tr('Najpierw wybierz urządzenie.', 'Choose a device first.'),
    queue_limit: tr('Connect obsługuje kolejki do 500 utworów.', 'Connect supports queues of up to 500 songs.'), library_tracks_only: tr('Connect przenosi utwory z biblioteki.', 'Connect moves songs from the library.'),
    transfer_first: tr('Najpierw przenieś odtwarzanie na to urządzenie.', 'Move playback to this device first.'), separate_queues:tr('Podcasty i muzyka mają osobne kolejki. Otwórz właściwą kategorię.', 'Podcasts and music have separate queues. Open the right category.') };

  function findStore() {
    if (store) return store;
    const root = document.getElementById('root');
    if (!root) return null;
    const key = Object.keys(root).find(k => k.startsWith('__reactContainer$'));
    const legacy = root._reactRootContainer;
    const stack = [legacy ? (legacy._internalRoot || legacy).current : key && root[key]];
    for (let n = 0; stack.length && n < 20000; n++) {
      const fiber = stack.pop();
      if (!fiber) continue;
      const candidate = fiber.memoizedProps?.store;
      if (candidate?.getState?.().player && candidate.dispatch) return (store = candidate);
      if (fiber.child) stack.push(fiber.child);
      if (fiber.sibling) stack.push(fiber.sibling);
    }
    return null;
  }

  function snapshot() {
    const intro=window.PiterfyDJ?.pendingPlayback?.();
    if(intro)return intro;
    const player = findStore()?.getState().player;
    const element = audio();
    if (!player || !element || player.queue.some(x => x.isRadio)) return null;
    const items = player.queue.map(x => ({ id: safe(x.trackId), title: safe(x.song?.title || x.name),
      artist: safe(x.song?.artist || x.singer), album: safe(x.song?.album), albumId: safe(x.song?.albumId),
      artistId: safe(x.song?.artistId), cover: safe(x.trackId), suffix: safe(x.song?.suffix),
      type:window.PiterfyMediaKinds?.isPodcast(x.song)?'podcast':'music', duration: Number(x.song?.duration || x.duration || 0), bitrate: Number(x.song?.bitRate || 0) }));
    return { items, index: Math.max(0, player.queue.findIndex(x => x.uuid === player.current?.uuid)),
      position: Math.round((element.currentTime || 0) * 1000), playing: (!element.paused || window.PiterfyDJ?.isNarrating()) && !element.ended,
      repeat: player.mode === 'singleLoop' ? 1 : player.mode === 'orderLoop' ? 2 : 0,
      shuffle: player.mode === 'shufflePlay', speed: element.playbackRate || 1, volume: element.volume };
  }

  const place = () => { const s = snapshot(); return s ? s.items.map(x => x.id).join() + '#' + s.index : ''; };

  async function api(path, body) {
    const token = localStorage.getItem('token');
    if (!token) throw Error(tr('Zaloguj się w Piterfy.', 'Sign in to Piterfy.'));
    const response = await fetch('/piterfy-api/connect/' + path, { method: 'POST', cache: 'no-store',
      headers: { 'Content-Type': 'application/json', 'X-ND-Authorization': 'Bearer ' + token },
      body: JSON.stringify(body), signal: AbortSignal.timeout(7000) });
    const result = await response.json().catch(() => ({}));
    if (!response.ok) throw Error(errors[result.error] || (response.status === 401 ? tr('Sesja wygasła. Zaloguj się ponownie.', 'Your session has expired. Sign in again.') : tr('Connect jest chwilowo niedostępny.', 'Connect is temporarily unavailable.')));
    return result;
  }

  // Nasze błędy są po polsku; techniczne („Failed to fetch”, przekroczony czas) zamieniamy na zrozumiałe zdanie.
  const friendly = e => e.name === 'Error' ? e.message : tr('Brak połączenia z serwerem.', 'No connection to the server.');

  const sameQueue = (left, right) => left.length === right.length && left.every((x, i) => x.id === right[i].id);

  async function apply(next) {
    const previousOwner = state?.owner;
    state = next;
    lastOk = performance.now();
    settleMove(next);
    if (next.pending?.from === id) {
      pauseLocal();
      stopped = next.pending.id;
      applied = next.version;
      return;
    }
    stopped = '';
    if (takingOver && (audio()?.paused !== false || (!local() && !next.pending && next.playing))) takingOver = false;
    if (!local()) {
      if (next.owner && !takingOver) pauseLocal();
      applied = next.version;
      if (!takingOver && audio()?.paused !== false) passive = place();
      // Jak w Spotify: kto gra, gdy nikt nie jest aktywny, zostaje aktywnym urządzeniem.
      if (!next.owner && !next.pending) {
        const own = snapshot();
        if (own?.playing && own.items.length) setTimeout(() => { if (enabled && !state?.owner) command('adopt', { target: id, state: own }); }, 0);
      } else if (takingOver && !next.pending) setTimeout(() => { if (takingOver) command('transfer', { target: id }); }, 0);
      return;
    }
    if (takingOver) {
      takingOver = false;
      // Samo ▶ wznawia wspólne miejsce; wybrany nowy utwór zostaje i raport zastąpi nim sesję.
      if (!resume || !next.items.length) { applied = next.version; return; }
      next = { ...next, playing: true }; applied = '';
    }
    if (applied === next.version) return;
    window.PiterfyCrossfade?.cancel();
    const current = snapshot();
    const s = findStore();
    if (!s || !current) throw Error(tr('Uruchom odtwarzacz Piterfy, aby odbierać muzykę.', 'Start the Piterfy player to receive music.'));
    applying = true;
    const token = generation;
    try {
      if (!next.items.length) {
        pauseLocal();
        s.dispatch({ type: 'PLAYER_CLEAR_QUEUE' });
      } else {
        if (!sameQueue(current.items, next.items) || current.index !== next.index) {
          const records = [];
          // Resolve songs with THIS browser's authenticated account, never accept a remote URL.
          for (let offset = 0; offset < next.items.length; offset += 40) {
            const ids = [...new Set(next.items.slice(offset, offset + 40).map(x => x.id))];
            const r = await fetch('/api/song?' + ids.map(x => 'id=' + encodeURIComponent(x)).join('&'), {
              headers: { 'X-ND-Authorization': 'Bearer ' + localStorage.getItem('token') }, signal: AbortSignal.timeout(7000) });
            if (!r.ok) throw Error(tr('Nie można załadować kolejki.', 'Could not load the queue.'));
            records.push(...await r.json());
          }
          if (token !== generation || !enabled) return;
          if (performance.now() - lastOk >= 9000) throw Error(tr('Przygotowanie kolejki trwało zbyt długo. Spróbuj ponownie.', 'Preparing the queue took too long. Try again.'));
          const byId = new Map(records.map(x => [x.id, x]));
          const data = {};
          next.items.forEach((x, i) => {
            if (!byId.has(x.id)) throw Error(tr('Utwór jest niedostępny na tym koncie.', 'This song is not available on this account.'));
            data['connect_' + i] = byId.get(x.id);
          });
          pauseLocal();
          s.dispatch({ type: 'PLAYER_PLAY_TRACKS', data, id: 'connect_' + next.index });
          const deadline = performance.now() + 6500;
          while (performance.now() < deadline) {
            const player = s.getState().player;
            if (player.queue[next.index]?.uuid === player.current?.uuid && audio()?.readyState >= 1) break;
            await new Promise(resolve => setTimeout(resolve, 80));
            if (token !== generation || !enabled) return;
          }
          const player = s.getState().player;
          if (player.queue[next.index]?.uuid !== player.current?.uuid || !audio()?.readyState)
            throw Error(tr('Nie udało się przygotować utworu. Spróbuj ponownie.', 'Could not prepare the song. Try again.'));
        }
        const element = audio();
        if (token !== generation || !enabled || !local() || performance.now() - lastOk >= 9000) {
          element?.pause();
          throw Error(tr('Odświeżono sesję odtwarzania. Spróbuj ponownie.', 'The playback session was refreshed. Try again.'));
        }
        if (Math.abs(element.currentTime * 1000 - next.position) > 1000 || previousOwner !== id) {
          window.PiterfyDJ?.cancelNarration();
          element.currentTime = next.position / 1000;
        }
        element.playbackRate = next.speed;
        element.volume = next.volume;
        s.dispatch({ type: 'PLAYER_SET_MODE', data: { mode: next.shuffle ? 'shufflePlay' : next.repeat === 1 ? 'singleLoop' : next.repeat === 2 ? 'orderLoop' : 'order' } });
        applying = false;
        if (next.playing) {
          try { if(!window.PiterfyDJ?.isNarrating())await element.play(); }
          catch (_) { message = tr('Kliknij ▶ w odtwarzaczu, aby zezwolić przeglądarce na dźwięk.', 'Click ▶ in the player to let the browser play sound.'); }
        } else pauseLocal();
      }
      applied = next.version;
    } finally { applying = false; }
  }

  async function poll() {
    clearTimeout(timer);
    if (!enabled || busy) { timer = setTimeout(poll, 2000); return; }
    const user = localStorage.getItem('username') || '';
    if (identity !== user || !localStorage.getItem('token')) { disable(); return; }
    busy = true;
    const token = generation;
    try {
      const report = !applying && !window.PiterfyCrossfade?.isHandoff() ? snapshot() : null;
      const next = await api('poll', { device: { id, name, kind: 'web', output: tr('Wyjście dźwięku przeglądarki', 'Browser audio output') },
        version: applied, report, stopAck: stopped });
      offline = '';
      if (token === generation && enabled) await apply(next);
    } catch (e) { offline = friendly(e); }
    finally { busy = false; render(); timer = setTimeout(poll, stopped ? 100 : 2000); drain(); }
  }

  // Stuknięcie w trakcie odpytywania serwera nie przepada: ostatnie polecenie rusza zaraz po odpowiedzi.
  function act(action, extra) {
    if (busy) { queued = [action, extra]; return; }
    return command(action, extra);
  }
  function drain() {
    if (!queued) return;
    const next = queued; queued = null;
    if (enabled) command(...next);
  }

  const nameOf = device => device === id ? here : state?.devices.find(x => x.id === device)?.name || tr('inne urządzenie', 'another device');

  // Przeniesienie widać od razu („Przenoszę na: …”), a wynik oceniamy dopiero z odpowiedzi na to polecenie.
  function move(target, back = false) {
    if (!state || moving || state.pending || target === state.owner) return;
    moving = { from: back ? null : state.owner, to: target, name: nameOf(target), sent: false };
    undo = null; message = '';
    act('transfer', { target });
    render();
  }
  function settleMove(next) {
    if (!moving?.sent || next.pending) return;
    const done = moving; moving = null;
    if (next.owner !== done.to) { message = tr('Nie udało się przenieść na: ', 'Could not move to: ') + done.name; return; }
    if (!done.from) return;
    const offer = undo = { to: done.from };
    setTimeout(() => { if (undo === offer) { undo = null; render(); } }, 10000);
  }

  function setVolume(value) {
    clearTimeout(volumeTimer);
    volumeTimer = setTimeout(() => act('volume', { value }), 200);
  }

  async function command(action, extra = {}, strict = false) {
    if (!state || busy) {if(strict)throw Error(tr('Poczekaj na potwierdzenie poprzedniej operacji.', 'Wait until the previous action is confirmed.'));return;}
    busy = true;
    if (action === 'transfer' && moving) moving.sent = true;
    const token = generation;
    try {
      const next = await api('command', { action, ...extra, version: state.version, requestId: crypto.randomUUID() });
      message = '';
      if (token === generation && enabled) await apply(next);else if(strict)throw Error(tr('Urządzenie odtwarzania się zmieniło.', 'The playback device has changed.'));
      return next;
    } catch (e) { message = friendly(e);if (action === 'transfer') moving = null;if(strict)throw e; }
    finally { busy = false; render(); timer = setTimeout(poll, 100); drain(); }
  }

  function disable() {
    generation++;
    if (local()) pauseLocal();
    enabled = false; state = null; moving = undo = queued = null; applied = ''; stopped = ''; store = null; takingOver = false;
    clearTimeout(timer);
    render();
  }

  function enable() {
    enabled = true; identity = localStorage.getItem('username') || ''; message = ''; poll(); render();
  }

  // Włączony od razu po zalogowaniu, żeby na każdym urządzeniu konta było widać, co i gdzie gra.
  function autoEnable() {
    if (!enabled && localStorage.getItem(OFF) !== '1' && localStorage.getItem('token') && localStorage.getItem('username')) enable();
  }

  function nowPlaying() {
    const song = state?.items[state.index];
    return song?.title && remote() && !moving && !message && !offline && !state.pending ? label() + ' · ' + song.title : label();
  }

  const remote = () => enabled && !!state?.owner && !local();

  function label() {
    if (moving || state?.pending) return tr('Przenoszę na: ', 'Moving to: ') + (moving ? moving.name : nameOf(state.pending.to)) + '…';
    if (enabled && (message || (remote() && offline))) return message || offline;   // chwilowy brak sieci nie zmienia tego, że gramy tutaj
    return (remote() && !state.playing ? tr('Wstrzymano na: ', 'Paused on: ') : tr('Odtwarzane na: ', 'Playing on: ')) + (remote() ? nameOf(state.owner) : here);
  }

  function node(tag, text, parent, className) {
    const el = document.createElement(tag);
    if (text) el.textContent = text;
    if (className) el.className = className;
    parent?.appendChild(el);
    return el;
  }

  function action(parent, label, handler, disabled = false) {
    const el = node('button', label, parent);
    el.type = 'button'; el.disabled = disabled;
    el.addEventListener('click', handler);
    return el;
  }

  function render() {
    if (!button) return;
    if (button.textContent !== nowPlaying()) button.textContent = nowPlaying();
    button.title = nowPlaying() + tr(' (zmień urządzenie)', ' (change device)');
    dock.dataset.state = moving || state?.pending ? 'moving' : enabled && (message || (remote() && offline)) ? 'error' : remote() ? 'remote' : 'local';
    undoButton.hidden = !undo;
    if (!modal?.open) return;
    // Keep focus and range dragging intact across heartbeat updates.
    const content = JSON.stringify([state?.version, state?.devices, enabled, message, offline, moving?.to, undo?.to]);
    if (modal.dataset.render === content) {
      const seek = modal.querySelector('.pf-connect-seek');
      if (seek && document.activeElement !== seek) seek.value = state?.position || 0;
      return;
    }
    modal.dataset.render = content;
    const focus = document.activeElement?.dataset?.focus;
    const queueOpen = modal.querySelector('details')?.open;
    modal.replaceChildren();
    const header = node('div', '', modal, 'pf-connect-heading');
    node('h2', tr('Odtwarzane na…', 'Playing on…'), header);
    action(header, tr('Zamknij', 'Close'), () => modal.close());
    node('p', label(), modal, 'pf-connect-status').setAttribute('role', 'status');
    if (undo) action(modal, tr('Cofnij przeniesienie', 'Undo the move'), () => move(undo.to, true));
    if (!enabled) {
      node('p', tr('Steruj muzyką na swoich urządzeniach lub przenieś tutaj kolejkę i pozycję utworu.', 'Control music on your devices, or move the queue and position here.'), modal);
      action(modal, tr('Włącz Piterfy Connect', 'Turn on Piterfy Connect'), () => { localStorage.removeItem(OFF); enable(); });
      return;
    }
    if (remote()) {
      const row = node('label', tr('Głośność: ', 'Volume: ') + nameOf(state.owner), modal, 'pf-connect-volume');
      const range = node('input', '', row);
      range.type = 'range'; range.min = '0'; range.max = '1'; range.step = '0.05'; range.value = state.volume;
      range.dataset.focus = 'volume';
      range.addEventListener('input', () => setVolume(Number(range.value)));
    }
    const devices = node('div', '', modal, 'pf-connect-devices');
    // Cały wiersz jest przyciskiem; pod nazwą jest jedno zdanie o stanie zamiast osobnego guzika „Przenieś”.
    (state?.devices || []).forEach(device => {
      const active = device.id === state.owner, target = moving?.to === device.id;
      const el = action(devices, '', () => move(device.id), !device.online || !!moving || !!state.pending || active);
      el.className = 'pf-connect-device'; el.dataset.focus = device.id;
      if (active) el.setAttribute('aria-current', 'true');
      node('strong', nameOf(device.id), el);
      node('small', target ? tr('Przenoszę odtwarzanie…', 'Moving playback…') : active ? (state.playing ? tr('Gra teraz', 'Playing now') : tr('Wstrzymane', 'Paused')) : device.online ? device.output || tr('Dostępne', 'Available') : tr('Niedostępne', 'Unavailable'), el);
    });
    if (state?.items.length) {
      const song = state.items[state.index];
      node('h3', song.title || tr('Bieżący utwór', 'Current song'), modal);
      node('p', song.artist, modal);
      const controls = node('div', '', modal, 'pf-connect-controls');
      action(controls, tr('Poprzedni', 'Previous'), () => act('previous'), !state.owner);
      action(controls, state.playing ? tr('Pauza', 'Pause') : tr('Odtwarzaj', 'Play'), () => act(state.playing ? 'pause' : 'play'), !state.owner);
      action(controls, tr('Następny', 'Next'), () => act('next'), !state.owner);
      const seek = node('input', '', modal);
      seek.className = 'pf-connect-seek'; seek.type = 'range'; seek.min = '0'; seek.max = String(Math.max(1, song.duration * 1000)); seek.value = state.position;
      seek.setAttribute('aria-label', tr('Pozycja utworu', 'Song position')); seek.disabled = !state.owner;
      seek.addEventListener('change', () => act('seek', { position: Number(seek.value) }));
      const details = node('details', '', modal);
      details.open = !!queueOpen;
      node('summary', tr('Wspólna kolejka · ', 'Shared queue · ') + state.items.length, details);
      const queue = node('ol', '', details, 'pf-connect-queue');
      state.items.forEach((item, index) => {
        const row = node('li', '', queue);
        const el = action(row, (index === state.index ? '▶ ' : '') + (item.title || item.id) + ' · ' + item.artist,
          () => act('edit', { edit: 'select', index }), !state.owner);
        el.title = item.title + ' · ' + item.artist;
        action(row, tr('Usuń', 'Remove'), () => act('edit', { edit: 'remove', from: index, to: index + 1 }), !state.owner);
      });
    } else if (snapshot()?.items.length) {
      action(modal, tr('Udostępnij obecną kolejkę', 'Share the current queue'), () => act('adopt', { target: id, state: snapshot() }));
    }
    action(modal, tr('Wyłącz Connect w tej przeglądarce', 'Turn off Connect in this browser'), () => { localStorage.setItem(OFF, '1'); disable(); });
    if (focus) [...modal.querySelectorAll('[data-focus]')].find(x => x.dataset.focus === focus)?.focus();
  }

  function boot() {
    if (!document.body) { setTimeout(boot, 500); return; }
    const css = document.createElement('link'); css.rel = 'stylesheet'; css.href = '/piterfy-ui/connect.css?v=2'; document.head.appendChild(css);
    // Jeden stały pasek na dole: po lewej narzędzia innych modułów (tekst, transkrypcja, radio), po prawej „Odtwarzane na: …”.
    dock = node('div', '', document.body); dock.id = 'pf-dock';
    const left = node('div', '', dock); left.id = 'pf-dock-tools';
    ['pf-canvas-button', 'pf-lyrics-button', 'pf-transcript-button', 'pf-radio-chip'].forEach(other => {
      const early = document.getElementById(other); if (early?.id === other) left.appendChild(early);   // moduł wczytał się przed nami
    });
    undoButton = action(dock, tr('Cofnij', 'Undo'), () => move(undo.to, true)); undoButton.id = 'pf-dock-undo'; undoButton.hidden = true;
    button = action(dock, label(), () => { modal.showModal(); modal.dataset.render = ''; render(); });
    button.id = 'pf-connect-button';
    document.documentElement?.setAttribute('data-pf-dock', '');
    modal = node('dialog', '', document.body); modal.id = 'pf-connect-dialog'; modal.setAttribute('aria-label', tr('Odtwarzane na', 'Playing on'));
    document.addEventListener('play', event => {
      if (event.target !== audio() || !enabled) return;
      // ▶ kliknięte, gdy aktywne urządzenie stoi na pauzie: gramy tutaj.
      if (!applying && state?.owner && !local() && !state.playing && !state.pending && navigator.userActivation?.isActive) {
        takingOver = true; resume = place() === passive; command('transfer', { target: id }); return;
      }
      if (takingOver) return;
      if (message && local()) { message = ''; render(); }   // „Kliknij ▶…” spełniło swoje zadanie
      if (applying || (state?.owner && !local()) || state?.pending?.from === id) {
        pauseLocal();
        if (!applying && !local()) { message = tr('Wybierz „' + here + '”, aby słuchać tutaj.', 'Choose “' + here + '” to listen here.'); render(); }
      }
    }, true);
    setInterval(() => {
      // Brak sieci nie zatrzymuje muzyki; gdy sesję weźmie w tym czasie inne urządzenie, wyciszymy się po powrocie.
      autoEnable();
      if (enabled && (!localStorage.getItem('token') || identity !== (localStorage.getItem('username') || ''))) disable();
    }, 500);
    autoEnable();
    window.addEventListener('pagehide', () => { if (enabled && local()) pauseLocal(); });
  }
  // A narrow same-page bridge for the lyrics view; never exposes credentials or stream URLs.
  window.PiterfyPlayback = {
    remoteQueue(){return enabled&&state?.owner&&!local()?{items:state.items,index:state.index,version:state.version}:null;},
    editQueue(edit,body={}){if(!enabled||!state?.owner||local())return Promise.reject(Error(tr('Urządzenie odtwarzania się zmieniło.', 'The playback device has changed.')));if(body.expected&&body.expected!==state.version)return Promise.reject(Error(tr('Kolejka się zmieniła.', 'The queue has changed.')));const {expected,...payload}=body;return command('edit',{edit,...payload},true);},
    deviceId() { return id; },
    canCrossfade() { return window.PiterfyDJ?.canCrossfade?.()!==false&&(!enabled || (!applying && !state?.pending && (!state?.owner || (local() && performance.now() - lastOk < 9000)))); },
    current() {
      if (enabled && state?.owner && !local()) {
        const song = state.items[state.index];
        return song ? { ...song, position: state.position + (state.playing ? Math.min(9000, performance.now() - lastOk) * state.speed : 0), playing: state.playing, volume: state.volume, output: state.devices.find(x => x.id === state.owner)?.name || tr('Inne urządzenie', 'Another device'), remote: true } : null;
      }
      const report = snapshot();
      const song = report?.items[report.index];
      return song ? { ...song, position: report.position, playing: report.playing, volume: report.volume, remote: false } : null;
    },
    seek(position) {
      if (enabled && state?.owner && !local()) return command('seek', { position });
      window.PiterfyCrossfade?.cancel();
      if (audio()) audio().currentTime = position / 1000;
    },
    control(action, value) {
      if (!['play', 'pause', 'previous', 'next', 'volume'].includes(action)) return;
      if (enabled && state?.owner && !local()) return command(action, action === 'volume' ? { value } : {});
      const element = audio();
      if (!element) return;
      if (action === 'volume') { element.volume = Math.max(0, Math.min(1, value)); return; }
      window.PiterfyCrossfade?.cancel();
      if (action === 'play') return element.play();
      if (action === 'pause') { window.PiterfyDJ?.pauseNarration?.(); element.pause(); return; }
      // The native mobile overlay unmounts its buttons when closed. Use the
      // player's public audio-instance API so shuffle/repeat keep native semantics.
      const method=action==='next'?'playNext':'playPrev';
      if(typeof element[method]==='function')return element[method]();
      const control=action==='next'?'next-audio':'prev-audio';
      document.querySelector('.music-player-panel .'+control+', .react-jinke-music-player-mobile .'+control)?.click();
    }
  };
  boot();
})();
