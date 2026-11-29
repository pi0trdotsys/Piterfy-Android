// Worker „puls serwera”: przyjmuje pingi od discovera i pisze na Telegramie, gdy ich zabraknie (albo serwer zgłosi awarię).
// Działa na darmowym koncie Cloudflare poza Twoim serwerem, więc zauważy awarię zasilania, internetu i tunelu.
//
//   GET|POST /ping/<token>           ping (opcjonalnie ?status=ok|fail&msg=…); /ping/<token>/fail = awaria (styl Healthchecks)
//   GET      /status/<token>         podgląd stanu w JSON
// Token można też podać nagłówkiem X-Heartbeat-Token zamiast w ścieżce (/ping, /status bez tokenu w adresie).
// Cron co 5 minut sprawdza, czy ping nie spóźnił się o STALE_MIN minut, i przypomina co REALERT_H godzin.
// Sekrety (wrangler secret put): HEARTBEAT_TOKEN, TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID. Binding KV: HEARTBEAT. Zmienne: STALE_MIN, REALERT_H.

import { cleanMessage, failReminder, onPing, onTick, parseConfig, parseStatus, statusView, tokenEquals } from "./logic.js";

const KEY = "state";

async function load(env) {
  try {
    const raw = await env.HEARTBEAT.get(KEY);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

async function save(env, state) {
  await env.HEARTBEAT.put(KEY, JSON.stringify(state));
}

async function telegram(env, text) {
  if (!env.TELEGRAM_BOT_TOKEN || !env.TELEGRAM_CHAT_ID) return false;
  const body = new URLSearchParams({ chat_id: env.TELEGRAM_CHAT_ID, text: `${text}`.slice(0, 4000), disable_web_page_preview: "true" });
  for (let attempt = 0; attempt < 2; attempt++) {     // jedna powtórka przy chwilowym błędzie sieci Telegrama
    try {
      const response = await fetch(`https://api.telegram.org/bot${env.TELEGRAM_BOT_TOKEN}/sendMessage`, { method: "POST", body });
      if (response.ok) return true;
    } catch {
      /* próbujemy jeszcze raz */
    }
  }
  return false;
}

async function notify(env, messages) {
  let all = true;
  for (const message of messages) all = (await telegram(env, message)) && all;
  return all;
}

function route(url, request) {
  // /ping/<token>[/fail], /status/<token> albo (token w nagłówku) /ping[/fail], /status
  const parts = url.pathname.split("/").filter(Boolean);
  const kind = parts[0];
  let rest = parts.slice(1);
  let suffix = "";
  if (rest.length && rest[rest.length - 1] === "fail") {
    suffix = "fail";
    rest = rest.slice(0, -1);
  }
  const token = rest[0] || request.headers.get("X-Heartbeat-Token") || "";
  return { kind, token, suffix };
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const { kind, token, suffix } = route(url, request);
    if (!["ping", "status"].includes(kind)) return new Response("Not found", { status: 404 });
    if (!tokenEquals(token, env.HEARTBEAT_TOKEN)) return new Response("Forbidden", { status: 403 });
    const cfg = parseConfig(env);
    const now = Date.now();
    if (kind === "status") {
      return Response.json(statusView(await load(env), now, cfg));
    }
    if (request.method !== "GET" && request.method !== "POST" && request.method !== "HEAD") {
      return new Response("Method not allowed", { status: 405 });
    }
    const status = parseStatus(url.searchParams, suffix);
    const previous = await load(env);
    const { state, messages } = onPing(previous, { status, msg: cleanMessage(url.searchParams.get("msg")) }, now, cfg);
    await deliver(env, state, messages);
    await save(env, state);
    return new Response("OK", { status: 200 });
  },

  async scheduled(event, env) {
    const cfg = parseConfig(env);
    const now = Date.now();
    const before = await load(env);
    if (!before) return;
    const first = onTick(before, now, cfg);
    const second = failReminder(first.state, now, cfg);
    const state = second.state;
    await deliver(env, state, [...first.messages, ...second.messages]);
    if (JSON.stringify(state) !== JSON.stringify(before)) await save(env, state);
  },
};

// Wysyła zaległe i nowe wiadomości; te, których Telegram nie przyjął, zostają w state.pending (cron ponowi je za 5 minut).
async function deliver(env, state, messages) {
  const queue = [...(Array.isArray(state.pending) ? state.pending : []), ...messages];
  if (!queue.length) {
    delete state.pending;
    return;
  }
  if (await notify(env, queue)) {
    delete state.pending;
  } else {
    state.pending = queue.slice(-5);
  }
}
