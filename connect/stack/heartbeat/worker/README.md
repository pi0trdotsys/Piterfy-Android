# Zewnętrzny „puls” serwera Piterfy

**Po co.** Maile i wiadomości na Telegramie o awarii wysyła sam serwer, więc gdy zniknie prąd, internet albo tunel Cloudflare,
nic nie przyjdzie. Puls działa odwrotnie: discover co 5 minut wysyła krótki ping do usługi **poza serwerem**, a ta usługa pisze do
Ciebie na Telegramie, kiedy pingi przestaną przychodzić (albo gdy serwer sam zgłosi, że jest z nim źle).

Są dwie drogi, ta sama strona serwera (`DISCOVER_HEARTBEAT_URL` w `.env`):

1. **Własny Worker Cloudflare** (ten katalog), darmowy plan, masz pełną kontrolę. Poniżej krok po kroku.
2. **Healthchecks.io** (darmowe konto): bez własnego kodu, patrz „Alternatywa” na końcu.

Nic z tego nie jest wdrażane automatycznie: konto, sekrety i `wrangler deploy` robisz Ty.

## Co robi Worker

| Adres | Działanie |
|---|---|
| `GET/POST /ping/<token>` | ping „żyję”; `?status=fail&msg=opis` = serwer zgłasza awarię; `/ping/<token>/fail` to samo (styl Healthchecks) |
| `GET /status/<token>` | podgląd JSON: kiedy ostatni ping, czy trwa alarm |

* Cron co 5 minut: gdy od ostatniego pingu minęło **STALE_MIN** minut (domyślnie 15), wysyła „🔴 Serwer Piterfy nie odpowiada od N min”,
  potem przypomina co **REALERT_H** godzin (domyślnie 6, `0` = bez przypomnień).
* Po powrocie pingów: „✅ Serwer Piterfy znów odpowiada (przerwa trwała …)”.
* `status=fail` (discover wysyła je, gdy stan serwera jest krytyczny, np. odmontowany dysk, albo główna pętla stoi od 6 godzin):
  natychmiastowy alarm z opisem, przypomnienie co 6 godzin i „✅ stan wrócił do normy”.
* Gdy Telegram chwilowo nie odpowiada, wiadomość czeka w kolejce i wychodzi przy następnym cronie.
* Token w adresie (albo w nagłówku `X-Heartbeat-Token`) chroni przed cudzymi pingami; zły token to 403.

## Wdrożenie (jednorazowo, ok. 10 minut)

Potrzebujesz: konta Cloudflare (to samo co dla tunelu), Node.js na Macu i bota Telegrama (ten sam `TELEGRAM_BOT_TOKEN` i `TELEGRAM_CHAT_ID`,
których używa discover; możesz też założyć osobnego bota).

```bash
cd connect/stack/heartbeat/worker
npx wrangler login                      # otworzy przeglądarkę i poprosi o zalogowanie do Cloudflare
npx wrangler kv namespace create HEARTBEAT
```

Ostatnie polecenie wypisze `id = "…"`: wklej go w `wrangler.toml` w miejsce `WKLEJ_ID_NAMESPACE_KV`.

```bash
# losowy token (jedno długie hasło; trafi też do .env serwera)
openssl rand -hex 24
npx wrangler secret put HEARTBEAT_TOKEN       # wklej wygenerowany token
npx wrangler secret put TELEGRAM_BOT_TOKEN    # token bota Telegrama
npx wrangler secret put TELEGRAM_CHAT_ID      # Twój chat_id
npx wrangler deploy
```

`wrangler deploy` wypisze adres Workera, np. `https://piterfy-heartbeat.<twoje-konto>.workers.dev`.

Sprawdź ręcznie (zamień adres i token):

```bash
curl "https://piterfy-heartbeat.<konto>.workers.dev/ping/<token>"          # → OK
curl "https://piterfy-heartbeat.<konto>.workers.dev/status/<token>"        # → {"ok":true,"ageMin":0,…}
curl "https://piterfy-heartbeat.<konto>.workers.dev/ping/<token>?status=fail&msg=test"   # → przyjdzie 🔴 na Telegram
curl "https://piterfy-heartbeat.<konto>.workers.dev/ping/<token>"          # → przyjdzie ✅ „stan wrócił do normy”
```

### Po stronie serwera

Dopisz do `~/piterfy-stack/.env`:

```
DISCOVER_HEARTBEAT_URL=https://piterfy-heartbeat.<konto>.workers.dev/ping/<token>
```

i odtwórz kontener (zwykły `docker restart` nie wczytuje `.env`):

```bash
cd ~/piterfy-stack && docker compose up -d --no-deps piterfy-discover
docker exec piterfy-discover python /app/discover.py --test-heartbeat      # → „Ping do … HTTP 200 — działa.”
```

W Statystykach → Serwer pojawi się pozycja „Puls zewnętrzny: ostatni ping OK · 2 min temu”. Pełny test alarmu: wyłącz na chwilę
discover (`docker stop piterfy-discover`), po ~20 minutach przyjdzie 🔴, po `docker start piterfy-discover` ✅.

### Ustawienia discovera (`.env`)

| Zmienna | Domyślnie | Znaczenie |
|---|---|---|
| `DISCOVER_HEARTBEAT_URL` | | adres pingu; pusty = puls wyłączony |
| `DISCOVER_HEARTBEAT_EVERY_MIN` | `5` | co ile minut ping |
| `DISCOVER_HEARTBEAT_STYLE` | `auto` | `worker`, `healthchecks`, `kuma` (auto rozpoznaje po adresie) |
| `DISCOVER_HEARTBEAT_TOKEN` | | token nagłówkiem `X-Heartbeat-Token`, gdy adres nie może go zawierać |
| `DISCOVER_HEARTBEAT_STALL_H` | `6` | po ilu godzinach bez obiegu głównej pętli zgłosić awarię |

Zmienne Workera (`wrangler.toml`): `STALE_MIN` (15), `REALERT_H` (6).

## Limity darmowego planu Cloudflare

Ping co 5 minut to ok. 288 zapisów do KV dziennie (limit darmowego planu: 1000 zapisów) i 288 wywołań crona, więc mieści się z zapasem.
Nie skracaj `DISCOVER_HEARTBEAT_EVERY_MIN` poniżej 2 minut, bo przekroczysz dzienny limit zapisów KV.

## Alternatywa: Healthchecks.io (bez własnego kodu)

1. Załóż darmowe konto na healthchecks.io i dodaj sprawdzenie (np. „Piterfy”) z okresem 5 minut i tolerancją 10 minut.
2. W Integrations podłącz Telegram (kreator poprowadzi Cię przez bota).
3. Skopiuj adres pingu (`https://hc-ping.com/<uuid>`) do `.env`:
   ```
   DISCOVER_HEARTBEAT_URL=https://hc-ping.com/<uuid>
   ```
4. Odtwórz kontener i sprawdź `--test-heartbeat`, jak wyżej.

Discover sam rozpozna styl Healthchecks: sukces to ping na adres, awaria to ping na `…/fail` (usługa alarmuje od razu).
Uptime Kuma (własny serwer, tryb „Push”) też działa: adres `…/api/push/<klucz>` jest rozpoznawany, a status idzie jako `?status=up|down`.

## Testy

```bash
node --test connect/stack/heartbeat/worker/                                   # logika i Worker z atrapami KV i Telegrama
(cd connect/stack/discover && python3 -B -m unittest test_heartbeat)           # nadawca w discoverze
```
