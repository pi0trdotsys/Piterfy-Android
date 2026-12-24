(function (root) {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  function artwork(images) {
    for (const image of Array.isArray(images) ? images : []) {
      try {
        const url = new URL(image.url);
        if (url.protocol === 'https:' || url.protocol === 'http:') return url.href;
      } catch (_) { /* Ignore missing or local-only cover art. */ }
    }
    return '';
  }

  function snapshot(previous, { media, state, time, duration, seekable }) {
    if (state === 'IDLE') return null;
    const metadata = media?.metadata;
    const track = metadata ? {
      identity: media.entity || media.contentId || '',
      mediaId: typeof media.customData?.mediaId === 'string' ? media.customData.mediaId : '',
      title: metadata.title || tr('Utwór bez tytułu', 'Untitled song'),
      artist: metadata.artist || metadata.albumArtist || metadata.subtitle || '',
      album: metadata.albumName || '',
      cover: artwork(metadata.images),
    } : previous;
    if (!track) return null;
    const live = media?.streamType === 'LIVE' || (!media && previous?.live);
    // Keep the last timeline when CAF briefly drops media during a transition.
    const waiting = state === 'BUFFERING' || state === 'LOADING';
    const remembered = waiting && !media ? previous : null;
    const length = live ? 0 : Number.isFinite(duration) && duration > 0 ? duration : remembered?.duration || 0;
    const position = Number.isFinite(time) && time >= 0 && !(remembered && time === 0)
      ? time : remembered?.position || 0;
    return { ...track, live: !!live, state, duration: length,
      position: length ? Math.min(position, length) : position,
      seekable: !!((seekable || remembered?.seekable) && length) };
  }

  const formatTime = seconds => {
    const total = Math.floor(seconds);
    const minutes = Math.floor(total / 60);
    const rest = String(total % 60).padStart(2, '0');
    return minutes < 60 ? minutes + ':' + rest :
      Math.floor(minutes / 60) + ':' + String(minutes % 60).padStart(2, '0') + ':' + rest;
  };
  if (typeof module === 'object' && module.exports) {
    module.exports = { snapshot, formatTime };
    return;
  }

  const doc = root.document, $ = id => doc.getElementById(id);
  const cover = $('cover'), backdrop = $('backdrop');
  const controls = $('controls');
  const seekRow = $('seek-row');
  const displayModes = { 'max-oled': $('oled-toggle'), ambiente: $('ambiente-toggle') };
  let displayMode = 'standard';
  function setDisplayMode(mode) {
    displayMode = Object.prototype.hasOwnProperty.call(displayModes, mode) ? mode : 'standard';
    for (const [name, button] of Object.entries(displayModes)) {
      const enabled = name === displayMode;
      doc.body.classList.toggle(name, enabled);
      button.setAttribute('aria-pressed', String(enabled));
    }
  }
  try {
    setDisplayMode(root.localStorage.getItem('piterfy.cast.displayMode') ||
      (root.localStorage.getItem('piterfy.cast.maxOled') === 'true' ? 'max-oled' : 'standard'));
  } catch (_) {}
  for (const [mode, button] of Object.entries(displayModes)) {
    button.onclick = () => {
      setDisplayMode(displayMode === mode ? 'standard' : mode);
      try { root.localStorage.setItem('piterfy.cast.displayMode', displayMode); } catch (_) {}
    };
  }
  let current = null, coverURL = '', player, playbackError = false, library;
  const canMove = (index, length, step) =>
    Number.isInteger(index) && index >= 0 && index < length && index + step >= 0 && index + step < length;
  const text = (id, value) => { if ($(id).textContent !== value) $(id).textContent = value; };

  backdrop.onload = () => { backdrop.hidden = !coverURL || backdrop.src !== coverURL; };
  backdrop.onerror = () => { backdrop.hidden = true; };
  cover.onload = () => {
    if (!coverURL || cover.src !== coverURL) return;
    cover.hidden = false;
    backdrop.src = coverURL;
  };
  cover.onerror = () => { cover.hidden = true; backdrop.hidden = true; };

  const consumedKeys = new Set();
  const main = doc.querySelector('main');
  const lyricsContent = $('library-content');
  const lyricsBack = $('library-back');
  const firstTab = doc.querySelector('.library-nav button');
  root.addEventListener('keydown', event => {
    const active = doc.activeElement;
    const confirm = ['Enter', ' ', 'Spacebar', 'Select', 'Accept'].includes(event.key) ||
      (event.key === 'Unidentified' && event.keyCode === 23);
    if (confirm && (active?.matches('button') || active === lyricsContent || consumedKeys.has(event.key))) {
      const firstPress = !event.repeat && !consumedKeys.has(event.key);
      consumedKeys.add(event.key);
      event.preventDefault();
      event.stopImmediatePropagation();
      if (firstPress && active?.matches('button:not(:disabled):not([aria-disabled="true"])')) active.click();
      return;
    }
    if (main.classList.contains('library-open')) return;
    const lyricsOpen = main.classList.contains('lyrics-open');
    const inSeek = seekRow.contains(active);
    let next;
    if (lyricsOpen && (active === lyricsContent || active === lyricsBack) && event.key === 'ArrowLeft') {
      next = controls.hidden ? firstTab : $('play');
    } else if (controls.hidden || (active !== doc.body && !controls.contains(active))) {
      return;
    } else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
      const row = inSeek ? seekRow : $('play').parentElement;
      const buttons = [...row.querySelectorAll('button')];
      const selected = buttons.indexOf(active);
      const step = event.key === 'ArrowLeft' ? -1 : 1;
      if (lyricsOpen && selected === buttons.length - 1 && step === 1) next = lyricsContent;
      else next = selected < 0 ? $('play') : buttons[Math.max(0, Math.min(buttons.length - 1, selected + step))];
    } else if (event.key === 'ArrowDown' && !inSeek && !seekRow.hidden) {
      next = active === $('previous-track') ? $('rewind') : $('forward');
    } else if (event.key === 'ArrowUp' && inSeek) {
      next = active === $('rewind') ? $('previous-track') : $('next-track');
    } else if (event.key === 'ArrowDown') {
      next = firstTab;
    } else {
      return;
    }
    // Claim directional keys before the Cast SDK can treat them as transport shortcuts.
    consumedKeys.add(event.key);
    event.preventDefault();
    event.stopImmediatePropagation();
    next.focus({ preventScroll: true });
  }, true);
  root.addEventListener('keyup', event => {
    if (!consumedKeys.delete(event.key)) return;
    event.preventDefault();
    event.stopImmediatePropagation();
  }, true);
  root.addEventListener('blur', () => consumedKeys.clear());

  function draw(track, message) {
    current = track;
    doc.body.dataset.state = track?.state?.toLowerCase() || 'idle';
    text('state', message || (track?.live && track.state === 'PLAYING' ? tr('Na żywo', 'Live') : '') || ({ PLAYING: tr('Teraz odtwarzane', 'Now playing'), PAUSED: tr('Wstrzymano', 'Paused'),
      BUFFERING: tr('Buforowanie', 'Buffering'), LOADING: tr('Ładowanie utworu', 'Loading the song') })[track?.state] || tr('Gotowe do przesyłania', 'Ready to cast'));
    text('title', track?.title || tr('Piterfy na TV', 'Piterfy on TV'));
    text('artist', track ? track.artist : tr('Wybierz utwór w aplikacji Piterfy.', 'Choose a song in the Piterfy app.'));
    text('album', track?.album || '');
    if ((track?.cover || '') !== coverURL) {
      coverURL = track?.cover || '';
      cover.hidden = true;
      backdrop.hidden = true;
      backdrop.removeAttribute('src');
      if (coverURL) cover.src = coverURL;
      else cover.removeAttribute('src');
    }
    $('timeline').hidden = !track?.duration;
    if (track?.duration) {
      $('progress').max = track.duration;
      $('progress').value = track.position;
      text('elapsed', formatTime(track.position));
      text('duration', formatTime(track.duration));
    }
    const playable = track?.state === 'PLAYING' || track?.state === 'PAUSED';
    controls.hidden = !track;
    const focusedSeek = [$('rewind'), $('forward')].includes(doc.activeElement);
    seekRow.hidden = !track?.seekable;
    if (track && focusedSeek && !track.seekable) $('play').focus();
    for (const button of controls.querySelectorAll('button')) button.setAttribute('aria-disabled', String(!playable));
    for (const [id, step] of [['previous-track', -1], ['next-track', 1]]) {
      $(id).setAttribute('aria-disabled', String(!playable || !canMove(track?.queueIndex, track?.queueLength, step)));
    }
    text('play', track?.state === 'PAUSED' ? tr('▶  Odtwórz', '▶  Play') : playable ? tr('Ⅱ  Pauza', 'Ⅱ  Pause') : tr('Oczekiwanie', 'Waiting'));
    library?.update(track);
  }

  if (new URLSearchParams(root.location.search).get('preview') === '1') {
    library = root.PiterfyCastLibrary?.init(null);
    const sample = { metadata: { title: tr('Nocna panorama', 'Night Skyline'), artist: 'Piterfy Sessions',
      albumName: tr('W drodze', 'On the Road'), images: [{ url: new URL('cast-preview-art.svg', root.location.href).href }] } };
    const titles = [tr('Nocna panorama', 'Night Skyline'), tr('Światła miasta', 'City Lights'), tr('Przed świtem', 'Before Dawn')];
    let state = 'PLAYING', time = 92, index = 0;
    const update = () => {
      sample.metadata.title = titles[index];
      draw({ ...snapshot(current, { media: sample, state, time, duration: 246, seekable: true }),
        queueIndex: index, queueLength: titles.length });
    };
    const move = step => {
      if (!canMove(index, titles.length, step)) return;
      index += step;
      time = 0;
      update();
    };
    $('previous-track').onclick = () => move(-1);
    $('next-track').onclick = () => move(1);
    $('hint').textContent = tr('Podgląd · przykładowy utwór, bez przesyłania dźwięku', 'Preview · sample song, no sound is cast');
    $('play').onclick = () => { state = state === 'PLAYING' ? 'PAUSED' : 'PLAYING'; update(); };
    $('rewind').onclick = () => { time = Math.max(0, time - 15); update(); };
    $('forward').onclick = () => { time = Math.min(246, time + 15); update(); };
    update();
    return;
  }

  function refresh() {
    const state = player.getPlayerState();
    const track = snapshot(current, { media: player.getMediaInformation(), state,
      time: player.getCurrentTimeSec(), duration: player.getDurationSec(),
      seekable: player.getCurrentSupportedMediaCommands() & root.cast.framework.messages.Command.SEEK });
    if (track) {
      const queue = player.getQueueManager();
      track.queueIndex = queue?.getCurrentItemIndex();
      track.queueLength = queue?.getItems().length;
    }
    draw(track, playbackError ? tr('Nie udało się odtworzyć. Wybierz utwór ponownie na telefonie.', 'Could not play this. Choose the song again on your phone.') : '');
  }

  const sdk = doc.createElement('script');
  sdk.src = 'https://www.gstatic.com/cast/sdk/libs/caf_receiver/v3/cast_receiver_framework.js';
  sdk.onerror = () => text('state', tr('Nie udało się uruchomić Google Cast.', 'Could not start Google Cast.'));
  sdk.onload = () => {
    const framework = root.cast.framework, context = framework.CastReceiverContext.getInstance();
    library = root.PiterfyCastLibrary?.init(context);
    player = context.getPlayerManager();
    player.setMediaElement($('cast-audio'));
    const events = framework.events.EventType;
    player.addEventListener(events.ERROR, () => { playbackError = true; refresh(); });
    if (events.PLAYER_LOAD_COMPLETE) player.addEventListener(events.PLAYER_LOAD_COMPLETE, () => { playbackError = false; refresh(); });
    player.addEventListener(events.PLAYING, () => { playbackError = false; refresh(); });
    $('play').onclick = () => { if (current?.state === 'PAUSED') player.play(); else if (current?.state === 'PLAYING') player.pause(); };
    for (const [id, step] of [['previous-track', -1], ['next-track', 1]]) {
      $(id).onclick = () => {
        if ($(id).getAttribute('aria-disabled') === 'true') return;
        const queue = player.getQueueManager();
        if (!canMove(queue?.getCurrentItemIndex(), queue?.getItems().length, step)) return;
        const request = new framework.messages.QueueUpdateRequestData();
        request.jump = step;
        player.sendLocalMediaRequest(request);
      };
    }
    for (const [id, offset] of [['rewind', -15], ['forward', 15]]) {
      $(id).onclick = () => { if (current?.seekable && ['PLAYING', 'PAUSED'].includes(current.state)) player.seek(Math.max(0, Math.min(current.duration, player.getCurrentTimeSec() + offset))); };
    }
    context.start({ uiConfig: { touchScreenOptimizedApp: true } });
    refresh();
    root.setInterval(refresh, 500);
  };
  doc.head.appendChild(sdk);
})(typeof window === 'undefined' ? globalThis : window);
