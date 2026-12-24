/* Piterfy — tryb Lite: prosty, szybki interfejs dla słabych urządzeń (np. iPad mini 4, Safari 15) z DUŻYMI przyciskami sterowania muzyką.
 *
 * Ten moduł ładuje loader w piterfy.js tylko w trybie Lite (atrybut <html data-pf-lite>); w pełnej wersji ładuje się mały lite-hint.js
 * (jednorazowa podpowiedź „włączyć tryb Lite?” na słabym urządzeniu, nigdy nie włącza trybu sam). Tu:
 *   • budujemy własny duży odtwarzacz (dolny pasek + pełny ekran „Teraz gra”), a natywny panel odtwarzacza Navidrome
 *     zostaje w DOM, tylko schowany poza ekranem (sterujemy nim jego własnymi przyciskami i elementem <audio>, więc cała logika kolejki,
 *     scrobblingu, DJ-a i Connect działa bez zmian), oraz odchudza stronę startową (mniej półek).
 * Atrybut data-pf-lite-player pojawia się dopiero po zbudowaniu odtwarzacza; gdyby coś poszło nie tak, zostaje natywny panel
 * (powiększony przez lite.css), więc muzyką da się sterować zawsze. Logika bez DOM: lite-core.js (testy: lite-core.test.cjs).
 *
 * Dotykowa głośność (pasek i „Teraz gra”): suwak, −/+ i wyciszenie, tylko na iPadzie i poza iOS. Na iPadzie `audio.volume` jest tylko do odczytu, więc
 * tam głośność idzie przez Web Audio (GainNode): graf powstaje dopiero po dotyku użytkownika (iOS tego wymaga) i tylko gdy poziom jest inny niż pełny albo
 * użytkownik sam ruszy suwakiem; przy pełnej głośności Web Audio w ogóle nie jest dotykane. Gdy się nie da (obce źródło dźwięku, brak
 * AudioContext), suwak jest wyłączony z uczciwą podpowiedzią o przyciskach z boku urządzenia. Na iPhonie (np. SE 2016) suwaka nie ma wcale
 * i Web Audio nie jest dotykane: graf przez AudioContext przerywał dźwięk na A9, a telefon ma przyciski głośności na boku.
 * Napisy (tekst piosenki albo transkrypcja, ze śledzeniem i tłumaczeniem): lite-captions.js, ładowany dopiero przy pierwszym otwarciu. */
(() => {
  "use strict";
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if (window.PiterfyLite) return;
  const core = window.PiterfyLiteCore;
  if (!core) return;
  const root = document.documentElement;
  const isLite = root.hasAttribute("data-pf-lite");
  const NS = "http://www.w3.org/2000/svg";
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1] || "";   // do dociągania napisów

  const read = (key) => { try { return localStorage.getItem(key); } catch (e) { return null; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (e) { /* bez zapisu działa do odświeżenia */ } };
  const reload = () => { try { location.reload(); } catch (e) { /* ręczne odświeżenie */ } };

  function setLite(on) {
    write(core.KEY, on ? "1" : "0");
    reload();
  }

  const el = (tag, cls, parent, text) => {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text != null) node.textContent = text;
    if (parent) parent.appendChild(node);
    return node;
  };

  const ICON = {
    play: "M8 5v14l11-7z",
    pause: "M7 5h4v14H7zM13 5h4v14h-4z",
    prev: "M6 5h2.4v14H6zM20 5v14L9.5 12z",
    next: "M15.6 5H18v14h-2.4zM4 5l10.5 7L4 19z",
    shuffle: "M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5",
    repeat: "M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3",
    heart: "M12 21s-7.5-4.6-9.6-9.3C.8 8.3 3 5 6.2 5c2 0 3.6 1.1 4.6 2.7h.4C12.2 6.1 13.8 5 15.8 5 19 5 21.2 8.3 19.6 11.7 17.5 16.4 12 21 12 21z",
    queue: "M4 6h12M4 12h12M4 18h8M19 13v6M16 16h6",
    close: "M6 6l12 12M18 6 6 18",
    down: "M6 9l6 6 6-6",
    vol: "M11 5 6 9H3v6h3l5 4zM15.5 8.5a5 5 0 0 1 0 7M18.5 5.5a9 9 0 0 1 0 13",
    mute: "M11 5 6 9H3v6h3l5 4zM16 9.5l5 5M21 9.5l-5 5",
    minus: "M5 12h14",
    plus: "M12 5v14M5 12h14",
    caps: "M4 4h16v12H8l-4 4zM8 9h8M8 12h5",
  };
  const FILLED = { play: true, pause: true, prev: true, next: true };

  function icon(name) {
    const svg = document.createElementNS(NS, "svg");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("aria-hidden", "true");
    const path = document.createElementNS(NS, "path");
    path.setAttribute("d", ICON[name]);
    if (FILLED[name]) path.setAttribute("fill", "currentColor");
    else { path.setAttribute("fill", "none"); path.setAttribute("stroke", "currentColor"); path.setAttribute("stroke-width", "2"); path.setAttribute("stroke-linecap", "round"); path.setAttribute("stroke-linejoin", "round"); }
    svg.appendChild(path);
    return svg;
  }

  function button(cls, label, name, parent) {
    const b = el("button", cls, parent);
    b.type = "button";
    b.setAttribute("aria-label", label);
    b.appendChild(icon(name));
    return b;
  }

  // Poza trybem Lite ten plik nic nie robi: podpowiedź „włączyć Lite?” jest w lite-hint.js (pełna wersja nie pobiera całego odtwarzacza Lite).
  if (!isLite) return;

  // ── Lite: duży odtwarzacz ───────────────────────────────────────────────
  const store = () => { try { return window.PiterfyLibrary && window.PiterfyLibrary.store && window.PiterfyLibrary.store(); } catch (e) { return null; } };
  const playerState = () => { const s = store(); try { return s ? s.getState().player : null; } catch (e) { return null; } };
  const audioEl = () => document.querySelector("audio.music-player-audio, .react-jinke-music-player-main audio");
  const nativeControl = (selector) => document.querySelector(".react-jinke-music-player-main " + selector + ", .react-jinke-music-player-mobile " + selector);
  const browser = core.parseBrowser(navigator.userAgent, navigator.maxTouchPoints);
  const iOS = core.needsGainNode(browser);                // iPad: audio.volume jest tylko do odczytu, głośność przez Web Audio (GainNode)
  const hwVolume = core.hardwareVolumeOnly(browser);      // iPhone: bez suwaka i bez Web Audio, głośność przyciskami z boku

  const ui = {};
  let liked = false, likedFor = "", seeking = false, lastUuid = "", open = false;

  function subsonic(command, extra) {
    const params = new URLSearchParams(Object.assign({
      u: read("username") || "", t: read("subsonic-token") || "", s: read("subsonic-salt") || "", v: "1.16.1", c: "PiterfyLite", f: "json",
    }, extra));
    return fetch("/rest/" + command + "?" + params).then((r) => r.json()).then((j) => j["subsonic-response"] || {}).catch(() => ({}));
  }

  // ── głośność ────────────────────────────────────────────────────────────
  // tryby: "element" (audio.volume), "pending" (iPad: Web Audio jeszcze nie ruszone), "gain" (iPad: GainNode działa), "off" (się nie da; iPhone: od początku, bez suwaka)
  const savedLevel = read(core.VOLUME_KEY);
  const vol = { level: savedLevel === null ? null : core.clampLevel(savedLevel), muted: read(core.MUTE_KEY) === "1", mode: hwVolume ? "off" : iOS ? "pending" : "element", ctx: null, gain: null, el: null, note: "" };
  const widgets = [];
  const HINT_OFF = tr("Ta przeglądarka nie pozwala regulować głośności z aplikacji — użyj przycisków głośności na boku urządzenia.", "This browser does not let the app control the volume — use the volume buttons on the side of your device.");

  function level() {
    if (vol.level !== null) return vol.level;
    const a = audioEl();
    return !iOS && a && Number.isFinite(a.volume) ? core.gainToLevel(a.volume) : 1;
  }

  function disableVolume(note) {
    vol.mode = "off"; vol.note = note || HINT_OFF;
    vol.level = 1; vol.muted = false;   // nic nie zostało zmienione w dźwięku: suwak pokazuje pełną głośność, a zapamiętany poziom nie wraca
    write(core.VOLUME_KEY, "1"); write(core.MUTE_KEY, "0");
    paintVolume();
  }

  function applyVolume() {
    const gain = core.effectiveGain(level(), vol.muted);
    if (vol.mode === "element") {
      const a = audioEl();
      if (a && (vol.level !== null || vol.muted)) { try { a.volume = gain; } catch (e) { /* element tylko do odczytu: zostaje poprzednia głośność */ } }
    } else if (vol.mode === "gain" && vol.gain && vol.ctx) {
      try { vol.gain.gain.setTargetAtTime(gain, vol.ctx.currentTime, 0.03); } catch (e) { vol.gain.gain.value = gain; }
    }
    paintVolume();
  }

  // Podpięcie elementu pod GainNode: dźwięk zaczyna iść przez graf, więc robimy to dopiero, gdy AudioContext na pewno gra (inaczej zapadłaby cisza),
  // tylko dla własnego strumienia (obce źródło bez CORS milknie po podpięciu) i tylko raz na element (createMediaElementSource wolno wywołać raz).
  function attachGraph() {
    if (!iOS || vol.mode === "off" || !vol.ctx || vol.ctx.state !== "running") return;
    const a = audioEl();
    if (!a || (vol.el === a && vol.mode === "gain")) return;
    if (!core.canUseWebAudio(a.currentSrc || a.src, location.origin)) { disableVolume(HINT_OFF); return; }
    try {
      let source = a.__pfSource;
      if (!source) { source = vol.ctx.createMediaElementSource(a); a.__pfSource = source; }
      source.connect(vol.gain);
      vol.el = a; vol.mode = "gain"; vol.note = "";
    } catch (e) { disableVolume(HINT_OFF); return; }
    applyVolume();
  }

  // Wołane z obsługi dotyku/kliknięcia: iOS uruchamia Web Audio tylko w reakcji na gest użytkownika.
  function ensureGraph() {
    if (!iOS || vol.mode === "off") return;
    const AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) { disableVolume(HINT_OFF); return; }
    try {
      if (!vol.ctx) {
        vol.ctx = new AC();
        vol.gain = vol.ctx.createGain();
        vol.gain.connect(vol.ctx.destination);
        vol.ctx.onstatechange = () => { if (vol.ctx.state === "running") attachGraph(); };
      }
      const resumed = vol.ctx.state === "running" ? Promise.resolve() : Promise.resolve(vol.ctx.resume());
      resumed.then(() => {
        if (vol.ctx.state === "running") { vol.note = ""; attachGraph(); } else { vol.note = tr("Dotknij jeszcze raz, aby włączyć regulację głośności.", "Tap again to turn on volume control."); paintVolume(); }
      }, () => { vol.note = tr("Dotknij jeszcze raz, aby włączyć regulację głośności.", "Tap again to turn on volume control."); paintVolume(); });
    } catch (e) { disableVolume(HINT_OFF); }
  }

  // Po zapisanym poziomie < 100% albo wyciszeniu pierwszy dotyk w dowolnym miejscu przywraca głośność (iOS nie pozwala zrobić tego bez gestu).
  function armGesture() {
    if (!iOS || !core.needsGestureApply(vol.level, vol.muted)) return;
    const once = () => { document.removeEventListener("touchend", once, true); document.removeEventListener("click", once, true); ensureGraph(); };
    document.addEventListener("touchend", once, true);
    document.addEventListener("click", once, true);
  }
  // Gdy system wstrzyma AudioContext (rozmowa, blokada), dźwięk przez graf milknie, dopóki ktoś go nie wznowi: robi to pierwszy dotyk.
  function keepAlive() {
    if (!iOS) return;
    const wake = () => { if (vol.mode === "gain" && vol.ctx && vol.ctx.state !== "running") { try { vol.ctx.resume(); } catch (e) { /* następny dotyk */ } } };
    document.addEventListener("touchend", wake, true);
    document.addEventListener("click", wake, true);
  }

  function setLevel(next, commit) {
    vol.level = core.clampLevel(next);
    if (vol.muted && vol.level > 0) { vol.muted = false; write(core.MUTE_KEY, "0"); }
    if (commit) write(core.VOLUME_KEY, String(vol.level));
    applyVolume();
  }
  function setMuted(next) {
    vol.muted = !!next;
    write(core.MUTE_KEY, vol.muted ? "1" : "0");
    applyVolume();
  }

  function paintVolume() {
    const l = level(), silent = vol.muted || l <= 0.001, off = vol.mode === "off", label = core.volumeLabel(l, vol.muted);
    const shownLevel = silent ? 0 : l;
    widgets.forEach((w) => {
      w.fill.style.transform = "scaleX(" + shownLevel.toFixed(3) + ")";
      w.slider.style.setProperty("--p", shownLevel.toFixed(3));
      w.slider.setAttribute("aria-valuenow", String(Math.round(l * 100)));
      w.slider.setAttribute("aria-valuetext", label);
      w.slider.setAttribute("aria-disabled", off ? "true" : "false");
      w.mute.setAttribute("aria-label", silent ? tr("Włącz dźwięk", "Unmute") : tr("Wycisz", "Mute"));
      w.mute.setAttribute("aria-pressed", silent ? "true" : "false");
      w.mute.classList.toggle("pf-on", silent);
      const path = w.mute.querySelector("path");
      if (path) path.setAttribute("d", silent ? ICON.mute : ICON.vol);
      w.label.textContent = silent ? tr("Wyciszono", "Muted") : Math.round(l * 100) + "%";
      [w.mute, w.minus, w.plus].forEach((b) => { b.disabled = off; });
      w.root.classList.toggle("pf-off", off);
      w.note.textContent = vol.note;
      w.note.hidden = !vol.note;
    });
    if (ui.volBtn) {
      const path = ui.volBtn.querySelector("path");
      if (path) path.setAttribute("d", silent ? ICON.mute : ICON.vol);
      ui.volBtn.setAttribute("aria-label", tr("Głośność: ", "Volume: ") + label);
    }
  }

  function bindLevelSlider(slider) {
    let dragging = false;
    const at = (event) => { const r = slider.getBoundingClientRect(); return core.fractionAt(event.clientX, r.left, r.width); };
    slider.addEventListener("pointerdown", (event) => {
      if (vol.mode === "off") return;
      dragging = true;
      try { slider.setPointerCapture(event.pointerId); } catch (e) { /* bez przechwytywania działa na ekranie */ }
      setLevel(at(event), false);
      event.preventDefault();
    });
    slider.addEventListener("pointermove", (event) => { if (dragging) setLevel(at(event), false); });
    const finish = (event) => {
      if (!dragging) return;
      dragging = false;
      setLevel(at(event), true);
      ensureGraph();
    };
    slider.addEventListener("pointerup", finish);
    slider.addEventListener("pointercancel", () => { dragging = false; setLevel(level(), true); });
    slider.addEventListener("touchend", () => ensureGraph());   // gest dla iOS także, gdy pointerup nie liczy się jako gest użytkownika
    slider.addEventListener("keydown", (event) => {
      if (vol.mode === "off") return;
      const direction = event.key === "ArrowRight" || event.key === "ArrowUp" ? 1 : event.key === "ArrowLeft" || event.key === "ArrowDown" ? -1 : 0;
      if (!direction) return;
      ensureGraph();
      setLevel(core.stepLevel(level(), direction), true);
      event.preventDefault();
    });
  }

  function volumeWidget(parent, cls) {
    const root = el("div", "pf-lite-volw " + cls, parent);
    const head = el("div", "pf-lite-volhead", root);
    el("span", "", head, tr("Głośność", "Volume"));
    const label = el("b", "pf-lite-vollabel", head);
    const row = el("div", "pf-lite-volrow", root);
    const mute = button("pf-lite-btn pf-lite-small pf-lite-mute", tr("Wycisz", "Mute"), "vol", row);
    const minus = button("pf-lite-btn pf-lite-small pf-lite-vstep", tr("Ciszej", "Quieter"), "minus", row);
    const slider = el("div", "pf-lite-slider pf-lite-vslider", row);
    slider.setAttribute("role", "slider");
    slider.setAttribute("aria-label", tr("Głośność", "Volume"));
    slider.setAttribute("aria-valuemin", "0");
    slider.setAttribute("aria-valuemax", "100");
    slider.tabIndex = 0;
    el("i", "pf-lite-rail", slider);
    const fill = el("i", "pf-lite-fill", slider);
    const plus = button("pf-lite-btn pf-lite-small pf-lite-vstep", tr("Głośniej", "Louder"), "plus", row);
    const note = el("p", "pf-lite-volnote", root);
    note.setAttribute("role", "status");
    note.hidden = true;
    mute.addEventListener("click", () => { ensureGraph(); setMuted(!(vol.muted || level() <= 0.001)); });
    minus.addEventListener("click", () => { ensureGraph(); setLevel(core.stepLevel(level(), -1), true); });
    plus.addEventListener("click", () => { ensureGraph(); setLevel(core.stepLevel(level(), 1), true); });
    bindLevelSlider(slider);
    widgets.push({ root, label, mute, minus, plus, slider, fill, note });
    return root;
  }

  // ── napisy (ładowane dopiero przy pierwszym otwarciu) ───────────────────
  let view = "player", capsPromise = null, capsMounted = false;

  function loadCaptions() {
    if (capsPromise) return capsPromise;
    const base = "/piterfy-ui/", query = VERSION ? "?v=" + VERSION : "";
    const load = (name, ready) => new Promise((resolve, reject) => {
      if (ready()) { resolve(); return; }
      const script = document.createElement("script");
      script.src = base + name + query;
      script.onload = () => resolve();
      script.onerror = () => reject(new Error(name));
      document.head.appendChild(script);
    });
    capsPromise = Promise.all([
      load("transcript-core.js", () => window.PiterfyTranscriptCore),
      load("lyrics-core.js", () => window.PiterfyLyricsTiming),
      load("lite-captions-core.js", () => window.PiterfyLiteCaptionsCore),
    ]).then(() => load("lite-captions.js", () => window.PiterfyLiteCaptions)).then(() => window.PiterfyLiteCaptions);
    capsPromise.catch(() => { capsPromise = null; });   // następna próba pobierze pliki od nowa
    return capsPromise;
  }

  function panelMessage(text, retry) {
    ui.cap.textContent = "";
    el("p", "pf-lite-cap-status", ui.cap, text);
    if (retry) { const b = el("button", "pf-lite-cap-btn", ui.cap, tr("Spróbuj ponownie", "Try again")); b.type = "button"; b.addEventListener("click", retry); }
    const back = el("button", "pf-lite-cap-btn", ui.cap, tr("Okładka", "Cover"));
    back.type = "button";
    back.addEventListener("click", () => setView("player"));
  }

  function setView(next, at) {
    if (!ui.wrap) return;
    view = next;
    ui.wrap.setAttribute("data-view", next);
    ui.caps.setAttribute("aria-pressed", next === "captions" ? "true" : "false");
    if (next === "captions") {
      if (!capsMounted) panelMessage(tr("Wczytuję napisy…", "Loading captions…"));
      loadCaptions().then((c) => {
        if (view !== "captions") return;
        if (!capsMounted) { c.mount(ui.cap, { onClose: () => setView("player") }); capsMounted = true; }
        c.show({ at });
      }).catch(() => { if (view === "captions" && !capsMounted) panelMessage(tr("Nie udało się wczytać napisów.", "Could not load the captions."), () => setView("captions", at)); });
    } else if (capsMounted && window.PiterfyLiteCaptions) window.PiterfyLiteCaptions.hide();
  }

  function showCaptions(at) {
    if (!ui.wrap) return;
    setOpen(true);
    setView("captions", at);
  }

  function build() {
    const wrap = el("div", "pf-lite-np", document.body);
    wrap.hidden = true;
    wrap.setAttribute("data-open", "0");
    ui.wrap = wrap;

    // dolny pasek
    const bar = el("div", "pf-lite-bar", wrap);
    const expand = el("button", "pf-lite-expand", bar);
    expand.type = "button";
    expand.setAttribute("aria-label", tr("Otwórz odtwarzacz", "Open the player"));
    expand.setAttribute("aria-expanded", "false");
    ui.barCover = el("span", "pf-lite-cover", expand);
    const meta = el("span", "pf-lite-meta", expand);
    ui.barTitle = el("b", "pf-lite-title", meta);
    ui.barArtist = el("span", "pf-lite-artist", meta);
    if (!hwVolume) ui.volBtn = button("pf-lite-btn pf-lite-volbtn", tr("Głośność", "Volume"), "vol", bar);
    ui.barPlay = button("pf-lite-play pf-lite-play-bar", tr("Odtwórz", "Play"), "play", bar);
    ui.barProgress = el("i", "pf-lite-bar-progress", bar);
    ui.expand = expand;
    expand.addEventListener("click", () => setOpen(true));
    ui.pop = el("div", "pf-lite-volpop", wrap);   // suwak głośności nad paskiem (iPhone: pusty i zawsze schowany)
    ui.pop.hidden = true;
    if (!hwVolume) {
      volumeWidget(ui.pop, "pf-lite-volw-pop");
      ui.volBtn.setAttribute("aria-haspopup", "true");
      ui.volBtn.setAttribute("aria-expanded", "false");
      ui.volBtn.addEventListener("click", () => setPop(ui.pop.hidden));
    }

    // pełny ekran „Teraz gra”
    const sheet = el("div", "pf-lite-sheet", wrap);
    sheet.setAttribute("role", "dialog");
    sheet.setAttribute("aria-label", tr("Teraz gra", "Now playing"));
    sheet.setAttribute("aria-modal", "true");
    ui.sheet = sheet;
    const close = button("pf-lite-close", tr("Zwiń odtwarzacz", "Minimise the player"), "down", sheet);
    ui.close = close;
    close.addEventListener("click", () => setOpen(false));
    ui.art = el("div", "pf-lite-art", sheet);
    const info = el("div", "pf-lite-info", sheet);
    ui.title = el("b", "pf-lite-title", info);
    ui.artist = el("span", "pf-lite-artist", info);
    ui.cap = el("div", "pf-lite-cap", sheet);   // napisy: zawartość buduje lite-captions.js po pierwszym otwarciu

    const seek = el("div", "pf-lite-seek", sheet);
    ui.cur = el("span", "pf-lite-time", seek, "0:00");
    const slider = el("div", "pf-lite-slider", seek);
    slider.setAttribute("role", "slider");
    slider.setAttribute("aria-label", tr("Postęp utworu", "Song progress"));
    slider.setAttribute("aria-valuemin", "0");
    slider.tabIndex = 0;
    el("i", "pf-lite-rail", slider);
    ui.fill = el("i", "pf-lite-fill", slider);
    ui.slider = slider;
    ui.dur = el("span", "pf-lite-time", seek, "0:00");

    const main = el("div", "pf-lite-main", sheet);
    ui.prev = button("pf-lite-btn pf-lite-prev", tr("Poprzedni", "Previous"), "prev", main);
    ui.play = button("pf-lite-play pf-lite-play-big", tr("Odtwórz", "Play"), "play", main);
    ui.next = button("pf-lite-btn pf-lite-next", tr("Następny", "Next"), "next", main);

    const sub = el("div", "pf-lite-sub", sheet);
    ui.shuffle = button("pf-lite-btn pf-lite-small", tr("Losowo", "Shuffle"), "shuffle", sub);
    ui.repeat = button("pf-lite-btn pf-lite-small pf-lite-repeat", tr("Powtarzanie", "Repeat"), "repeat", sub);
    el("b", "pf-lite-one", ui.repeat, "1");
    ui.like = button("pf-lite-btn pf-lite-small pf-lite-like", tr("Dodaj do ulubionych", "Like"), "heart", sub);
    ui.queue = button("pf-lite-btn pf-lite-small", tr("Kolejka", "Queue"), "queue", sub);
    ui.caps = button("pf-lite-btn pf-lite-small pf-lite-capsbtn", tr("Napisy", "Captions"), "caps", sub);
    ui.caps.setAttribute("aria-pressed", "false");

    if (!hwVolume) volumeWidget(sheet, "pf-lite-vol");
    const off = el("button", "pf-lite-off", sheet, tr("Wyłącz tryb Lite (pełna wersja)", "Turn off Lite mode (full version)"));
    off.type = "button";
    off.addEventListener("click", () => setLite(false));

    // sterowanie
    const toggle = () => {
      const a = audioEl();
      if (!a) return;
      if (vol.mode === "gain" && vol.ctx && vol.ctx.state !== "running") { try { vol.ctx.resume(); } catch (e) { /* następny dotyk */ } }   // po przerwie systemowej graf bez wznowienia milczy
      if (a.paused) { const p = a.play(); if (p && p.catch) p.catch(() => {}); } else a.pause();
    };
    ui.play.addEventListener("click", toggle);
    ui.barPlay.addEventListener("click", toggle);
    ui.prev.addEventListener("click", () => { const c = nativeControl(".prev-audio"); if (c) c.click(); });
    ui.next.addEventListener("click", () => { const c = nativeControl(".next-audio"); if (c) c.click(); });
    ui.queue.addEventListener("click", () => { const c = nativeControl(".audio-lists-btn"); if (c) { setOpen(false); c.click(); } });
    ui.caps.addEventListener("click", () => setView(view === "captions" ? "player" : "captions"));
    ui.shuffle.addEventListener("click", () => setMode(core.toggleShuffle((playerState() || {}).mode)));
    ui.repeat.addEventListener("click", () => setMode(core.nextRepeat((playerState() || {}).mode)));
    ui.like.addEventListener("click", toggleLike);
    bindSlider(slider);
    document.addEventListener("keydown", (event) => { if (event.key === "Escape") { if (!ui.pop.hidden) setPop(false); else if (open) setOpen(false); } });
    // dotknięcie poza suwakiem głośności zamyka go
    document.addEventListener("pointerdown", (event) => { if (!ui.pop.hidden && !ui.pop.contains(event.target) && !(ui.volBtn && ui.volBtn.contains(event.target))) setPop(false); }, true);
    return wrap;
  }

  function setPop(value) {
    ui.pop.hidden = !value;
    if (ui.volBtn) ui.volBtn.setAttribute("aria-expanded", value ? "true" : "false");
    if (value) paintVolume();
  }

  function setMode(mode) {
    const s = store();
    if (!s) return;
    try { s.dispatch({ type: "PLAYER_SET_MODE", data: { mode } }); } catch (e) { /* tryb zostaje bez zmiany */ }
    paintModes();
  }

  function setOpen(value) {
    open = value;
    ui.wrap.setAttribute("data-open", value ? "1" : "0");
    root.toggleAttribute("data-pf-lite-open", value);
    if (ui.expand) ui.expand.setAttribute("aria-expanded", value ? "true" : "false");
    if (value) setPop(false);
    if (value) { syncMeta(true); paintAll(); if (ui.close) ui.close.focus(); } else if (ui.expand) ui.expand.focus();
    if (capsMounted && window.PiterfyLiteCaptions) { if (value && view === "captions") window.PiterfyLiteCaptions.show(); else if (!value) window.PiterfyLiteCaptions.hide(); }   // napisy liczą tylko na widoku
  }

  function bindSlider(slider) {
    const at = (event) => { const r = slider.getBoundingClientRect(); return core.fractionAt(event.clientX, r.left, r.width); };
    const move = (event) => { const f = at(event); paintProgress(f * (audioEl() ? audioEl().duration || 0 : 0), audioEl() ? audioEl().duration : 0); };
    slider.addEventListener("pointerdown", (event) => {
      seeking = true;
      try { slider.setPointerCapture(event.pointerId); } catch (e) { /* bez przechwytywania działa na ekranie */ }
      move(event);
      event.preventDefault();
    });
    slider.addEventListener("pointermove", (event) => { if (seeking) move(event); });
    const finish = (event) => {
      if (!seeking) return;
      seeking = false;
      const a = audioEl();
      if (a && Number.isFinite(a.duration) && a.duration > 0) a.currentTime = at(event) * a.duration;
    };
    slider.addEventListener("pointerup", finish);
    slider.addEventListener("pointercancel", () => { seeking = false; paintAll(); });
    slider.addEventListener("keydown", (event) => {
      const a = audioEl();
      if (!a) return;
      const step = event.key === "ArrowRight" || event.key === "ArrowUp" ? 5 : event.key === "ArrowLeft" || event.key === "ArrowDown" ? -5 : 0;
      if (step) { a.currentTime = Math.max(0, Math.min(a.duration || 0, a.currentTime + step)); event.preventDefault(); }
    });
  }

  // ── stan ────────────────────────────────────────────────────────────────
  function current() {
    const p = playerState();
    return p && p.current ? p.current : null;
  }

  function coverUrl(size) {
    const c = current();
    return c && c.cover ? core.withCoverSize(String(c.cover), size) : "";
  }

  function paintCover(node, size) {
    let url = coverUrl(size);
    if (!url && window.PiterfyCoverCore) {   // brak okładki: płaski zamiennik (kolor + monogram) zamiast pustego pola
      const c = current(), s = c && c.song;
      url = window.PiterfyCoverCore.dataUri({ title: (s && (s.album || s.title)) || (c && c.name) || "", kind: window.PiterfyMediaKinds && s && window.PiterfyMediaKinds.isPodcast(s) ? "podcast" : "music", flat: true });
    }
    const value = url ? 'url("' + url.replace(/"/g, "%22") + '")' : "";
    if (node.dataset.src !== value) { node.dataset.src = value; node.style.backgroundImage = value; }
  }

  function syncMeta(force) {
    const c = current();
    const uuid = c ? String(c.uuid || c.name || "") : "";
    if (!force && uuid === lastUuid) return;
    lastUuid = uuid;
    if (capsMounted && window.PiterfyLiteCaptions) window.PiterfyLiteCaptions.refresh();
    const title = c ? (c.song && c.song.title) || c.name || "" : "";
    const artist = c ? (c.song && c.song.artist) || c.singer || "" : "";
    [ui.title, ui.barTitle].forEach((n) => { n.textContent = title; });
    [ui.artist, ui.barArtist].forEach((n) => { n.textContent = artist; });
    paintCover(ui.barCover, 96);
    if (open || force) paintCover(ui.art, 360);
    ui.wrap.hidden = !c && !(audioEl() && audioEl().src);
    root.toggleAttribute("data-pf-lite-active", !ui.wrap.hidden);
    // polubienie: stan z rekordu, potem dopytanie serwera (raz na utwór)
    const id = c && c.song && c.song.id ? String(c.song.id) : "";
    if (id && id !== likedFor) {
      likedFor = id;
      liked = !!(c.song && c.song.starred);
      paintLike();
      subsonic("getSong", { id }).then((r) => { if (likedFor === id && r.song) { liked = !!r.song.starred; paintLike(); } });
    }
  }

  function toggleLike() {
    const c = current();
    const id = c && c.song && c.song.id;
    if (!id) return;
    liked = !liked;
    paintLike();
    subsonic(liked ? "star" : "unstar", { id }).then((r) => { if (r.status && r.status !== "ok") { liked = !liked; paintLike(); } });
  }

  function paintLike() {
    ui.like.setAttribute("aria-pressed", liked ? "true" : "false");
    ui.like.setAttribute("aria-label", liked ? tr("Usuń z ulubionych", "Unlike") : tr("Dodaj do ulubionych", "Like"));
    ui.like.classList.toggle("pf-on", liked);
  }

  function paintModes() {
    const p = playerState() || {};
    const rep = core.repeatState(p.mode);
    ui.shuffle.classList.toggle("pf-on", core.shuffleOn(p.mode));
    ui.shuffle.setAttribute("aria-pressed", core.shuffleOn(p.mode) ? "true" : "false");
    ui.repeat.classList.toggle("pf-on", rep.on);
    ui.repeat.classList.toggle("pf-one", rep.one);
    ui.repeat.setAttribute("aria-pressed", rep.on ? "true" : "false");
    ui.repeat.setAttribute("aria-label", core.repeatLabel(p.mode));
  }

  function paintPlaying() {
    const a = audioEl();
    const playing = !!a && !a.paused && !a.ended;
    [ui.play, ui.barPlay].forEach((b) => {
      const path = b.querySelector("path");
      if (path) { path.setAttribute("d", playing ? ICON.pause : ICON.play); }
      b.setAttribute("aria-label", playing ? tr("Pauza", "Pause") : tr("Odtwórz", "Play"));
    });
  }

  function paintProgress(position, duration) {
    const f = core.progress(position, duration);
    ui.fill.style.transform = "scaleX(" + f.toFixed(4) + ")";
    ui.slider.style.setProperty("--p", f.toFixed(4));
    ui.barProgress.style.transform = "scaleX(" + f.toFixed(4) + ")";
    ui.cur.textContent = core.formatTime(position);
    ui.dur.textContent = Number.isFinite(duration) && duration > 0 ? "−" + core.formatTime(duration - position) : "0:00";
    ui.slider.setAttribute("aria-valuemax", String(Math.round(Number.isFinite(duration) ? duration : 0)));
    ui.slider.setAttribute("aria-valuenow", String(Math.round(position || 0)));
    ui.slider.setAttribute("aria-valuetext", core.formatTime(position));
  }

  function paintAll() {
    const a = audioEl();
    paintPlaying();
    paintModes();
    if (!seeking) paintProgress(a ? a.currentTime : 0, a ? a.duration : 0);
  }

  const MEDIA = ["play", "playing", "pause", "ended", "emptied", "durationchange", "loadedmetadata", "volumechange", "seeked", "loadstart"];

  function listen() {
    let last = 0;
    document.addEventListener("timeupdate", (event) => {
      if (!(event.target && event.target.tagName === "AUDIO")) return;
      const now = Date.now();
      if (now - last < 450 || seeking) return;   // dwa razy na sekundę wystarczy; mniej pracy dla słabego procesora
      last = now;
      syncMeta(false);
      const a = event.target;
      paintProgress(a.currentTime, a.duration);
    }, true);
    MEDIA.forEach((name) => document.addEventListener(name, (event) => {
      if (!(event.target && event.target.tagName === "AUDIO")) return;
      if (name === "loadstart") { if (iOS) attachGraph(); else if (vol.level !== null || vol.muted) applyVolume(); }   // nowy utwór: głośność zostaje
      if (name === "volumechange") paintVolume();
      syncMeta(false);
      paintAll();
    }, true));
    subscribe();
  }

  let subscribed = false;
  function subscribe() {
    const s = store();
    if (subscribed || !s || !s.subscribe) return;
    try { s.subscribe(() => { syncMeta(false); paintModes(); }); subscribed = true; } catch (e) { /* zdarzenia audio wystarczą */ }
  }

  // ── strona startowa: mniej półek ────────────────────────────────────────
  function trimHome(box) {
    const limit = core.homeLimits(window.innerWidth);
    const sections = Array.prototype.slice.call(box.querySelectorAll(".pf-sec"));
    sections.slice(limit.shelves).forEach((section) => section.remove());
    box.querySelectorAll(".pf-row").forEach((row) => {
      Array.prototype.slice.call(row.children, limit.perShelf).forEach((card) => card.remove());
    });
    box.querySelectorAll("img").forEach((img) => { img.loading = "lazy"; img.decoding = "async"; });
  }

  function start() {
    try {
      build();
      listen();
      armGesture();
      keepAlive();
      syncMeta(true);
      paintAll();
      if (!iOS && (vol.level !== null || vol.muted)) applyVolume(); else paintVolume();
      root.setAttribute("data-pf-lite-player", "1");
      window.PiterfyHomeExtras = window.PiterfyHomeExtras || [];
      window.PiterfyHomeExtras.push((box) => { try { trimHome(box); } catch (e) { /* strona zostaje pełna */ } });
      // gdy store pojawi się później (library.js ładuje się asynchronicznie), spróbuj jeszcze raz
      let tries = 0;
      const wait = setInterval(() => {
        tries += 1;
        if (store() || tries > 40) {
          clearInterval(wait);
          if (store()) { subscribe(); syncMeta(true); paintAll(); }
        }
      }, 500);
    } catch (e) {
      root.removeAttribute("data-pf-lite-player");  // zostaje natywny panel (powiększony przez lite.css)
      if (window.console) console.warn(/* i18n:ok (konsola) */ "Piterfy Lite: odtwarzacz się nie zbudował", e);
    }
  }

  // Zamiast okna „Transkrypcja” (transcript.js, w Lite nieładowanego): przyciski „Tekst” przy rozdziałach i „Otwórz pełną” otwierają napisy.
  if (!window.PiterfyTranscript) {
    window.PiterfyTranscript = {
      open: () => showCaptions(),
      openAt: (seconds) => showCaptions(Number(seconds) || 0),
      has: (id) => (window.PiterfyLiteCaptions ? window.PiterfyLiteCaptions.transcriptHas(id) : null),
      available: (id) => loadCaptions().then((c) => c.transcriptAvailable(id)).catch(() => false),
      get core() { return window.PiterfyTranscriptCore; },   // rdzeń ładuje loader w piterfy.js, więc może dojść po lite.js
    };
  }
  window.PiterfyLite = { on: true, setLite, setOpen: (v) => ui.wrap && setOpen(v), refresh: () => { syncMeta(true); paintAll(); }, showCaptions, volume: () => ({ level: level(), muted: vol.muted, mode: vol.mode }) };
  if (document.body) start(); else document.addEventListener("DOMContentLoaded", start);
})();
