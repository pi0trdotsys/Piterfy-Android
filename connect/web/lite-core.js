/* Piterfy — tryb Lite dla słabych urządzeń (np. stary iPad mini 4 z Safari 15): czysta logika bez DOM (testy: lite-core.test.cjs).
 *
 *   pf-lite        "1" włączony | "0" wyłączony | brak = decyduje użytkownik (patrz hint)
 *   pf-lite-hint   "1" = jednorazowa podpowiedź o trybie Lite została już pokazana/odrzucona
 *   ?lite=1 / ?lite=0 w adresie (także w części po #) włącza albo wyłącza tryb i zapamiętuje wybór.
 *
 * Wykrywanie nigdy nie włącza trybu samo: tylko podpowiada (jedna dymka z pytaniem), bo tylko użytkownik wie, czy woli płynność, czy efekty. */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.PiterfyLiteCore = api;
})(typeof window !== "undefined" ? window : globalThis, () => {
  "use strict";
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  const KEY = "pf-lite";
  const HINT_KEY = "pf-lite-hint";
  const ON = ["1", "true", "on", "tak", "yes"];
  const OFF = ["0", "false", "off", "nie", "no"];

  /**
   * Rozpoznaje przeglądarkę z User-Agenta. iPadOS 13+ podaje się za Maca („Macintosh”), więc iPada poznajemy po ekranie dotykowym
   * (`maxTouchPoints` > 1). Wersja WebKita to „Version/x” w Safari, a w innych przeglądarkach na iOS (Chrome, Firefox) wersja systemu —
   * wszystkie używają silnika systemowego, więc obowiązują te same ograniczenia.
   * @returns {{ios:boolean, ipad:boolean, iphone:boolean, safari:boolean, android:boolean, webkit:number|null, webkitMinor:number|null}}
   */
  function parseBrowser(ua, touchPoints) {
    const text = String(ua || "");
    const touches = Number(touchPoints) || 0;
    const iphone = /iPhone|iPod/.test(text);
    const ipadUa = /iPad/.test(text);
    const ipadDesktop = !iphone && !ipadUa && /Macintosh/.test(text) && touches > 1;
    const ipad = ipadUa || ipadDesktop;
    const ios = iphone || ipad;
    const android = /Android/.test(text);
    const alt = /CriOS|FxiOS|EdgiOS|OPiOS|GSA\//.test(text);
    const safari = !alt && /Safari\//.test(text) && !/Chrome\/|Chromium\/|Edg\/|OPR\/|Android/.test(text);
    let webkit = null, webkitMinor = null;
    if (ios) {
      const version = text.match(/Version\/(\d+)(?:\.(\d+))?/);
      const system = text.match(/(?:iPhone |CPU |)OS (\d+)[_.](\d+)/);
      const pick = !alt && version ? version : system;
      if (pick) { webkit = Number(pick[1]); webkitMinor = Number(pick[2] || 0); }
    } else if (safari) {
      const version = text.match(/Version\/(\d+)(?:\.(\d+))?/);
      if (version) { webkit = Number(version[1]); webkitMinor = Number(version[2] || 0); }
    }
    return { ios, ipad, iphone, safari: safari || (ios && !alt), android, webkit, webkitMinor };
  }

  /**
   * Powody, dla których urządzenie wygląda na słabe (puste = nie wygląda).
   * @param env {{ua?:string, touchPoints?:number, deviceMemory?:number, cores?:number}}
   */
  function weakReasons(env) {
    const e = env || {};
    const b = parseBrowser(e.ua, e.touchPoints);
    const out = [];
    if (b.ios && b.webkit != null && b.webkit < 16) out.push("old-webkit");
    if (!b.ios && b.safari && b.webkit != null && b.webkit < 15) out.push("old-webkit");
    if (typeof e.deviceMemory === "number" && e.deviceMemory > 0 && e.deviceMemory <= 2) out.push("low-memory");
    if (typeof e.cores === "number" && e.cores > 0 && e.cores <= 2) out.push("few-cores");
    return out;
  }

  const REASON_TEXT = {
    "old-webkit": tr("stara przeglądarka", "old browser"),
    "low-memory": tr("mało pamięci", "low memory"),
    "few-cores": tr("dwa rdzenie procesora", "two processor cores"),
  };
  const describeReasons = (reasons) => (reasons || []).map((r) => REASON_TEXT[r]).filter(Boolean).join(", ");

  /** Wartość parametru lite z adresu: true / false / null (brak albo śmieci). Szuka w części „?…” i po „#…?”. */
  function paramFromUrl(search, hash) {
    const read = (query) => {
      const m = String(query || "").match(/(?:^|[?&])lite=([^&#]*)/i);
      if (!m) return null;
      let v = m[1];
      try { v = decodeURIComponent(v); } catch (e) { /* zostaje surowy */ }
      v = v.trim().toLowerCase();
      if (ON.indexOf(v) >= 0) return true;
      if (OFF.indexOf(v) >= 0) return false;
      return null;
    };
    const fromSearch = read(search);
    if (fromSearch !== null) return fromSearch;
    const h = String(hash || "");
    const q = h.indexOf("?");
    return q >= 0 ? read(h.slice(q)) : null;
  }

  /** Adres bez parametru lite (np. "?a=1&lite=1" → "?a=1", "#/start?lite=1" → "#/start"); inne parametry zostają. */
  function stripParam(text) {
    return String(text || "").replace(/([?&])lite=[^&#]*&?/i, "$1").replace(/[?&]$/, "");
  }

  /**
   * Czy tryb Lite ma być włączony i co zapisać.
   * @returns {{on:boolean, persist:("1"|"0"|null), source:("url"|"stored"|"default")}}
   */
  function resolve(search, hash, stored) {
    const fromUrl = paramFromUrl(search, hash);
    if (fromUrl !== null) return { on: fromUrl, persist: fromUrl ? "1" : "0", source: "url" };
    if (stored === "1") return { on: true, persist: null, source: "stored" };
    if (stored === "0") return { on: false, persist: null, source: "stored" };
    return { on: false, persist: null, source: "default" };
  }

  /** Czy pokazać jednorazową podpowiedź „włączyć tryb Lite?”. */
  function shouldSuggest(stored, hintSeen, env) {
    if (stored === "1" || stored === "0") return false;
    if (hintSeen === "1") return false;
    return weakReasons(env).length > 0;
  }

  // ── stan odtwarzania (zgodny z trybami player.mode Navidrome / Piterfy: order, orderLoop, singleLoop, shufflePlay) ──

  /** Następny tryb powtarzania po kliknięciu (jak w Spotify: wyłączone → cała kolejka → jeden utwór → wyłączone). */
  function nextRepeat(mode) {
    if (mode === "orderLoop") return "singleLoop";
    if (mode === "singleLoop") return "order";
    return "orderLoop"; // order, shufflePlay i nieznane
  }

  /** Przełącznik losowania: włącza „shufflePlay”, a z powrotem wraca do „order”. */
  const toggleShuffle = (mode) => (mode === "shufflePlay" ? "order" : "shufflePlay");
  const repeatState = (mode) => ({ on: mode === "orderLoop" || mode === "singleLoop", one: mode === "singleLoop" });
  const shuffleOn = (mode) => mode === "shufflePlay";
  const repeatLabel = (mode) => (mode === "singleLoop" ? tr("Powtarzanie: jeden utwór", "Repeat: one song") : mode === "orderLoop" ? tr("Powtarzanie: cała kolejka", "Repeat: whole queue") : tr("Powtarzanie: wyłączone", "Repeat: off"));

  /** „m:ss” albo „h:mm:ss”; nieskończone i nieliczbowe wartości dają „0:00”. */
  function formatTime(seconds) {
    const total = Number.isFinite(seconds) && seconds > 0 ? Math.floor(seconds) : 0;
    const h = Math.floor(total / 3600), m = Math.floor((total % 3600) / 60), s = total % 60;
    const two = (n) => (n < 10 ? "0" + n : String(n));
    return h ? h + ":" + two(m) + ":" + two(s) : m + ":" + two(s);
  }

  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));

  /** Postęp 0–1 (strumienie bez długości dają 0). */
  function progress(current, duration) {
    if (!Number.isFinite(current) || !Number.isFinite(duration) || duration <= 0) return 0;
    return clamp(current / duration, 0, 1);
  }

  /** Położenie palca na suwaku jako ułamek 0–1 (`left`/`width` z getBoundingClientRect). */
  function fractionAt(clientX, left, width) {
    if (!(width > 0)) return 0;
    return clamp((clientX - left) / width, 0, 1);
  }

  /** Adres okładki Subsonic z innym rozmiarem (`size=`); inne adresy zostają bez zmian. Małe okładki to mniej pikseli do zdekodowania. */
  function withCoverSize(url, size) {
    const text = String(url || "");
    if (!/getCoverArt/i.test(text) || !(size > 0)) return text;
    if (/([?&])size=\d+/.test(text)) return text.replace(/([?&])size=\d+/, "$1size=" + Math.round(size));
    return text + (text.indexOf("?") >= 0 ? "&" : "?") + "size=" + Math.round(size);
  }

  /**
   * Ile pozycji zostawić w półce na stronie startowej w trybie Lite (im mniej, tym mniej obrazków i elementów do utrzymania w pamięci).
   * @returns {{shelves:number, perShelf:number}}
   */
  function homeLimits(viewportWidth) {
    const w = Number(viewportWidth) || 0;
    return w >= 900 ? { shelves: 5, perShelf: 8 } : { shelves: 4, perShelf: 6 };
  }

  // ── głośność ──
  // Na iPhone i iPadzie (iOS/iPadOS) `HTMLMediaElement.volume` jest tylko do odczytu (zawsze 1), więc tam głośność idzie przez Web Audio
  // (GainNode); gdzie indziej wystarcza `audio.volume`. Poziom suwaka (0–1) jest liniowy dla palca, a wzmocnienie logarytmiczne dla ucha.
  const VOLUME_KEY = "pf-lite-volume";
  const MUTE_KEY = "pf-lite-mute";
  const VOLUME_RANGE_DB = 40;     // dolny koniec suwaka to −40 dB (praktycznie cisza), środek −20 dB; 0 = wyciszenie
  const VOLUME_STEP = 0.05;       // przyciski −/+ : 5% suwaka

  /** Poziom suwaka z pamięci/zdarzenia → liczba 0–1; śmieci i brak wracają do pełnej głośności. */
  function clampLevel(value, fallback) {
    const def = fallback === undefined ? 1 : fallback;
    if (value === null || value === undefined || String(value).trim() === "") return def;
    const n = Number(value);
    return Number.isFinite(n) ? clamp(n, 0, 1) : def;
  }

  /** Poziom suwaka (0–1) → wzmocnienie (0–1): krzywa logarytmiczna, 0 = cisza, 1 = bez zmiany. */
  function levelToGain(level) {
    const l = clampLevel(level);
    if (l <= 0.001) return 0;
    return Math.pow(10, ((l - 1) * VOLUME_RANGE_DB) / 20);
  }

  /** Odwrotność `levelToGain` (np. gdy wzmocnienie przychodzi z elementu audio). */
  function gainToLevel(gain) {
    const g = Number(gain);
    if (!Number.isFinite(g) || g <= 0) return 0;
    if (g >= 1) return 1;
    return clamp(1 + (20 * Math.log10(g)) / VOLUME_RANGE_DB, 0, 1);
  }

  /** Krok przyciskiem −/+ (kierunek ±1): zaokrągla do kroku, żeby kolejne klikanie trafiało w równe wartości. */
  function stepLevel(level, direction, step) {
    const st = step > 0 ? step : VOLUME_STEP;
    const l = clampLevel(level);
    const slots = l / st;
    const index = direction < 0 ? Math.ceil(slots - 1e-6) - 1 : Math.floor(slots + 1e-6) + 1;   // najbliższy punkt siatki w danym kierunku
    return clamp(Math.round(index * st * 1000) / 1000, 0, 1);
  }

  /** Wzmocnienie, jakie ma faktycznie grać (wyciszenie = 0). */
  const effectiveGain = (level, muted) => (muted ? 0 : levelToGain(level));

  /** Opis do etykiet i czytników ekranu: „Głośność 60%” albo „Wyciszono”. */
  function volumeLabel(level, muted) {
    return muted || clampLevel(level) <= 0.001 ? tr("Wyciszono", "Muted") : tr("Głośność ", "Volume ") + Math.round(clampLevel(level) * 100) + "%";
  }

  /**
   * Czy głośność trzeba robić przez Web Audio (iPadOS), a nie przez `audio.volume`. iPhone nie dostaje GainNode: podpięcie elementu
   * <audio> pod AudioContext (createMediaElementSource) kieruje cały dźwięk przez dodatkowy graf, co na starych iPhone'ach (A9, iPhone SE 2016)
   * potrafi przerywać dźwięk i psuje odtwarzanie przy zablokowanym ekranie. iPhone ma przyciski głośności na boku, więc suwak w aplikacji
   * jest tam zbędny (patrz `hardwareVolumeOnly`).
   */
  const needsGainNode = (browser) => !!(browser && browser.ios && !browser.iphone);

  /** iPhone / iPod: głośność tylko przyciskami sprzętowymi; Lite nie pokazuje tam suwaka i nie dotyka Web Audio. */
  const hardwareVolumeOnly = (browser) => !!(browser && browser.iphone);

  /**
   * Czy wolno podpiąć element audio pod Web Audio: strumień z tego samego źródła (albo blob/data), bo dźwięk z innego źródła bez CORS
   * po podpięciu milknie. Pusty adres (jeszcze nic nie gra) uznajemy za bezpieczny, bo podpięcie następuje przy pierwszym dotyku.
   */
  function canUseWebAudio(src, origin) {
    const text = String(src || "");
    if (!text) return true;
    if (/^(blob:|data:)/i.test(text)) return true;
    if (text.charAt(0) === "/" && text.charAt(1) !== "/") return true;
    if (!/^[a-z][a-z0-9+.-]*:/i.test(text) && text.slice(0, 2) !== "//") return true;   // adres względny
    const match = text.match(/^(?:[a-z][a-z0-9+.-]*:)?\/\/([^/?#]+)/i);
    const host = match ? match[1].toLowerCase() : "";
    const own = String(origin || "").replace(/^[a-z][a-z0-9+.-]*:\/\//i, "").toLowerCase();
    return !!host && !!own && host === own;
  }

  /**
   * Czy zapamiętany poziom trzeba zastosować przy pierwszym dotyku (iOS nie pozwala ruszyć Web Audio bez gestu użytkownika):
   * dopiero gdy poziom jest inny niż pełny albo ustawiono wyciszenie.
   */
  const needsGestureApply = (level, muted) => !!muted || clampLevel(level) < 1;

  return {
    KEY, HINT_KEY, parseBrowser, weakReasons, describeReasons, paramFromUrl, stripParam, resolve, shouldSuggest,
    nextRepeat, toggleShuffle, repeatState, shuffleOn, repeatLabel, formatTime, progress, fractionAt, withCoverSize, homeLimits,
    VOLUME_KEY, MUTE_KEY, VOLUME_STEP, clampLevel, levelToGain, gainToLevel, stepLevel, effectiveGain, volumeLabel, needsGainNode, hardwareVolumeOnly, canUseWebAudio,
    needsGestureApply,
  };
});
