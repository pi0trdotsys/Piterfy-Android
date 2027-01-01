/* Piterfy — dodatki do interfejsu Navidrome. Caddy wstrzykuje do strony krótki skrypt, który ładuje ten plik
 * z numerem wersji zmieniającym się co 10 minut (Cloudflare każe przeglądarce trzymać .js i .css 4 godziny,
 * a tak zmiany docierają najpóźniej po 10 minutach). Ten plik dokłada:
 * nazwę i logo Piterfy wszędzie, gdzie widać „Navidrome” (tytuł karty, ikona, logowanie, napisy),
 * logo i pozycje „Start”, „Ulubione”, „Podcasty” w panelu bocznym, stronę startową w stylu Spotify (#/start),
 * stronę „Ulubione” (#/ulubione: tylko polubiona muzyka, odtwarzanie i losowo), „Podcasty” (#/podcasty),
 * „Statystyki” (#/statystyki: biblioteka, serwer) i „Wrapped” (#/wrapped; rysuje je stats.js);
 * podcasty są wycinane z widoków muzycznych,
 * przycisk „Mój gust” w górnym pasku, zdjęcie profilowe (menu użytkownika), plakietkę jakości dźwięku
 * na pasku odtwarzania, znacznik bieżącego widoku (do stylów) i tło nagłówka albumu/wykonawcy z jego okładki.
 * Klasy komponentów Navidrome są w produkcji losowe (jss123), więc opieramy się na stałych klasach
 * Material UI, identyfikatorach react-admin i klasach odtwarzacza. */
(function () {
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const NAME = "Piterfy";
  const GUST_URL = "/gust/";
  const UI = "/piterfy-ui/";
  const HOME = "#/start";
  const root = document.documentElement;
  const installed = matchMedia("(display-mode: standalone)").matches;
  const script = document.currentScript;
  const VERSION = ((script && script.src.match(/[?&]v=([^&]+)/)) || [])[1];

  const LOGO = '<svg viewBox="0 0 30 30" aria-hidden="true"><circle cx="15" cy="15" r="15" fill="#1db954"></circle>' +
    '<path d="M9 19v-6M13 21V9M17 18v-7M21 16v-3" stroke="#000" stroke-width="2.4" stroke-linecap="round"></path></svg>';
  const SPARKLE = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round">' +
    '<path d="M12 3l1.8 4.7 4.7 1.8-4.7 1.8L12 16l-1.8-4.7-4.7-1.8 4.7-1.8z"></path></svg>';
  const BELL_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9"/><path d="M13.7 21a2 2 0 0 1-3.4 0"/></svg>';
  const IMPORT_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<path d="M12 3v12M7 10l5 5 5-5M4 20h16"/></svg>';
  const AUDIT_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<circle cx="11" cy="11" r="6"></circle><path d="M20 20l-4.2-4.2M8.5 11l1.8 1.8L13.6 9.4"></path></svg>';
  const HOME_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round">' +
    '<path d="M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6h-6v6H4a1 1 0 0 1-1-1z"></path></svg>';
  const PLAY = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5v14l11-7z" fill="currentColor"></path></svg>';
  const HEART = '<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M12 21s-7.5-4.6-9.6-9.1C.9 8.6 2.9 4.5 6.7 4.5c2.2 0 3.6 1.2 4.4 2.4h1.8c.8-1.2 2.2-2.4 4.4-2.4 3.8 0 5.8 4.1 4.3 7.4C19.5 16.4 12 21 12 21z"></path></svg>';

  const HEART_LINE = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round">' +
    '<path d="M12 20.5s-7-4.3-9-8.5C1.6 8.9 3.5 5 7 5c2 0 3.4 1.1 5 3 1.6-1.9 3-3 5-3 3.5 0 5.4 3.9 4 7-2 4.2-9 8.5-9 8.5z"></path></svg>';
  const MIC = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<rect x="9" y="3" width="6" height="11" rx="3"></rect><path d="M5 11a7 7 0 0 0 14 0M12 18v3M9 21h6"></path></svg>';
  const CHART = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<path d="M4 20V10M10 20V4M16 20v-7M22 20H2"></path></svg>';
  const WRAPPED_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<rect x="6" y="3" width="12" height="18" rx="2.5"></rect><path d="M10.5 9.5v5l4-2.5z"></path></svg>';
  const SHUFFLE = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5"></path></svg>';

  const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g,
    (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const plural = (n, one, few, many) => n + " " + (n === 1 ? one
    : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14) ? few : many);

  function addStyles() {
    // Na końcu <body>, żeby wygrywał ze stylami motywu, które Material UI dopisuje do <head>.
    if (document.getElementById("pf-css")) return;
    const link = document.createElement("link");
    link.id = "pf-css";
    link.rel = "stylesheet";
    link.href = UI + "piterfy.css" + (VERSION ? "?v=" + VERSION : "");
    link.addEventListener("load", () => update()); // zasłona ładowania czeka na arkusz
    document.body.appendChild(link);
  }

  function markTheme() {
    // Nasz wygląd jest dla ciemnych motywów; przy jasnym motywie Navidrome zostawiamy go w spokoju.
    // Kolor tekstu motywu ma główny kontener react-admin (.layout), nie <body> — i tego koloru nie zmieniamy,
    // więc odczyt nie zależy od naszego CSS. Na ekranie logowania (bez .layout) zostaje poprzednia decyzja.
    const layout = document.querySelector(".layout");
    if (!layout) return;
    const [r, g, b] = (getComputedStyle(layout).color.match(/\d+/g) || [255, 255, 255]).map(Number);
    root.toggleAttribute("data-pf-light", (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255 < 0.5);
  }

  function markRoute() {
    // „#/album/<id>/show” → album-show; „#/album/recentlyPlayed?…” → album; „#/start” → start
    const parts = location.hash.replace(/^#\/?/, "").split("?")[0].split("/").filter(Boolean);
    root.dataset.pfRoute = !parts.length ? "home" : parts[parts.length - 1] === "show" ? parts[0] + "-show" : parts[0];
  }

  // ── marka: tytuł, ikony, meta, logowanie, napisy ──
  function setAttr(el, name, value) {
    if (el && el.getAttribute(name) !== value) el.setAttribute(name, value);
  }

  function rebrandHead() {
    // Zainstalowana aplikacja sama dopisuje „Piterfy” do tytułu okna — tam nazwę z tytułu usuwamy,
    // a sam „Navidrome” (ustawiany przez odtwarzacz na koniec utworu) zamieniamy na „Piterfy”.
    const title = installed
      ? document.title.replace(/\s*-\s*Navidrome|Navidrome\s*-\s*/g, "").replace(/^\s*Navidrome\s*$/, "").trim() || NAME
      : document.title.replace(/Navidrome/g, NAME);
    // Tylko przy faktycznej zmianie: każde przypisanie tytułu (nawet tego samego) to nowa zmiana w <head>,
    // na którą ta funkcja znów się uruchamia — bez tego warunku strona wpadała w nieskończoną pętlę.
    if (title !== document.title) document.title = title;
    // ikona karty: okolicznościowa albo wybrana w „Wygląd Piterfy” (library.js), inaczej logo
    const favicon = (window.PiterfyAppearance && window.PiterfyAppearance.faviconHref()) || "";
    document.querySelectorAll('link[rel~="icon"]').forEach((l) => {
      setAttr(l, "href", favicon || UI + "logo.svg");
      setAttr(l, "type", "image/svg+xml");
    });
    document.querySelectorAll('link[rel="apple-touch-icon"]').forEach((l) => setAttr(l, "href", UI + "apple-touch-icon.png"));
    document.querySelectorAll('meta[name="application-name"], meta[name="apple-mobile-web-app-title"]')
      .forEach((m) => setAttr(m, "content", NAME));
    document.querySelectorAll('meta[name="theme-color"]').forEach((m) => setAttr(m, "content", "#000000"));
  }

  function cleanTitleBar() {
    // Górny pasek pokazuje „Navidrome - Albumy - Wszystkie”; jak w Spotify zostawiamy samą nazwę widoku.
    const title = document.getElementById("react-admin-title");
    const walker = title && document.createTreeWalker(title, NodeFilter.SHOW_TEXT);
    while (walker && walker.nextNode()) {
      const text = walker.currentNode.nodeValue.replace(/^\s*(Navidrome|Piterfy)\s*-\s*/, "");
      if (text !== walker.currentNode.nodeValue) walker.currentNode.nodeValue = text;
    }
  }

  function rebrandText(scope) {
    if (scope.nodeType === Node.TEXT_NODE) {
      if (scope.nodeValue.includes("Navidrome") && !/^(SCRIPT|STYLE)$/.test(scope.parentNode && scope.parentNode.nodeName)) {
        scope.nodeValue = scope.nodeValue.replace(/Navidrome/g, NAME);
      }
      return;
    }
    if (scope.nodeType !== Node.ELEMENT_NODE) return;
    const walker = document.createTreeWalker(scope, NodeFilter.SHOW_TEXT, {
      acceptNode: (n) => (n.nodeValue.includes("Navidrome") && !/^(SCRIPT|STYLE)$/.test(n.parentNode.nodeName)
        ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_REJECT),
    });
    const nodes = [];
    while (walker.nextNode()) nodes.push(walker.currentNode);
    nodes.forEach((n) => { n.nodeValue = n.nodeValue.replace(/Navidrome/g, NAME); });
  }

  let loginScene;

  function mountLogin(card) {
    const scene = document.createElement("div");
    scene.className = "pf-login-scene";
    scene.setAttribute("aria-hidden", "true");
    const hour = new Date().getHours();
    const greeting = hour >= 5 && hour < 18 ? tr("Dzień dobry!", hour < 12 ? "Good morning!" : "Good afternoon!") : tr("Dobry wieczór!", "Good evening!");
    scene.innerHTML = `<div class="pf-login-copy"><span>PITERFY</span>
      <strong>${greeting}<br> ${tr("Czas na muzykę.", "Time for music.")}</strong></div>
      <svg viewBox="0 0 380 235" focusable="false">
        <ellipse cx="192" cy="217" rx="156" ry="13" fill="#02170c" opacity=".45"/>
        <path class="pf-login-spark" d="M46 81v18m-9-9h18m278 4v22m-11-11h22m-35-67v14m-7-7h14"
          fill="none" stroke="#afffd2" stroke-width="3" stroke-linecap="round"/>
        ${[
          ["#27c965", "M105 204l-8-116q-2-36 22-59t57-16l42 10-27 181z", 158, 70],
          ["#0e8b50", "M168 204l13-114q3-23 25-24l55-2q20 0 17 23l-19 117z", 228, 108],
          ["#b2f8a4", "M252 206l15-65q8-37 38-37 37 0 37 38 0 24-16 64z", 302, 146],
          ["#66ed8e", "M36 208q1-43 32-66 28-22 67-17 49 5 65 41 10 23 2 42z", 122, 170],
        ].map(([color, body, x, y], i) => `<g class="pf-login-lean" data-x="${x}" data-y="${y}">
          <g class="pf-login-creature" style="--i:${i}">
          <path d="${body}" fill="${color}"/>
          <g class="pf-login-face" transform="translate(${x} ${y})" fill="#062516" stroke="#062516">
            ${[
              '<path d="M1 0Q7 0 19 8Q21 10 17 11L1 6Z" fill="#158148" stroke="none"/>',
              '<path d="M-3-35q-15-3-14-14 13 0 16 12 6-11 17-10-1 11-19 12z" fill="#a4f6a6" stroke="none"/>',
              '<path d="M-21 9h1m2-3h1m2 4h1m28 0h1m2-4h1m2 3h1" fill="none" stroke="#448451" stroke-width="2" stroke-linecap="round"/>',
              '<path d="M-24 7q6-4 9 1m30 0q4-4 9-1" fill="none" stroke="#e9a89f" stroke-width="4" stroke-linecap="round"/>',
            ][i]}
            <g class="pf-login-eyes">
              <g class="pf-login-blink" stroke="none">
                ${[-11, 11].map((eye, side) => `<g class="pf-login-eye${side ? " pf-login-eye-right" : ""}">
                  <ellipse cx="${eye}" rx="6.7" ry="7.3" fill="#f4ffdf"/>
                  <ellipse cx="${eye + .5}" cy=".5" rx="3.8" ry="4.8"/>
                  <circle cx="${eye + 1.8}" cy="-1.4" r="1.55" fill="white"/>
                </g>`).join("")}
              </g>
            </g>
            <path class="pf-login-brows" d="M-17-10q5-5 10-2m14 0q5-3 10 2" fill="none" stroke-width="1.8" stroke-linecap="round"/>
            <path class="pf-login-smile" d="M-5 12q5 5 10 0" fill="none" stroke-width="2" stroke-linecap="round"/>
            <path class="pf-login-grin" d="M-7 9q7 2 14 0q-2 9-7 9t-7-9z"/>
            <path class="pf-login-hush" d="M-2 8q-4 5 1 7q5-1 2-6z"/>
            <path class="pf-login-frown" d="M-4 13q4-5 8 0" fill="none" stroke-width="2.5" stroke-linecap="round"/>
            <path class="pf-login-cheer" d="M-6 10h12q-6 12-12 0z" stroke-linejoin="round"/>
            <path class="pf-login-hum" d="M-2 11q-4 5 1 7q5-1 2-6z"/>
            <ellipse class="pf-login-yawn" cy="16" rx="5" ry="6"/>
            <path class="pf-login-note" d="M18-14v-12l9-3v12m-9 3q-7-3-8 2 1 4 8-2m9-3q-7-3-8 2 1 4 8-2"
              fill="none" stroke="#e7ffbd" stroke-width="2" stroke-linecap="round"/>
          </g>
        </g></g>`).join("")}
      </svg><span class="pf-login-caption"></span>`;
    const host = card.parentElement;
    const form = card.closest("form");
    host.classList.add("pf-login-layout");
    card.classList.add("pf-login-card");
    card.before(scene);

    const labels = {
      idle: tr("Wszyscy gotowi do słuchania.", "Everyone is ready to listen."),
      waiting: tr("Chwila, łączymy się…", "One moment, connecting…"),
      denied: tr("Nie tym razem. Spróbuj jeszcze raz.", "Not this time. Try again."),
      unavailable: tr("Coś przerwało połączenie.", "Something broke the connection."),
      success: tr("Jesteś! Czas na muzykę.", "You’re in! Time for music."),
    };
    function state(value) {
      scene.dataset.state = value;
      scene.querySelector(".pf-login-caption").textContent = labels[value];
    }
    state("idle");
    const svg = scene.querySelector("svg");
    const creatures = [...svg.querySelectorAll(".pf-login-lean")].map(body => ({
      body, x: Number(body.dataset.x), y: Number(body.dataset.y),
    }));
    const listeners = new AbortController();
    let gestureTimer;
    let gestureIndex = 0;
    const gestures = [
      [[0, "stretch"]],
      [[2, "wink"], [3, "nod"]],
      [[1, "hum"]],
      [[3, "hop"]],
      [[0, "peek"], [1, "nod"]],
      [[2, "yawn"]],
      [[1, "sway"]],
    ];
    function clearGestures() {
      for (const { body } of creatures) delete body.dataset.gesture;
    }
    function nextGesture() {
      if (!document.hidden && scene.dataset.state === "idle") {
        for (const [index, gesture] of gestures[gestureIndex++ % gestures.length]) {
          creatures[index].body.dataset.gesture = gesture;
        }
      }
      gestureTimer = setTimeout(() => {
        clearGestures();
        gestureTimer = setTimeout(nextGesture, 650 + Math.random() * 750);
      }, 1600);
    }
    gestureTimer = setTimeout(nextGesture, 650);
    let frame = 0;
    let pointer;
    function aim() {
      frame = 0;
      if (!pointer) return;
      const matrix = svg.getScreenCTM();
      if (!matrix) return;
      const point = pointer.matrixTransform(matrix.inverse());
      creatures.forEach(({ body, x, y }) => {
        const dx = point.x - x;
        const dy = point.y - y;
        const distance = Math.max(38, Math.hypot(dx, dy));
        body.style.setProperty("--look-x", 5 * dx / distance + "px");
        body.style.setProperty("--look-y", 5 * dy / distance + "px");
        body.style.setProperty("--lean", 11 * dx / distance + "deg");
      });
    }
    function scheduleAim() {
      if (!frame) frame = requestAnimationFrame(aim);
    }
    window.addEventListener("pointermove", ({ clientX, clientY, pointerType }) => {
      if (pointerType !== "mouse" && pointerType !== "pen") return;
      pointer = new DOMPoint(clientX, clientY);
      scheduleAim();
    }, { capture: true, passive: true, signal: listeners.signal });
    window.addEventListener("resize", scheduleAim, { signal: listeners.signal });
    window.addEventListener("scroll", scheduleAim, { passive: true, signal: listeners.signal });
    function reactToField(field) {
      scene.dataset.field = form.contains(field) && field.matches('input[name="username"], input[type="password"]')
        ? (field.type === "password" ? "password" : "username") : "";
    }
    reactToField(document.activeElement);
    form.addEventListener("focusin", ({ target }) => reactToField(target), { signal: listeners.signal });
    form.addEventListener("focusout", ({ relatedTarget }) => reactToField(relatedTarget), { signal: listeners.signal });
    form.addEventListener("input", () => {
      if (["denied", "unavailable"].includes(scene.dataset.state)) state("idle");
    }, { signal: listeners.signal });

    const nativeFetch = window.fetch;
    let attempt = 0;
    // Observe only the authentication result. The original request and response go to Navidrome unchanged.
    function observeLogin(input, options) {
      const response = nativeFetch.apply(this, arguments);
      const request = input instanceof Request ? input : null;
      const method = options?.method ?? request?.method;
      if (String(method).toUpperCase() !== "POST" || !card.isConnected) return response;
      let url;
      try { url = new URL(request?.url ?? input, location.href); } catch (_) { return response; }
      if (url.origin !== location.origin || !/\/auth\/(login|createAdmin)$/.test(url.pathname)) return response;
      const current = ++attempt;
      state("waiting");
      response.then((result) => {
        if (current !== attempt) return;
        state(result.ok ? "success" : [401, 403].includes(result.status) ? "denied" : "unavailable");
      }, () => { if (current === attempt) state("unavailable"); });
      return response;
    }
    window.fetch = observeLogin;
    return {
      card,
      dispose(celebrate) {
        attempt++;
        listeners.abort();
        cancelAnimationFrame(frame);
        clearTimeout(gestureTimer);
        clearGestures();
        if (window.fetch === observeLogin) window.fetch = nativeFetch;
        host.classList.remove("pf-login-layout");
        card.classList.remove("pf-login-card");
        if (celebrate && scene.dataset.state === "success") {
          scene.classList.add("pf-login-finale");
          document.body.appendChild(scene);
          setTimeout(() => scene.remove(), 1900);
        } else scene.remove();
      },
    };
  }

  function rebrandLogin() {
    const onLogin = root.dataset.pfRoute === "login";
    const card = onLogin && document.querySelector('#root form input[name="password"]')?.closest(".MuiCard-root");
    if (loginScene && loginScene.card !== card) {
      loginScene.dispose(!onLogin);
      loginScene = null;
    }
    if (!card) return;
    setAttr(card.querySelector('img[alt="logo"]'), "src", UI + "logo.svg");
    if (!loginScene) loginScene = mountLogin(card);
  }

  // ── panel boczny: logo i „Start” nad menu ──
  // Muzyka i podcasty to osobne światy: „Ulubione” zawiera tylko polubioną muzykę, „Podcasty” tylko audycje.
  const NAV = [["start", HOME, tr("Start", "Home"), HOME_ICON], ["ulubione", "#/ulubione", tr("Ulubione", "Liked songs"), HEART_LINE], ["podcasty", "#/podcasty", tr("Podcasty", "Podcasts"), MIC], ["statystyki", "#/statystyki", tr("Statystyki", "Statistics"), CHART], ["wrapped", "#/wrapped", "Wrapped", WRAPPED_ICON]];

  function sidebar() {
    document.querySelectorAll(".MuiDrawer-paper").forEach((paper) => {
      if (!paper.querySelector(".pf-brand")) {
        // react-admin trzyma menu w bloku z position: fixed (pierwsze dziecko panelu) — logo musi
        // trafić do tego bloku, nad menu; wstawione obok niego zostaje pod menu i na nie najeżdża.
        const first = paper.firstElementChild;
        const host = first && getComputedStyle(first).position === "fixed" ? first : paper;
        const brand = document.createElement("a");
        brand.className = "pf-brand";
        brand.href = HOME;
        brand.setAttribute("aria-label", NAME + tr(" — strona startowa", " — home page"));
        brand.innerHTML = LOGO + "<span>" + NAME + "</span>";
        const links = NAV.map(([name, href, label, icon]) => {
          const a = document.createElement("a");
          a.className = "pf-start";
          a.dataset.pfNav = name;
          a.href = href;
          a.innerHTML = icon + "<span>" + label + "</span>";
          return a;
        });
        host.prepend(brand, ...links);
        // zwinięty panel boczny (same ikony): bez napisów
        new ResizeObserver(() => {
          const compact = paper.getBoundingClientRect().width < 120;
          host.querySelectorAll(".pf-brand, .pf-start").forEach((el) => el.classList.toggle("pf-compact", compact));
        }).observe(paper);
      }
      paper.querySelectorAll(".pf-start").forEach((link) => {
        if (link.dataset.pfNav === (root.dataset.pfRoute === "audycja" ? "podcasty" : root.dataset.pfRoute)) setAttr(link, "aria-current", "page");
        else if (link.hasAttribute("aria-current")) link.removeAttribute("aria-current");
      });
    });
  }

  // ── przycisk „Mój gust” i nagłówek z okładki ──
  function gustButton() {
    const toolbar = document.querySelector("header.MuiAppBar-root .MuiToolbar-root");
    if (!toolbar || toolbar.querySelector(".pf-gust")) return;
    const userMenu = Array.from(toolbar.children).find((el) => el.querySelector('button[aria-haspopup="true"]'));
    const link = document.createElement("a");
    link.className = "pf-gust";
    link.href = GUST_URL;
    link.target = "_blank";  // nowa karta — muzyka gra dalej
    link.rel = "noopener";
    link.title = tr("Mój gust — podsumowanie tego, czego słuchasz (otwiera się w nowej karcie)", "My taste — a summary of what you listen to (opens in a new tab)");
    link.innerHTML = SPARKLE + "<span>" + tr("Mój gust", "My taste") + "</span>";
    toolbar.insertBefore(link, userMenu || null);
  }

  function heroCover() {
    if (!/-show$/.test(root.dataset.pfRoute || "")) return;
    const card = document.querySelector("#main-content .MuiCard-root");
    const img = card && card.querySelector("img");
    const value = img && img.currentSrc ? `url("${img.currentSrc}")` : "";
    if (card && value && card.style.getPropertyValue("--pf-hero") !== value) {
      card.classList.add("pf-hero");
      card.style.setProperty("--pf-hero", value);
    }
  }

  // ── rzeczywista jakość dźwięku na pasku odtwarzania (jak „Bezstratna” w Spotify, ale z liczbami) ──
  // Trzy źródła: dane pliku (getSong), analiza widma pliku (spectrum.py w kontenerze beets, przez
  // /piterfy-api/quality — wykrywa FLAC-i zrobione z MP3 i podbite MP3) oraz decyzja serwera o transkodowaniu
  // z ukrytej plakietki Navidrome („FLAC → OPUS 128”), którą Navidrome rysuje tylko na szerokim ekranie.
  const API = "/piterfy-api/";
  const LOSSLESS = new Set(["flac", "alac", "wav", "aif", "aiff", "ape", "wv", "tta", "dsf", "dff"]);
  const WAVES = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round">' +
    '<path d="M4 10v4M8 7v10M12 4v16M16 7v10M20 10v4"></path></svg>';
  const WARN = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">' +
    '<path d="M12 4l9 16H3z"></path><path d="M12 10v4M12 17v.5"></path></svg>';
  const quality = { src: "", song: null, spectrum: undefined, details: null };
  const khz = (hz) => (hz / 1000).toLocaleString(tr("pl-PL", "en-GB"), { maximumFractionDigits: 1 });

  function playingTrack() {
    const audio = document.querySelector("audio.music-player-audio, .react-jinke-music-player-main audio");
    const src = audio && audio.getAttribute("src");
    if (!src) return null;
    const url = new URL(src, location.href);
    const id = url.searchParams.get("id") || url.searchParams.get("mediaId");
    return id ? { id: id, src: src } : null;
  }

  function serverTranscoding() {
    const chip = document.querySelector(".react-jinke-music-player-main .audio-title .MuiChip-label");
    if (!chip) return undefined;  // nie wiadomo (wąski ekran)
    const m = chip.textContent.match(/→\s*(\S+)(?:\s+(\d+))?/);
    return m ? { codec: m[1], kbps: Number(m[2]) || 0 } : null;
  }

  function tier(kbps, codec) {
    const effective = kbps * (/opus|aac|m4a|mp4|ogg|vorbis/i.test(codec) ? 1.5 : 1);  // nowsze kodeki brzmią lepiej przy tym samym bitrate
    return effective >= 256 ? tr("Bardzo wysoka", "Very high") : effective >= 160 ? tr("Wysoka", "High") : effective >= 96 ? tr("Normalna", "Normal") : tr("Niska", "Low");
  }

  // s — dane pliku z getSong, spec — analiza widma (null: brak, {analyzed:false}: jeszcze trwa),
  // target — transkodowanie przez serwer (null: brak, undefined: nie wiadomo)
  function describeQuality(s, spec, target) {
    const fmt = String(s.suffix || "").toLowerCase();
    const codec = fmt.toUpperCase();
    const lossless = LOSSLESS.has(fmt) || (/^(m4a|mp4)$/.test(fmt) && s.bitRate >= 500);  // ALAC w kontenerze m4a
    const rate = s.samplingRate ? khz(s.samplingRate) : "";
    const verdict = spec && spec.verdict;
    const cut = spec && spec.cutoff ? khz(spec.cutoff) + " kHz" : "";
    let text = lossless ? codec + " " + (s.bitDepth ? s.bitDepth + "/" : "") + rate : codec + (s.bitRate ? " " + s.bitRate : "");
    let label, kind = lossless ? "lossless" : "lossy", warn = "", note = "";

    if (verdict === "fake" || verdict === "transcoded") {
      kind = "fake";
      warn = "≈ MP3 " + spec.source_kbps;
      label = tier(spec.source_kbps, "mp3") + tr(" — fałszywa kopia", " — fake copy");
      note = verdict === "fake"
        ? tr("Dźwięk urywa się na " + cut + " — to MP3 ok. " + spec.source_kbps + " kb/s zapisane jako " + codec + ", nie prawdziwy plik bezstratny.",
          "The sound cuts off at " + cut + " — this is an MP3 of about " + spec.source_kbps + " kb/s saved as " + codec + ", not a true lossless file.")
        : tr("Dźwięk urywa się na " + cut + " — to MP3 podbite z ok. " + spec.source_kbps + " kb/s, brzmi jak ten niższy bitrate.",
          "The sound cuts off at " + cut + " — this MP3 was upscaled from about " + spec.source_kbps + " kb/s and sounds like that lower bitrate.");
    } else if (verdict === "suspect") {
      kind = "doubt";
      warn = "≈ MP3 320?";
      label = tr("Bezstratna? — niepewne", "Lossless? — uncertain");
      note = tr("Dźwięk urywa się na " + cut + " — możliwe źródło MP3 320 albo po prostu taki mastering. Różnicy raczej nie usłyszysz.",
        "The sound cuts off at " + cut + " — the source may be a 320 MP3, or it was simply mastered that way. You are unlikely to hear a difference.");
    } else if (verdict === "upsampled") {
      kind = "doubt";
      warn = "≈ CD";
      label = tr("Bezstratna (jakość CD, nie hi-res)", "Lossless (CD quality, not hi-res)");
      note = tr("Dźwięk urywa się na " + cut + " — ten „hi-res” zrobiono z płyty CD (16 bit / 44,1 kHz).",
        "The sound cuts off at " + cut + " — this “hi-res” file was made from a CD (16 bit / 44.1 kHz).");
    } else {
      const hires = (s.bitDepth || 0) >= 24 || (s.samplingRate || 0) > 48000;
      label = lossless ? (hires ? tr("Hi-Res bezstratna", "Hi-Res lossless") : tr("Bezstratna", "Lossless")) : tier(s.bitRate || 0, codec);
      note = !spec || spec.podcast ? "" : !spec.analyzed ? tr("Analiza widma jeszcze trwa — nowe pliki są sprawdzane w ciągu kilku minut.", "The spectrum is still being analysed — new files are checked within a few minutes.")
        : lossless ? tr("Analiza widma: pełne pasmo" + (cut ? " (do " + cut + ")" : "") + " — prawdziwa jakość bezstratna.",
          "Spectrum analysis: full range" + (cut ? " (up to " + cut + ")" : "") + " — true lossless quality.")
        : tr("Analiza widma: pasmo" + (cut ? " do " + cut : " pełne") + " — zgodne z bitrate, bez podbijania.",
          "Spectrum analysis: " + (cut ? "range up to " + cut : "full range") + " — matches the bitrate, not upscaled.");
    }

    let playback = target === undefined ? "" : tr("Grasz oryginalny plik, bez transkodowania.", "You are playing the original file, without transcoding.");
    if (target) {  // to, co faktycznie słyszysz, wyznacza transkodowanie
      text = target.codec.toUpperCase() + (target.kbps ? " " + target.kbps : "");
      playback = tr("Serwer transkoduje z " + codec + " do ", "The server is transcoding from " + codec + " to ") + target.codec.toUpperCase() +
        (target.kbps ? " " + target.kbps + " kb/s" : "") + ".";
      if (!LOSSLESS.has(target.codec.toLowerCase())) {
        kind = kind === "fake" ? "fake" : "lossy";
        if (kind !== "fake") label = tier(target.kbps, target.codec);
      }
    }
    const file = [codec, s.bitDepth ? s.bitDepth + " bit" : "", rate ? rate + " kHz" : "",
      { 1: "mono", 2: "stereo" }[s.channelCount] || (s.channelCount ? s.channelCount + tr(" kanały", " channels") : ""),
      s.bitRate ? s.bitRate.toLocaleString(tr("pl-PL", "en-GB")) + " kb/s" : ""].filter(Boolean).join(" · ");
    return { text: text, warn: warn, kind: kind, label: label, file: file, note: note, playback: playback };
  }

  function qualityBadge() {
    const track = playingTrack();
    const artist = document.querySelector(".react-jinke-music-player-main .songArtist");
    let badge = document.querySelector(".pf-quality");
    if (track && track.src !== quality.src) {
      quality.src = track.src;
      quality.song = null;
      quality.spectrum = undefined;
      const src = track.src;
      subsonic("getSong", { id: track.id }).then((r) => {
        if (quality.src === src) { quality.song = r.song || null; update(); }
      });
      fetch(API + "quality/" + encodeURIComponent(track.id), {
        headers: { "X-ND-Authorization": "Bearer " + (localStorage.getItem("token") || "") },
      }).then((r) => (r.ok ? r.json() : null)).catch(() => null).then((spec) => {
        if (quality.src === src) { quality.spectrum = spec; update(); }
      });
    }
    if (!track || !artist || !quality.song) {
      if (badge) badge.remove();
      return;
    }
    const q = describeQuality(quality.song, quality.spectrum, serverTranscoding());
    quality.details = q;
    if (!badge || badge.nextSibling !== artist) {  // nowy tytuł od Navidrome — wstawiamy plakietkę od nowa
      if (badge) badge.remove();
      badge = document.createElement("span");
      badge.className = "pf-quality";
      badge.setAttribute("role", "button");
      badge.tabIndex = 0;
      artist.parentNode.insertBefore(badge, artist);
    }
    const html = (q.kind === "lossless" ? WAVES : q.kind === "lossy" ? "" : WARN) + "<span>" + esc(q.text) + "</span>" +
      (q.warn ? '<span class="pf-q-warn">' + esc(q.warn) + "</span>" : "");
    if (badge.dataset.html !== html) {
      badge.dataset.html = html;
      badge.innerHTML = html;
      badge.className = "pf-quality pf-q-" + q.kind;
    }
    setAttr(badge, "aria-label", [tr("Jakość: ", "Quality: ") + q.text + (q.warn ? " (" + q.warn + ")" : "") + ", " + q.label + ".",
      q.note, q.playback].filter(Boolean).join(" "));
  }

  // Szczegóły jakości w dymku nad plakietką (dymek w <body>, bo pasek odtwarzania przycina to, co z niego wystaje).
  function showQuality(badge) {
    let pop = document.querySelector(".pf-quality-pop");
    if (!pop) {
      pop = document.createElement("div");
      pop.className = "pf-quality-pop";
      pop.setAttribute("role", "tooltip");
      document.body.appendChild(pop);
    }
    const q = quality.details;
    if (!q) return;
    pop.innerHTML = "<b>" + esc(q.label) + "</b><span>" + esc(q.file) + "</span>" +
      [q.note, q.playback].filter(Boolean).map((line) => "<span>" + esc(line) + "</span>").join("");
    pop.className = "pf-quality-pop pf-q-" + q.kind;
    pop.classList.add("pf-show");  // najpierw widoczny — dopiero wtedy ma wymiary
    const r = badge.getBoundingClientRect();
    pop.style.left = Math.max(8, Math.min(r.left, innerWidth - pop.offsetWidth - 8)) + "px";
    pop.style.top = r.top - pop.offsetHeight - 10 + "px";
  }

  function hideQuality() {
    const pop = document.querySelector(".pf-quality-pop");
    if (pop) pop.classList.remove("pf-show");
  }

  document.addEventListener("mouseover", (e) => {
    const badge = e.target.closest && e.target.closest(".pf-quality");
    if (badge) showQuality(badge); else hideQuality();
  });
  document.addEventListener("focusin", (e) => { if (e.target.classList && e.target.classList.contains("pf-quality")) showQuality(e.target); });
  document.addEventListener("focusout", hideQuality);
  document.addEventListener("click", (e) => {
    // plakietka siedzi w linku do albumu — kliknięcie ma pokazać szczegóły, a nie przejść do albumu
    const badge = e.target.closest && e.target.closest(".pf-quality");
    if (!badge) return;
    e.preventDefault();
    e.stopPropagation();
    showQuality(badge);
  }, true);

  // ── inteligentne odtwarzanie (jak w Spotify) ──
  // Co SMART_EVERY utworów wstawia jako następny jeden polecony utwór, a gdy kolejka się kończy, dokłada
  // kolejne — muzyka gra dalej. Polecenia: getSimilarSongs2 (podobni wykonawcy z Last.fm, utwory z Twojej
  // biblioteki). Do kolejki dokładamy tymi samymi akcjami, których Navidrome używa w menu „Odtwórz następne”
  // i „Dodaj do kolejki”, przez jego magazyn stanu (Redux) wyciągnięty z drzewa Reacta.
  const SMART_EVERY = 3;
  const SMART_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<path d="M3 17h3.5c2 0 3-1 4.2-2.7l2.6-3.6C14.5 9 15.5 8 17.5 8H21M18 5l3 3-3 3M3 7h3.5c1.4 0 2.3.5 3.1 1.4M21 16h-3.5c-1.3 0-2.2-.4-3-1.2M18 13l3 3-3 3"></path>' +
    '<path d="M6.5 1.5l.7 1.8 1.8.7-1.8.7-.7 1.8-.7-1.8L4 4l1.8-.7z" fill="currentColor" stroke-width="1"></path></svg>';
  const smart = { on: false, store: null, uuid: null, played: 0, busy: false, memory: {}, history: [], added: new Set(),
    listens: { skipped: {}, artists: {} }, outcomes: [] };  // pominięcia i dosłuchania (osobno dla każdego konta), wyniki poleconych
  const memoryNow = () => Date.now();
  const listensKey = () => "pf-smart-listens:" + (localStorage.getItem("username") || "");
  try {
    smart.on = localStorage.getItem("pf-smart") === "1";
    smart.listens = JSON.parse(localStorage.getItem(listensKey()) || "null") || smart.listens;
    smart.outcomes = (JSON.parse(localStorage.getItem("pf-smart-outcomes") || "[]") || []).slice(-6);
    smart.memory = JSON.parse(localStorage.getItem("pf-smart-memory") || "{}") || {};
    smart.history = JSON.parse(localStorage.getItem("pf-smart-history") || "[]") || [];
    JSON.parse(localStorage.getItem("pf-smart-added") || "[]").forEach((id) => smart.added.add(id));  // znacznik „✦ Polecane”
  } catch (e) { /* bez localStorage działa do odświeżenia strony */ }
  function saveSmart() {
    try {
      localStorage.setItem("pf-smart-memory", JSON.stringify(smart.memory));
      localStorage.setItem("pf-smart-history", JSON.stringify(smart.history.slice(0, 12)));
      localStorage.setItem("pf-smart-added", JSON.stringify(Array.from(smart.added).slice(-300)));
      localStorage.setItem(listensKey(), JSON.stringify(smart.listens));
      localStorage.setItem("pf-smart-outcomes", JSON.stringify(smart.outcomes.slice(-6)));
    } catch (e) { /* trudno */ }
  }
  const smartCore = () => (window.PiterfyLibrary && window.PiterfyLibrary.smart) || null;
  // „Dlaczego to polecone?”: powody poleconych utworów ([[id, tekst]], najnowsze 200) w localStorage; czyta je why.js przez PiterfySmart.reason
  const REASONS_KEY = "pf-smart-reasons";
  let smartReasons = [];
  try { smartReasons = JSON.parse(localStorage.getItem(REASONS_KEY) || "[]") || []; } catch (e) { smartReasons = []; }
  function rememberReasons(entries) {
    const why = window.PiterfyWhyCore;
    if (!why || !entries.length) return;
    smartReasons = why.remember(smartReasons, entries);
    try { localStorage.setItem(REASONS_KEY, JSON.stringify(smartReasons)); } catch (e) { /* bez zapisu działa do odświeżenia strony */ }
  }
  const slim =(s) => ({ id: s.id || s.trackId, artist: s.artist || "", artistId: s.artistId || "", title: s.title || "", genre: s.genre || "" });

  function reduxStore() {
    // Provider z react-redux trzyma magazyn w props — szukamy go w drzewie od korzenia aplikacji.
    if (smart.store) return smart.store;
    const el = document.getElementById("root");
    if (!el) return null;
    const container = el._reactRootContainer;
    const key = Object.keys(el).find((k) => k.startsWith("__reactContainer$"));
    const stack = [container ? (container._internalRoot || container).current : key && el[key]];
    for (let n = 0; stack.length && n < 20000; n++) {
      const fiber = stack.pop();
      if (!fiber) continue;
      const store = fiber.memoizedProps && fiber.memoizedProps.store;
      if (store && typeof store.dispatch === "function" && typeof store.getState === "function" && store.getState().player) {
        return (smart.store = store);
      }
      if (fiber.sibling) stack.push(fiber.sibling);
      if (fiber.child) stack.push(fiber.child);
    }
    return null;
  }

  async function songRecords(songs) {
    // pełne rekordy z natywnego API Navidrome — takie same, jakie Navidrome sam wrzuca do kolejki
    try {
      const r = await fetch("/api/song?" + songs.map((s) => "id=" + encodeURIComponent(s.id)).join("&"), {
        headers: { "X-ND-Authorization": "Bearer " + (localStorage.getItem("token") || "") },
      });
      const records = r.ok ? await r.json() : [];
      if (Array.isArray(records) && records.length) return records;
    } catch (e) { /* niżej zapas */ }
    return songs;  // zapas: dane z API Subsonic też wystarczą odtwarzaczowi
  }

  async function recommendLegacy(player, count) {
    const current = (player.current && player.current.song) || {};
    const inQueue = new Set(player.queue.map((item) => item.trackId));
    const fresh = (songs) => songs.filter((s) => s && s.id && !inQueue.has(s.id) && !smart.memory[s.id] && !s.missing &&
      s.genre !== "Podcast" && !/(^|\/)Podcasty\//.test(s.path || ""));  // polecamy muzykę, nie odcinki audycji
    let songs = [];
    if (current.artistId) {
      songs = fresh(((await subsonic("getSimilarSongs2", { id: current.artistId, count: 50 })).similarSongs2 || {}).song || []);
    }
    if (songs.length < count && current.id) {
      songs = songs.concat(fresh(((await subsonic("getSimilarSongs", { id: current.id, count: 50 })).similarSongs || {}).song || []));
    }
    if (songs.length < count) {  // ostatnia deska ratunku: coś losowego z biblioteki
      songs = songs.concat(fresh(((await subsonic("getRandomSongs", { size: 30 })).randomSongs || {}).song || []));
    }
    // jak w Spotify: raczej inni wykonawcy niż ten, który właśnie gra; bez powtórek
    const other = songs.filter((s) => s.artist !== current.artist);
    const pool = (other.length >= count ? other : songs).filter((s, i, all) => all.findIndex((x) => x.id === s.id) === i);
    for (let i = pool.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [pool[i], pool[j]] = [pool[j], pool[i]];
    }
    const ranked = window.PiterfyLibrary ? await window.PiterfyLibrary.rankSongs(pool).catch(() => pool) : pool;
    return songRecords(ranked.slice(0, count));
  }

  /** Ostatnio grane (najnowsze pierwsze): z kolejki Navidrome i z pamięci między sesjami. */
  function playedHistory(player) {
    const queue = player.queue || [];
    const at = queue.findIndex((item) => item.uuid === (player.current || {}).uuid);
    const fromQueue = at < 0 ? [] : queue.slice(Math.max(0, at - 7), at + 1).reverse().map((item) => item.song).filter(Boolean);
    const seen = new Set();
    return fromQueue.concat(smart.history).filter((s) => {
      const id = s && (s.id || s.trackId);
      if (!id || seen.has(id)) return false;
      seen.add(id);
      return true;
    }).slice(0, 14);
  }

  const isMusic = (s) => s && s.id && !s.missing && s.genre !== "Podcast" && !/(^|\/)Podcasty\//.test(s.path || "");

  // ── odsłuchy: pominięcie to ręczna zmiana utworu przed min(30 s, 20 % utworu), dosłuchany to koniec albo ≥ 80 % ──
  // Słuchamy zdarzeń <audio> (timeupdate, ended) na poziomie dokumentu; odegrany czas to suma ciągłych przyrostów, więc
  // przewinięcie nie liczy się jako odsłuchane. Powtórzenie tego samego utworu (to samo id) nie zamyka odsłuchu.
  const listening = { id: "", song: null, music: false, played: 0, last: 0, duration: 0, ended: false };
  function audioTrackId(audio) {
    const src = audio && audio.getAttribute("src");
    if (!src) return "";
    const url = new URL(src, location.href);
    return url.searchParams.get("id") || url.searchParams.get("mediaId") || "";
  }
  function listenResolve() {
    if (!listening.id || listening.song) return;
    const current = smart.store && smart.store.getState().player.current;
    const full = current && current.song;
    if (full && String(full.id || current.trackId) === listening.id) {
      listening.song = slim(Object.assign({}, full, { id: listening.id }));
      listening.music = !!isMusic(Object.assign({}, full, { id: listening.id }));
      return;
    }
    const known = smart.history.find((s) => s.id === listening.id);
    if (known) { listening.song = known; listening.music = isMusic(known) !== false; }
  }
  function listenFinish() {
    const l = Object.assign({}, listening);
    Object.assign(listening, { id: "", song: null, music: false, played: 0, last: 0, duration: 0, ended: false });
    const core = smartCore();
    if (!core || !l.id || !l.song || !l.music) return;  // tylko muzyka znana z nazwy wykonawcy (bez audycji i radia)
    const rec = { id: l.id, artist: l.song.artist, playedMs: Math.round(l.played), durationMs: Math.round(l.duration), endedBy: l.ended ? "auto" : "manual" };
    smart.listens = core.recordListen(smart.listens, rec, memoryNow());
    if (smart.added.has(l.id)) smart.outcomes = smart.outcomes.concat(core.classify(rec)).slice(-6);  // jak przyjęto polecone
    saveSmart();
  }
  document.addEventListener("timeupdate", (e) => {
    try {
      const audio = e.target;
      if (!audio || audio.tagName !== "AUDIO") return;
      const id = audioTrackId(audio);
      if (!id) return;
      if (id !== listening.id) {
        listenFinish();
        listening.id = id;
        listenResolve();
      }
      const time = audio.currentTime || 0;
      if (audio.duration && isFinite(audio.duration)) listening.duration = audio.duration * 1000;
      const step = time - listening.last;
      if (step > 0 && step < 2) listening.played += step * 1000;
      listening.last = time;
    } catch (err) { /* śledzenie odsłuchów nigdy nie psuje strony */ }
  }, true);
  document.addEventListener("ended", (e) => {
    try {
      const audio = e.target;
      if (audio && audio.tagName === "AUDIO" && audioTrackId(audio) === listening.id) listening.ended = true;
    } catch (err) { /* jak wyżej */ }
  }, true);
  const smartEvery = () => { const core = smartCore(); return core ? core.nextEvery(smart.outcomes) : SMART_EVERY; };
  const skippedNow = () => { const core = smartCore(); return core ? core.skippedIds(smart.listens, memoryNow()) : new Set(); };

  // Małe API dla why.js („Dlaczego to polecone?”): powód z doboru, czy utwór dorzuciło inteligentne odtwarzanie i „Mniej takich”.
  // dislike(id, artist) zapisuje silny, odwracalny sygnał (wykonawca ×0,15 przez 14 dni, utwór ukryty na 30 dni) i zwraca funkcję cofnięcia.
  window.PiterfySmart = {
    reason: (id) => { const why = window.PiterfyWhyCore; return why ? why.lookup(smartReasons, id) : null; },
    recommended: (id) => smart.added.has(id),
    dislike: (id, artist) => {
      const core = smartCore();
      if (!core || !core.dislike || !id) return null;
      const before = JSON.parse(JSON.stringify(smart.listens));
      smart.listens = core.dislike(smart.listens, { id: id, artist: artist || "" }, memoryNow());
      saveSmart();
      return () => { smart.listens = before; saveSmart(); };
    },
  };

  async function recommend(player, count) {
    const core = smartCore();
    if (!core) return recommendLegacy(player, count);
    const history = playedHistory(player).map((s) => Object.assign({}, s, { id: s.id || s.trackId }));
    const current = history[0] || {};
    const seeds = core.seeds(history, 4, skippedNow());  // pominięte utwory nie są wzorami
    // podobne utwory pytamy u kilku ostatnich wykonawców i utworów, nie tylko u bieżącego
    const calls = [], callSources = [];  // callSources[i]: od jakiego wzoru pochodzi lista z calls[i] („Dlaczego to polecone?”)
    seeds.forEach((seed, i) => {
      if (seed.artistId) { calls.push(subsonic("getSimilarSongs2", { id: seed.artistId, count: i === 0 ? 50 : 30 })); callSources.push({ kind: "artist", seed: slim(seed) }); }
      if (i < 2 && seed.id) { calls.push(subsonic("getSimilarSongs", { id: seed.id, count: 30 })); callSources.push({ kind: "track", seed: slim(seed) }); }
    });
    const lists = (await Promise.all(calls)).map((r) => ((r.similarSongs2 || r.similarSongs || {}).song || []).filter(isMusic));
    const whyCore = window.PiterfyWhyCore;
    const whySources = whyCore ? whyCore.firstSources(lists, callSources) : new Map();
    let rows = core.merge(lists);
    if (rows.length < count * 4) {  // mało podobnych: dołóż utwory z tego samego gatunku i trochę losowych
      const extra = [], extraSources = [];
      if (current.genre) { extra.push(subsonic("getRandomSongs", { size: 40, genre: current.genre })); extraSources.push({ kind: "genre", seed: { genre: current.genre } }); }
      extra.push(subsonic("getRandomSongs", { size: 30 })); extraSources.push({ kind: "random", seed: {} });
      const more = (await Promise.all(extra)).map((r) => ((r.randomSongs || {}).song || []).filter(isMusic));
      if (whyCore) whyCore.firstSources(more, extraSources).forEach((source, id) => { if (!whySources.has(id)) whySources.set(id, source); });
      const have = new Set(rows.map((r) => r.song.id));
      rows = rows.concat(core.merge(more).filter((r) => !have.has(r.song.id)).map((r) => Object.assign(r, { hits: 0.5 })));
    }
    const lib = window.PiterfyLibrary;
    if (lib && lib.rankSongs && rows.length) {  // ranking gustu: odrzuca „mniej takich”, premiuje lubiane
      try {
        const ranked = await lib.rankSongs(rows.map((r) => r.song));
        const order = new Map(ranked.map((s, i) => [s.id, i]));
        rows = rows.filter((r) => order.has(r.song.id)).map((r) => Object.assign(r, { rank: order.get(r.song.id) }));
      } catch (e) { /* bez rankingu też działa */ }
    }
    // „płynność”: kandydaci o energii, tempie i tonacji bliskiej ostatniemu utworowi dostają premię (dj-flow.js; ustawienie pf-smart-flow,
    // bez cech z serwera albo w trybie Lite wybór jest taki jak dotąd)
    let flow = null;
    try { if (window.PiterfyFlow && history[0]) flow = await window.PiterfyFlow.flowFor(rows.map((r) => r.song), history[0]); } catch (e) { flow = null; }
    const picked = core.pick({
      candidates: rows, history, queue: player.queue.map((item) => item.trackId),
      recent: core.recentIds(smart.memory), count, exploration: lib && lib.exploration ? lib.exploration() : 50,
      listens: smart.listens, now: memoryNow(), flow,
    });
    if (whyCore) rememberReasons(whyCore.reasonsFor(picked, whySources));  // powód widać w „Teraz gra” („Dlaczego to polecone?”)
    return songRecords(picked);
  }

  async function smartAdd(store, type, count) {
    if (smart.busy) return false;
    smart.busy = true;
    try {
      const songs = await recommend(store.getState().player, count);
      if (!songs.length) return false;
      const data = {};
      songs.forEach((s) => { data[s.id] = s; smart.added.add(s.id); });
      const core = smartCore();
      smart.memory = core ? core.remember(smart.memory, songs.map((s) => s.id), memoryNow()) : smart.memory;
      saveSmart();
      store.dispatch({ type: type, data: data });
      return true;
    } finally {
      smart.busy = false;
    }
  }

  // ── nowe utwory spoza serwera: tryb „radio” w Piterfy DJ pobiera w tle podobne i oddaje je do kolejki ──
  // Serwer szuka podobnych (Last.fm/Deezer), ściąga je przez slskd i dopiero zaindeksowane utwory trafiają do bloku.
  // Dokładamy je po jednym, co kilka utworów, żeby nowość nie wyparła reszty muzyki.
  const radio = { lastStart: 0, lastGet: 0, busy: false, pending: [], since: 0 };

  async function radioRequest(body) {
    const response = await fetch("/piterfy-api/connect/dj", {
      method: "POST", cache: "no-store",
      headers: { "Content-Type": "application/json", "X-ND-Authorization": "Bearer " + (localStorage.getItem("token") || "") },
      body: JSON.stringify(Object.assign({ mode: "radio", device: window.PiterfyPlayback && window.PiterfyPlayback.deviceId && window.PiterfyPlayback.deviceId() }, body)),
      signal: AbortSignal.timeout(12000),
    });
    if (!response.ok) throw new Error("radio " + response.status);
    return response.json();
  }

  async function radioTick(store, force) {
    if (!smart.on || radio.busy || (window.PiterfyPlayback && window.PiterfyPlayback.current && (window.PiterfyPlayback.current() || {}).remote)) return;
    const now = Date.now();
    const refresh = force || now - radio.lastStart > 240000;
    if (!refresh && now - radio.lastGet < 45000) return;
    radio.busy = true;
    try {
      const core = smartCore();
      const history = playedHistory(store.getState().player);
      const seeds = (core ? core.seeds(history, 5, skippedNow()) : history.slice(0, 5)).map(slim).filter((s) => s.artist && s.title);
      if (!seeds.length) return;
      let state;
      if (refresh) {
        const lib = window.PiterfyLibrary;
        state = await radioRequest({ action: "start", seeds: seeds, exploration: lib && lib.exploration ? lib.exploration() : 50 });
        radio.lastStart = now;
      } else {
        state = await radioRequest({ action: "get" });
      }
      radio.lastGet = now;
      const block = (state.blocks || []).find((b) => b.ready !== false && !b.consumed && b.id !== state.currentBlock
        && b.source === "discovery" && (b.tracks || []).length);
      if (!block) return;
      await radioRequest({ action: "select", session: state.id, block: block.id });
      const skipped = skippedNow();
      const fresh = block.tracks.filter((s) => s && s.id && !smart.memory[s.id] && !skipped.has(s.id) && Number(s.userRating) !== 1 && isMusic(s));
      if (fresh.length) {
        radio.pending.push.apply(radio.pending, fresh);
        radio.since = 2;  // pierwszy nowy utwór od razu jako następny
        toast(tr("Znalazłem " + fresh.length + " nowych podobnych utworów — dorzucę je do kolejki",
          "Found " + fresh.length + (fresh.length === 1 ? " new similar song — adding it to the queue" : " new similar songs — adding them to the queue")));
      }
    } catch (e) { /* serwer niedostępny albo odtwarzanie na innym urządzeniu — spróbujemy za chwilę */ }
    finally { radio.busy = false; }
  }

  async function radioInject(store) {
    const track = radio.pending.shift();
    if (!track) return false;
    const records = await songRecords([track]);
    const record = records[0] || track;
    const data = {};
    data[record.id || track.id] = record;
    smart.added.add(track.id);
    const core = smartCore();
    smart.memory = core ? core.remember(smart.memory, [track.id], memoryNow()) : smart.memory;
    saveSmart();
    store.dispatch({ type: "PLAYER_PLAY_NEXT", data: data });
    toast(tr("Nowość na serwerze: ", "New on the server: ") + (track.artist || "") + " — " + (track.title || ""));
    return true;
  }

  function radioStop() {
    radio.pending = [];
    radio.lastStart = radio.lastGet = 0;
    radioRequest({ action: "stop" }).catch(() => {});
  }

  // Powtarzanie jednego utworu trwa do ręcznej zmiany utworu: zwykłe powtórzenie zostawia ten sam wpis kolejki (uuid),
  // a następny, poprzedni albo wybór z kolejki zmienia go, więc wtedy wracamy do trybu „po kolei” (powtarzanie wyłączone).
  let repeatSeen = null;
  function repeatOneReset() {
    const store = reduxStore();
    const player = store && store.getState().player;
    const uuid = player && player.current && player.current.uuid;
    if (!uuid) return;
    const before = repeatSeen;
    repeatSeen = uuid;
    if (before && before !== uuid && player.mode === "singleLoop") {
      store.dispatch({ type: "PLAYER_SET_MODE", data: { mode: "order" } });
    }
  }

  function smartPlay() {
    repeatOneReset();
    listenResolve();  // dopowiada utwór bieżącego odsłuchu, gdy magazyn odtwarzacza wskoczył po pierwszym timeupdate
    smartButton();
    repeatButton();
    recommendedMark();
    if (!smart.on) return;
    const store = reduxStore();
    const player = store && store.getState().player;
    const current = player && player.current;
    if (!current || !current.uuid || current.uuid === smart.uuid || !player.queue.length) return;
    smart.uuid = current.uuid;
    const index = player.queue.findIndex((item) => item.uuid === current.uuid);
    // ostatnio grane trzymamy między sesjami: kolejny „start” nie zaczyna od zera
    if (current.song && (current.song.id || current.trackId)) {
      const entry = slim(Object.assign({}, current.song, { id: current.song.id || current.trackId }));
      smart.history = [entry].concat(smart.history.filter((s) => s.id !== entry.id)).slice(0, 12);
      const core = smartCore();
      if (core) smart.memory = core.remember(smart.memory, [entry.id], memoryNow());
      saveSmart();
    }
    smart.played += 1;
    radio.since += 1;
    radioTick(store, false);
    if (radio.pending.length && radio.since >= 3) {
      radio.since = 0;
      radioInject(store).catch(() => {});
      return;  // w tym kroku wystarczy jedna nowość
    }
    if (index >= player.queue.length - 2) {
      smartAdd(store, "PLAYER_ADD_TRACKS", 5);  // kolejka się kończy — gramy dalej
    } else if (smart.played >= smartEvery()) {  // co ile utworów polecony: 5, gdy pomijasz polecone, 2, gdy je dosłuchujesz, inaczej 3
      smart.played = 0;
      smartAdd(store, "PLAYER_PLAY_NEXT", 1);   // polecony utwór jako następny
    }
  }
  setInterval(() => {
    if (!smart.on) return;
    const store = reduxStore();
    if (store) radioTick(store, false);
  }, 60000);

  function smartButton() {
    const content = document.querySelector(".react-jinke-music-player-main .music-player-panel .player-content");
    if (!content) return;
    let button = content.querySelector(".pf-smart");
    if (!button) {
      button = document.createElement("span");
      button.className = "group pf-smart";
      button.setAttribute("role", "button");
      button.tabIndex = 0;
      button.innerHTML = SMART_ICON;
      const toggle = (e) => {
        e.preventDefault();
        e.stopPropagation();
        smart.on = !smart.on;
        try { localStorage.setItem("pf-smart", smart.on ? "1" : "0"); } catch (err) { /* trudno */ }
        smart.uuid = null;
        smart.played = 0;
        toast(smart.on ? tr("Inteligentne odtwarzanie włączone — dobieram różnorodnie z Twojej biblioteki, a w tle sprowadzam nowe podobne utwory", "Smart playback is on — a varied mix from your library, with new similar songs fetched in the background")
          : tr("Inteligentne odtwarzanie wyłączone", "Smart playback is off"));
        if (!smart.on) radioStop();
        else { button.classList.remove("pf-pop"); void button.offsetWidth; button.classList.add("pf-pop"); }
        if (smart.on) {
          const store = reduxStore();
          const player = store && store.getState().player;
          const index = player ? player.queue.findIndex((item) => item.uuid === (player.current || {}).uuid) : -1;
          if (store && index >= player.queue.length - 2) smartAdd(store, "PLAYER_ADD_TRACKS", 5);
          if (store) radioTick(store, true);
        }
        smartButton();
      };
      button.addEventListener("click", toggle);
      button.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") toggle(e); });
      const loop = content.querySelector(".loop-btn");
      content.insertBefore(button, loop && loop.parentNode === content ? loop : null);
    }
    button.classList.toggle("pf-on", smart.on);
    setAttr(button, "aria-pressed", String(smart.on));
    setAttr(button, "title", smart.on ? tr("Inteligentne odtwarzanie: włączone", "Smart playback: on") : tr("Inteligentne odtwarzanie: różnorodne podobne utwory, także nowe spoza serwera, i gra dalej po końcu kolejki", "Smart playback: a variety of similar songs, including new ones from outside the server, and music that goes on after the queue ends"));
  }

  // ── przycisk powtarzania (jak w Spotify: wyłączone → wszystko → jeden utwór) ──
  // Własny przełącznik trybu odtwarzania Navidrome jest mało czytelny (w trybie „po kolei” to ikona listy).
  // Zmieniamy ten sam tryb (player.mode w magazynie Navidrome), więc oba przyciski zawsze się zgadzają.
  const REPEAT_ICON = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
    '<path d="M17 2l4 4-4 4"></path><path d="M3 11V9a3 3 0 0 1 3-3h15"></path><path d="M7 22l-4-4 4-4"></path><path d="M21 13v2a3 3 0 0 1-3 3H3"></path></svg>';
  const REPEAT_STATES = {
    order: { next: "orderLoop", on: false, title: tr("Powtarzanie: wyłączone", "Repeat: off") },
    shufflePlay: { next: "orderLoop", on: false, title: tr("Powtarzanie: wyłączone (losowe odtwarzanie)", "Repeat: off (shuffle)") },
    orderLoop: { next: "singleLoop", on: true, title: tr("Powtarzanie: cała kolejka", "Repeat: whole queue") },
    singleLoop: { next: "order", on: true, one: true, title: tr("Powtarzanie: jeden utwór", "Repeat: one song") },
  };

  function repeatButton() {
    const content = document.querySelector(".react-jinke-music-player-main .music-player-panel .player-content");
    if (!content) return;
    const store = reduxStore();
    const mode = (store && store.getState().player.mode) || "order";
    const state = REPEAT_STATES[mode] || REPEAT_STATES.order;
    let button = content.querySelector(".pf-repeat");
    if (!button) {
      button = document.createElement("span");
      button.className = "group pf-repeat";
      button.setAttribute("role", "button");
      button.tabIndex = 0;
      button.innerHTML = REPEAT_ICON + '<b aria-hidden="true">1</b>';
      const press = (e) => {
        e.preventDefault();
        e.stopPropagation();
        const s = reduxStore();
        if (!s) return;
        const current = REPEAT_STATES[s.getState().player.mode || "order"] || REPEAT_STATES.order;
        s.dispatch({ type: "PLAYER_SET_MODE", data: { mode: current.next } });
        repeatButton();
      };
      button.addEventListener("click", press);
      button.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") press(e); });
      const anchor = content.querySelector(".pf-smart") || content.querySelector(".loop-btn");
      content.insertBefore(button, anchor && anchor.parentNode === content ? anchor : null);
    }
    button.classList.toggle("pf-on", state.on);
    button.classList.toggle("pf-one", !!state.one);
    setAttr(button, "aria-pressed", String(state.on));
    setAttr(button, "title", state.title + tr(" — kliknij, aby zmienić", " — click to change"));
  }

  function recommendedMark() {
    // „✦ Polecane” przy utworze, który dorzuciło inteligentne odtwarzanie
    const track = playingTrack();
    const artist = document.querySelector(".react-jinke-music-player-main .songArtist");
    let mark = document.querySelector(".pf-rec");
    if (!track || !artist || !smart.added.has(track.id)) {
      if (mark) mark.remove();
      return;
    }
    const anchor = artist.previousElementSibling && artist.previousElementSibling.classList.contains("pf-quality")
      ? artist.previousElementSibling : artist;
    if (!mark || mark.nextSibling !== anchor) {
      if (mark) mark.remove();
      mark = document.createElement("span");
      mark.className = "pf-rec";
      mark.title = tr("Polecane przez inteligentne odtwarzanie", "Recommended by smart playback");
      mark.textContent = tr("✦ Polecane", "✦ Recommended");
      anchor.parentNode.insertBefore(mark, anchor);
    }
  }

  // ── zdjęcie profilowe (zapisuje je profile_api.py w kontenerze discover) ──
  const PHOTO = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round">' +
    '<path d="M4 8h3l2-3h6l2 3h3v11H4z"></path><circle cx="12" cy="13" r="3.5"></circle></svg>';
  const TRASH = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round">' +
    '<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"></path></svg>';
  const avatar = { missing: false };

  function avatarSrc() {
    const user = localStorage.getItem("username");
    return user ? API + "avatar/" + encodeURIComponent(user) + "?v=" + (localStorage.getItem("pf-avatar-v") || "1") : "";
  }

  function avatarButton() {
    // menu użytkownika to ostatni przycisk z menu w górnym pasku
    const buttons = document.querySelectorAll('header.MuiAppBar-root button[aria-haspopup="true"]');
    const button = buttons[buttons.length - 1];
    if (!button) return;
    const src = avatarSrc();
    let img = button.querySelector(".pf-avatar");
    if (avatar.missing || !src) {
      if (img) img.remove();
      button.classList.remove("pf-has-avatar");
      return;
    }
    if (!img) {
      img = document.createElement("img");
      img.className = "pf-avatar";
      img.alt = "";
      img.addEventListener("error", () => { avatar.missing = true; update(); });
      (button.querySelector(".MuiIconButton-label") || button).appendChild(img);
    }
    if (img.getAttribute("src") !== src) img.setAttribute("src", src);
    button.classList.add("pf-has-avatar");
  }

  function toast(text) {   // jedno wspólne miejsce komunikatów: status.js → PiterfyStatus.toast
    const s = window.PiterfyStatus; return s && typeof s.toast === "function" ? s.toast(text) : null;
  }

  // Zmiana widoku: treść wjeżdża łagodnie (animacja w piterfy.css), o ile użytkownik nie wyłączył ruchu.
  function routeFade() {
    const main = document.getElementById("main-content");
    if (window.__pfMorphing) return;  // morph.js (View Transitions) robi własne przejście
    if (!main || (() => { try { return localStorage.getItem("pf-calm") === "1"; } catch (e) { return false; } })()) return;
    main.classList.remove("pf-route-in");
    void main.offsetWidth;  // restart animacji
    main.classList.add("pf-route-in");
  }

  function closeMenu() {
    const backdrop = document.querySelector(".MuiPopover-root .MuiBackdrop-root");
    if (backdrop) backdrop.click();
  }

  function squareJpeg(file, size) {
    return createImageBitmap(file).then((bmp) => {
      const side = Math.min(bmp.width, bmp.height);
      const canvas = document.createElement("canvas");
      canvas.width = canvas.height = size;
      canvas.getContext("2d").drawImage(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side, 0, 0, size, size);
      return new Promise((resolve) => canvas.toBlob(resolve, "image/jpeg", 0.9));
    });
  }

  function saveAvatar(method, body) {
    return fetch(API + "avatar", {
      method: method, body: body,
      headers: { "Content-Type": "image/jpeg", "X-ND-Authorization": "Bearer " + (localStorage.getItem("token") || "") },
    }).then((r) => {
      if (!r.ok) return r.text().then((t) => { throw new Error(t || tr("błąd ", "error ") + r.status); });
      localStorage.setItem("pf-avatar-v", String(Date.now()));
      avatar.missing = method === "DELETE";
      update();
    });
  }

  function pickAvatar() {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = "image/jpeg,image/png,image/webp,image/gif";
    input.addEventListener("change", () => {
      const file = input.files[0];
      if (!file) return;
      squareJpeg(file, 512)
        .catch(() => { throw new Error(tr("Nie umiem otworzyć tego pliku — wybierz JPG, PNG albo WebP.", "This file can’t be opened — choose a JPG, PNG or WebP.")); })
        .then((jpeg) => saveAvatar("PUT", jpeg))
        .then(() => toast(tr("Zdjęcie profilowe zmienione", "Profile photo changed")), (e) => toast(statusApi() ? statusApi().failLine(e, tr("Nie udało się zmienić zdjęcia", "Could not change the photo")) : tr("Nie udało się zmienić zdjęcia: ", "Could not change the photo: ") + e.message));
    });
    input.click();
  }

  function avatarMenu() {
    const personal = document.querySelector('.MuiPopover-paper a[href="#/personal"]');
    const list = personal && personal.closest("ul");
    if (!list || list.querySelector(".pf-avatar-item")) return;
    const item = (icon, text, action) => {
      const li = document.createElement("li");
      li.className = "MuiButtonBase-root MuiListItem-root MuiMenuItem-root MuiMenuItem-gutters MuiListItem-gutters MuiListItem-button pf-avatar-item";
      li.setAttribute("role", "menuitem");
      li.tabIndex = -1;
      li.innerHTML = icon + "<span>" + text + "</span>";
      li.addEventListener("click", () => { closeMenu(); action(); });
      return li;
    };
    const items = [item(PHOTO, avatar.missing ? tr("Dodaj zdjęcie profilowe", "Add a profile photo") : tr("Zmień zdjęcie profilowe", "Change profile photo"), pickAvatar)];
    items.push(item(CHART, tr("Statystyki dla nerdów", "Statistics for nerds"), () => { location.hash = "#/statystyki"; }));
    items.push(item(WRAPPED_ICON, "Wrapped", () => { location.hash = "#/wrapped"; }));
    items.push(item(SPARKLE, tr("Wygląd Piterfy: motywy, ikony i odczucia", "Piterfy look: themes, icons and feel"), () => { if (window.PiterfyAppearance) window.PiterfyAppearance.open(); }));
    items.push(item(BELL_ICON, tr("Nowości: odcinki, albumy i odkrycia", "What’s new: episodes, albums and discoveries"), () => { if (window.PiterfyNotify) window.PiterfyNotify.open(); }));
    items.push(item(IMPORT_ICON, tr("Import ze Spotify", "Import from Spotify"), () => { location.hash = "#/import"; }));
    items.push(item(AUDIT_ICON, tr("Audyt biblioteki", "Library audit"), () => { location.hash = "#/audyt"; }));
    if (!avatar.missing) {
      items.push(item(TRASH, tr("Usuń zdjęcie profilowe", "Remove profile photo"), () => saveAvatar("DELETE")
        .then(() => toast(tr("Zdjęcie profilowe usunięte", "Profile photo removed")), (e) => toast(statusApi() ? statusApi().failLine(e, tr("Nie udało się usunąć zdjęcia", "Could not remove the photo")) : tr("Nie udało się usunąć zdjęcia: ", "Could not remove the photo: ") + e.message))));
    }
    list.prepend(...items);
  }

  // ── strona startowa (#/start) ──
  // Navidrome nie zna tej trasy i pokazuje w treści „Nie znaleziono” — CSS to chowa, a my dokładamy własną treść.
  // Dane z API Subsonic, uwierzytelnione tak samo jak sam interfejs (dane zapisane przez Navidrome
  // w localStorage tej przeglądarki przy logowaniu).
  function subsonicParams(extra) {
    return new URLSearchParams(Object.assign({
      u: localStorage.getItem("username") || "", t: localStorage.getItem("subsonic-token") || "",
      s: localStorage.getItem("subsonic-salt") || "", v: "1.16.1", c: NAME, f: "json",
    }, extra));
  }

  // Błędy tych zapytań nie są rzucane (strony radzą sobie z pustą odpowiedzią), ale zapamiętujemy ostatni, żeby strona startowa umiała
  // odróżnić „nic nie ma” od „serwer nie odpowiada” (loadHome).
  const subsonicFail = { n: 0, err: null };
  function subsonic(command, extra) {
    return fetch("/rest/" + command + "?" + subsonicParams(extra))
      .then((r) => { if (!r.ok) { const e = new Error("HTTP " + r.status); e.status = r.status; throw e; } return r.json(); })
      .then((j) => j["subsonic-response"] || {})
      .catch((e) => { subsonicFail.n += 1; subsonicFail.err = e; return {}; });
  }

  function cover(id, size) {
    // tryb Lite: mniejsze okładki (mniej pikseli do pobrania i zdekodowania na słabym urządzeniu)
    // bez jawnego rozmiaru: tyle, ile potrzeba karcie (~190 px) na ekranie tej gęstości (cover-core.js), a nie zawsze 300
    const lite = root.hasAttribute("data-pf-lite");
    const auto = window.PiterfyCoverCore ? window.PiterfyCoverCore.snapSize(190, window.devicePixelRatio, { max: lite ? 160 : 480 }) : 300;
    const wanted = lite ? Math.min(size || auto, 160) : size || auto;
    return id ? "/rest/getCoverArt?" + subsonicParams({ id: id, size: wanted }) : "";
  }

  // ── podcasty: rozpoznawanie, żeby nigdy nie mieszały się z muzyką ──
  // Podcasty to w bibliotece albumy z gatunkiem „Podcast” (folder Podcasty/<audycja>/; zapisuje je podcasts.py).
  // Zbiór ich albumów i wykonawców (audycji) służy do wycinania ich z widoków muzycznych.
  // piterfy-media-kinds-start
(function(root,factory){const api=factory();if(typeof module==='object'&&module.exports)module.exports=api;else root.PiterfyMediaKinds=api;})(typeof window!=='undefined'?window:globalThis,()=>{
  function isPodcast(song){
    if(!song)return false;
    if(String(song.type||'').toLowerCase()==='podcast')return true;
    if(/(^|[;,/])\s*(podcasts?|podcasty)\s*($|[;,/])/i.test(song.genre||''))return true;
    return /(^|\/)(podcasts?|podcasty)(\/|$)/i.test(String(song.path||'').replace(/\\/g,'/'));
  }
  return {isPodcast};
});

  // piterfy-media-kinds-end
  const podcasts = { albums: new Set(), artists: new Set(), list: [], ready: false, at: 0, loading: null };

  const isPodcastSong = (s) => window.PiterfyMediaKinds.isPodcast(s) || !!s && podcasts.albums.has(s.albumId);

  // piterfy-music-catalog-start
  const musicTracks={data:null,at:0,loading:false,query:'',visible:100};
  const libraryCatalog={owner:'',at:0,songs:[],loading:null};
  function activeSongState(){return root.dataset.pfRoute==='utwory'?musicTracks:liked;}
  async function allLibrarySongs(){
    const owner=localStorage.getItem('username')||'';
    if(!owner)throw Error(tr('Zaloguj się w Piterfy.', 'Sign in to Piterfy.'));
    if(libraryCatalog.owner!==owner){libraryCatalog.owner=owner;libraryCatalog.at=0;libraryCatalog.songs=[];libraryCatalog.loading=null;}
    if(Date.now()-libraryCatalog.at<120000)return libraryCatalog.songs;
    if(libraryCatalog.loading)return libraryCatalog.loading;
    const pending=(async()=>{
      const songs=[],seen=new Set();
      for(let offset=0;;offset+=500){
        const response=await fetch('/api/song?_start='+offset+'&_end='+(offset+500)+'&_sort=title&_order=ASC',{
          headers:{'X-ND-Authorization':'Bearer '+localStorage.getItem('token')},signal:AbortSignal.timeout(15000)});
        if(!response.ok)throw Error(tr('Nie udało się wczytać utworów.', 'Could not load the songs.'));
        const batch=await response.json();if(!Array.isArray(batch))throw Error(tr('Nieprawidłowa lista utworów.', 'The song list is invalid.'));
        let added=0;
        for(const song of batch)if(song.id&&!seen.has(song.id)){seen.add(song.id);songs.push(song);added++;}
        if(owner!==(localStorage.getItem('username')||''))throw Error(tr('Zmieniono konto.', 'The account has changed.'));
        if(batch.length<500)break;
        if(!added)throw Error(tr('Nie udało się wczytać kolejnej strony utworów.', 'Could not load the next page of songs.'));
      }
      if(libraryCatalog.owner===owner){libraryCatalog.songs=songs;libraryCatalog.at=Date.now();}
      return songs;
    })();
    libraryCatalog.loading=pending;
    try{return await pending;}finally{if(libraryCatalog.loading===pending)libraryCatalog.loading=null;}
  }
  function ensurePodcasts(){
    if(podcasts.loading)return podcasts.loading;
    if(!localStorage.getItem('username')||Date.now()-podcasts.at<120000)return Promise.resolve();
    const owner=localStorage.getItem('username');
    podcasts.loading=allLibrarySongs().then(songs=>{
      if(owner!==localStorage.getItem('username'))return;
      const shows=new Map();
      for(const song of songs){
        if(song.missing||!window.PiterfyMediaKinds.isPodcast(song)||!song.albumId)continue;
        if(!shows.has(song.albumId))shows.set(song.albumId,{id:song.albumId,name:song.album||'Podcast',artist:song.artist||'',artistId:song.artistId,coverArt:song.coverArt||'al-'+song.albumId,songCount:0,genre:'Podcast'});
        shows.get(song.albumId).songCount++;
      }
      podcasts.list=[...shows.values()];podcasts.albums=new Set(shows.keys());
      podcasts.artists=new Set(podcasts.list.map(s=>s.artistId).filter(Boolean));podcasts.ready=true;podcasts.at=Date.now();
    }).catch(()=>{podcasts.at=Date.now()-110000;}).finally(()=>{podcasts.loading=null;update();});
    return podcasts.loading;
  }
  async function loadMusicTracks(){
    const songs=(await allLibrarySongs()).filter(song=>!song.missing&&!isPodcastSong(song));
    return {songs,albums:[],artists:[]};
  }
  // piterfy-music-catalog-end

  // Widoki muzyczne Navidrome (albumy, wykonawcy, utwory): chowa kafelki i wiersze podcastów.
  // Strony „-show” (np. album audycji, otwarty świadomie) zostają nietknięte.
  function hidePodcasts() {
    ensurePodcasts();
    const route = root.dataset.pfRoute || "";
    const content = document.getElementById("main-content");
    if (!podcasts.ready || !content || /-show$/.test(route) || PAGES[route]) return;
    content.querySelectorAll('a[href*="/album/"], a[href*="/artist/"]').forEach((a) => {
      if (a.dataset.pfPod === undefined) {
        const m = a.getAttribute("href").match(/\/(album|artist)\/([^/?]+)\/show/);
        a.dataset.pfPod = m && podcasts[m[1] + "s"].has(m[2]) ? "1" : "0";
      }
      if (a.dataset.pfPod !== "1") return;
      const host = a.closest(".MuiGridListTile-root, tr, .MuiListItem-root");
      if (host && !host.classList.contains("pf-pod")) host.classList.add("pf-pod");
    });
  }

  const DAILY = /^Odkrywaj \d{2}\.\d{2}$/;
  let home = { data: null, at: 0, loading: false, playAt: 0 };

  async function loadHome() {
    await ensurePodcasts();
    const failedBefore = subsonicFail.n;
    const albums = (r) => ((r.albumList2 && r.albumList2.album) || []).filter((a) => !podcasts.albums.has(a.id));
    const [recent, frequent, newest, lists, taste] = await Promise.all([
      subsonic("getAlbumList2", { type: "recent", size: 16 }),
      subsonic("getAlbumList2", { type: "frequent", size: 16 }),
      subsonic("getAlbumList2", { type: "newest", size: 16 }),
      subsonic("getPlaylists"),
      fetch(GUST_URL + "data/taste.json", { cache: "no-cache" }).then((r) => (r.ok ? r.json() : null)).catch(() => null),
    ]);
    // Bez albumów i playlist to nie pusta biblioteka, tylko serwer, który nie odpowiada (albo odrzucił logowanie): strona pokaże wyjaśnienie
    // z przyciskiem „Spróbuj ponownie” (albo zostawi zapamiętane dane), zamiast udawać, że nic tu nie ma.
    if (!recent.albumList2 && !lists.playlists) {
      if (recent.status === "failed" || lists.status === "failed") throw { subsonic: recent.error || lists.error || {} };
      if (subsonicFail.n > failedBefore) throw subsonicFail.err;
    }
    const playlists = (lists.playlists && lists.playlists.playlist) || [];
    const daily = playlists.filter((p) => DAILY.test(p.name))
      .sort((a, b) => String(b.created).localeCompare(String(a.created)));
    const isMix = (p) => /^Piterfy Mix/.test(p.comment || "");
    const mixes = playlists.filter(isMix).sort((a, b) => String(a.created).localeCompare(String(b.created)));
    // listy przebojów (Top 100 Polska...) układa serwer: playlisty z komentarzem „Piterfy Chart: …”
    const isChart = (p) => /^Piterfy Chart/.test(p.comment || "");
    const charts = playlists.filter(isChart).sort((a, b) => String(a.created).localeCompare(String(b.created)));
    // soundtracki z gier („Soundtrack: Minecraft”...) — playlisty z komentarzem „Piterfy Game: …”
    const isGame = (p) => /^Piterfy Game/.test(p.comment || "");
    const gameLists = playlists.filter(isGame).sort((a, b) => String(a.name).localeCompare(String(b.name)));
    const fresh = daily[0] ? ((await subsonic("getPlaylist", { id: daily[0].id })).playlist || {}).entry || [] : [];
    const artists = taste && taste.top_artists ? (await Promise.all(taste.top_artists.slice(0, 10).map(async (a) => {
      const found = ((await subsonic("search3", { query: a.name, artistCount: 5, albumCount: 0, songCount: 0 }))
        .searchResult3 || {}).artist || [];
      const artist = found.find((x) => x.name.toLowerCase() === a.name.toLowerCase());
      return artist && !podcasts.artists.has(artist.id) ? { id: artist.id, name: artist.name, img: a.img || cover(artist.coverArt) } : null;
    }))).filter(Boolean) : [];
    return {
      recent: albums(recent), frequent: albums(frequent), newest: albums(newest),
      daily: daily, mix: playlists.find((p) => p.name === /* i18n:ok (nazwa playlisty z serwera) */ "Odkrywaj"), fresh: fresh,
      mixes: mixes, charts: charts, games: gameLists,
      own: playlists.filter((p) => p.name !== /* i18n:ok (nazwa playlisty z serwera) */ "Odkrywaj" && !DAILY.test(p.name) && !isMix(p) && !isChart(p) && !isGame(p)),
      artists: artists, taste: taste,
    };
  }

  // „Teraz dla Ciebie” i podcasty (hub.js): katalog podcastów, okładki i zapytania tej strony; bez tego hub.js nic nie narysuje
  window.PiterfyPodcastData = {
    ready: () => ensurePodcasts(),
    shows: () => podcasts.list.slice(),
    songs: async () => { await ensurePodcasts(); return (await allLibrarySongs()).filter((song) => !song.missing && isPodcastSong(song)); },
    cover: cover,
    subsonic: subsonic,
  };

  function sidebarLink(fragment, fallback) {
    const a = document.querySelector('.MuiDrawer-paper a[href*="' + fragment + '"]');
    return a ? a.getAttribute("href") : fallback;
  }

  function playButton(name) {
    return '<span class="pf-play" data-pf-play role="button" aria-label="' + tr("Odtwórz: ", "Play: ") + esc(name) + '">' + PLAY + "</span>";
  }

  function tile(href, name, art, playable) {
    return '<a class="pf-tile" href="' + esc(href) + '">' + art + '<span class="pf-tile-name">' + esc(name) + "</span>" +
      (playable === false ? "" : playButton(name)) + "</a>";
  }

  function card(href, title, sub, img, opts) {
    opts = opts || {};
    return '<a class="pf-card' + (opts.round ? " pf-round" : "") + '" href="' + esc(href) + '"><span class="pf-card-art"' +
      (opts.art ? ' data-pf-art="' + esc(opts.art) + '" data-pf-art-text="' + tr("Odkrywaj", "Discover") + '"' : "") + (opts.kind ? ' data-pf-kind="' + esc(opts.kind) + '"' : "") + ">" +
      (img ? '<img src="' + esc(img) + '" alt="" loading="lazy" decoding="async" onerror="this.remove()">' : "") +
      (opts.label ? '<span class="pf-card-label">' + esc(opts.label) + "</span>" : "") +
      (opts.round || opts.noPlay ? "" : playButton(title)) +
      '</span><span class="pf-card-title">' + esc(title) + '</span><span class="pf-card-sub">' + esc(sub) + "</span></a>";
  }

  function section(title, more, cards, kicker, rowClass) {
    if (root.hasAttribute("data-pf-lite")) cards = cards.slice(0, 6);  // tryb Lite: mniej kart i obrazków na półkę
    if (!cards.length) return "";
    return '<section class="pf-sec"><div class="pf-sec-head"><div>' +
      (kicker ? '<span class="pf-sec-kicker">' + esc(kicker) + "</span>" : "") + "<h2>" + esc(title) + "</h2></div>" +
      (more ? '<a href="' + esc(more) + '">' + tr("Pokaż wszystko", "Show all") + "</a>" : "") + '</div><div class="pf-row' + (rowClass ? " " + rowClass : "") + '">' + cards.join("") + "</div></section>";
  }

  window.PiterfyHomeExtras = window.PiterfyHomeExtras || [];
  /** Playlisty odkryć nazywa serwer („Odkrywaj”, „Odkrywaj piątek”): po angielsku podmieniamy tylko ten człon. */
  const mixName = (name) => String(name).replace(/^Odkrywaj(?= |$)/, tr("Odkrywaj", "Discover"));

  function renderHome(box, d) {
    const hour = new Date().getHours();
    const albumCard = (a) => card("#/album/" + a.id + "/show", a.name, a.artist || "", cover(a.coverArt));
    const playlistCard = (p, sub, art) => card("#/playlist/" + p.id + "/show", mixName(p.name), sub, cover(p.coverArt),
      { art: art, label: art === "daily" ? p.name.replace(/* i18n:ok (nazwa playlisty z serwera) */ "Odkrywaj ", "") : "" });
    const songs = (p) => tr(plural(p.songCount || 0, "utwór", "utwory", "utworów"), (p.songCount || 0) + (p.songCount === 1 ? " song" : " songs"));

    const tiles = [];
    if (d.daily[0]) tiles.push(tile("#/playlist/" + d.daily[0].id + "/show", mixName(d.daily[0].name),
      '<span class="pf-tile-art pf-tile-daily">' + esc(d.daily[0].name.replace(/* i18n:ok (nazwa playlisty z serwera) */ "Odkrywaj ", "")) + "</span>"));
    if (d.mix) tiles.push(tile("#/playlist/" + d.mix.id + "/show", tr("Odkrywaj", "Discover"), '<span class="pf-tile-art pf-tile-mix">' + SPARKLE + "</span>"));
    tiles.push(tile("#/ulubione", tr("Ulubione", "Liked songs"), '<span class="pf-tile-art pf-tile-liked">' + HEART + "</span>", false));
    d.recent.slice(0, 8 - tiles.length).forEach((a) => tiles.push(tile("#/album/" + a.id + "/show", a.name,
      '<span class="pf-tile-art"><img src="' + esc(cover(a.coverArt, 120)) + '" alt="" decoding="async" onerror="this.remove()"></span>')));

    const chips = [[tr("Muzyka", "Music"), HOME, true], [tr("Utwory", "Songs"), "#/utwory"], [tr("Podcasty", "Podcasts"), "#/podcasty"], [tr("Radia", "Radio"), "#/radio"], [tr("Albumy", "Albums"), sidebarLink("album/all", "#/album")],
      [tr("Wykonawcy", "Artists"), "#/artist"], [tr("Playlisty", "Playlists"), "#/playlist"], [tr("Ulubione", "Liked songs"), "#/ulubione"]];

    const t = d.taste && d.taste.totals;
    const top = d.taste && d.taste.top_artists && d.taste.top_artists[0];
    const banner = t ? '<a class="pf-banner" href="' + GUST_URL + '" target="_blank" rel="noopener">' +
      (top && top.img ? '<img class="pf-banner-img" src="' + esc(top.img) + '" alt="">' : "") +
      '<span class="pf-banner-body"><span class="pf-banner-kicker">' + SPARKLE + tr("Mój gust · ostatnie " + (d.taste.period_days || 30) + " dni", "My taste · last " + (d.taste.period_days || 30) + " days") + "</span>" +
      '<span class="pf-banner-title">' + (top ? tr("Najczęściej: ", "Most played: ") + esc(top.name) : tr("Twój gust", "Your taste")) + "</span>" +
      '<span class="pf-banner-stats"><b>' + t.plays + "</b> " + tr("odsłuchów", t.plays === 1 ? "play" : "plays") + " · <b>" + Math.round(t.minutes / 60) + "</b> " + tr("godz.", "hr") + " · <b>" +
      t.artists + "</b> " + tr("wykonawców", t.artists === 1 ? "artist" : "artists") + '</span><span class="pf-banner-cta">' + tr("Zobacz podsumowanie ↗", "See the summary ↗") + "</span></span></a>" : "";

    // tematyczne miksy (Happy Mix, Dark Mix...) odświeżane przez serwer: gradientowe okładki z dużym podpisem
    const mixSlug = (name) => name.toLowerCase().replace(/\s*mix$/, "").replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
    const mixCards = (d.mixes || []).map((p) => card("#/playlist/" + p.id + "/show", p.name,
      songs(p), "", { art: "mix-" + mixSlug(p.name), label: p.name.replace(/\s*Mix$/i, "") }));
    // listy przebojów: podpis „w bibliotece X/Y” bierzemy z komentarza playlisty
    const chartSub = (p) => {
      const m = /w bibliotece (\d+)\/(\d+)/.exec(p.comment || "");
      return m ? tr("W bibliotece " + m[1] + " z " + m[2], "In your library: " + m[1] + " of " + m[2]) : songs(p);
    };
    const chartCards = (d.charts || []).map((p) => card("#/playlist/" + p.id + "/show", p.name, chartSub(p), "", { art: "mix-chart", label: p.name }));
    const gameCards = (d.games || []).map((p) => card("#/playlist/" + p.id + "/show", p.name.replace(/^Soundtrack:\s*/, ""),
      chartSub(p), "", { art: "mix-game", label: p.name.replace(/^Soundtrack:\s*/, "") }));
    const madeForYou = (d.mix ? [playlistCard(d.mix, tr("Wszystko, co dla Ciebie znalazłem", "Everything found for you"), "mix")] : [])
      .concat(d.daily.slice(0, 7).map((p) => playlistCard(p, songs(p) + tr(" · nowe dla Ciebie", " · new for you"), "daily")));

    box.innerHTML =
      '<header class="pf-home-head"><h1 class="pf-hello">' + (hour >= 5 && hour < 18 ? tr("Dzień dobry", hour < 12 ? "Good morning" : "Good afternoon") : tr("Dobry wieczór", "Good evening")) + "</h1>" +
      '<nav class="pf-chips">' + chips.map((c) => '<a href="' + esc(c[1]) + '"' + (c[2] ? ' aria-current="page"' : "") + ">" + c[0] + "</a>").join("") +
      "</nav></header>" +
      '<div class="pf-tiles">' + tiles.join("") + "</div>" +
      section(tr("Twoje miksy", "Your mixes"), "#/playlist", mixCards, tr("Odświeżane codziennie", "Refreshed daily"), "pf-row-mixes") +
      section(tr("Listy przebojów", "Charts"), "#/playlist", chartCards, tr("Z listy przebojów, tylko to, co masz", "From the charts, only what you have"), "pf-row-mixes") +
      section(tr("Soundtracki z gier", "Game soundtracks"), "#/playlist", gameCards, tr("Muzyka z najpopularniejszych gier", "Music from the most popular games"), "pf-row-mixes") +
      section(tr("Odkryte dla Ciebie", "Discovered for you"), "#/playlist", madeForYou, tr("Stworzone dla Ciebie", "Made for you")) +
      section(tr("Świeże odkrycia", "Fresh discoveries"), d.daily[0] ? "#/playlist/" + d.daily[0].id + "/show" : "",
        d.fresh.map((s) => card("#/album/" + s.albumId + "/show", s.title, s.artist || "", cover(s.coverArt))), d.daily[0] && mixName(d.daily[0].name)) +
      section(tr("Ostatnio słuchane", "Recently played"), sidebarLink("recentlyPlayed", "#/album"), d.recent.map(albumCard)) +
      section(tr("Twoi ulubieni wykonawcy", "Your favourite artists"), "#/artist", d.artists.map((a) => card("#/artist/" + a.id + "/show", a.name, tr("Wykonawca", "Artist"), a.img, { round: true }))) +
      banner +
      section(tr("Twoje playlisty", "Your playlists"), "#/playlist", d.own.map((p) => playlistCard(p, songs(p)))) +
      section(tr("Najczęściej słuchane", "Most played"), sidebarLink("mostPlayed", "#/album"), d.frequent.map(albumCard)) +
      section(tr("Nowe w bibliotece", "New in your library"), sidebarLink("recentlyAdded", "#/album"), d.newest.map(albumCard));
    // moduły dokładają własne półki (np. „Nowości od Twoich artystów”): window.PiterfyHomeExtras.push((box, dane) => …)
    (window.PiterfyHomeExtras || []).forEach((extra) => { try { extra(box, d); } catch (e) { /* półka dodatkowa nie psuje strony */ } });
  }

  // ── „Ulubione” (#/ulubione): tylko muzyka z serduszkiem, bez podcastów ──
  const liked = { data: null, at: 0, loading: false, query: "", sig: "" };

  async function loadLiked() {
    await ensurePodcasts();
    let songs = null;
    try {
      // pełne rekordy z natywnego API (te same, których Navidrome używa w kolejce); bez sortowania po stronie serwera
      const r = await fetch("/api/song?_start=0&_end=5000&starred=true", {
        headers: { "X-ND-Authorization": "Bearer " + (localStorage.getItem("token") || "") },
      });
      if (r.ok) songs = await r.json();
    } catch (e) { /* niżej zapas */ }
    const failedBefore = subsonicFail.n;
    const starredResponse = await subsonic("getStarred2");
    const starred = starredResponse.starred2 || {};
    // oba źródła zawiodły: to nie „Pusto”, tylko brak połączenia (strona pokaże wyjaśnienie i „Spróbuj ponownie”)
    if (!Array.isArray(songs) && !starredResponse.starred2 && subsonicFail.n > failedBefore) throw subsonicFail.err;
    if (!Array.isArray(songs)) songs = starred.song || [];  // zapas: dane Subsonic też wystarczą odtwarzaczowi
    songs = songs.filter((s) => s && s.id && !s.missing && !isPodcastSong(s));
    const when = (s) => String(s.starredAt || s.starred || "");
    songs.sort((a, b) => when(b).localeCompare(when(a)));  // od ostatnio polubionych
    return {
      songs: songs,
      albums: (starred.album || []).filter((a) => !podcasts.albums.has(a.id) && !podcasts.artists.has(a.artistId)),
      artists: (starred.artist || []).filter((a) => !podcasts.artists.has(a.id)),
    };
  }

  const clock = (sec) => Math.floor(sec / 60) + ":" + String(Math.floor(sec % 60)).padStart(2, "0");

  function likedSongs() {
    const state=activeSongState();
    const q = state.query.trim().toLowerCase();
    const all = (state.data && state.data.songs) || [];
    return !q ? all : all.filter((s) => [s.title, s.artist, s.album].join(" ").toLowerCase().includes(q));
  }

  // pusty panel: wspólny stan z status.js (PiterfyStatus.stateHtml), a bez niego zwykły akapit
  function emptyHtml(title, hint) {
    const status = statusApi();
    return status && status.stateHtml ? status.stateHtml("empty", { title, hint }) : '<p class="pf-empty">' + esc(title + (hint ? " " + hint : "")) + "</p>";
  }

  function likedRows() {
    const songs = likedSongs();
    if (!songs.length) {
      const query = activeSongState().query;
      return query ? emptyHtml(tr("Nic nie pasuje do „" + query + "”.", "Nothing matches “" + query + "”.")) :
        root.dataset.pfRoute === "utwory" ? emptyHtml(tr("Brak utworów muzycznych.", "No songs."), tr("Podcasty znajdziesz w osobnej kategorii.", "Podcasts have their own category.")) :
        emptyHtml(tr("Nie masz jeszcze ulubionych utworów.", "You have no liked songs yet."), tr("Kliknij serduszko przy utworze — trafi tutaj.", "Click the heart next to a song and it will show up here."));
    }
    const visible=root.dataset.pfRoute==="utwory"?songs.slice(0,musicTracks.visible):songs;
    return visible.map((s, i) => '<div class="pf-song" data-pf-song="' + esc(s.id) + '" tabindex="0" role="button" aria-label="' + tr("Odtwórz: ", "Play: ") + esc(s.title) + '">' +
      '<span class="pf-song-n"><b>' + (i + 1) + "</b>" + PLAY + "</span>" +
      '<span class="pf-song-main"><img src="' + esc(cover(s.coverArt || (s.albumId ? "al-" + s.albumId : s.id), 80)) + '" alt="" loading="lazy" decoding="async" onerror="this.remove()">' +
      '<span class="pf-song-text"><span class="pf-song-title">' + esc(s.title) + '</span><span class="pf-song-artist">' + esc(s.artist) + "</span></span></span>" +
      '<span class="pf-song-album">' + esc(s.album) + '</span><span class="pf-song-time">' + (s.duration ? clock(s.duration) : "") + "</span></div>").join("")+(root.dataset.pfRoute==="utwory"&&songs.length>visible.length?'<button type="button" class="pf-btn-ghost" data-pf-act="music-more">'+tr("Pokaż kolejne 100", "Show 100 more")+"</button>":"");
  }

  function renderLiked(box, d) {
    const count = d.songs.length;
    const minutes = Math.round(d.songs.reduce((sum, s) => sum + (s.duration || 0), 0) / 60);
    const length = minutes >= 60 ? Math.floor(minutes / 60) + tr(" godz. ", " hr ") + (minutes % 60) + " min" : minutes + " min";
    box.innerHTML =
      '<header class="pf-page-head"><span class="pf-page-art pf-liked-art">' + HEART + "</span>" +
      '<div class="pf-page-title"><span class="pf-sec-kicker">' + tr("Tylko muzyka · bez podcastów", "Music only · no podcasts") + "</span><h1>" + (root.dataset.pfRoute==="utwory"?tr("Utwory", "Songs"):tr("Ulubione", "Liked songs")) + '</h1>' +
      '<span class="pf-page-meta">' + (count ? "<b>" + tr(plural(count, "utwór", "utwory", "utworów"), count + (count === 1 ? " song" : " songs")) + "</b> · " + length : tr("Pusto", "Empty")) + "</span></div></header>" +
      '<div class="pf-actions">' +
      '<button type="button" class="pf-btn-play" data-pf-act="liked-play"' + (count ? "" : " disabled") + ">" + PLAY + "<span>" + tr("Odtwórz", "Play") + "</span></button>" +
      '<button type="button" class="pf-btn-ghost" data-pf-act="liked-shuffle"' + (count ? "" : " disabled") + ">" + SHUFFLE + "<span>" + tr("Losowo", "Shuffle") + "</span></button>" +
      (count > 8 ? '<input class="pf-filter" type="search" placeholder="' + tr("Szukaj utworu", "Search songs") + '" aria-label="' + tr("Szukaj utworu", "Search songs") + '" value="' + esc(activeSongState().query) + '">' : "") +
      '</div><div class="pf-songs">' + likedRows() + "</div>" +
      section(tr("Ulubione albumy", "Liked albums"), "", d.albums.map((a) => card("#/album/" + a.id + "/show", a.name, a.artist || "", cover(a.coverArt)))) +
      section(tr("Ulubieni wykonawcy", "Liked artists"), "", d.artists.map((a) => card("#/artist/" + a.id + "/show", a.name, tr("Wykonawca", "Artist"), cover(a.coverArt), { round: true })));
  }

  // Odtwarza polubione utwory w kolejności (od wybranego) albo losowo — tą samą akcją, której używa sam Navidrome.
  function playSongs(songs, startId, random) {
    const store = reduxStore();
    if (!store) { toast(tr("Odtwarzacz nie jest jeszcze gotowy — spróbuj za chwilę", "The player is not ready yet — try again in a moment")); return; }
    if (!songs.length) return;
    const list = songs.filter(s=>!isPodcastSong(s));
    if(!list.length)return;
    if (random) {
      for (let i = list.length - 1; i > 0; i--) {
        const j = Math.floor(Math.random() * (i + 1));
        [list[i], list[j]] = [list[j], list[i]];
      }
    }
    const data = {};
    list.forEach((s) => { data["_" + s.id] = s; });  // „_”: klucze zachowują kolejność (jak w shuffle Navidrome)
    store.dispatch({ type: "PLAYER_PLAY_TRACKS", id: "_" + (startId || list[0].id), data: data });
  }

  // ── „Podcasty” (#/podcasty): audycje z biblioteki, osobno od muzyki ──
  async function loadPodcasts() {
    podcasts.at = 0;  // zawsze świeża lista na tej stronie
    await ensurePodcasts();
    return { shows: podcasts.list.slice().sort((a, b) => String(a.name).localeCompare(String(b.name), "pl")) };
  }

  function renderPodcasts(box, d) {
    box.innerHTML = '<header class="pf-home-head"><h1 class="pf-hello">' + tr("Podcasty", "Podcasts") + "</h1>" +
      '<span class="pf-page-meta">' + tr("Audycje osobno od muzyki — nie trafiają do Ulubionych, Odkrywaj ani poleceń", "Shows are kept apart from music — they never appear in Liked songs, Discover or recommendations") + "</span></header>" +
      '<div class="pf-listen-slot"></div>' +
      (d.shows.length ? '<div class="pf-grid">' + d.shows.map((a) => card("#/album/" + a.id + "/show", a.name,
        tr(plural(a.songCount || 0, "odcinek", "odcinki", "odcinków"), (a.songCount || 0) + (a.songCount === 1 ? " episode" : " episodes")), cover(a.coverArt), { noPlay: true, kind: "podcast" })).join("") + "</div>" :
        emptyHtml(tr("Brak podcastów.", "No podcasts."), tr("Dodaj audycję w pliku podcasts.txt na serwerze — pojawi się tutaj po pobraniu pierwszych odcinków.", "Add a show to podcasts.txt on the server — it will appear here once the first episodes are downloaded.")));
  }

  // stats.js i audit.js zwracają błędy jako { error, info } (info = PiterfyStatus.describe); strona traktuje je jak odrzucone zapytanie
  const failOnError = (d) => { if (d && d.error) throw d.info || { kind: "unknown" }; return d; };

  function statsPage(kind) {
    return {
      state: { data: null, at: 0, loading: false }, ttl: 300000,
      load: () => new Promise((resolve, reject) => {
        let tries = 0;
        const timer = setInterval(() => {
          if (window.PiterfyStats) { clearInterval(timer); resolve(window.PiterfyStats.load().then(failOnError)); }
          else if (++tries > 150) { clearInterval(timer); reject(new Error("stats.js")); }
        }, 100);
      }),
      snapshot: true, ready: () => !!window.PiterfyStats, valid: (d) => !!(d && !d.error && d.generated),
      render: (box, d) => { if (window.PiterfyStats) window.PiterfyStats.render(box, d, kind); },
      sig: (d) => (d && (d.generated || d.error)) || "",
      skeleton: () => (window.PiterfyStats ? window.PiterfyStats.skeleton(kind) : ""),
    };
  }

  // „Audyt biblioteki” (#/audyt): audit.js ładuje się osobno (loader na końcu pliku), więc strona chwilę czeka, aż się pojawi.
  function auditPage() {
    return {
      state: { data: null, at: 0, loading: false }, ttl: 60000,
      load: () => new Promise((resolve, reject) => {
        let tries = 0;
        const timer = setInterval(() => {
          if (window.PiterfyAudit) { clearInterval(timer); resolve(window.PiterfyAudit.load().then(failOnError)); }
          else if (++tries > 150) { clearInterval(timer); reject(new Error("audit.js")); }
        }, 100);
      }),
      snapshot: true, ready: () => !!window.PiterfyAudit, valid: (d) => !!(d && !d.error && d.model),
      render: (box, d) => { if (window.PiterfyAudit) window.PiterfyAudit.render(box, d); },
      sig: (d) => (d && (d.generated || d.error)) || "",
      skeleton: () => (window.PiterfyAudit ? window.PiterfyAudit.skeleton() : ""),
    };
  }

  // „Import ze Spotify” (#/import): song-import.js ładuje się osobno, jak audyt
  function importPage() {
    return {
      state: { data: null, at: 0, loading: false }, ttl: 600000,
      load: () => new Promise((resolve, reject) => {
        let tries = 0;
        const timer = setInterval(() => {
          if (window.PiterfySongImport) { clearInterval(timer); resolve(window.PiterfySongImport.load().then(failOnError)); }
          else if (++tries > 150) { clearInterval(timer); reject(new Error("song-import.js")); }
        }, 100);
      }),
      ready: () => !!window.PiterfySongImport, valid: (d) => !!(d && !d.error && d.imports),
      render: (box) => { if (window.PiterfySongImport) window.PiterfySongImport.render(box); },
      sig: (d) => (d && d.sig) || "",
      skeleton: () => listSkeleton(tr("Import ze Spotify", "Import from Spotify")),
    };
  }

  // „Audycja” (#/audycja/<id>): strona jednej audycji z hub.js (filtry, lista odcinków z postępem, szczegóły); hub.js ładuje się osobno, więc strona chwilę czeka
  function hubShowPage() {
    return {
      state: { data: null, at: 0, loading: false }, ttl: 120000,
      key: () => (root.dataset.pfRoute === "audycja" ? location.hash : ""),
      load: () => new Promise((resolve, reject) => {
        let tries = 0;
        const timer = setInterval(() => {
          if (window.PiterfyHub) { clearInterval(timer); resolve(window.PiterfyHub.loadShow(location.hash)); }
          else if (++tries > 150) { clearInterval(timer); reject(new Error("hub.js")); }
        }, 100);
      }),
      ready: () => !!window.PiterfyHub, valid: (d) => !!(d && d.show),
      render: (box, d) => { if (window.PiterfyHub) window.PiterfyHub.renderShow(box, d); },
      sig: (d) => (d && d.sig) || "",
      skeleton: () => listSkeleton(tr("Audycja", "Show")),
    };
  }

  const PAGES = {
    audyt: auditPage(),
    import: importPage(),
    utwory: { state: musicTracks, ttl:120000, load:loadMusicTracks, render:renderLiked, sig:d=>d.songs.map(s=>s.id).join(), skeleton: () => listSkeleton(tr("Utwory", "Songs")) },
    start: {
      state: home, ttl: 60000, load: loadHome, render: renderHome, snapshot: true,
      valid: (d) => !!(d && Array.isArray(d.recent) && Array.isArray(d.daily) && Array.isArray(d.own) && Array.isArray(d.mixes)),
    },
    ulubione: { state: liked, ttl: 15000, load: loadLiked, render: renderLiked, skeleton: () => listSkeleton(tr("Ulubione", "Liked songs")), sig: (d) => d.songs.map((s) => s.id).join() + "|" + d.albums.length + "|" + d.artists.length },
    podcasty: { state: { data: null, at: 0, loading: false }, ttl: 120000, load: loadPodcasts, render: (box, d) => (window.PiterfyHub && window.PiterfyHub.renderPodcasts ? window.PiterfyHub.renderPodcasts(box, d) : renderPodcasts(box, d)), snapshot: true, skeleton: () => listSkeleton(tr("Podcasty", "Podcasts"), true), valid: (d) => !!(d && Array.isArray(d.shows)) },
    audycja: hubShowPage(),
    // stats.js ładuje się osobno (loader na końcu pliku), więc strona chwilę czeka, aż się pojawi.
    // #/statystyki (biblioteka, serwer) i #/wrapped czytają te same dane, każda ma własny stan.
    statystyki: statsPage("stats"),
    wrapped: statsPage("wrapped"),
  };

  // Szkielety pozostałych stron z listami (zamiast pustego miejsca, dopóki nie dojdą dane); nagłówek ten sam co w gotowej stronie.
  function listSkeleton(title, grid) {
    const head = '<header class="pf-home-head"><h1 class="pf-hello">' + esc(title) + "</h1></header>";
    if (grid) return head + '<div class="pf-grid">' + Array.from({ length: 8 }, () => '<div class="pf-card"><span class="pf-card-art pf-skeleton"></span><span class="pf-skeleton pf-skel-line"></span><span class="pf-skeleton pf-skel-line pf-skel-short"></span></div>').join("") + "</div>";
    return head + Array.from({ length: 8 }, () => '<div class="pf-skeleton" style="height:52px;margin:8px 0"></div>').join("");
  }

  // Szkielet strony startowej: ten sam układ co gotowa strona, z pulsującymi blokami, dopóki nie dojdą dane.
  function homeSkeleton() {
    const row = (n) => '<div class="pf-row">' + Array.from({ length: n }, () =>
      '<div class="pf-card"><span class="pf-card-art pf-skeleton"></span><span class="pf-skeleton pf-skel-line"></span>' +
      '<span class="pf-skeleton pf-skel-line pf-skel-short"></span></div>').join("") + "</div>";
    return '<header class="pf-home-head"><h1 class="pf-hello pf-skeleton pf-skel-title">&nbsp;</h1></header>' +
      '<div class="pf-tiles">' + Array.from({ length: 8 }, () => '<div class="pf-tile pf-skeleton"></div>').join("") + "</div>" +
      '<section class="pf-sec"><div class="pf-sec-head"><h2 class="pf-skeleton pf-skel-heading">&nbsp;</h2></div>' + row(7) + "</section>";
  }

  // Sekcje pojawiają się, gdy wjeżdżają w ekran (bez IntersectionObserver albo przy ograniczonym ruchu zostają widoczne).
  let revealer = null;
  let revealAlive = false;
  function revealSections(box) {
    if (!("IntersectionObserver" in window) || root.hasAttribute("data-pf-lite") || (() => { try { return localStorage.getItem("pf-calm") === "1"; } catch (e) { return false; } })()) return;
    if (!revealer) {
      revealer = new IntersectionObserver((entries) => {
        revealAlive = true;
        entries.forEach((e) => {
          if (e.isIntersecting) { e.target.classList.add("pf-in"); revealer.unobserve(e.target); }
        });
      }, { rootMargin: "0px 0px -8% 0px" });
    }
    box.querySelectorAll(".pf-sec, .pf-banner").forEach((el) => {
      if (el.classList.contains("pf-in")) return;
      el.classList.add("pf-reveal");
      revealer.observe(el);
    });
    // Zabezpieczenie: obserwator zawsze odpowiada od razu po zaczęciu obserwacji. Jeśli milczy (wstrzymana karta,
    // nietypowa przeglądarka), efekt się wyłącza, żeby żadna sekcja nie została niewidoczna.
    setTimeout(() => {
      if (revealAlive) return;
      revealer.disconnect();
      document.querySelectorAll(".pf-reveal").forEach((el) => el.classList.remove("pf-reveal"));
    }, 1500);
  }

  function customPage() {
    const route = root.dataset.pfRoute;
    const page = PAGES[route];
    let box = document.querySelector(".pf-home");
    const content = document.getElementById("main-content");
    if (!page || !content) {
      if (box) box.remove();
      return;
    }
    const st = page.state;
    const pageKey = page.key ? page.key() : "";   // strony z parametrem w adresie (#/audycja/<id>): inny parametr = świeże dane
    if (st.key !== pageKey) { st.key = pageKey; st.data = null; st.at = 0; st.sig = ""; }
    if (box && (box.parentNode !== content || box.dataset.pfPage !== route || box.dataset.pfKey !== pageKey)) {
      box.remove();
      box = null;
    }
    if (!box) {
      box = document.createElement("div");
      box.className = "pf-home";
      box.dataset.pfPage = route;
      box.dataset.pfKey = pageKey;
      content.appendChild(box);
      if (st.data) {
        page.render(box, st.data);
        st.sig = page.sig ? page.sig(st.data) : "";
        revealSections(box);
      } else box.innerHTML = skeletonFor(route, page);
    }
    // poprzednia wizyta: strona rysuje się od razu z zapamiętanych danych. Moduły status.js (dane) i stats.js/audit.js (rysowanie) mogły jeszcze się
    // nie załadować — wtedy zostaje szkielet, a zapamiętane dane wskakują przy najbliższym update() (zdarzenie pf-status-ready też go woła)
    if (!st.data && page.snapshot && box.dataset.pfSnap !== "1" && statusApi() && (!page.ready || page.ready())) {
      box.dataset.pfSnap = "1";
      if (box.querySelector(".pf-skeleton") && !showSnapshot(route, page, box)) box.innerHTML = skeletonFor(route, page);
    }
    if (!st.loading && Date.now() - st.at > page.ttl) {
      st.loading = true;
      page.load().then((data) => {
        if ((page.key ? page.key() : "") !== pageKey) { st.loading = false; st.at = 0; return; }   // w trakcie ładowania zmieniła się audycja
        st.data = data;
        st.at = Date.now();
        st.loading = false;
        const current = document.querySelector('.pf-home[data-pf-page="' + route + '"]');
        const sig = page.sig ? page.sig(data) : null;
        // strony z listą nie przerysowują się, gdy nic się nie zmieniło (żeby nie gubić wpisywanego filtra)
        if (current && (sig === null || sig !== st.sig || !current.firstChild)) {
          page.render(current, data);
          st.sig = sig;
          revealSections(current);
        } else if (current) dropStale(current);
        const status = statusApi();
        if (status && page.snapshot && (!page.valid || page.valid(data)) && (sig === null || sig !== st.savedSig || Date.now() - (st.savedAt || 0) > 300000)) {
          st.savedSig = sig; st.savedAt = Date.now();
          status.snapshot.save(route, data);
        }
      }, (err) => {
        st.loading = false;
        st.at = Date.now() - page.ttl + 10000;
        const current = document.querySelector('.pf-home[data-pf-page="' + route + '"]');
        if (!current || st.data) return;   // mamy świeże dane z wcześniejszego odświeżenia: belka połączenia mówi resztę
        const note = current.querySelector(".pf-stale-note");
        if (note && statusApi()) { if (!note.hasAttribute("data-failed")) note.outerHTML = statusApi().staleHtml(Date.now() - (st.snapAt || Date.now()), err); return; }
        st.sig = null;
        renderPageError(current, route, err);
      });
    }
  }

  const PAGE_TITLES = { start: tr("Start", "Home"), ulubione: tr("Ulubione", "Liked songs"), utwory: tr("Utwory", "Songs"), podcasty: tr("Podcasty", "Podcasts"), audycja: tr("Podcasty", "Podcasts"),
    statystyki: tr("Statystyki", "Statistics"), wrapped: "Wrapped", audyt: tr("Audyt biblioteki", "Library audit"), import: tr("Import ze Spotify", "Import from Spotify") };
  const statusApi = () => window.PiterfyStatus || null;

  function skeletonFor(route, page) {
    return route === "start" ? homeSkeleton() : page.skeleton ? page.skeleton() : "";
  }

  // Zapamiętane dane z poprzedniej wizyty (status.js): strona jest od razu pełna, nad nią znacznik „Zapamiętane dane · 3 godz. temu — odświeżam…”.
  function showSnapshot(route, page, box) {
    const status = statusApi();
    const snap = status && status.snapshot.load(route);
    if (!snap || (page.valid && !page.valid(snap.data))) return false;
    try {
      page.render(box, snap.data);
    } catch (e) { return false; }   // dane w nieaktualnym formacie: zwykły szkielet
    box.insertAdjacentHTML("afterbegin", status.staleHtml(snap.age));
    page.state.sig = page.sig ? page.sig(snap.data) : null;
    page.state.snapAt = snap.at;
    revealSections(box);
    return true;
  }

  function dropStale(box) {
    const first = box.firstChild;
    if (first && first.classList && first.classList.contains("pf-stale-note")) first.remove();
  }

  // Błąd wczytania strony bez żadnych zapamiętanych danych: wyjaśnienie po polsku i przycisk „Spróbuj ponownie” (status.js)
  function renderPageError(box, route, err) {
    const status = statusApi();
    box.innerHTML = '<header class="pf-home-head"><h1 class="pf-hello">' + esc(PAGE_TITLES[route] || NAME) + "</h1></header>" +
      (status ? status.errorHtml(err) : '<p class="pf-empty">' + tr("Nie udało się wczytać tej strony. Odśwież ją za chwilę.", "Could not load this page. Refresh it in a moment.") + "</p>");
  }

  // Serwer wrócił albo użytkownik dotknął „Spróbuj ponownie”: bieżąca strona od razu pobiera świeże dane
  function refreshCurrentPage() {
    const route = root.dataset.pfRoute;
    const page = PAGES[route];
    if (!page) return;
    page.state.at = 0;
    const box = document.querySelector('.pf-home[data-pf-page="' + route + '"]');
    if (box && box.querySelector(".pf-status-error")) box.innerHTML = skeletonFor(route, page);
    update();
  }
  ["pf-status-up", "pf-status-retry", "pf-status-ready"].forEach((name) => window.addEventListener(name, name === "pf-status-ready" ? () => update() : refreshCurrentPage));

  document.addEventListener("click", (e) => {
    const target = e.target.closest && e.target.closest("[data-pf-act], [data-pf-song]");
    if (!target || !["ulubione","utwory"].includes(root.dataset.pfRoute)) return;
    e.preventDefault();
    const act = target.dataset.pfAct;
    if(act==="music-more"){musicTracks.visible+=100;document.querySelector(".pf-songs").innerHTML=likedRows();return;}
    if (act) playSongs(likedSongs(), null, act === "liked-shuffle");
    else playSongs(likedSongs(), target.dataset.pfSong, false);
  });
  document.addEventListener("keydown", (e) => {
    const row = e.target.closest && e.target.closest("[data-pf-song]");
    if (row && (e.key === "Enter" || e.key === " ")) { e.preventDefault(); row.click(); }
  });
  document.addEventListener("input", (e) => {
    if (!e.target.classList || !e.target.classList.contains("pf-filter")) return;
    activeSongState().query = e.target.value;musicTracks.visible=100;
    const list = document.querySelector(".pf-songs");
    if (list) list.innerHTML = likedRows();
  });

  // Zielony przycisk na karcie: przejdź do albumu/playlisty i od razu odtwórz.
  document.addEventListener("click", (e) => {
    const play = e.target.closest && e.target.closest("[data-pf-play]");
    if (!play) return;
    e.preventDefault();
    e.stopPropagation();
    home.playAt = Date.now();
    location.hash = play.closest("a").getAttribute("href");
  }, true);

  function autoplay() {
    if (!home.playAt) return;
    if (Date.now() - home.playAt > 10000) { home.playAt = 0; return; }
    // „Odtwórz” to pierwszy przycisk paska nad listą utworów; czekamy, aż wczyta się sama lista.
    if (!/-show$/.test(root.dataset.pfRoute || "") ||
        !document.querySelector("#main-content tbody tr, #main-content .MuiList-root .MuiListItem-root")) return;
    const button = document.querySelector("#main-content .MuiToolbar-root .MuiButton-root");
    if (button) {
      home.playAt = 0;
      button.click();
    }
  }

  // Zasłona ładowania (boot.js): zdejmujemy ją dopiero, gdy interfejs jest już przebrany w Piterfy (arkusz, panel boczny,
  // szkielet strony), żeby przy odświeżeniu nie było widać „gołego” Navidrome. Czekamy też chwilę na krój pisma.
  let revealing = false;
  function bootReveal() {
    if (revealing || !window.__pfBootDone) return;
    const css = document.getElementById("pf-css");
    if (!css || !css.sheet) return;
    if (!document.querySelector("#root .layout, #root form")) return;
    if (document.querySelector(".MuiDrawer-paper") && !document.querySelector(".pf-brand")) return;
    if (PAGES[root.dataset.pfRoute] && !document.querySelector(".pf-home")) return;
    revealing = true;
    const fonts = document.fonts && document.fonts.ready
      ? Promise.race([document.fonts.ready, new Promise((resolve) => setTimeout(resolve, 400))]) : Promise.resolve();
    fonts.then(() => window.__pfBootDone());
  }

  // Zbiera serię zmian strony w jedno odświeżenie (setTimeout, bo requestAnimationFrame stoi w kartach w tle).
  // Napisy „Navidrome” poprawiamy tylko w tym, co doszło od ostatniego razu — odtwarzacz zmienia stronę
  // kilka razy na sekundę i przeglądanie za każdym razem całej strony obciążało przeglądarkę.
  let queued = false;
  let lastUpdate = 0;
  const added = new Set();
  // Tryb Lite (słabe urządzenia): odtwarzacz Navidrome przerysowuje czas i pasek postępu co chwilę, a każda taka zmiana uruchamiała pełne
  // update() (kilkanaście przeszukań drzewa DOM). W Lite zmiany wewnątrz odtwarzacza i własnego odtwarzacza Lite nie wywołują update() (przyciski i plakietki
  // w odtwarzaczu dokłada i tak cykliczne heroCover/qualityBadge/smartPlay), a między kolejnymi update() mija co najmniej 400 ms.
  const LITE = root.hasAttribute("data-pf-lite");
  const PLAYER_AREA = ".react-jinke-music-player-main, .react-jinke-music-player-mobile, .pf-lite-np";
  function insidePlayer(node) {
    const element = node && node.nodeType === 1 ? node : node && node.parentElement;
    return !!(element && element.closest && element.closest(PLAYER_AREA));
  }
  function update() {
    if (queued) return;
    queued = true;
    setTimeout(() => {
      queued = false;
      lastUpdate = Date.now();
      // Jak w Spotify: aplikacja otwiera się na stronie startowej (start bez adresu załatwia już skrypt w <head>).
      if (/^#?\/?$/.test(location.hash)) location.replace(HOME);
      if(/^#\/song(?:\?.*)?$/.test(location.hash)){location.replace("#/utwory");return;}
      addStyles();
      markTheme();
      markRoute();
      rebrandHead();
      cleanTitleBar();
      added.forEach((node) => { if (node.isConnected) rebrandText(node); });
      added.clear();
      rebrandLogin();
      sidebar();
      gustButton();
      if (window.PiterfyNotify) window.PiterfyNotify.ensureBell();   // dzwonek „Nowości” (notify.js)
      avatarButton();
      avatarMenu();
      heroCover();
      qualityBadge();
      smartPlay();
      customPage();
      hidePodcasts();
      autoplay();
      bootReveal();
    }, LITE ? Math.max(150, 400 - (Date.now() - lastUpdate)) : 50);
  }

  function init() {
    markRoute();
    // Strona przerysowuje się po zalogowaniu i zmianie widoku — wtedy dokładamy wszystko ponownie.
    new MutationObserver((records) => {
      let relevant = false;
      records.forEach((r) => {
        if (LITE && insidePlayer(r.target)) return;   // Lite: czas i pasek postępu w odtwarzaczu nie są powodem do przeglądania całej strony
        relevant = true;
        r.addedNodes.forEach((node) => added.add(node));
      });
      if (relevant) update();
    }).observe(document.body, { childList: true, subtree: true });
    // Navidrome zmienia tytuł karty przy każdym widoku.
    new MutationObserver(rebrandHead).observe(document.head, { childList: true, subtree: true, characterData: true });
    window.addEventListener("hashchange", (e) => {
      // Po zalogowaniu — od razu na stronę startową.
      if (/#\/login(\?|$)/.test(e.oldURL) && !/^#\/login/.test(location.hash)) location.replace(HOME);
      markRoute();
      routeFade();
      update();
    });
    // Okładka w odtwarzaczu „oddycha”, gdy gra muzyka (CSS: html[data-pf-playing]).
    ["play", "playing"].forEach((type) => document.addEventListener(type, () => document.documentElement.setAttribute("data-pf-playing", "1"), true));
    ["pause", "ended", "emptied"].forEach((type) => document.addEventListener(type, () => document.documentElement.setAttribute("data-pf-playing", "0"), true));
    // Zmiana utworu często podmienia tylko teksty (bez nowych elementów) — łapiemy więc zdarzenia odtwarzacza.
    // Nie „bąbelkują”, ale przechodzą przez document w fazie przechwytywania.
    ["loadstart", "loadedmetadata"].forEach((type) => document.addEventListener(type, update, true));
    // Okładka w nagłówku albumu wczytuje się później niż sama strona; plakietka jakości czeka na decyzję serwera.
    setInterval(() => { heroCover(); qualityBadge(); smartPlay(); }, 1500);
    added.add(document.body);
    update();
  }

  // Skrypt ładowany z <head> może ruszyć, zanim przeglądarka dojdzie do <body>.
  if (document.body) init();
  else document.addEventListener("DOMContentLoaded", init);
})();

// piterfy-cover-loader
;(() => {
  // Okładki: estetyczny zamiennik zamiast pustego, szarego kafla (cover-core.js + cover.js + cover.css); także w trybie Lite (tam płaski, bez gradientu).
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  if (!document.getElementById("pf-cover-css")) { const link = document.createElement("link"); link.rel = "stylesheet"; link.id = "pf-cover-css"; link.href = "/piterfy-ui/cover.css" + v; document.head.appendChild(link); }
  const load = (name) => new Promise((resolve) => { const el = document.createElement("script"); el.src = "/piterfy-ui/" + name + v; el.onload = el.onerror = resolve; document.head.appendChild(el); });
  (window.PiterfyCoverCore ? Promise.resolve() : load("cover-core.js")).then(() => load("cover.js"));  // boot.js zwykle załadował już rdzeń
})();
// piterfy-cover-loader-end

// piterfy-status-loader
;(() => {
  // Belka „brak połączenia”, błędy po ludzku i zapamiętane dane paneli (status-core.js + status.js); także w trybie Lite — tam jest najbardziej potrzebna.
  // Ładuje się jako pierwszy dodatek, bo strona startowa czeka na niego z zapamiętanymi danymi (zdarzenie pf-status-ready).
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (name) => new Promise((resolve) => { const el = document.createElement("script"); el.src = "/piterfy-ui/" + name + v; el.onload = el.onerror = resolve; document.head.appendChild(el); });
  load("status-core.js").then(() => load("status.js"));
})();
// piterfy-status-loader-end

// piterfy-connect-loader
;(() => { const s = document.createElement("script"); s.src = "/piterfy-ui/connect.js?v=20261224-1"; document.head.appendChild(s); })();

// piterfy-lyrics-loader
;(() => {
  if (document.documentElement.hasAttribute('data-pf-lite')) return;  // tryb Lite: napisy (teksty piosenek i transkrypcje) robi lite-captions.js, dociągany przy pierwszym otwarciu
  const version = Math.floor(Date.now()/6e5);
  const core = document.createElement('script');
  core.src = '/piterfy-ui/lyrics-core.js?v=' + version;
  core.onload = () => ['lyrics-source.js', 'lyrics.js'].forEach((name) => {   // źródło tekstu służy też Canvasowi; async=false pilnuje kolejności
    const ui = document.createElement('script'); ui.async = false; ui.src = '/piterfy-ui/' + name + '?v=' + version; document.head.appendChild(ui);
  });
  document.head.appendChild(core);
})();

// piterfy-miniplayer-loader
;(() => { if (document.documentElement.hasAttribute('data-pf-lite')) return; const s = document.createElement('script'); s.src = '/piterfy-ui/miniplayer.js?v=20261224-1'; document.head.appendChild(s); })();





















































// piterfy-crossfade-loader
;(() => {
  if (document.documentElement.hasAttribute('data-pf-lite')) return;  // tryb Lite: bez płynnego przejścia (dodatkowy graf Web Audio obciąża słabe urządzenia)
  const core = document.createElement('script');
  core.src = '/piterfy-ui/crossfade-core.js?v=20261224-1';
  core.onload = () => { const ui = document.createElement('script'); ui.src = '/piterfy-ui/crossfade.js?v=20261224-1'; document.head.appendChild(ui); };
  document.head.appendChild(core);
})();
// piterfy-crossfade-loader-end

// piterfy-defer-loader
;(() => {
  // Tryb Lite oszczędza start słabego urządzenia: dodatki, których nie widać na pierwszym ekranie, ładują się dopiero po załadowaniu strony i chwili
  // spokoju (albo od razu przy pierwszym dotyku), a strony „Statystyki”, „Wrapped” i „Audyt” dopiero, gdy ktoś na nie wejdzie (ich trasy i tak czekają
  // na moduł do 15 s). Poza trybem Lite wszystko ładuje się od razu, jak dotąd. Bez timerów cyklicznych: jeden setTimeout albo jeden nasłuch.
  const lite = document.documentElement.hasAttribute('data-pf-lite');
  const EVENTS = ['pointerdown', 'touchstart', 'keydown'];
  const later = (fn, ms) => {
    if (!lite) { fn(); return; }
    let done = false, timer = 0;
    const run = () => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      EVENTS.forEach((name) => window.removeEventListener(name, run, true));
      try { fn(); } catch (e) { /* dodatek nigdy nie psuje strony */ }
    };
    EVENTS.forEach((name) => window.addEventListener(name, run, { capture: true, passive: true }));
    const arm = () => { timer = setTimeout(run, ms > 0 ? ms : 4000); };
    if (document.readyState === 'complete') arm(); else window.addEventListener('load', arm, { once: true });
  };
  const route = (pattern, fn) => {
    if (!lite) { fn(); return; }
    let done = false;
    const check = () => {
      if (done || !pattern.test(location.hash || '')) return;
      done = true;
      window.removeEventListener('hashchange', check);
      try { fn(); } catch (e) { /* strona i tak pokaże, że modułu brak */ }
    };
    window.addEventListener('hashchange', check);
    check();
  };
  window.PiterfyDefer = { later, route };
})();
// piterfy-defer-loader-end

// piterfy-stats-loader
;(() => {
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const start = () => {
    const core = document.createElement('script');
    core.src = '/piterfy-ui/stats-core.js' + v;
    core.onload = () => { const ui = document.createElement('script'); ui.src = '/piterfy-ui/stats.js' + v; document.head.appendChild(ui); };
    document.head.appendChild(core);
  };
  window.PiterfyDefer.route(/^#\/(statystyki|wrapped)(\/|\?|$)/, start);   // Lite: dopiero na stronach Statystyki i Wrapped
})();
// piterfy-stats-loader-end

// piterfy-canvas-loader
;(() => {
  if (document.documentElement.hasAttribute('data-pf-lite')) return;  // tryb Lite: bez scen canvas
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const core = document.createElement('script');
  core.src = '/piterfy-ui/canvas-core.js' + v;
  core.onload = () => ['canvas-clips-core.js', 'canvas.js'].forEach((name) => {   // bez canvas-clips-core.js zostaje sama animacja
    const ui = document.createElement('script'); ui.async = false; ui.src = '/piterfy-ui/' + name + v; document.head.appendChild(ui);
  });
  document.head.appendChild(core);
})();
// piterfy-canvas-loader-end

// piterfy-morph-loader
;(() => {
  if (document.documentElement.hasAttribute('data-pf-lite')) return;  // tryb Lite: bez przejść morph (View Transitions)
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const el = document.createElement('script');
  el.src = '/piterfy-ui/morph.js?v=' + (m ? m[1] : '1');
  document.head.appendChild(el);
})();
// piterfy-morph-loader-end

// piterfy-extras-loader
;(() => {
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  (document.documentElement.hasAttribute('data-pf-lite') ? ["radio.js"] : ["radio.js", "radar.js"]).forEach((name) => { const el = document.createElement('script'); el.src = '/piterfy-ui/' + name + v; document.head.appendChild(el); });
})();
// piterfy-extras-loader-end

// piterfy-browse-loader
;(() => {
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (name, next) => { const el = document.createElement('script'); el.src = '/piterfy-ui/' + name + v; if (next) el.onload = next; document.head.appendChild(el); };
  const lite = document.documentElement.hasAttribute('data-pf-lite');  // tryb Lite: bez speed.js (owijanie fetch, kolory okładek) i strony wykonawcy z paralaksą
  if (!lite && !window.PiterfySpeed) load('speed-core.js', () => load('speed.js'));  // szybkość odczuwalna (okładki, stale-while-revalidate); boot.js zwykle ładuje ją wcześniej
  if (window.PiterfyPrefsCore) load('appearance.js'); else load('prefs-core.js', () => load('appearance.js'));  // „Wygląd”: podgląd i ustawienia (boot.js mógł już załadować rdzeń)
  load('continue-core.js', () => load('continue.js'));  // „Kontynuuj” i pora dnia na stronie startowej
  if (!lite) load('artist-core.js', () => load('artist.js'));  // strona wykonawcy: nagłówek, popularne, oś czasu
})();
// piterfy-browse-loader-end

// piterfy-hub-loader
;(() => {
  // „Teraz dla Ciebie” (strona startowa), podcasty z siatką i stroną audycji (#/audycja/<id>) oraz „Poranny przegląd” (hub-core.js + hub.js); także w trybie Lite
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (name, next) => { const el = document.createElement('script'); el.src = '/piterfy-ui/' + name + v; if (next) el.onload = next; document.head.appendChild(el); };
  load('hub-core.js', () => load('hub.js'));
})();
// piterfy-hub-loader-end

// piterfy-why-loader
;(() => {
  // „Dlaczego to polecone?” (why.js) i odtwarzacz podcastów (podcast.js: prędkość per audycja, „Do posłuchania”); także w trybie Lite — to zwykłe przyciski
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  ["why.css", "podcast.css"].forEach((name) => { const id = "pf-" + name.replace(".", "-"); if (document.getElementById(id)) return; const link = document.createElement("link"); link.rel = "stylesheet"; link.id = id; link.href = "/piterfy-ui/" + name + v; document.head.appendChild(link); });
  const load = (name) => new Promise((resolve) => { const el = document.createElement("script"); el.src = "/piterfy-ui/" + name + v; el.onload = el.onerror = resolve; document.head.appendChild(el); });
  // podcast-ux.js (rozdziały i pomijanie reklam) dokłada przyciski do paska, który buduje podcast.js; jego CSS dołącza sam
  // Lite: te moduły (~68 KB, trzy cykliczne timery) dochodzą po załadowaniu strony i chwili spokoju albo od razu przy pierwszym dotyku (PiterfyDefer.later);
  // rdzenie i style zostają na starcie, bo korzysta z nich strona startowa (hub.js). Poza trybem Lite bez zmian.
  const startUi = () => ["why.js", "podcast.js", "podcast-ux.js"].forEach(load);
  Promise.all(["why-core.js", "podcast-core.js", "podcast-ux-core.js"].map(load)).then(() => { if (window.PiterfyDefer) window.PiterfyDefer.later(startUi, 3000); else startUi(); });
})();
// piterfy-why-loader-end

// piterfy-flow-loader
;(() => {
  // Płynniejsze przejścia (dj-core.js + dj-flow.js: tempo, tonacja i energia z serwera; tylko poza trybem Lite) oraz transkrypcje podcastów
  // (transcript-core.js + transcript.js; w trybie Lite jako zwykły tekst). Cechy i transkrypcje to dodatki: bez serwera nic się nie zmienia.
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const lite = document.documentElement.hasAttribute('data-pf-lite');
  const load = (name) => new Promise((resolve) => { const el = document.createElement("script"); el.src = "/piterfy-ui/" + name + v; el.onload = el.onerror = resolve; document.head.appendChild(el); });
  if (!lite) {
    if (!document.getElementById("pf-dj-flow-css")) { const link = document.createElement("link"); link.rel = "stylesheet"; link.id = "pf-dj-flow-css"; link.href = "/piterfy-ui/dj-flow.css" + v; document.head.appendChild(link); }
    load("dj-core.js").then(() => load("dj-flow.js"));
  }
  // tryb nauki języków (lang-core.js + lang.js) dokłada się do okna transkrypcji: dwie kolumny, słowo → tłumaczenie → powtórki, pętla zdania i rozdziału
  // Lite: bez okna transkrypcji i trybu nauki (transcript.js, lang-core.js, lang.js: ~90 KB, stały licznik czasu); transkrypcje pokazują napisy z lite-captions.js
  // (lite.js dodaje shim window.PiterfyTranscript), a rdzeń zostaje, bo korzysta z niego podgląd transkrypcji w hub.js
  if (lite) load("transcript-core.js");
  else load("transcript-core.js").then(() => load("transcript.js")).then(() => load("lang-core.js")).then(() => load("lang.js"))
    // wyszukiwanie zunifikowane: karta „Szukaj w transkrypcjach” obejmuje też odcinki, audycje i słówka (search-all-core.js + search-all.js)
    .then(() => load("search-all-core.js")).then(() => load("search-all.js"));
})();
// piterfy-flow-loader-end
// piterfy-notify-loader
;(() => {
  // „Nowości” (notify-core.js + notify.js): dzwonek w pasku, lista nowych odcinków, albumów i odkryć; także w trybie Lite (tam z rzadszym odpytywaniem)
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (name, next) => { const el = document.createElement("script"); el.src = "/piterfy-ui/" + name + v; if (next) el.onload = next; document.head.appendChild(el); };
  window.PiterfyDefer.later(() => load("notify-core.js", () => load("notify.js")), 4000);   // Lite: dzwonek pojawia się po załadowaniu strony, nie przy starcie
})();
// piterfy-notify-loader-end
// piterfy-audit-loader
;(() => {
  // „Audyt biblioteki” (#/audyt): rdzeń, potem strona (audit.css dołącza sam audit.js); także w trybie Lite — to zwykła lista
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (name, next) => { const el = document.createElement("script"); el.src = "/piterfy-ui/" + name + v; if (next) el.onload = next; document.head.appendChild(el); };
  window.PiterfyDefer.route(/^#\/audyt(\/|\?|$)/, () => load("audit-core.js", () => load("audit.js")));   // Lite: dopiero na stronie Audyt
})();
// piterfy-audit-loader-end
// piterfy-import-loader
;(() => {
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (name, next) => { const el = document.createElement("script"); el.src = "/piterfy-ui/" + name + v; if (next) el.onload = next; document.head.appendChild(el); };
  window.PiterfyDefer.route(/^#\/import(\/|\?|$)/, () => load("song-import-core.js", () => load("song-import.js")));   // dopiero na tej stronie
})();
// piterfy-import-loader-end

// piterfy-glass-loader
;(() => {
  if (document.documentElement.hasAttribute('data-pf-lite')) return;  // tryb Lite: bez Liquid Glass
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (src, next) => { const s = document.createElement('script'); s.src = '/piterfy-ui/' + src + v; if (next) s.onload = next; document.head.appendChild(s); };
  const needCore = !window.PiterfyGlassCore;
  const ui = () => load('glass.js');
  if (needCore) load('glass-core.js', ui); else ui();
})();
// piterfy-glass-loader-end

// piterfy-feel-loader
;(() => {
  if (document.documentElement.hasAttribute('data-pf-lite')) return;  // tryb Lite: bez haptyki, gestów, fali dźwięku i „Cofnij” (boot.js dołączył już motion.css)
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  if (!document.getElementById('pf-motion-css')) { const link = document.createElement('link'); link.rel = 'stylesheet'; link.id = 'pf-motion-css'; link.href = '/piterfy-ui/motion.css' + v; document.head.appendChild(link); }
  const load = (name) => new Promise((resolve) => { const el = document.createElement('script'); el.src = '/piterfy-ui/' + name + v; el.onload = el.onerror = resolve; document.head.appendChild(el); });
  Promise.all(['feel-core.js', 'undo-core.js', 'gesture-core.js', 'wave-core.js'].map(load)).then(() => ['feel.js', 'gestures.js', 'wave.js'].forEach(load));
})();
// piterfy-feel-loader-end

// piterfy-lite-loader
;(() => {
  const m = document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/);
  const v = "?v=" + (m ? m[1] : "1");
  const load = (name, next) => { const el = document.createElement('script'); el.src = '/piterfy-ui/' + name + v; if (next) el.onload = next; document.head.appendChild(el); };
  const lite = document.documentElement.hasAttribute('data-pf-lite');
  if (lite && !document.getElementById('pf-lite-css')) { const link = document.createElement('link'); link.rel = 'stylesheet'; link.id = 'pf-lite-css'; link.href = '/piterfy-ui/lite.css' + v; document.head.appendChild(link); }
  load('lite-core.js', () => load(lite ? 'lite.js' : 'lite-hint.js'));  // Lite: duży odtwarzacz, głośność i napisy; pełna wersja: tylko mały plik z jednorazową podpowiedzią na słabym urządzeniu
})();
// piterfy-lite-loader-end

// piterfy-library-loader
;(() => { const s = document.createElement('script'); s.src = '/piterfy-ui/library.js?v=20261224-1'; document.head.appendChild(s); })();
// piterfy-library-loader-end



// piterfy-offline-loader
;(() => {const core=document.createElement("script");core.src="/piterfy-ui/offline-core.js?v=20261224-1";core.onload=()=>{const script=document.createElement("script");script.src="/piterfy-ui/offline-sync.js?v=20261224-1";document.head.append(script);};document.head.append(core);})();
// piterfy-offline-loader-end
