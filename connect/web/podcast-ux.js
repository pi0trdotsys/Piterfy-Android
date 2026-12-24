/* Piterfy — odtwarzacz podcastów (strona): Spis treści (rozdziały), pomijanie reklam i powrót po przewinięciu.
 * Logika: podcast-ux-core.js (testy: podcast-ux-core.test.cjs, podcast-ux-toc.test.cjs, podcast-ux-return.test.cjs). Dane liczy serwer:
 *   GET /piterfy-api/podcast/{id}/chapters → {chapters:[{start, title, end|null, source?: id3|rss|notes|transcript}]}
 *   GET /piterfy-api/podcast/{id}/skips    → {status: ready|pending|none, segments:[{start, end, kind, confidence, source}]}
 *
 *  • Pasek odtwarzacza (ten, który buduje podcast.js) dostaje: „☰ <bieżący rozdział>” (gdy odcinek ma ≥ 1 rozdział; bez rozdziałów „Opcje”),
 *    przełącznik „Pomijaj reklamy” i — po przypadkowym przewinięciu — chip „Wróć do 12:03”.
 *  • Okno „Spis treści”: lista rozdziałów (bieżący podświetlony; rozdziały wyliczone automatycznie z opisu albo transkrypcji mają subtelną
 *    etykietę „automatyczny”). Stuknięcie rozdziału przewija do jego początku i gra (też z pauzy); „Tekst” (tylko gdy odcinek ma transkrypcję)
 *    otwiera transkrypcję przewiniętą do początku rozdziału, bez ruszania odtwarzania. Wszystko działa z klawiatury (Tab, strzałki).
 *    Odcinek bez rozdziałów nie ma bloku „Spis treści” w ogóle. W oknie są też przełączniki: reklamy (ogólny i „Nie pomijaj reklam w tym
 *    podcaście” — klucz `pf-podcast-adskip-off:<audycja>`), intro/outro (domyślnie wyłączone) i „Podpowiedź powrotu po przewinięciu”.
 *  • Na pasku postępu (gdy odtwarzacz ma zwykły układ) kreski rozdziałów i bursztynowe odcinki reklam.
 *  • Pomijanie reklam: gdy odtwarzanie naturalnie wchodzi w segment sponsor/promo o pewności ≥ 0,8, skaczemy na jego koniec i pokazujemy
 *    „Pominięto reklamę [Cofnij]”. Ręczne przewinięcie w środek segmentu niczego nie pomija; każdy segment jest pomijany najwyżej raz.
 *  • Powrót: przewinięcie o ≥ 30 s (pasek, rozdział, transkrypt) w odcinku > 10 min pokazuje „Przewinięto do 45:10 [Wróć do 12:03]” na 10 s
 *    i chip „Wróć do 12:03”, dopóki nowe miejsce nie zagra 60 s albo nie zmieni się odcinek; „Wróć” można ponowić w drugą stronę („Do 45:10”).
 *    Pozycja jest zapamiętana w localStorage (kilka ostatnich odcinków), więc chip wraca po wznowieniu odcinka w tym miejscu.
 * Wszystko jest ciche przy błędach (starszy serwer = 404 = brak funkcji), działa też w trybie Lite (zwykłe duże przyciski, bez animacji)
 * i w tle (pomijanie nie zależy od widoczności karty). */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyPodcastUx) return;
  const core = window.PiterfyPodcastUxCore;
  if (!core) return;
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];

  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (_) { return ''; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (_) { /* bez zapisu działa do odświeżenia */ } };
  const token = () => read('token');
  const audio = () => document.querySelector('audio.music-player-audio, .react-jinke-music-player-main audio');
  const store = () => { try { return window.PiterfyLibrary && window.PiterfyLibrary.store && window.PiterfyLibrary.store(); } catch (_) { return null; } };
  const currentSong = () => { try { const s = store(), p = s && s.getState().player; return (p && p.current && p.current.song) || null; } catch (_) { return null; } };
  const isPodcast = (song) => !!(song && window.PiterfyMediaKinds && window.PiterfyMediaKinds.isPodcast(song));
  const showOf = (song) => { try { return window.PiterfyPodcastCore && window.PiterfyPodcastCore.showKey ? window.PiterfyPodcastCore.showKey(song) : ''; } catch (_) { return ''; } };
  const introEnabled = () => core.introOn(read(core.INTRO_KEY));
  const returnEnabled = () => core.returnOn(read(core.RETURN_PREF_KEY));
  const showAdsOffNow = (ep) => !!ep.show && core.showAdsOff(read(core.showAdsKey(ep.show)));
  const adsEnabled = () => core.adsOn(read(core.ADS_KEY));
  const adsEffective = (ep) => adsEnabled() && !showAdsOffNow(ep);

  function idOf(el) {
    const src = el && el.getAttribute && el.getAttribute('src');
    if (!src) return '';
    try { const url = new URL(src, location.href); return url.searchParams.get('id') || url.searchParams.get('mediaId') || ''; } catch (_) { return ''; }
  }
  const finitePositive = (d) => (d > 0 && isFinite(d) ? d : NaN);
  /** Bieżący odcinek: id, pozycja i długość w sekundach, prędkość, czy gra (też przy zdalnym odtwarzaniu w Connect). */
  function now() {
    const bridged = window.PiterfyPlayback && window.PiterfyPlayback.current && window.PiterfyPlayback.current();
    const el = audio();
    const duration = finitePositive(el && el.duration), rate = el && el.playbackRate > 0 ? el.playbackRate : 1;
    if (bridged && bridged.id) return { id: String(bridged.id), position: (Number(bridged.position) || 0) / 1000, playing: bridged.playing !== false, duration, rate: bridged.remote ? 1 : rate };
    const id = idOf(el);
    return id ? { id, position: el.currentTime || 0, playing: !el.paused && !el.ended, duration, rate } : null;
  }
  function seekTo(seconds) {
    if (window.PiterfyPlayback && window.PiterfyPlayback.seek && window.PiterfyPlayback.current && window.PiterfyPlayback.current()) window.PiterfyPlayback.seek(seconds * 1000);
    else if (audio()) audio().currentTime = seconds;
  }
  /** Przewija i gra — także z pauzy (stuknięcie rozdziału w spisie treści). */
  function seekAndPlay(seconds) {
    seekTo(seconds);
    const current = now();
    if (current && current.playing) return;
    const done = (result) => { if (result && typeof result.catch === 'function') result.catch(() => {}); };
    try {
      const p = window.PiterfyPlayback;
      if (p && p.control && p.current && p.current()) done(p.control('play'));
      else if (audio() && audio().play) done(audio().play());
    } catch (_) { /* odtwarzacz sam zdecyduje */ }
  }
  function notify(options) {
    const s = window.PiterfyStatus;   // jedno wspólne miejsce komunikatów: status.js → PiterfyStatus.toast
    return s && typeof s.toast === 'function' ? s.toast(options) : null;
  }
  function getJson(url) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 12000);
    return fetch(url, { cache: 'no-store', signal: controller.signal, headers: { 'X-ND-Authorization': 'Bearer ' + token() } })
      .then((response) => {
        if (!response.ok) { const err = new Error('http'); err.status = response.status; throw err; }
        return response.json();
      })
      .finally(() => clearTimeout(timer));
  }

  function ensureStyles() {
    if (document.getElementById('pf-podcast-ux-css')) return;
    const link = document.createElement('link');
    link.id = 'pf-podcast-ux-css'; link.rel = 'stylesheet'; link.href = '/piterfy-ui/podcast-ux.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(link);
  }

  // ── dane odcinka (pamięć karty): rozdziały, segmenty do pominięcia, powrót po przewinięciu ───────────────────────
  const episodes = new Map();
  let lastEpisodeId = '';
  function episode(id) {
    let ep = episodes.get(id);
    if (!ep) {
      ep = { id, show: '', ch: { state: 'idle', body: null, retryAt: 0 }, sk: { state: 'idle', body: null, retryAt: 0, attempt: 0 },
        engine: core.freshState(), hold: null, normDur: -1, chapters: [], skips: { status: 'none', segments: [] }, watch: core.freshWatch(), restored: false };
      episodes.set(id, ep);
      while (episodes.size > 8) episodes.delete(episodes.keys().next().value);
    }
    return ep;
  }
  /** Przelicza znormalizowane rozdziały i segmenty, gdy zmieniła się znana długość odcinka. */
  function normalizeFor(ep, duration) {
    const d = Number.isFinite(duration) ? Math.round(duration) : 0;
    if (ep.normDur === d && !ep.dirty) return;
    ep.normDur = d; ep.dirty = false;
    ep.chapters = core.normalizeChapters(ep.ch.body, d || null);
    ep.skips = core.normalizeSkips(ep.sk.body, d || null);
  }

  function loadChapters(ep) {
    const ch = ep.ch;
    if (ch.state === 'loading' || (ch.state !== 'idle' && Date.now() < ch.retryAt)) return;
    ch.state = 'loading';
    getJson(core.chaptersUrl(ep.id)).then((body) => {
      ch.body = body; ch.state = 'ready'; ch.retryAt = Date.now() + 15 * 60000; ep.dirty = true;
    }).catch((e) => {
      ch.state = 'error'; ch.retryAt = Date.now() + (e && e.status === 404 ? 15 * 60000 : 60000);
    });
  }
  function loadSkips(ep) {
    const sk = ep.sk;
    if (sk.state === 'loading' || (sk.state !== 'idle' && Date.now() < sk.retryAt)) return;
    sk.state = 'loading';
    getJson(core.skipsUrl(ep.id)).then((body) => {
      sk.body = body; sk.state = 'ready'; ep.dirty = true;
      if (core.normalizeSkips(body, null).status === 'pending') {      // serwer jeszcze liczy: dopytujemy z rosnącym odstępem
        const ms = core.nextPollMs(sk.attempt++);
        sk.retryAt = Date.now() + (ms === null ? 15 * 60000 : ms);
      } else sk.retryAt = Date.now() + 15 * 60000;
    }).catch((e) => {
      sk.state = 'error'; sk.retryAt = Date.now() + (e && e.status === 404 ? 15 * 60000 : 60000);
    });
  }

  // ── silnik pomijania reklam ───────────────────────────────────────────────────────────────────────────────────
  function runSkip(ep, playing) {
    const segments = ep.skips.segments;
    if (!segments.length) return;
    if (ep.hold) {                                          // skok został zlecony, ale odtwarzacz jeszcze nie dojechał: nie oceniamy starej pozycji
      if (playing.position >= ep.hold.to - 0.5 || Date.now() > ep.hold.until) ep.hold = null;
      else return;
    }
    const result = core.step(ep.engine, playing.position, segments, { ads: adsEffective(ep), intro: introEnabled() });
    ep.engine = result.state;
    const action = result.action;
    if (!action || !playing.playing) return;
    ep.hold = { to: action.to, until: Date.now() + 2500 };
    ep.watch = core.watchExpect(ep.watch, action.to, Date.now());       // to nasz skok, nie przewinięcie użytkownika
    seekTo(action.to);
    const seg = action.segment;
    notify({
      text: core.skipLabel(seg), action: tr('Cofnij', 'Undo'), ms: 8000,
      onAction: () => { ep.engine = core.markDone(ep.engine, seg); ep.hold = null; ep.watch = core.watchExpect(ep.watch, seg.start, Date.now()); seekTo(seg.start); },
    });
  }

  // ── powrót po przypadkowym przewinięciu ───────────────────────────────────────────────────────────────────────────
  function saveReturn(ep) {
    try { localStorage.setItem(core.RETURN_KEY, core.packReturns(localStorage.getItem(core.RETURN_KEY) || '', ep.id, ep.watch.anchor, Date.now())); } catch (_) { /* bez zapisu działa do odświeżenia */ }
  }
  function swapReturn(ep) {
    const result = core.watchSwap(ep.watch, Date.now());
    if (result.target === null) return;
    ep.watch = result.state;
    seekTo(result.target);
    saveReturn(ep); schedule();
  }
  function runReturn(ep, playing, duration) {
    const first = !ep.restored;
    const result = core.watchStep(ep.watch, { id: ep.id, position: playing.position, now: Date.now(), duration, playing: playing.playing, rate: playing.rate, enabled: returnEnabled() });
    ep.watch = result.state;
    if (first) {                                           // wznowiony odcinek w miejscu, do którego przewinięto: podpowiedź wraca
      ep.restored = true;
      const stored = returnEnabled() ? core.pickReturn(read(core.RETURN_KEY), ep.id, playing.position, Date.now()) : null;
      if (stored) ep.watch = core.watchWith(ep.watch, stored);
      return;
    }
    const event = result.event;
    if (!event) return;
    saveReturn(ep);
    if (event.type !== 'jump') return;
    const labels = core.returnLabels(ep.watch.anchor);
    notify({ text: labels.toast, action: labels.action, ms: 10000, onAction: () => swapReturn(ep) });
  }

  // ── pasek w odtwarzaczu: rozdział, „Pomijaj reklamy”, chip powrotu ────────────────────────────────────────────────
  function buildUx() {
    const wrap = document.createElement('span');
    wrap.className = 'pf-pod-ux';
    const back = document.createElement('button');
    back.type = 'button'; back.className = 'pf-pod-btn pf-pod-return'; back.setAttribute('data-pod-ux', 'return'); back.hidden = true;
    const chapters = document.createElement('button');
    chapters.type = 'button'; chapters.className = 'pf-pod-btn pf-pod-chapters'; chapters.setAttribute('data-pod-ux', 'chapters');
    const ads = document.createElement('button');
    ads.type = 'button'; ads.className = 'pf-pod-btn pf-pod-ads'; ads.setAttribute('data-pod-ux', 'ads');
    wrap.append(back, chapters, ads);
    return wrap;
  }
  function paintUx(ep, playing) {
    const index = core.chapterAt(ep.chapters, playing.position);
    const hasChapters = ep.chapters.length > 0;
    const label = hasChapters ? '☰ ' + (index >= 0 ? ep.chapters[index].title : tr('Spis treści', 'Chapters')) : tr('Opcje', 'Options');
    const labels = core.returnLabels(ep.watch.anchor);
    const off = showAdsOffNow(ep);
    const sig = [ep.id, label, adsEnabled(), off, ep.skips.segments.length, labels ? labels.chip : ''].join('|');
    document.querySelectorAll('.pf-pod').forEach((strip) => {
      let wrap = strip.querySelector('.pf-pod-ux');
      if (!wrap) { wrap = buildUx(); strip.appendChild(wrap); }
      if (wrap.getAttribute('data-sig') === sig) return;
      wrap.setAttribute('data-sig', sig);
      const back = wrap.querySelector('.pf-pod-return'), chapters = wrap.querySelector('.pf-pod-chapters'), ads = wrap.querySelector('.pf-pod-ads');
      back.hidden = !labels; back.textContent = labels ? labels.chip : ''; back.title = labels ? labels.chipTitle : '';
      chapters.textContent = label; chapters.title = label;
      chapters.setAttribute('aria-label', hasChapters ? tr('Spis treści, teraz: ', 'Chapters, now: ') + (index >= 0 ? ep.chapters[index].title : tr('przed pierwszym rozdziałem', 'before the first chapter')) : tr('Opcje odcinka: reklamy i powrót po przewinięciu', 'Episode options: ads and going back after a skip'));
      ads.textContent = adsEnabled() && off ? tr('Reklamy: nie pomijam tu', 'Ads: not skipped here') : tr('Pomijaj reklamy', 'Skip ads');
      ads.setAttribute('aria-pressed', String(adsEnabled() && !off));
      const summary = core.adSummary(ep.skips.segments);
      ads.title = (summary ? tr('Wykryto: ', 'Found: ') + summary + '. ' : '') + tr('Pomija wykryte reklamy i sponsorów', 'Skips detected ads and sponsors') + (off ? tr(' (w tym podcaście wyłączone)', ' (off for this podcast)') : '');
    });
  }
  function clearUx() {
    document.querySelectorAll('.pf-pod-ux').forEach((n) => n.remove());
    document.querySelectorAll('.pf-ch-marks').forEach((n) => n.remove());
  }

  // ── kreski na pasku postępu (gdy odtwarzacz ma zwykły układ; bez tego po prostu ich nie ma) ──────────────────────
  function paintMarks(ep, duration) {
    const slider = document.querySelector('.react-jinke-music-player-main .progress-bar .rc-slider, .react-jinke-music-player-mobile-progress .rc-slider');
    const old = document.querySelector('.pf-ch-marks');
    if (!slider || !Number.isFinite(duration)) { if (old) old.remove(); return; }
    const ads = ep.skips.segments.filter((s) => core.eligible(s, { ads: true, intro: true }));
    const marks = core.chapterMarks(ep.chapters, duration);
    const sig = [ep.id, Math.round(duration), marks.length, ads.length].join('|');
    if (old && old.parentNode === slider && old.getAttribute('data-sig') === sig) return;
    if (old) old.remove();
    if (!marks.length && !ads.length) return;
    const layer = document.createElement('div');
    layer.className = 'pf-ch-marks'; layer.setAttribute('aria-hidden', 'true'); layer.setAttribute('data-sig', sig);
    ads.forEach((s) => {
      const block = document.createElement('i');
      block.className = 'pf-ch-ad';
      block.style.left = (s.start / duration * 100).toFixed(2) + '%';
      block.style.width = Math.max(0.3, (s.end - s.start) / duration * 100).toFixed(2) + '%';
      layer.appendChild(block);
    });
    marks.forEach((m) => {
      const tick = document.createElement('i');
      tick.className = 'pf-ch-tick'; tick.style.left = m.percent + '%'; tick.title = m.title;
      layer.appendChild(tick);
    });
    slider.appendChild(layer);
  }

  // ── okno „Spis treści” ──────────────────────────────────────────────────────────────────────────────────────────
  let dialog = null, listTimer = 0, dialogEp = null;
  function toggleButton(parent, label, isOn, change) {
    const b = document.createElement('button');
    b.type = 'button'; b.className = 'pf-listen-btn pf-ch-toggle'; b.textContent = label;
    const paint = () => b.setAttribute('aria-pressed', String(isOn()));
    b.addEventListener('click', () => { change(); paint(); schedule(); });
    paint();
    parent.appendChild(b);
    return b;
  }
  function paintList() {
    if (!dialog || !dialogEp) return;
    const playing = now();
    if (!playing || playing.id !== dialogEp.id) return;
    const index = core.chapterAt(dialogEp.chapters, playing.position);
    dialog.querySelectorAll('.pf-ch-row').forEach((row, i) => {
      if (i === index) row.setAttribute('aria-current', 'true'); else row.removeAttribute('aria-current');
    });
  }
  /** Dokłada przyciski „Tekst” do rozdziałów, gdy wiadomo, że odcinek ma transkrypcję (sprawdzenie może się skończyć po otwarciu okna). */
  function attachTextButtons(ep) {
    if (!dialog || dialogEp !== ep) return;
    const tx = window.PiterfyTranscript;
    dialog.querySelectorAll('.pf-ch-item').forEach((item) => {
      if (item.querySelector('.pf-ch-text')) return;
      const start = Number(item.getAttribute('data-start'));
      const b = document.createElement('button');
      b.type = 'button'; b.className = 'pf-listen-btn pf-ch-text'; b.textContent = tr('Tekst', 'Text');
      b.setAttribute('aria-label', tr('Pokaż tekst rozdziału: ', 'Show the text of chapter: ') + item.getAttribute('data-title'));
      b.addEventListener('click', () => { dialog.close(); tx.openAt(start); });
      item.appendChild(b);
    });
  }
  function openChapters() {
    if (dialog && dialog.open) return;
    const playing = now();
    if (!playing) return;
    ensureStyles();
    const ep = episode(playing.id);
    normalizeFor(ep, playing.duration);
    if (dialog) dialog.remove();
    dialogEp = ep;
    dialog = document.createElement('dialog');
    dialog.className = 'pf-library-dialog pf-ch-dialog';
    dialog.setAttribute('aria-label', ep.chapters.length ? tr('Spis treści', 'Chapters') : tr('Opcje odcinka', 'Episode options'));
    const head = document.createElement('header');
    head.className = 'pf-library-heading';
    const h = document.createElement('h2');
    h.textContent = ep.chapters.length ? tr('Spis treści', 'Chapters') : tr('Opcje odcinka', 'Episode options');
    const close = document.createElement('button');
    close.type = 'button'; close.className = 'pf-listen-btn'; close.textContent = tr('Zamknij', 'Close');
    close.addEventListener('click', () => dialog.close());
    head.append(h, close);
    dialog.append(head);

    const bar = document.createElement('div');
    bar.className = 'pf-listen-actions pf-ch-toggles';
    toggleButton(bar, tr('Pomijaj reklamy', 'Skip ads'), adsEnabled, () => write(core.ADS_KEY, adsEnabled() ? '0' : '1'));
    if (ep.show) {
      const key = core.showAdsKey(ep.show);
      toggleButton(bar, tr('Nie pomijaj reklam w tym podcaście', 'Do not skip ads in this podcast'), () => showAdsOffNow(ep), () => write(key, showAdsOffNow(ep) ? '0' : '1'));
    }
    toggleButton(bar, tr('Pomijaj też intro i outro', 'Also skip intros and outros'), introEnabled, () => write(core.INTRO_KEY, introEnabled() ? '0' : '1'));
    toggleButton(bar, tr('Podpowiedź powrotu po przewinięciu', 'Offer to go back after a skip'), returnEnabled, () => write(core.RETURN_PREF_KEY, returnEnabled() ? '0' : '1'));
    dialog.append(bar);
    const note = document.createElement('p');
    note.className = 'pf-listen-note';
    const summary = core.adSummary(ep.skips.segments);
    note.textContent = summary ? tr('Wykryto w tym odcinku: ', 'Found in this episode: ') + summary + tr('. Pominięcie można cofnąć jednym stuknięciem.', '. You can undo a skip with one tap.')
      : (ep.skips.status === 'pending' ? tr('Szukam reklam w tym odcinku — serwer jeszcze go analizuje.', 'Looking for ads in this episode — the server is still analysing it.') : tr('W tym odcinku nie wykryto reklam.', 'No ads found in this episode.'));
    dialog.append(note);

    if (ep.chapters.length) {                                // bez rozdziałów nie ma bloku „Spis treści” (żadnych pustych pudełek)
      const list = document.createElement('ol');
      list.className = 'pf-ch-list';
      list.setAttribute('aria-label', tr('Spis treści', 'Chapters'));
      ep.chapters.forEach((chapter) => {
        const li = document.createElement('li');
        const item = document.createElement('div');
        item.className = 'pf-ch-item'; item.setAttribute('data-start', String(chapter.start)); item.setAttribute('data-title', chapter.title);
        const row = document.createElement('button');
        row.type = 'button'; row.className = 'pf-ch-row';
        row.setAttribute('aria-label', tr('Odtwarzaj od ', 'Play from ') + core.clock(chapter.start) + ': ' + chapter.title);
        const time = document.createElement('span');
        time.className = 'pf-ch-time'; time.textContent = core.clock(chapter.start);
        const title = document.createElement('span');
        title.className = 'pf-ch-title'; title.textContent = chapter.title;
        row.append(time, title);
        if (chapter.auto) {
          const auto = document.createElement('span');
          auto.className = 'pf-ch-auto'; auto.textContent = tr('automatyczny', 'automatic'); auto.title = tr('Rozdział wyliczony automatycznie, nie wpisany przez autora', 'Chapter worked out automatically, not added by the author');
          row.append(auto);
        }
        row.addEventListener('click', () => {                // wybrany rozdział gra od początku, a pomijanie nie zjada go od razu
          ep.engine = core.markAround(ep.engine, ep.skips.segments, chapter.start);
          seekAndPlay(chapter.start);
          dialog.close();
        });
        item.append(row);
        li.append(item);
        list.append(li);
      });
      list.addEventListener('keydown', (event) => {         // strzałki: góra/dół między rozdziałami, prawo/lewo między rozdziałem a „Tekst”
        const target = event.target;
        if (!target || !target.closest) return;
        const item = target.closest('.pf-ch-item');
        if (!item) return;
        let next = null;
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
          const li = item.parentNode, sibling = event.key === 'ArrowDown' ? li.nextElementSibling : li.previousElementSibling;
          next = sibling && sibling.querySelector(target.classList.contains('pf-ch-text') ? '.pf-ch-text' : '.pf-ch-row');
          if (!next && sibling) next = sibling.querySelector('.pf-ch-row');
        } else if (event.key === 'ArrowRight' && target.classList.contains('pf-ch-row')) next = item.querySelector('.pf-ch-text');
        else if (event.key === 'ArrowLeft' && target.classList.contains('pf-ch-text')) next = item.querySelector('.pf-ch-row');
        if (next) { event.preventDefault(); next.focus(); }
      });
      dialog.append(list);
    }
    dialog.addEventListener('close', () => { clearInterval(listTimer); listTimer = 0; dialog.remove(); dialog = null; dialogEp = null; schedule(); });
    document.body.append(dialog);
    try { dialog.showModal(); } catch (_) { dialog.setAttribute('open', ''); }
    paintList();
    listTimer = setInterval(() => { try { paintList(); } catch (_) { /* dodatek nigdy nie psuje strony */ } }, 1000);
    const current = dialog.querySelector('.pf-ch-row[aria-current]');
    if (current) { if (current.scrollIntoView) current.scrollIntoView({ block: 'center' }); if (current.focus) current.focus(); }

    const tx = window.PiterfyTranscript;                      // „Tekst” tylko dla odcinka z transkrypcją (też gdy sprawdzenie dopiero się kończy)
    if (tx && tx.openAt && ep.chapters.length) {
      const known = typeof tx.has === 'function' ? tx.has(ep.id) : null;
      if (known) attachTextButtons(ep);
      else if (known === null && typeof tx.available === 'function') tx.available(ep.id).then((ok) => { if (ok) attachTextButtons(ep); }).catch(() => {});
    }
  }

  document.addEventListener('click', (event) => {
    const target = event.target && event.target.closest ? event.target.closest('[data-pod-ux]') : null;
    if (!target) return;
    event.preventDefault();
    event.stopPropagation();
    const act = target.getAttribute('data-pod-ux');
    if (act === 'chapters') openChapters();
    else if (act === 'ads') { write(core.ADS_KEY, adsEnabled() ? '0' : '1'); schedule(); }
    else if (act === 'return') { const playing = now(); if (playing && episodes.get(playing.id)) swapReturn(episodes.get(playing.id)); }
  }, true);

  // ── pętla ───────────────────────────────────────────────────────────────────────────────────────────────────────
  let busy = false, scheduled = 0;
  function tick() {
    scheduled = 0;
    if (busy) return;
    busy = true;
    try {
      const playing = now(), song = currentSong();
      if (!token() || !playing || !song || String(song.id) !== playing.id || !isPodcast(song)) { clearUx(); return; }
      ensureStyles();
      if (lastEpisodeId && lastEpisodeId !== playing.id && episodes.get(lastEpisodeId)) {   // zmiana odcinka gasi podpowiedź powrotu (zapis w pamięci zostaje)
        const old = episodes.get(lastEpisodeId);
        old.watch = core.freshWatch(); old.restored = false;
      }
      lastEpisodeId = playing.id;
      const ep = episode(playing.id);
      ep.show = showOf(song);
      loadChapters(ep); loadSkips(ep);
      normalizeFor(ep, playing.duration);
      const duration = Number.isFinite(playing.duration) ? playing.duration : (Number(song.duration) > 0 ? Number(song.duration) : NaN);
      runSkip(ep, playing);
      runReturn(ep, playing, duration);
      paintUx(ep, playing);
      paintMarks(ep, playing.duration);
    } catch (_) { /* dodatek nigdy nie psuje strony */ } finally { busy = false; }
  }
  function schedule() { if (!scheduled) scheduled = setTimeout(tick, 40); }
  document.addEventListener('timeupdate', (event) => { if (event.target && event.target.tagName === 'AUDIO') schedule(); }, true);
  document.addEventListener('loadedmetadata', schedule, true);
  document.addEventListener('emptied', schedule, true);
  setInterval(schedule, 500);
  /** Rozdziały bieżącego odcinka (znormalizowane: {start, end, title, …}); pusta lista bez danych. Czyta je tryb nauki (pętla rozdziału). */
  function chaptersFor(id) { const ep = episodes.get(String(id)); return ep ? ep.chapters.slice() : []; }
  /** Przewija na polecenie innego modułu (pętla zdania/rozdziału): to nie jest przewinięcie użytkownika, więc bez „Wróć do…”, a pomijanie
   * reklam nie zjada miejsca docelowego. */
  function seekQuiet(seconds) {
    const playing = now(), ep = playing ? episodes.get(playing.id) : null;
    if (ep) {
      try {
        ep.engine = core.markAround(ep.engine, ep.skips.segments, seconds);
        ep.watch = core.watchExpect(ep.watch, seconds, Date.now());
        ep.hold = null;
      } catch (_) { /* przewinięcie i tak się wykona */ }
    }
    seekTo(seconds);
  }
  window.PiterfyPodcastUx = { openChapters, chapters: chaptersFor, seekQuiet, core, state: () => ({ episodes: episodes.size }) };
  schedule();
})();
