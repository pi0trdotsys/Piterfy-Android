// Czysta logika Workera „puls serwera” (bez sieci, KV i zegara): testy w logic.test.js (node --test).
//
// Stan trzymany w KV pod jednym kluczem:
//   { lastSeen, status: "ok"|"fail", msg, down, downAlertAt, failing, failAlertAt, since }
// lastSeen = czas ostatniego pingu (ms), down = „brak pingów” zgłoszone, failing = serwer sam zgłosił awarię (status=fail).

export const DEFAULTS = { staleMin: 15, realertH: 6 };

export function parseConfig(env) {
  const num = (v, d, min) => {
    const n = Number(v);
    return Number.isFinite(n) && n >= min ? n : d;
  };
  return {
    staleMin: num(env && env.STALE_MIN, DEFAULTS.staleMin, 1),
    realertH: num(env && env.REALERT_H, DEFAULTS.realertH, 0),
  };
}

// Porównanie tokenów w stałym czasie (bez wczesnego wyjścia przy pierwszej różnicy).
export function tokenEquals(given, expected) {
  if (typeof given !== "string" || typeof expected !== "string" || expected.length === 0) return false;
  let diff = given.length ^ expected.length;
  const n = Math.max(given.length, expected.length);
  for (let i = 0; i < n; i++) diff |= (given.charCodeAt(i) || 0) ^ (expected.charCodeAt(i) || 0);
  return diff === 0;
}

// Status z zapytania: ?status=ok|up → "ok"; ?status=fail|down → "fail"; ścieżka …/fail też oznacza „fail” (styl Healthchecks).
export function parseStatus(searchParams, pathSuffix) {
  const raw = String((searchParams && searchParams.get && searchParams.get("status")) || "").toLowerCase();
  if (pathSuffix === "fail" || raw === "fail" || raw === "down" || raw === "failed") return "fail";
  return "ok";
}

export function cleanMessage(value) {
  return String(value || "").replace(/\s+/g, " ").trim().slice(0, 140);
}

export function minutes(ms) {
  return Math.max(0, Math.round(ms / 60000));
}

export function duration(ms) {
  const m = minutes(ms);
  if (m < 90) return `${m} min`;
  const h = Math.floor(m / 60);
  if (h < 48) return `${h} godz. ${String(m % 60).padStart(2, "0")} min`;
  return `${Math.floor(h / 24)} dni`;
}

export function emptyState() {
  return { lastSeen: null, status: "ok", msg: "", down: false, downAlertAt: null, failing: false, failAlertAt: null, since: null };
}

// Ping od serwera: zapisuje czas i status, od razu zgłasza awarię (status=fail) i powrót do normy / koniec przerwy w pingach.
// Zwraca { state, messages }, messages to teksty do wysłania na Telegram.
export function onPing(prev, ping, now, cfg = DEFAULTS) {
  const s = { ...emptyState(), ...(prev || {}) };
  const messages = [];
  const before = s.lastSeen;
  s.lastSeen = now;
  s.status = ping.status === "fail" ? "fail" : "ok";
  s.msg = cleanMessage(ping.msg);
  if (s.down) {
    messages.push(`✅ Serwer Piterfy znów odpowiada (przerwa trwała ${duration(now - (s.since || before || now))}).`);
    s.down = false;
    s.downAlertAt = null;
    s.since = null;
  }
  if (s.status === "fail") {
    const repeat = cfg.realertH > 0 && s.failAlertAt && now - s.failAlertAt >= cfg.realertH * 3600e3;
    if (!s.failing || repeat) {
      messages.push(`🔴 Serwer Piterfy zgłasza awarię${s.msg ? `: ${s.msg}` : "."}`);
      s.failAlertAt = now;
    }
    s.failing = true;
  } else if (s.failing) {
    messages.push("✅ Serwer Piterfy zgłasza, że stan wrócił do normy.");
    s.failing = false;
    s.failAlertAt = null;
  }
  return { state: s, messages };
}

// Zegar (cron co 5 min): gdy od ostatniego pingu minęło ≥ staleMin, alarm „brak pingów”; potem przypomnienie co realertH godzin.
// Bez żadnego pingu (świeża instalacja) nic nie zgłasza.
export function onTick(prev, now, cfg = DEFAULTS) {
  const s = { ...emptyState(), ...(prev || {}) };
  const messages = [];
  if (s.lastSeen == null) return { state: s, messages };
  const silent = now - s.lastSeen;
  if (silent < cfg.staleMin * 60e3) return { state: s, messages };
  if (!s.down) {
    s.down = true;
    s.since = s.lastSeen;
    s.downAlertAt = now;
    messages.push(`🔴 Serwer Piterfy nie odpowiada od ${duration(silent)}. Sprawdź zasilanie, internet i tunel Cloudflare.`);
  } else if (cfg.realertH > 0 && now - (s.downAlertAt || 0) >= cfg.realertH * 3600e3) {
    s.downAlertAt = now;
    messages.push(`🔴 Serwer Piterfy dalej nie odpowiada (już ${duration(silent)}).`);
  }
  return { state: s, messages };
}

// Przypomnienie o trwającej awarii zgłoszonej przez serwer, gdy pingi nadal przychodzą (cron woła to po `onTick`).
export function failReminder(prev, now, cfg = DEFAULTS) {
  const s = { ...emptyState(), ...(prev || {}) };
  if (!s.failing || s.down || cfg.realertH <= 0 || !s.failAlertAt || now - s.failAlertAt < cfg.realertH * 3600e3) {
    return { state: s, messages: [] };
  }
  s.failAlertAt = now;
  return { state: s, messages: [`🔴 Serwer Piterfy dalej zgłasza awarię${s.msg ? `: ${s.msg}` : "."}`] };
}

export function statusView(state, now, cfg = DEFAULTS) {
  const s = { ...emptyState(), ...(state || {}) };
  return {
    ok: s.lastSeen != null && !s.down && !s.failing,
    lastSeen: s.lastSeen,
    ageMin: s.lastSeen == null ? null : minutes(now - s.lastSeen),
    status: s.status,
    message: s.msg,
    down: s.down,
    failing: s.failing,
    staleMin: cfg.staleMin,
  };
}
