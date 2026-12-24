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
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const core = window.PiterfyStatusCore;
  if (!core || window.PiterfyStatus) return;
  const root = document.documentElement;
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];
  const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g,
    (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const read = (key) => { try { return localStorage.getItem(key) || ""; } catch (e) { return ""; } };

  let gate = core.apiGateInitial();   // bramka /piterfy-api/ (status-core.js)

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
      '<button type="button" class="pf-status-btn" data-pf-status-retry>' + tr('Spróbuj ponownie', 'Try again') + '</button>' +
      '<button type="button" class="pf-status-x" data-pf-status-hide aria-label="' + tr('Ukryj', 'Hide') + '">×</button>';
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
    button.textContent = busy ? tr("Sprawdzam…", "Checking…") : tr("Spróbuj ponownie", "Try again");
    el.hidden = false;
  }

  function showDown() {
    if (dismissed) return;
    const text = core.barText(conn, Math.random());
    paintBar("warn", text.title, text.hint + tr(" Kolejna próba za ", " Next try in ") + text.retryIn + ".", true);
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
      paintBar("ok", tr("Połączenie wróciło", "Back online"), tr("Odświeżam dane.", "Refreshing."), false);
      clearTimeout(doneTimer);
      doneTimer = setTimeout(hideBar, 2500);
    }
    dismissed = false;
    emit("pf-status-up");
  }

  function emit(name) {
    try { window.dispatchEvent(new CustomEvent(name)); } catch (e) { /* bardzo stara przeglądarka: bez zdarzeń */ }
  }

  /** html[data-pf-conn] (offline | down | brak) i wyszarzenie akcji data-pf-needs-net. */
  function syncConnAttr() {
    const value = core.connectionAttr(conn);
    if (value) { if (root.getAttribute("data-pf-conn") !== value) root.setAttribute("data-pf-conn", value); }
    else if (root.hasAttribute("data-pf-conn")) root.removeAttribute("data-pf-conn");
    syncNeedsNet(value);
  }

  function syncNeedsNet(value) {
    if (typeof document.querySelectorAll !== "function") return;
    const why = core.needsNetText(value);
    document.querySelectorAll("[data-pf-needs-net]").forEach((node) => {
      if (value) {
        if (!node.hasAttribute("data-pf-net-title")) node.setAttribute("data-pf-net-title", node.getAttribute("title") || "");
        node.setAttribute("aria-disabled", "true");
        node.setAttribute("title", why);
      } else if (node.hasAttribute("data-pf-net-title")) {
        const old = node.getAttribute("data-pf-net-title");
        if (old) node.setAttribute("title", old); else node.removeAttribute("title");
        node.removeAttribute("data-pf-net-title");
        node.removeAttribute("aria-disabled");
      }
    });
  }

  function feed(event) {
    conn = core.connectionStep(conn, event, Date.now());
    syncConnAttr();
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
    gate = core.apiGateInitial();   // ręczna próba ma wyjść od razu
    if (conn.down) probe();
    emit("pf-status-retry");
  }

  // ── nasłuch zapytań strony ──
  function installFetchWatch() {
    if (!window.fetch) return;
    const wrapped = window.fetch;
    window.fetch = function (input, init) {
      let tracked = false;
      let api = false;
      try {
        const url = new URL(typeof input === "string" ? input : (input && input.url) || String(input), location.href);
        tracked = url.origin === location.origin && core.trackedPath(url.pathname);
        api = tracked && core.isApiPath(url.pathname);
      } catch (e) { tracked = false; api = false; }
      // usługa nie odpowiada: odrzucamy od razu zamiast czekać na przekroczenie czasu w każdym panelu
      if (api && !core.apiGateAllows(gate, Date.now())) return Promise.reject(core.apiGateError());
      const pending = wrapped.apply(this, arguments);
      if (!tracked) return pending;
      return pending.then((response) => {
        try {
          const cached = response.headers && response.headers.get && response.headers.get("X-Pf-Cache");
          if (!cached) {
            const down = core.countsAsDown(null, response.status);
            feed({ type: down ? "fail" : "ok" });
            if (api) gate = core.apiGateStep(gate, { type: down ? "fail" : "ok" }, Date.now());
          }
        } catch (e) { /* śledzenie nigdy nie psuje zapytania */ }
        return response;
      }, (error) => {
        try {
          if (core.countsAsDown(error)) {
            feed({ type: "fail" });
            if (api) gate = core.apiGateStep(gate, { type: "fail" }, Date.now());
          }
        } catch (e) { /* jw. */ }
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
    if (info.action === "login") action = '<a class="pf-status-btn" href="#/login">' + tr('Zaloguj się', 'Sign in') + '</a>';
    else if (info.action === "retry" && opts.retry !== false) action = '<button type="button" class="pf-status-btn" ' + (opts.retryAttr || "data-pf-status-retry") + ">" + tr("Spróbuj ponownie", "Try again") + "</button>";
    return '<div class="pf-status-error" role="alert" data-tone="' + esc(info.tone) + '"><b class="pf-status-error-title">' + esc(info.title) + "</b>" +
      '<p class="pf-status-error-hint">' + esc(info.hint) + "</p>" + action + "</div>";
  }

  /** Pasek nad zapamiętanymi danymi: „Zapamiętane dane · 3 godz. temu — odświeżam…” albo, gdy odświeżenie się nie udało, z powodem. */
  function staleHtml(ageMs, failure) {
    const when = esc(core.ageLabel(ageMs));
    if (!failure) return '<p class="pf-stale-note" role="status">' + tr("Zapamiętane dane · ", "Saved data · ") + when + tr(" — odświeżam…", " — refreshing…") + "</p>";
    const info = infoOf(failure);
    return '<p class="pf-stale-note" role="status" data-failed="1">' + tr("Zapamiętane dane · ", "Saved data · ") + when + tr(" — nie udało się odświeżyć: ", " — could not refresh: ") + esc(info.title.toLowerCase()) +
      '. <button type="button" class="pf-status-link" data-pf-status-retry>' + tr("Spróbuj ponownie", "Try again") + '</button></p>';
  }

  // ── jedna forma komunikatu (toast) i stanu panelu (pusty / ładowanie / błąd) ──
  /** toast("tekst") albo toast({ text, action, onAction, ms, tone }): PiterfyFeel, PiterfyWhy (Lite) albo prosty .pf-toast. */
  function toast(input) {
    const m = core.toastModel(input);
    if (!m.text) return null;
    const options = { text: m.text, action: m.action || undefined, onAction: input && input.onAction, ms: m.ms, tone: m.tone };
    const feel = window.PiterfyFeel, why = window.PiterfyWhy;
    if (feel && typeof feel.toast === "function") return feel.toast(options);
    if (why && typeof why.notify === "function") return why.notify(options);
    const node = document.createElement("div");
    node.className = "pf-toast";
    node.setAttribute("role", m.role);
    node.textContent = m.text;
    (document.body || root).appendChild(node);
    setTimeout(() => node.classList.add("pf-toast-out"), Math.max(0, m.ms - 300));
    setTimeout(() => node.remove(), m.ms);
    return { dismiss: () => node.remove() };
  }

  const STATE_ICON = '<svg viewBox="0 0 24 24" width="28" height="28" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true" focusable="false"><circle cx="12" cy="12" r="9"/><path d="M12 7v6M12 16.5h.01"/></svg>';

  /** stateNode("empty"|"loading"|"error", opts): jedna struktura .pf-state i jedne role ARIA; tekst tylko przez textContent. */
  function stateNode(kind, opts) {
    const m = core.stateModel(kind, opts);
    const node = document.createElement("div");
    node.className = "pf-state" + (m.kind === "empty" ? " pf-empty" : "");
    node.setAttribute("data-kind", m.kind);
    node.setAttribute("data-tone", m.tone);
    node.setAttribute("role", m.role);
    if (m.busy) node.setAttribute("aria-busy", "true");
    const add = (tag, cls, text) => { const e = document.createElement(tag); e.className = cls; if (text) e.textContent = text; node.appendChild(e); return e; };
    if (m.kind === "loading") {
      if (m.title) add("span", "pf-state-sr", m.title);
      for (let i = 0; i < m.lines; i++) add("span", "pf-skeleton pf-state-skel" + (i === m.lines - 1 ? " pf-state-skel-short" : ""));
      return node;
    }
    if (m.kind === "error") add("span", "pf-state-icon").innerHTML = STATE_ICON;
    if (m.title) add("b", "pf-state-title", m.title);
    if (m.hint) add("p", "pf-state-hint", m.hint);
    const a = m.action;
    if (a) {
      const control = add(a.href ? "a" : "button", "pf-status-btn", a.label);
      if (a.href) control.setAttribute("href", a.href); else { control.setAttribute("type", "button"); if (a.attr) control.setAttribute(a.attr, ""); }
    }
    return node;
  }
  const stateHtml = (kind, opts) => stateNode(kind, opts).outerHTML;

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
  // dotknięcie wyszarzonej akcji (data-pf-needs-net) tylko wyjaśnia, czemu nie działa
  document.addEventListener("click", (e) => {
    const blocked = e.target && e.target.closest ? e.target.closest("[data-pf-needs-net]") : null, value = core.connectionAttr(conn);
    if (!blocked || !value) return;
    e.preventDefault();
    e.stopPropagation();
    toast({ text: core.needsNetText(value), tone: "warn" });
  }, true);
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
  else syncConnAttr();

  window.PiterfyStatus = {
    describe: core.describe, line: core.line, failLine: core.failLine, errorHtml, staleHtml, snapshot, retry, toast, stateHtml, stateNode, syncNeedsNet: () => syncNeedsNet(core.connectionAttr(conn)),
    state: () => ({ down: conn.down, offline: conn.offline, attempt: conn.attempt, apiOpenUntil: gate.openUntil }),
    core,
  };
  emit("pf-status-ready");
})();
