/* Piterfy — belka „brak połączenia”, błędy po ludzku i zapamiętane dane paneli (strona).
 *
 * Co robi:
 *   • obserwuje zapytania strony do /rest/, /api/ i /piterfy-api/ (owija fetch; nie zmienia ani nie klonuje odpowiedzi). Dwa nieudane zapytania
 *     z rzędu (błąd sieci, przekroczenie czasu, 502/503/504) włączają jedną belkę u góry: „Nie mogę połączyć się z serwerem” z przyciskiem
 *     „Spróbuj ponownie”. Sama ponawia próby z rosnącym odstępem (2, 4, 8, 15, 30 s, potem co minutę), pytając lekkiego /rest/ping, i znika, gdy
 *     serwer odpowie („Połączenie wróciło”). Bez service workera; odpowiedzi z podręcznego SWR (nagłówek X-Pf-Cache) nie liczą się jako dowód łączności.
 *   • daje panelom wspólne tłumaczenie błędów (describe, line, errorHtml) — jedno miejsce z polskimi komunikatami i podpowiedzią, co zrobić;
 *   • trzyma zapamiętane dane paneli (snapshot.load/save): strona rysuje się od razu z poprzedniej wizyty, a świeże dane dochodzą w tle;
 *   • ustawia html[data-pf-skel] = static|pulse: szkielety ładowania stoją w miejscu w trybie Lite, przy ograniczonym ruchu i oszczędzaniu danych.
 * Zdarzenia na window: pf-status-down, pf-status-up (po powrocie serwera), pf-status-retry (przycisk „Spróbuj ponownie” w belce lub panelu),
 * pf-status-ready (moduł gotowy). Logika: status-core.js (testy: status-core.test.cjs). Bez localStorage i bez sieci wszystko działa jak dotąd. */
(function () {
  "use strict";
  const core = window.PiterfyStatusCore;
  if (!core || window.PiterfyStatus) return;
  const root = document.documentElement;
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];
  const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g,
    (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const read = (key) => { try { return localStorage.getItem(key) || ""; } catch (e) { return ""; } };

  function addStyles() {
    if (document.getElementById("pf-status-css")) return;
    const link = document.createElement("link");
    link.id = "pf-status-css";
    link.rel = "stylesheet";
    link.href = "/piterfy-ui/status.css" + (VERSION ? "?v=" + VERSION : "");
    document.head.appendChild(link);
  }

  // ── szkielety: w miejscu albo pulsujące ──
  function applySkeletonMode() {
    const connection = navigator.connection || {};
    const mode = core.skeletonMode({
      lite: root.hasAttribute("data-pf-lite"),
      reducedMotion: root.getAttribute("data-pf-motion") === "reduced",
      saveData: connection.saveData === true,
      deviceMemory: navigator.deviceMemory,
    });
    if (root.getAttribute("data-pf-skel") !== mode) root.setAttribute("data-pf-skel", mode);
  }

  // ── belka ──
  let conn = core.connectionInitial();
  let timer = 0, doneTimer = 0, bar = null, busy = false, dismissed = false;

  function ensureBar() {
    if (bar && bar.isConnected) return bar;
    bar = document.createElement("div");
    bar.id = "pf-status-bar";
    bar.className = "pf-status-bar";
    bar.setAttribute("role", "status");
    bar.setAttribute("aria-live", "polite");
    bar.hidden = true;
    bar.innerHTML = '<span class="pf-status-dot" aria-hidden="true"></span>' +
      '<span class="pf-status-text"><b class="pf-status-title"></b><span class="pf-status-hint"></span></span>' +
      '<button type="button" class="pf-status-btn" data-pf-status-retry>Spróbuj ponownie</button>' +
      '<button type="button" class="pf-status-x" data-pf-status-hide aria-label="Ukryj">×</button>';
    (document.body || root).appendChild(bar);
    return bar;
  }

  function paintBar(tone, title, hint, withButton) {
    const el = ensureBar();
    addStyles();
    el.dataset.tone = tone;
    el.querySelector(".pf-status-title").textContent = title;
    el.querySelector(".pf-status-hint").textContent = hint;
    const button = el.querySelector("[data-pf-status-retry]");
    button.hidden = !withButton;
    button.disabled = busy;
    button.textContent = busy ? "Sprawdzam…" : "Spróbuj ponownie";
    el.hidden = false;
  }

  function showDown() {
    if (dismissed) return;
    const text = core.barText(conn, Math.random());
    paintBar("warn", text.title, text.hint + " Kolejna próba za " + text.retryIn + ".", true);
  }

  function hideBar() {
    clearTimeout(doneTimer);
    if (bar) bar.hidden = true;
  }

  function onDown() {
    dismissed = false;
    clearTimeout(doneTimer);
    showDown();
    schedule();
    emit("pf-status-down");
  }

  function onUp() {
    clearTimeout(timer);
    busy = false;
    if (!dismissed) {
      paintBar("ok", "Połączenie wróciło", "Odświeżam dane.", false);
      clearTimeout(doneTimer);
      doneTimer = setTimeout(hideBar, 2500);
    }
    dismissed = false;
    emit("pf-status-up");
  }

  function emit(name) {
    try { window.dispatchEvent(new CustomEvent(name)); } catch (e) { /* bardzo stara przeglądarka: bez zdarzeń */ }
  }

  function feed(event) {
    conn = core.connectionStep(conn, event, Date.now());
    if (conn.changed === "down") onDown();
    else if (conn.changed === "up") onUp();
  }

  // ── próby ponawiania: lekkie /rest/ping bez uwierzytelnienia (działający Navidrome odpowiada 200 z „failed”, martwy — 502 albo błąd sieci) ──
  const nativeFetch = window.fetch ? window.fetch.bind(window) : null;

  function ping() {
    if (!nativeFetch) return Promise.resolve(false);
    return new Promise((resolve) => {
      let controller = null;
      try { controller = new AbortController(); } catch (e) { controller = null; }
      const stop = setTimeout(() => { if (controller) controller.abort(); resolve(false); }, 8000);
      nativeFetch("/rest/ping?v=1.16.1&c=PiterfyProbe&f=json&_=" + Date.now(), { cache: "no-store", signal: controller ? controller.signal : undefined })
        .then((response) => { clearTimeout(stop); resolve(!core.countsAsDown(null, response.status)); },
          () => { clearTimeout(stop); resolve(false); });
    });
  }

  function schedule() {
    clearTimeout(timer);
    if (!conn.down) return;
    timer = setTimeout(probe, core.barText(conn, Math.random()).wait);
  }

  function probe() {
    clearTimeout(timer);
    if (!conn.down || busy) return;
    busy = true;
    if (!dismissed) showDown();
    ping().then((ok) => {
      busy = false;
      if (ok) { feed({ type: "ok" }); return; }
      feed({ type: "probe-fail" });
      if (!dismissed) showDown();
      schedule();
    });
  }

  function retry() {
    if (conn.down) probe();
    emit("pf-status-retry");
  }

  // ── nasłuch zapytań strony ──
  function installFetchWatch() {
    if (!window.fetch) return;
    const wrapped = window.fetch;
    window.fetch = function (input, init) {
      let tracked = false;
      try {
        const url = new URL(typeof input === "string" ? input : (input && input.url) || String(input), location.href);
        tracked = url.origin === location.origin && core.trackedPath(url.pathname);
      } catch (e) { tracked = false; }
      const pending = wrapped.apply(this, arguments);
      if (!tracked) return pending;
      return pending.then((response) => {
        try {
          const cached = response.headers && response.headers.get && response.headers.get("X-Pf-Cache");
          if (!cached) feed({ type: core.countsAsDown(null, response.status) ? "fail" : "ok" });
        } catch (e) { /* śledzenie nigdy nie psuje zapytania */ }
        return response;
      }, (error) => {
        try { if (core.countsAsDown(error)) feed({ type: "fail" }); } catch (e) { /* jw. */ }
        throw error;
      });
    };
  }

  // ── błędy w panelach ──
  const infoOf = (input) => (input && typeof input === "object" && input.title && input.hint && input.action ? input : core.describe(input));

  /** Blok z błędem do wstawienia w panel: tytuł, podpowiedź i przycisk (retryAttr — własny atrybut przycisku panelu; retry:false — bez przycisku). */
  function errorHtml(input, options) {
    const opts = options || {};
    const info = infoOf(input);
    let action = "";
    if (info.action === "login") action = '<a class="pf-status-btn" href="#/login">Zaloguj się</a>';
    else if (info.action === "retry" && opts.retry !== false) action = '<button type="button" class="pf-status-btn" ' + (opts.retryAttr || "data-pf-status-retry") + ">Spróbuj ponownie</button>";
    return '<div class="pf-status-error" role="alert" data-tone="' + esc(info.tone) + '"><b class="pf-status-error-title">' + esc(info.title) + "</b>" +
      '<p class="pf-status-error-hint">' + esc(info.hint) + "</p>" + action + "</div>";
  }

  /** Pasek nad zapamiętanymi danymi: „Zapamiętane dane · 3 godz. temu — odświeżam…” albo, gdy odświeżenie się nie udało, z powodem. */
  function staleHtml(ageMs, failure) {
    const when = esc(core.ageLabel(ageMs));
    if (!failure) return '<p class="pf-stale-note" role="status">Zapamiętane dane · ' + when + " — odświeżam…</p>";
    const info = infoOf(failure);
    return '<p class="pf-stale-note" role="status" data-failed="1">Zapamiętane dane · ' + when + " — nie udało się odświeżyć: " + esc(info.title.toLowerCase()) +
      '. <button type="button" class="pf-status-link" data-pf-status-retry>Spróbuj ponownie</button></p>';
  }

  // ── zapamiętane dane paneli ──
  const snapshot = {
    /** { data, at, age } z poprzedniej wizyty tego użytkownika albo null. */
    load(page) {
      const user = read("username");
      if (!user) return null;
      const key = core.snapKey(page, user);
      const got = core.snapUnpack(read(key), Date.now());
      if (!got) { try { if (read(key)) localStorage.removeItem(key); } catch (e) { /* trudno */ } }
      return got;
    },
    /** Zapis po narysowaniu (poza krytyczną ścieżką, bo serializacja dużych danych na słabym urządzeniu potrafi chwilę trwać). */
    save(page, data) {
      const user = read("username");
      if (!user || !data) return;
      setTimeout(() => {
        const text = core.snapPack(data, Date.now());
        if (!text) return;
        try { localStorage.setItem(core.snapKey(page, user), text); } catch (e) { /* brak miejsca: bez zapamiętywania */ }
      }, 300);
    },
    clear() {
      try {
        const keys = [];
        for (let i = 0; i < localStorage.length; i++) keys.push(localStorage.key(i));
        keys.filter((k) => k && k.indexOf(core.SNAP_PREFIX) === 0).forEach((k) => localStorage.removeItem(k));
      } catch (e) { /* trudno */ }
    },
  };

  function purgeForeign() {
    const user = read("username");
    if (!user) return;
    try {
      const keys = [];
      for (let i = 0; i < localStorage.length; i++) keys.push(localStorage.key(i));
      core.foreignSnapshotKeys(keys, user).forEach((k) => localStorage.removeItem(k));
    } catch (e) { /* trudno */ }
  }

  // ── zdarzenia ──
  document.addEventListener("click", (e) => {
    const target = e.target && e.target.closest ? e.target.closest("[data-pf-status-retry], [data-pf-status-hide]") : null;
    if (!target) return;
    if (target.hasAttribute("data-pf-status-hide")) { dismissed = true; hideBar(); return; }
    e.preventDefault();
    retry();
  });
  window.addEventListener("offline", () => feed({ type: "offline" }));
  window.addEventListener("online", () => { feed({ type: "online" }); if (conn.down) probe(); });
  document.addEventListener("visibilitychange", () => { if (!document.hidden && conn.down) probe(); });   // tablet obudzony po uśpieniu: sprawdź od razu

  addStyles();
  applySkeletonMode();
  try { new MutationObserver(applySkeletonMode).observe(root, { attributes: true, attributeFilter: ["data-pf-lite", "data-pf-motion"] }); } catch (e) { /* bez śledzenia zmian */ }
  installFetchWatch();
  purgeForeign();
  if (navigator.onLine === false) feed({ type: "offline" });

  window.PiterfyStatus = {
    describe: core.describe, line: core.line, failLine: core.failLine, errorHtml, staleHtml, snapshot, retry,
    state: () => ({ down: conn.down, offline: conn.offline, attempt: conn.attempt }),
    core,
  };
  emit("pf-status-ready");
})();
