/* Piterfy — „Teraz gra” z animowanym Canvasem. Przycisk przy przycisku tekstów otwiera pełnoekranową nakładkę:
 * generowana animacja w tle jak w teledysku (montaż ujęć z ID utworu i koloru okładki: canvas-core.js — cięcia, przejścia, kamera), okładka, tytuł, pasek postępu
 * i przyciski. Utwór czytamy z window.PiterfyPlayback (obsługuje też odtwarzanie na innym urządzeniu), a gdy go nie ma —
 * z adresu elementu audio. Animacja idzie tylko, gdy nakładka jest otwarta, karta widoczna i muzyka gra;
 * po wyłączeniu animacji w nakładce rysujemy jedną nieruchomą klatkę (systemowe „ogranicz ruch” ignorujemy).
 * Tło „Filmy” (na razie do włączenia ręcznie, pf-canvas-bg=film): zamiast animacji nieme, pionowe pętle dobrane do tekstu utworu
 * (canvas-clips-core.js, słownik canvas-clips.json, pliki w /piterfy-ui/klipy/). Gdy klipu, słownika albo tekstu nie ma, zostaje animacja lub spokojna pętla. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.piterfyCanvasLoaded) return;
  const core = window.PiterfyCanvasCore, films = window.PiterfyCanvasClips;
  if (!core) return;
  window.piterfyCanvasLoaded = true;

  const UI = '/piterfy-ui/';
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];
  const SCALE = 0.55;          // rysujemy w niższej rozdzielczości — gradienty i tak są miękkie
  const FADE_MS = 700;         // płynne przejście między scenami przy zmianie utworu
  const audio = () => document.querySelector('audio.music-player-audio, .react-jinke-music-player-main audio');
  const stored = (key, fallback) => { try { const v = localStorage.getItem(key); return v == null ? fallback : v; } catch (e) { return fallback; } };

  const ICON = {
    close: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    play: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5v14l11-7z" fill="currentColor"/></svg>',
    pause: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 5h4v14H7zM13 5h4v14h-4z" fill="currentColor"/></svg>',
    prev: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 5h2v14H6zM20 5v14L9 12z" fill="currentColor"/></svg>',
    next: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M16 5h2v14h-2zM4 5l11 7L4 19z" fill="currentColor"/></svg>',
    radio: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="2.2" fill="currentColor"/><path d="M7.8 7.8a6 6 0 0 0 0 8.4M16.2 7.8a6 6 0 0 1 0 8.4M4.9 4.9a10 10 0 0 0 0 14.2M19.1 4.9a10 10 0 0 1 0 14.2"/></svg>',
    motion: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M3 12c3-6 6-6 9 0s6 6 9 0"/></svg>',
    still: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M3 12h18"/></svg>',
    film: '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="6" y="3" width="12" height="18" rx="2.5"/><path d="M10.5 9v6l4.5-3z" fill="currentColor"/></svg>',
  };

  let dialog, canvas, ctx, button;
  const el = {};
  let key = '', song = null, scenes = { cur: null, prev: null, prevT: 0, since: 0 }, accentFor = {};
  let background = films ? films.background(stored('pf-canvas-bg', null), stored('pf-canvas', '1')) : stored('pf-canvas', '1') === '0' ? 'off' : 'anim';
  let t = 0, last = 0, raf = 0, isOpen = false, timer = 0;

  function current() {
    const bridged = window.PiterfyPlayback && window.PiterfyPlayback.current();
    if (bridged) return bridged;
    const element = audio();
    const src = element && element.getAttribute('src');
    if (!src) return null;
    const url = new URL(src, location.href);
    const id = url.searchParams.get('id') || url.searchParams.get('mediaId');
    return id ? { id, cover: id, title: '', artist: '', position: element.currentTime * 1000, playing: !element.paused, duration: element.duration || 0 } : null;
  }

  function coverUrl(id, size) {
    const q = new URLSearchParams({
      u: localStorage.getItem('username') || '', t: localStorage.getItem('subsonic-token') || '', s: localStorage.getItem('subsonic-salt') || '',
      v: '1.16.1', c: 'PiterfyCanvas', id, size,
    });
    return '/rest/getCoverArt?' + q;
  }

  const clock = (ms) => { const s = Math.max(0, Math.floor(ms / 1000)); return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0'); };

  // ── scena ──
  function setScene(id, accent) {
    scenes = { cur: core.montage(id, accent), prev: scenes.cur, prevT: t, since: performance.now() };
  }

  /** Kolor dominujący okładki (stats-core.js, gdy jest załadowany) — z miniatury 16×16 tej samej origin. */
  function accentOf(id, img) {
    if (accentFor[id]) return Promise.resolve(accentFor[id]);
    return new Promise((resolve) => {
      const probe = new Image();
      probe.onload = () => {
        try {
          const c = document.createElement('canvas'); c.width = c.height = 16;
          const x = c.getContext('2d'); x.drawImage(probe, 0, 0, 16, 16);
          const hex = window.PiterfyStatsCore && window.PiterfyStatsCore.dominantColor(x.getImageData(0, 0, 16, 16).data);
          resolve(accentFor[id] = hex || core.FALLBACK_ACCENT);
        } catch (e) { resolve(core.FALLBACK_ACCENT); }
      };
      probe.onerror = () => resolve(core.FALLBACK_ACCENT);
      probe.src = img;
    });
  }

  // ── rysowanie ──
  function rgba(hex, a) {
    return 'rgba(' + parseInt(hex.slice(1, 3), 16) + ',' + parseInt(hex.slice(3, 5), 16) + ',' + parseInt(hex.slice(5, 7), 16) + ',' + a + ')';
  }

  function paintOps(sc, time, w, h, m) {
    for (const op of core.layout(sc, time)) {
      if (op.k === 'blob' || op.k === 'dot') {
        const cx = op.x * w, cy = op.y * h, r = op.r * m;
        const g = ctx.createRadialGradient(cx, cy, 0, cx, cy, r);
        g.addColorStop(0, rgba(op.c, op.a));
        g.addColorStop(1, rgba(op.c, 0));
        ctx.fillStyle = g;
        ctx.fillRect(cx - r, cy - r, r * 2, r * 2);
      } else if (op.k === 'ring') {
        ctx.strokeStyle = rgba(op.c, op.a);
        ctx.lineWidth = Math.max(1, op.w * m);
        ctx.beginPath(); ctx.arc(op.x * w, op.y * h, op.r * m, 0, Math.PI * 2); ctx.stroke();
      } else if (op.k === 'wave') {
        ctx.strokeStyle = rgba(op.c, op.a);
        ctx.lineWidth = Math.max(1, op.w * m);
        ctx.lineJoin = ctx.lineCap = 'round';
        ctx.beginPath();
        for (let i = 0; i < op.pts.length; i += 2) {
          const px = op.pts[i] * w, py = op.pts[i + 1] * h;
          if (i === 0) ctx.moveTo(px, py); else ctx.lineTo(px, py);
        }
        ctx.stroke();
      }
    }
  }

  /** Jedna warstwa montażu: przycięcie kołem (iris), przesunięcie (slide), kamera (zoom, ruch, obrót), tło i prymitywy sceny. */
  function paintLayer(layer, time, alpha) {
    const w = canvas.width, h = canvas.height, m = Math.min(w, h);
    ctx.save();
    if (layer.clip) {
      ctx.beginPath(); ctx.arc(layer.clip.x * w, layer.clip.y * h, layer.clip.r * Math.max(w, h), 0, Math.PI * 2); ctx.clip();
    }
    ctx.translate(layer.dx * w, layer.dy * h);
    const c = layer.cam;
    ctx.translate(w / 2 + c.tx * w, h / 2 + c.ty * h); ctx.rotate(c.rot); ctx.scale(c.s, c.s); ctx.translate(-w / 2, -h / 2);
    ctx.globalAlpha = alpha * layer.alpha;
    ctx.fillStyle = layer.scene.palette.base;
    ctx.fillRect(-w, -h, w * 3, h * 3);
    paintOps(layer.scene, time, w, h, m);
    ctx.restore();
  }

  function paintMontage(mt, time, alpha) {
    const f = core.montageFrame(mt, time);
    for (const layer of f.layers) paintLayer(layer, time, alpha);
    if (f.flash > 0) {
      ctx.globalAlpha = alpha * f.flash; ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, canvas.width, canvas.height); ctx.globalAlpha = 1;
    }
  }

  function paint() {
    if (!scenes.cur) { ctx.fillStyle = '#000'; ctx.fillRect(0, 0, canvas.width, canvas.height); return; }
    const p = scenes.prev ? Math.min(1, (performance.now() - scenes.since) / FADE_MS) : 1;
    if (p < 1) paintMontage(scenes.prev, scenes.prevT, 1);
    paintMontage(scenes.cur, t, p);
    if (p >= 1) scenes.prev = null;
  }

  function resize() {
    if (!canvas) return;
    const w = Math.max(2, Math.round(innerWidth * SCALE)), h = Math.max(2, Math.round(innerHeight * SCALE)); // dialog zajmuje cały ekran
    if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; paint(); }
  }

  const playing = () => !!(song && song.playing);
  const wantsMotion = () => background !== 'off'; // celowo bez systemowego „ogranicz ruch” (np. wyłączone animacje w Windowsie): wyłączasz przyciskiem w rogu

  function frame(now) {
    raf = 0;
    if (!isOpen || document.hidden || film.visible) return;   // pod filmem nie ma czego rysować
    const dt = last ? Math.min(0.25, (now - last) / 1000) : 0;
    if (now - last >= 1000 / core.FPS - 3) {
      if (playing() && wantsMotion()) t += dt;
      last = now;
      paint();
    }
    // bez ruchu (pauza, „ogranicz ruch”, wyłączona animacja) nie ma po co rysować co klatkę
    if (playing() && wantsMotion() || scenes.prev) raf = requestAnimationFrame(frame);
  }
  function kick() { if (isOpen && !raf) { last = 0; raf = requestAnimationFrame(frame); } }

  // ── filmy ──
  // Dwa elementy wideo na zmianę: nowy klip ładuje się pod spodem i dopiero gotowy zastępuje poprzedni. Klip pobieramy w całości (ok. 1 MB) do pamięci,
  // więc pętla nie zależy od sieci ani od odczytu fragmentów, którego stare Safari wymaga przy wideo.
  const FILM_FADE_MS = 900, KEEP_CLIPS = 4, FETCH_MS = 20000, PRELOAD_MS = 15000;
  const film = { engine: null, data: null, loading: null, token: 0, song: '', lines: null, offset: 0, podcast: false, shots: [], at: -1, front: 0, clip: '', visible: false, urls: new Map(), abort: null };
  const picksKey = () => 'pf-canvas-picks:' + (localStorage.getItem('username') || '');
  const allPicks = () => { try { return JSON.parse(stored(picksKey(), '{}')) || {}; } catch (e) { return {}; } };
  const single = () => stored('pf-canvas-single', '0') === '1' || films.metered(navigator.connection);
  const filmOn = () => background === 'film' && !!film.engine && !film.podcast;
  const fileOf = (clip, ext) => UI + 'klipy/' + film.data.clips[clip].f + ext;

  function dictionary() {
    if (!film.loading) {
      film.loading = fetch(UI + 'canvas-clips.json' + (VERSION ? '?v=' + VERSION : '')).then((r) => { if (!r.ok) throw Error('HTTP ' + r.status); return r.json(); })
        .then((data) => { film.data = data; film.engine = films.create(data); })
        .catch(() => { film.loading = null; });   // następne otwarcie spróbuje ponownie, teraz zostaje animacja
    }
    return film.loading;
  }

  /** Adres klipu w pamięci; trzymamy kilka ostatnich, a zwalniamy tylko te, których nie pokazuje żaden element wideo. */
  function clipUrl(clip) {
    let entry = film.urls.get(clip);
    if (entry) { film.urls.delete(clip); film.urls.set(clip, entry); return entry.ready; }
    entry = { url: '' };
    entry.ready = fetch(fileOf(clip, '.mp4'), { signal: AbortSignal.timeout(FETCH_MS) }).then((r) => { if (!r.ok) throw Error('HTTP ' + r.status); return r.blob(); })
      .then((blob) => (entry.url = URL.createObjectURL(new Blob([blob], { type: 'video/mp4' }))));
    entry.ready.catch(() => film.urls.delete(clip));
    film.urls.set(clip, entry);
    for (const [name, old] of film.urls) {
      if (film.urls.size <= KEEP_CLIPS) break;
      if (!old.url || el.videos.some((v) => v.src === old.url)) continue;
      URL.revokeObjectURL(old.url); film.urls.delete(name);
    }
    return entry.ready;
  }

  function filmMotion() {
    el.videos.forEach((v, i) => {
      if (i === film.front && film.visible && isOpen && !document.hidden && playing()) v.play().catch(() => { /* np. oszczędzanie energii w iPhonie: zostaje kadr */ });
      else if (!v.paused) v.pause();
    });
  }

  // ── linijka tekstu na filmie ──
  const captionsOn = () => stored('pf-canvas-lyrics', '1') !== '0';
  function paintCaption() {
    clearTimeout(film.captionTimer);
    const now = song ? (song.position || 0) + film.offset + (window.PiterfyLyricsSource ? window.PiterfyLyricsSource.correction(film.song) : 0) : 0;
    const line = isOpen && song && film.visible && film.song === song.id && captionsOn() ? films.caption(film.lines, now) : { text: '', until: null };
    if (el.line.textContent !== line.text) {
      el.line.textContent = line.text;
      if (line.text) { el.line.classList.remove('in'); void el.line.offsetWidth; el.line.classList.add('in'); }   // każda linijka wyłania się od nowa
    }
    // odświeżanie jest co 400 ms; najbliższą zmianę trafiamy dokładnie
    if (line.until !== null && playing() && line.until - now < 400) film.captionTimer = setTimeout(() => { if (isOpen) { song = current(); paintCaption(); } }, Math.max(16, line.until - now));
  }

  function hideFilm() {
    film.token++; film.clip = ''; film.at = -1; film.visible = false;
    el.videos.forEach((v) => { v.classList.remove('on'); v.pause(); });
    if (films) paintCaption();
    kick();
  }

  async function showClip(clip) {
    if (clip === film.clip) return;
    film.clip = clip;
    const token = ++film.token, back = 1 - film.front, v = el.videos[back], old = el.videos[film.front];
    try {
      const url = await clipUrl(clip);
      if (token !== film.token || !isOpen) return;
      await new Promise((resolve, reject) => { v.onloadeddata = resolve; v.onerror = () => reject(Error('wideo')); v.src = url; v.load(); setTimeout(() => reject(Error('czas')), 8000); });
      if (token !== film.token || !isOpen) return;
      film.front = back; film.visible = true;
      v.classList.add('on'); old.classList.remove('on');
      filmMotion();
      if (playing()) { old.play().catch(() => {}); setTimeout(() => { if (el.videos[film.front] !== old) old.pause(); }, FILM_FADE_MS); }   // stary klip rusza się jeszcze, gdy znika
    } catch (e) {
      if (token === film.token) { film.clip = ''; film.retryAt = performance.now() + 20000; if (!film.visible) kick(); }   // poprzedni klip albo animacja zostaje; spróbujemy później
    }
  }

  function planFilm() {
    film.at = -1;
    film.shots = film.engine.plan(film.lines, (song && song.duration || 0) * 1000, { seed: film.song, single: single(), picks: allPicks()[film.song] });
  }

  /** Nowy utwór: poprzedni klip (albo animacja) gra, aż przyjdzie tekst i powstanie plan; bez tekstu zostaje spokojna pętla. */
  async function filmSong() {
    const id = song.id;
    film.abort?.abort(); film.abort = new AbortController();
    film.song = id; film.lines = null; film.offset = 0; film.podcast = false; film.shots = []; film.at = -1; film.retryAt = 0;
    const abort = film.abort, source = window.PiterfyLyricsSource, timer2 = setTimeout(() => abort.abort(), 18000);
    try {
      const found = source ? await source.load({ id }, { signal: abort.signal }) : null;
      if (film.song !== id || abort !== film.abort) return;
      film.podcast = !!(found && found.podcast);
      film.lines = found && found.result ? found.result.lines : [];
      film.offset = found && found.result && found.result.synced ? Number(found.result.offset) || 0 : 0;
    } catch (e) { if (film.song !== id || abort !== film.abort) return; film.lines = []; }   // bez tekstu: spokojna pętla
    finally { clearTimeout(timer2); }
    if (isOpen && film.engine) { planFilm(); filmTick(); }
  }

  function filmTick() {
    if (background === 'film' && !film.engine) return;
    if (background === 'film' && song && film.song !== song.id) filmSong();   // przed filmOn(): nowy utwór kasuje znacznik podcastu
    const on = filmOn();
    dialog.classList.toggle('pf-cv-film', on);
    if (!on || !song) { if (film.visible || film.clip) hideFilm(); return; }
    if (!film.shots.length) return;
    const source = window.PiterfyLyricsSource, now = (song.position || 0) + film.offset + (source ? source.correction(film.song) : 0), at = films.shotAt(film.shots, now);
    const shot = film.shots[at], next = film.shots[at + 1];
    if (at !== film.at) { film.at = at; paintSheet(); }
    if (shot.clip !== film.clip && performance.now() >= (film.retryAt || 0)) showClip(shot.clip);
    if (next && film.visible && film.clip === shot.clip && next.start - now < PRELOAD_MS) clipUrl(next.clip).catch(() => {});   // następny klip czeka gotowy
    filmMotion();
  }

  // ── wybór tła i ujęć ──
  function setBackground(value) {
    background = value;
    try { localStorage.setItem('pf-canvas-bg', value); localStorage.setItem('pf-canvas', value === 'off' ? '0' : '1'); } catch (e) { /* bez zapamiętywania */ }
    if (value === 'film') dictionary().then(() => { if (isOpen) { film.song = ''; filmTick(); paintSheet(); if (!film.engine) el.note.textContent = tr('Nie udało się wczytać filmów. Gra animacja.', 'Could not load the videos. Showing the animation.'); } });
    else filmTick();
    paintMotion(); paintSheet(); kick();
  }

  const english = tr('polski', 'English') === 'English';   // nazwy ujęć i motywów są w słowniku, w obu językach
  const clipName = (clip) => (english ? film.data.clips[clip].en : film.data.clips[clip].n);

  function pick(clip) {
    const shot = film.shots[film.at];
    if (!shot) return;
    try { localStorage.setItem(picksKey(), JSON.stringify(films.withPick(allPicks(), film.song, clip ? shot.id : '', clip))); } catch (e) { /* bez zapamiętywania */ }
    planFilm(); film.retryAt = 0; filmTick();
    el.note.textContent = clip ? tr('Zapamiętane: ', 'Saved: ') + clipName(clip) + '.' : tr('Wrócił dobór automatyczny.', 'Automatic choice is back.');
  }

  function paintSheet() {
    if (!el.sheet || el.sheet.hidden) return;
    const on = filmOn(), shot = on ? film.shots[film.at] : null;
    el.sheet.querySelectorAll('[data-bg]').forEach((b) => b.setAttribute('aria-pressed', String(b.dataset.bg === background)));
    el.sheet.querySelector('[data-single]').setAttribute('aria-pressed', String(stored('pf-canvas-single', '0') === '1'));
    el.sheet.querySelector('.pf-cv-films').hidden = !on;
    el.why.textContent = !shot ? '' : (shot.word ? tr('„', '“') + shot.word + '”: ' : shot.theme === films.CALM ? tr('Spokojne ujęcie: ', 'Calm clip: ') : tr('Główny motyw tekstu: ', 'Main theme of the lyrics: ')) + clipName(shot.clip);
    el.sheet.querySelector('[data-lyrics]').setAttribute('aria-pressed', String(captionsOn()));
    if (on && !el.grid.childElementCount) paintGrid();
    for (const b of el.grid.children) b.setAttribute('aria-pressed', String(!!shot && b.dataset.clip === shot.clip));
  }

  function paintGrid() {
    if (!el.theme.options.length) {
      el.theme.add(new Option(tr('Wszystkie (', 'All (') + Object.keys(film.data.clips).length + ')', ''));
      for (const k of Object.keys(film.data.themes)) el.theme.add(new Option((english ? film.data.themes[k].en : film.data.themes[k].name) + ' (' + film.data.themes[k].clips.length + ')', k));
    }
    el.grid.textContent = '';
    for (const clip of el.theme.value ? film.engine.clipsOf(el.theme.value) : Object.keys(film.data.clips)) {
      const b = document.createElement('button'), img = document.createElement('img'), name = document.createElement('span');
      b.type = 'button'; b.dataset.clip = clip; name.textContent = clipName(clip);
      img.alt = ''; img.loading = 'lazy'; img.decoding = 'async'; img.src = fileOf(clip, '.jpg');
      b.append(img, name); el.grid.appendChild(b);
    }
  }

  function toggleSheet(show) {
    el.sheet.hidden = !show; el.motion.setAttribute('aria-expanded', String(show)); el.note.textContent = '';
    if (show) { paintSheet(); el.sheet.querySelector('[data-bg][aria-pressed="true"]').focus(); } else el.motion.focus();
  }

  // ── dane i widok ──
  function refresh() {
    song = current();
    if (!isOpen) return;
    if (!song) { el.title.textContent = tr('Nic nie gra', 'Nothing is playing'); el.artist.textContent = ''; el.art.removeAttribute('src'); hideFilm(); return; }
    if (song.id !== key) {
      key = song.id;
      el.title.textContent = song.title || '';
      el.artist.textContent = song.artist || '';
      const img = coverUrl(song.cover || song.id, 600);
      el.art.src = img; el.art.alt = song.title ? tr('Okładka: ', 'Cover: ') + song.title : '';
      const id = song.id;
      t = (song.position || 0) / 1000;
      accentOf(id, coverUrl(song.cover || song.id, 64)).then((hex) => { if (key === id) { setScene(id, hex); kick(); } });
    }
    const dur = (song.duration || 0) * 1000, pos = song.position || 0;
    if (Math.abs(t - pos / 1000) > 1.5) { t = pos / 1000; kick(); } // przewinięcie: montaż wraca do właściwego miejsca w utworze
    el.bar.style.setProperty('--pf-cv-progress', dur ? Math.min(1, pos / dur) : 0);
    el.bar.setAttribute('aria-valuenow', String(Math.round(dur ? Math.min(100, pos / dur * 100) : 0)));
    el.pos.textContent = clock(pos); el.dur.textContent = dur ? clock(dur) : '';
    el.play.innerHTML = song.playing ? ICON.pause : ICON.play;
    el.play.setAttribute('aria-label', song.playing ? tr('Wstrzymaj', 'Pause') : tr('Odtwórz', 'Play'));
    if (films) { filmTick(); paintCaption(); }
    kick();
  }

  function build() {
    dialog = document.createElement('dialog');
    dialog.id = 'pf-canvas-dialog';
    dialog.setAttribute('aria-label', tr('Teraz gra', 'Now playing'));
    dialog.innerHTML =
      '<canvas class="pf-cv-bg" aria-hidden="true"></canvas>' +
      '<video class="pf-cv-video" muted playsinline loop preload="auto" disablepictureinpicture disableremoteplayback aria-hidden="true" tabindex="-1"></video>'.repeat(2) + '<div class="pf-cv-scrim" aria-hidden="true"></div>' +
      '<div class="pf-cv-top"><button type="button" class="pf-cv-btn" data-cv="radio" aria-pressed="false" aria-label="' + tr('Radio z tego utworu', 'Radio from this song') + '" title="' + tr('Radio z tego utworu: podobne utwory bez końca', 'Radio from this song: similar songs without end') + '">' + ICON.radio + '</button>' +
      '<button type="button" class="pf-cv-btn" data-cv="motion"></button>' +
      '<button type="button" class="pf-cv-btn" data-cv="close" aria-label="' + tr('Zamknij', 'Close') + '" title="' + tr('Zamknij (Esc)', 'Close (Esc)') + '">' + ICON.close + '</button></div>' +
      '<div class="pf-cv-main"><img class="pf-cv-art" alt="" decoding="async">' +
      '<div class="pf-cv-meta"><h2 class="pf-cv-title"></h2><p class="pf-cv-artist"></p></div>' +
      '<div class="pf-cv-bar" role="slider" tabindex="0" aria-label="' + tr('Postęp utworu', 'Song progress') + '" aria-valuemin="0" aria-valuemax="100" aria-valuenow="0"><i></i></div>' +
      '<div class="pf-cv-times"><span class="pf-cv-pos">0:00</span><span class="pf-cv-dur"></span></div>' +
      '<div class="pf-cv-controls"><button type="button" class="pf-cv-btn" data-cv="previous" aria-label="' + tr('Poprzedni', 'Previous') + '">' + ICON.prev + '</button>' +
      '<button type="button" class="pf-cv-btn pf-cv-play" data-cv="toggle"></button>' +
      '<button type="button" class="pf-cv-btn" data-cv="next" aria-label="' + tr('Następny', 'Next') + '">' + ICON.next + '</button></div><p class="pf-cv-line" aria-hidden="true"></p></div>' +
      '<section class="pf-cv-sheet" aria-label="' + tr('Tło odtwarzacza', 'Player background') + '" hidden><div class="pf-cv-head"><h3>' + tr('Tło odtwarzacza', 'Player background') + '</h3><button type="button" class="pf-cv-btn" data-cv="sheet" aria-label="' + tr('Zamknij ustawienia tła', 'Close background settings') + '">' + ICON.close + '</button></div>' +
      '<div class="pf-cv-seg" role="group" aria-label="' + tr('Rodzaj tła', 'Background type') + '"><button type="button" data-bg="film">' + tr('Filmy', 'Videos') + '</button><button type="button" data-bg="anim">' + tr('Animacja', 'Animation') + '</button><button type="button" data-bg="off">' + tr('Bez ruchu', 'Still') + '</button></div>' +
      '<p class="pf-cv-note" role="status"></p>' +
      '<div class="pf-cv-films" hidden><p class="pf-cv-why"></p><div class="pf-cv-row"><button type="button" class="pf-cv-chip" data-cv="swap">' + tr('Zmień ujęcie', 'Change clip') + '</button>' +
      '<button type="button" class="pf-cv-chip" data-single aria-pressed="false">' + tr('Jedna pętla na utwór', 'One loop per song') + '</button><button type="button" class="pf-cv-chip" data-lyrics aria-pressed="true">' + tr('Tekst na filmie', 'Lyrics on the video') + '</button><button type="button" class="pf-cv-chip" data-cv="auto">' + tr('Dobierz od nowa', 'Pick again') + '</button></div>' +
      '<select class="pf-cv-theme" aria-label="' + tr('Motyw', 'Theme') + '"></select><div class="pf-cv-grid" role="group" aria-label="' + tr('Ujęcia', 'Clips') + '"></div></div></section>';
    document.body.appendChild(dialog);
    canvas = dialog.querySelector('.pf-cv-bg');
    ctx = canvas.getContext('2d');
    Object.assign(el, {
      art: dialog.querySelector('.pf-cv-art'), title: dialog.querySelector('.pf-cv-title'), artist: dialog.querySelector('.pf-cv-artist'),
      bar: dialog.querySelector('.pf-cv-bar'), pos: dialog.querySelector('.pf-cv-pos'), dur: dialog.querySelector('.pf-cv-dur'),
      play: dialog.querySelector('[data-cv="toggle"]'), motion: dialog.querySelector('[data-cv="motion"]'),
      videos: [...dialog.querySelectorAll('.pf-cv-video')], sheet: dialog.querySelector('.pf-cv-sheet'), note: dialog.querySelector('.pf-cv-note'), why: dialog.querySelector('.pf-cv-why'), line: dialog.querySelector('.pf-cv-line'),
      theme: dialog.querySelector('.pf-cv-theme'), grid: dialog.querySelector('.pf-cv-grid'),
    });
    el.videos.forEach((v) => { v.muted = true; v.defaultMuted = true; });
    el.sheet.querySelector('[data-bg="film"]').hidden = !films;
    paintMotion();
    const paintRadio = () => {
      const button = dialog.querySelector('[data-cv="radio"]'), radio = window.PiterfyRadio;
      button.hidden = !radio; button.setAttribute('aria-pressed', radio && radio.active() ? 'true' : 'false');
      button.style.color = radio && radio.active() ? '#1db954' : '';
    };
    paintRadio(); window.addEventListener('pf-radio', paintRadio);
    dialog.addEventListener('click', (e) => {
      const b = e.target.closest('[data-cv]');
      if (!b) return;
      const act = b.dataset.cv, pb = window.PiterfyPlayback;
      if (act === 'close') { dialog.close(); stop(); }
      else if (act === 'radio') { const radio = window.PiterfyRadio; if (radio) { if (radio.active()) radio.stop(); else radio.fromCurrent(); } }
      else if (act === 'motion') toggleSheet(el.sheet.hidden);
      else if (act === 'sheet') toggleSheet(false);
      else if (act === 'swap') { const shot = film.shots[film.at]; if (shot) pick(film.engine.nextClip(shot)); }
      else if (act === 'auto') pick(null);
      else if (pb && (act === 'previous' || act === 'next')) { pb.control(act); setTimeout(refresh, 250); }
      else if (pb && act === 'toggle') { pb.control(song && song.playing ? 'pause' : 'play'); setTimeout(refresh, 150); }
    });
    el.sheet.addEventListener('click', (e) => {
      const b = e.target.closest('button');
      if (!b) return;
      if (b.dataset.bg) setBackground(b.dataset.bg);
      else if (b.dataset.clip) pick(b.dataset.clip);
      else if ('lyrics' in b.dataset) {
        try { localStorage.setItem('pf-canvas-lyrics', captionsOn() ? '0' : '1'); } catch (e2) { /* bez zapamiętywania */ }
        paintCaption(); paintSheet();
      }
      else if ('single' in b.dataset) {
        try { localStorage.setItem('pf-canvas-single', stored('pf-canvas-single', '0') === '1' ? '0' : '1'); } catch (e2) { /* bez zapamiętywania */ }
        planFilm(); filmTick(); paintSheet();
      }
    });
    el.theme.addEventListener('change', () => { paintGrid(); paintSheet(); });
    dialog.addEventListener('cancel', (e) => { if (!el.sheet.hidden) { e.preventDefault(); toggleSheet(false); } });   // Esc zamyka najpierw ustawienia
    el.bar.addEventListener('click', (e) => {
      const dur = (song && song.duration || 0) * 1000;
      if (!dur || !window.PiterfyPlayback) return;
      const r = el.bar.getBoundingClientRect();
      window.PiterfyPlayback.seek(Math.round(dur * Math.min(1, Math.max(0, (e.clientX - r.left) / r.width))));
      setTimeout(refresh, 150);
    });
    el.bar.addEventListener('keydown', (e) => {
      if (!window.PiterfyPlayback || !song || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight')) return;
      e.preventDefault();
      window.PiterfyPlayback.seek(Math.max(0, (song.position || 0) + (e.key === 'ArrowRight' ? 5000 : -5000)));
      setTimeout(refresh, 150);
    });
    dialog.addEventListener('close', () => { if (!dialog.open) stop(); });   // zdarzenie bywa opóźnione i mogłoby trafić w ponownie otwarte okno
    addEventListener('resize', resize);
  }

  function paintMotion() {
    el.motion.innerHTML = background === 'film' ? ICON.film : background === 'anim' ? ICON.motion : ICON.still;
    el.motion.setAttribute('aria-expanded', String(!el.sheet.hidden));
    el.motion.setAttribute('aria-label', tr('Tło odtwarzacza', 'Player background'));
    el.motion.title = tr('Tło odtwarzacza: ', 'Player background: ') + (background === 'film' ? tr('filmy', 'videos') : background === 'anim' ? tr('animacja', 'animation') : tr('bez ruchu', 'still'));
  }

  function stop() {
    if (!isOpen) return;
    isOpen = false; clearInterval(timer); cancelAnimationFrame(raf); raf = 0;
    film.abort?.abort(); film.abort = null; film.song = ''; film.shots = []; el.sheet.hidden = true;
    hideFilm();
  }

  function open() {
    if (!dialog) build();
    if (dialog.open) return;
    isOpen = true; key = '';
    dialog.showModal();
    resize();
    if (background === 'film' && !film.engine) dictionary().then(() => { if (isOpen) refresh(); });
    refresh();
    timer = setInterval(refresh, 400);
  }

  function mountButton() {
    const css = document.createElement('link');
    css.rel = 'stylesheet'; css.href = UI + 'canvas.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(css);
    button = document.createElement('button');
    button.type = 'button'; button.id = 'pf-canvas-button'; button.title = tr('Teraz gra na pełnym ekranie', 'Now playing, full screen'); button.hidden = true;
    button.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 4H4v5M15 4h5v5M9 20H4v-5M15 20h5v-5"/></svg><span>' + tr('Teraz gra', 'Now playing') + '</span>';
    button.addEventListener('click', open);
    (document.getElementById('pf-dock-tools') || document.body).appendChild(button);
    setInterval(() => { button.hidden = !current(); }, 1500);
    document.addEventListener('visibilitychange', () => { if (isOpen && el.videos) filmMotion(); if (!document.hidden) kick(); });
  }

  if (document.body) mountButton(); else document.addEventListener('DOMContentLoaded', mountButton);
})();
