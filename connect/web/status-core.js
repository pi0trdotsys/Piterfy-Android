/* Piterfy — stan połączenia, błędy po ludzku i zapamiętane dane paneli: czysta logika bez DOM (testy: status-core.test.cjs).
 *
 *   describe(błąd)         → { kind, title, hint, action, tone, status }  jedno miejsce, które tłumaczy fetch/HTTP/Navidrome/piterfy-api na polski
 *   connection (step)      → automat „serwer nieosiągalny”: dwie nieudane próby z rzędu włączają belkę, pierwszy sukces ją zdejmuje
 *   backoffMs / formatDelay → kolejne próby ponawiania (2 s, 4 s, 8 s, 15 s, 30 s, potem co minutę)
 *   snapPack / snapUnpack  → zapamiętane dane panelu w localStorage (klucz z wersją i użytkownikiem, ważne 7 dni, z limitem rozmiaru)
 *   toastModel / stateModel / connectionAttr → jedna zwięzła forma komunikatu (toast), stanu pustego/ładowania/błędu i atrybutu html[data-pf-conn]
 *   skeletonMode           → „static” (bez pulsowania) na słabym urządzeniu, w trybie Lite, przy ograniczonym ruchu i oszczędzaniu danych
 *
 * Nie używa niczego nowszego niż Safari 15 (iPad mini 4). */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.PiterfyStatusCore = api;
})(typeof window !== "undefined" ? window : globalThis, () => {
  "use strict";
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;

  // ── błędy po ludzku ───────────────────────────────────────────────────────────────────────────────────────────

  /** Rodzaje błędów, które oznaczają „nie dotarliśmy do serwera” (pozostałe to odpowiedź serwera, nawet jeśli złą). */
  const CONNECTION_KINDS = ["offline", "network", "timeout", "unavailable"];

  const TEXTS = {
    offline: [tr("Brak internetu", "No internet"), tr("Urządzenie nie ma teraz sieci. Pokazuję to, co zapamiętane, a gdy sieć wróci, odświeżę dane.", "This device is offline. You are seeing saved data; it will refresh when you are back online."), "retry", "warn"],
    network: [tr("Nie mogę połączyć się z serwerem", "Can’t reach the server"), tr("Sprawdź, czy jesteś w sieci serwera i czy serwer działa. Spróbuję ponownie automatycznie.", "Check that you are on the server’s network and that the server is running. Piterfy will keep trying."), "retry", "warn"],
    timeout: [tr("Serwer odpowiada zbyt wolno", "The server is too slow to respond"), tr("Połączenie jest słabe albo serwer jest zajęty. Spróbuj ponownie za chwilę.", "The connection is weak or the server is busy. Try again in a moment."), "retry", "warn"],
    unavailable: [tr("Serwer się uruchamia", "The server is starting up"), tr("Piterfy albo Navidrome właśnie się restartuje (np. po aktualizacji). Zwykle trwa to do minuty.", "Piterfy or Navidrome is restarting (after an update, for example). It usually takes up to a minute."), "retry", "warn"],
    auth: [tr("Sesja wygasła", "Your session has expired"), tr("Zaloguj się ponownie w Piterfy.", "Sign in to Piterfy again."), "login", "error"],
    forbidden: [tr("Brak uprawnień", "No permission"), tr("To konto nie może tego zrobić. Poproś administratora o dostęp.", "This account can’t do that. Ask the administrator for access."), "none", "error"],
    pending: [tr("Te dane jeszcze się liczą", "This data is not ready yet"), tr("Serwer przygotowuje je w tle — wróć za kilka minut.", "The server is preparing it in the background. Come back in a few minutes."), "retry", "info"],
    notfound: [tr("Nie znaleziono", "Not found"), tr("Tej pozycji już nie ma — mogła zostać usunięta albo przeniesiona.", "This item is gone. It may have been deleted or moved."), "none", "error"],
    ratelimit: [tr("Za dużo zapytań naraz", "Too many requests at once"), tr("Poczekaj chwilę i spróbuj ponownie.", "Wait a moment and try again."), "retry", "warn"],
    server: [tr("Serwer zgłosił błąd", "The server reported an error"), tr("To po stronie serwera, nie Twojego urządzenia. Spróbuj ponownie; jeśli się powtarza, sprawdź Statystyki → Serwer.", "The problem is on the server, not on your device. Try again; if it keeps happening, check Statistics → Server."), "retry", "error"],
    rejected: [tr("Serwer nie przyjął zapytania", "The server rejected the request"), tr("Odśwież stronę. Jeśli się powtarza, zgłoś to administratorowi.", "Refresh the page. If it keeps happening, tell the administrator."), "retry", "error"],
    format: [tr("Nieczytelna odpowiedź serwera", "Unreadable response from the server"), tr("Serwer odpowiedział w nieznanym formacie — odśwież stronę.", "The server replied in an unknown format. Refresh the page."), "retry", "error"],
    unknown: [tr("Coś poszło nie tak", "Something went wrong"), tr("Spróbuj ponownie za chwilę.", "Try again in a moment."), "retry", "error"],
  };

  /** Kody błędów Subsonic/Navidrome (pole error.code w odpowiedzi „failed”). */
  function subsonicKind(code) {
    const n = Number(code);
    if (n === 40 || n === 41 || n === 42 || n === 43 || n === 44) return "auth";
    if (n === 50) return "forbidden";
    if (n === 70) return "notfound";
    return "unknown";
  }

  function statusKind(status, source) {
    const n = Number(status);
    if (n === 401) return "auth";
    if (n === 403) return "forbidden";
    if (n === 404) return source === "piterfy-api" ? "pending" : "notfound";
    if (n === 408) return "timeout";
    if (n === 429) return "ratelimit";
    if (n === 502 || n === 503 || n === 504) return "unavailable";
    if (n >= 500 && n < 600) return "server";
    if (n >= 400 && n < 500) return "rejected";
    return null;
  }

  /**
   * Zamienia dowolny „błąd” na rodzaj. Przyjmuje: liczbę (status HTTP), Error/DOMException z fetch, obiekt `{status, source}`,
   * odpowiedź Subsonic `{status:"failed", error:{code}}` (albo `{subsonic:{code}}`), `{offline:true}` i `{kind}` (już rozpoznany).
   */
  function kindOf(input) {
    if (input == null) return "unknown";
    if (typeof input === "number") return statusKind(input) || (input === 0 ? "network" : "unknown");
    if (typeof input === "string") return TEXTS[input] ? input : "unknown";
    if (input.kind && TEXTS[input.kind]) return input.kind;
    if (input.offline === true) return "offline";
    const sub = input.subsonic || (input.status === "failed" && input.error ? input.error : null);
    if (sub && sub.code != null) return subsonicKind(sub.code);
    if (typeof input.status === "number") {
      const k = statusKind(input.status, input.source);
      if (k) return k;
      if (input.status === 0) return "network";
    }
    const name = String(input.name || "");
    const message = String(input.message || "");
    if (name === "TimeoutError" || name === "AbortError") return "timeout";   // polifill AbortSignal.timeout w Safari 15 przerywa jako AbortError
    if (name === "SyntaxError") return "format";
    if (name === "TypeError" || /* i18n:ok (wzorzec: własne komunikaty błędów sieci) */ /failed to fetch|load failed|networkerror|network request failed|nie można połączyć/i.test(message)) return "network";
    return "unknown";
  }

  /** { kind, title, hint, action: "retry"|"login"|"none", tone: "info"|"warn"|"error", status } — gotowe do pokazania po polsku. */
  function describe(input) {
    const kind = kindOf(input);
    const t = TEXTS[kind];
    const status = input && typeof input === "object" && typeof input.status === "number" ? input.status : (typeof input === "number" ? input : null);
    return { kind, title: t[0], hint: t[1], action: t[2], tone: t[3], status, connection: CONNECTION_KINDS.indexOf(kind) >= 0 };
  }

  /** Jedna linijka do toastów i krótkich komunikatów: „Nie mogę połączyć się z serwerem.” (albo zapas, gdy nie wiadomo, co to było). */
  function line(input, fallback) {
    const info = describe(input);
    if (info.kind === "unknown" && fallback) return fallback;
    return info.title + ".";
  }

  /**
   * Komunikat po nieudanej akcji: „Nie udało się zapisać — nie mogę połączyć się z serwerem.” dla znanych błędów. Dla nierozpoznanych: własny tekst
   * błędu (gdy kod rzucił Error z polskim komunikatem; wyłącza go own === false) albo „Nie udało się zapisać. Spróbuj ponownie.”.
   */
  function failLine(input, what, own) {
    const info = describe(input);
    const lead = String(what || tr("Nie udało się", "That did not work")).replace(/[.\s]+$/, "");
    if (info.kind !== "unknown") return lead + " — " + info.title.charAt(0).toLowerCase() + info.title.slice(1) + ".";
    const message = input && typeof input === "object" && typeof input.message === "string" ? input.message.trim() : "";
    if (own !== false && message) return message;
    return lead + tr(". Spróbuj ponownie.", ". Try again.");
  }

  /** Czy błąd z fetch warto liczyć jako „serwer nieosiągalny”: błąd sieci, przekroczenie czasu (nie ręczne przerwanie) i 502/503/504. */
  function countsAsDown(err, status) {
    if (typeof status === "number") return status === 0 || status === 502 || status === 503 || status === 504;
    if (!err) return false;
    const name = String(err.name || "");
    if (name === "AbortError") return false;    // przerwane przez kod strony (np. nowe wyszukiwanie), nie przez sieć
    return name === "TimeoutError" || kindOf(err) === "network";
  }

  // ── automat połączenia ────────────────────────────────────────────────────────────────────────────────────────

  const FAIL_THRESHOLD = 2;
  const STEPS = [2000, 4000, 8000, 15000, 30000, 60000];

  /** Opóźnienie przed kolejną próbą (ms). `rand` (0..1) dodaje ±15% rozrzutu, żeby wiele kart nie uderzało w serwer jednocześnie. */
  function backoffMs(attempt, rand) {
    const n = Math.max(0, Math.floor(Number(attempt) || 0));
    const base = STEPS[Math.min(n, STEPS.length - 1)];
    return typeof rand === "number" ? Math.round(base * (0.85 + 0.3 * Math.min(1, Math.max(0, rand)))) : base;
  }

  /** „8 s”, „1 min”. */
  function formatDelay(ms) {
    const s = Math.max(1, Math.round(Number(ms) / 1000));
    return s < 60 ? s + " s" : Math.round(s / 60) + " min";
  }

  function connectionInitial() {
    return { down: false, offline: false, failures: 0, attempt: 0, since: 0, changed: null };
  }

  /**
   * Zdarzenia: {type:"fail"} (nieudane zapytanie strony), {type:"probe-fail"} (nieudana próba z belki), {type:"ok"} (cokolwiek się udało),
   * {type:"offline"} / {type:"online"} (zdarzenia przeglądarki). `changed` w wyniku to "down" albo "up" tylko w chwili przełączenia.
   */
  function connectionStep(state, event, now) {
    const s = Object.assign(connectionInitial(), state, { changed: null });
    const type = event && event.type;
    const t = Number(now) || 0;
    if (type === "ok") {
      const wasDown = s.down;
      s.down = false; s.offline = false; s.failures = 0; s.attempt = 0; s.since = 0;
      if (wasDown) s.changed = "up";
    } else if (type === "offline") {
      s.offline = true;
      if (!s.down) { s.down = true; s.since = t; s.changed = "down"; }
    } else if (type === "online") {
      s.offline = false;
      s.attempt = 0;                // sieć wróciła: pierwsza próba od razu, nie po starym, długim odstępie
    } else if (type === "fail" || type === "probe-fail") {
      s.failures += 1;
      if (type === "probe-fail") s.attempt += 1;
      if (!s.down && s.failures >= FAIL_THRESHOLD) { s.down = true; s.since = t; s.changed = "down"; }
    }
    return s;
  }

  /** Napisy belki dla danego stanu: { title, hint, button, retryIn } (retryIn tekstem: „8 s”). */
  function barText(state, rand) {
    const info = describe(state.offline ? { offline: true } : { kind: "network" });
    const wait = backoffMs(state.attempt, rand);
    return { title: info.title, hint: info.hint, button: tr("Spróbuj ponownie", "Try again"), retryIn: formatDelay(wait), wait };
  }

  /** Czy adres z tej samej domeny dotyczy API, którego stanu pilnujemy (Subsonic, natywne API Navidrome, Piterfy). */
  function trackedPath(pathname) {
    return /^\/(rest|api|piterfy-api)\//.test(String(pathname || ""));
  }

  // ── bramka /piterfy-api/: po 3 porażkach z rzędu odrzuca zapytania od razu na 30 s (potem 1, 2, 5 min), po przerwie przepuszcza próbę ──
  const GATE_STEPS = [30000, 60000, 120000, 300000];
  const isApiPath = (pathname) => /^\/piterfy-api\//.test(String(pathname || ""));
  const apiGateInitial = () => ({ fails: 0, trips: 0, openUntil: 0 });
  const apiGateAllows = (state, now) => (Number(now) || 0) >= ((state && state.openUntil) || 0);

  /** Zdarzenia: {type:"ok"} albo {type:"fail"} (błąd sieci, czas, 502/503/504). Po pierwszym otwarciu wystarczy jedna porażka. */
  function apiGateStep(state, event, now) {
    const s = Object.assign(apiGateInitial(), state);
    if (event && event.type === "ok") return apiGateInitial();
    if (event && event.type === "fail" && ++s.fails >= (s.trips > 0 ? 1 : 3)) {
      s.openUntil = (Number(now) || 0) + GATE_STEPS[Math.min(s.trips++, 3)];
      s.fails = 0;
    }
    return s;
  }

  /** TypeError, więc reszta strony traktuje odrzucenie jak zwykły błąd sieci (kindOf → "network"). */
  function apiGateError() {
    const error = new TypeError(tr("Piterfy: usługa chwilowo nie odpowiada", "Piterfy: the service is not responding right now"));
    error.pfGate = true;
    return error;
  }

  // ── zapamiętane dane paneli ───────────────────────────────────────────────────────────────────────────────────

  const SNAP_PREFIX = "pf-snap-v1:";
  const SNAP_VERSION = 1;
  const SNAP_MAX_AGE_MS = 7 * 86400000;
  const SNAP_MAX_CHARS = 300000;

  const snapKey = (page, user) => SNAP_PREFIX + String(user || "") + ":" + String(page || "");

  /** Tekst do zapisania albo null (nie da się zserializować albo za duże — wtedy lepiej nic nie zapamiętywać). */
  function snapPack(data, now, maxChars) {
    if (data == null || typeof data !== "object") return null;
    try {
      const text = JSON.stringify({ v: SNAP_VERSION, at: Number(now) || 0, d: data });
      return text.length <= (maxChars || SNAP_MAX_CHARS) ? text : null;
    } catch (e) { return null; }
  }

  /** { data, at, age } albo null (brak, uszkodzone, inna wersja, starsze niż maxAge). */
  function snapUnpack(raw, now, maxAge) {
    if (!raw || typeof raw !== "string") return null;
    let parsed;
    try { parsed = JSON.parse(raw); } catch (e) { return null; }
    if (!parsed || parsed.v !== SNAP_VERSION || typeof parsed.at !== "number" || !parsed.d || typeof parsed.d !== "object") return null;
    const age = Math.max(0, (Number(now) || 0) - parsed.at);
    if (age > (maxAge || SNAP_MAX_AGE_MS)) return null;
    return { data: parsed.d, at: parsed.at, age };
  }

  /** Klucze zapamiętanych danych innych użytkowników (urządzenie współdzielone): do skasowania. */
  function foreignSnapshotKeys(keys, user) {
    const mine = SNAP_PREFIX + String(user || "") + ":";
    return (keys || []).filter((k) => typeof k === "string" && k.indexOf(SNAP_PREFIX) === 0 && k.indexOf(mine) !== 0);
  }

  /** „przed chwilą”, „5 min temu”, „3 godz. temu”, „wczoraj”, „4 dni temu”. */
  function ageLabel(ageMs) {
    const m = Math.floor(Math.max(0, Number(ageMs) || 0) / 60000);
    if (m < 1) return tr("przed chwilą", "just now");
    if (m < 60) return m + tr(" min temu", " min ago");
    const h = Math.floor(m / 60);
    if (h < 24) return h + tr(" godz. temu", " hr ago");
    const d = Math.floor(h / 24);
    return d < 2 ? tr("wczoraj", "yesterday") : d + tr(" dni temu", " days ago");
  }

  // ── szkielety ─────────────────────────────────────────────────────────────────────────────────────────────────

  /** "static" = szkielet bez pulsowania (nic się nie rusza, nic nie przepala baterii ani słabego procesora), "pulse" = z pulsowaniem. */
  function skeletonMode(env) {
    const e = env || {};
    if (e.lite || e.reducedMotion || e.saveData) return "static";
    if (typeof e.deviceMemory === "number" && e.deviceMemory > 0 && e.deviceMemory <= 2) return "static";
    return "pulse";
  }

  // ── komunikaty i stany: jedna forma dla wszystkich paneli ──
  const TOAST_TONES = ["info", "ok", "warn", "error"], STATE_KINDS = ["empty", "loading", "error"];

  /** Toast z tekstu albo { text, action, ms, tone }: 4 s (7 z przyciskiem); błąd to role="alert". */
  function toastModel(input) {
    const o = input && typeof input === "object" ? input : { text: input };
    const action = o.action ? String(o.action) : "", tone = TOAST_TONES.indexOf(o.tone) >= 0 ? o.tone : "info";
    return { text: String(o.text == null ? "" : o.text).trim(), action, tone, ms: Number(o.ms) > 0 ? Math.min(Number(o.ms), 30000) : (action ? 7000 : 4000), role: tone === "error" ? "alert" : "status" };
  }

  /** Stan panelu: "empty" (title, hint, action), "loading" (szkielet) albo "error" (z describe(opts.error); retry:false bez przycisku). */
  function stateModel(kind, opts) {
    const o = opts || {}, k = STATE_KINDS.indexOf(kind) >= 0 ? kind : "empty";
    if (k === "error") {
      const info = describe(o.error), retry = info.action === "retry" && o.retry !== false;
      return { kind: k, tone: info.tone, title: info.title, hint: info.hint, role: "alert", busy: false,
        action: info.action === "login" ? { label: tr("Zaloguj się", "Sign in"), href: "#/login" } : (retry ? { label: tr("Spróbuj ponownie", "Try again"), attr: o.retryAttr || "data-pf-status-retry" } : null) };
    }
    if (k === "loading") return { kind: k, tone: "info", title: String(o.title || ""), hint: "", role: "status", busy: true, lines: Math.max(1, Math.min(Number(o.lines) || 3, 8)), action: null };
    const a = o.action && o.action.label ? { label: String(o.action.label), attr: o.action.attr || "", href: o.action.href || "" } : null;
    return { kind: k, tone: "info", title: String(o.title || ""), hint: String(o.hint || ""), role: "status", busy: false, action: a };
  }

  /** html[data-pf-conn]: "offline", "down" (serwer nie odpowiada) albo "". */
  function connectionAttr(conn) { return !conn ? "" : conn.offline ? "offline" : conn.down ? "down" : ""; }

  /** Krótkie „dlaczego” dla wyszarzonej akcji (title / toast). */
  function needsNetText(attr) { return attr === "offline" ? tr("Wymaga sieci — urządzenie jest offline.", "Needs a connection. This device is offline.") : attr === "down" ? tr("Wymaga serwera — teraz nie odpowiada.", "Needs the server, which is not responding right now.") : ""; }

  return {
    CONNECTION_KINDS, TOAST_TONES, STATE_KINDS, toastModel, stateModel, connectionAttr, needsNetText, FAIL_THRESHOLD, SNAP_PREFIX, SNAP_VERSION, SNAP_MAX_AGE_MS, SNAP_MAX_CHARS,
    kindOf, describe, line, failLine, countsAsDown, statusKind, subsonicKind,
    backoffMs, formatDelay, connectionInitial, connectionStep, barText, trackedPath,
    GATE_STEPS, isApiPath, apiGateInitial, apiGateAllows, apiGateStep, apiGateError,
    snapKey, snapPack, snapUnpack, foreignSnapshotKeys, ageLabel, skeletonMode,
  };
});
