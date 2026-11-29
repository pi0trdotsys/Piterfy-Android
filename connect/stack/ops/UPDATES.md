# Aktualizacje kontenerów: `ops/update.sh`

Bezpieczna aktualizacja jednej usługi na raz, z Maca, w repozytorium. Skrypt nic nie aktualizuje sam i nie zmienia pliku
`docker-compose.yml` na serwerze. Wdrożenia plików (discover, strona) robi osobno `ops/deploy.sh`; ten skrypt dotyczy **obrazów**.

## Szybki start

```bash
connect/stack/ops/update.sh check                       # co ma nowszą wersję (raport z serwera + rejestry; nic nie zmienia)
connect/stack/ops/update.sh apply navidrome --dry-run   # plan, tylko odczyt
connect/stack/ops/update.sh apply navidrome             # aktualizacja z kopią, testami i automatycznym cofnięciem
connect/stack/ops/update.sh status                      # ostatnie aktualizacje i działające obrazy
connect/stack/ops/update.sh rollback [STAMP] [--restore-data]
```

Usługi: `navidrome`, `slskd`, `caddy`, `beets`, `cloudflared`, `discover`. Aktualizuj po jednej i sprawdzaj, że wszystko gra,
zanim weźmiesz następną. Najlepiej w spokojnym momencie (Navidrome na chwilę przestaje odpowiadać).

## Co robi `apply`

1. **Blokada** (`~/piterfy-stack/.update.lock`): druga aktualizacja naraz się nie uruchomi.
2. **Sprawdza usługę**: kontener musi działać (inaczej nie da się stwierdzić, czy po aktualizacji działa).
3. **Kopia wolumenu** dla usług ze stanem: Navidrome (`piterfy-stack_navidrome_data`: baza, ok. 1,3 GB) i slskd
   (`piterfy-stack_slskd_data`: konfiguracja). Archiwum `.tgz` trafia do `~/piterfy-stack/backups/update-STAMP-USŁUGA/` i jest
   sprawdzane (czy da się je odczytać). **Bez kopii albo przy wolnym miejscu mniejszym niż 2× rozmiar wolumenu skrypt przerywa,
   zanim cokolwiek zmieni** (kod 2). `--no-backup` wymaga dodatkowo `--force`.
4. **Zapis starego obrazu**: znacznik `piterfy-rollback/USŁUGA:STAMP` (żeby `docker image prune` go nie usunął), `meta` z poprzednim
   obrazem i kopie plików compose.
5. **Aktualizacja**: `docker pull` (dla Caddy i beets: `docker compose build --pull`) i `docker compose up -d --no-deps USŁUGA`.
6. **Testy usługi** (z ponawianiem do `PITERFY_SMOKE_TIMEOUT`, domyślnie 120 s):

   | Usługa | Test |
   |---|---|
   | navidrome | `/ping` = 200, logowanie przez dane z kontenera discover, liczba utworów taka jak przed aktualizacją (±1%) |
   | slskd | sesja API i połączenie z Soulseek (`isLoggedIn`) |
   | caddy | `caddy validate` Caddyfile i odpowiedź 200/30x/401/403 |
   | beets | w logu linia „pilnuję” (import działa) |
   | cloudflared | w logu „Registered tunnel connection” |
   | discover | linia „Start:” w logu i `--health-check` |

7. **Porażka testu = automatyczne cofnięcie**: stary obraz wraca na swój znacznik, usługa jest odtwarzana i testowana jeszcze raz.
   **Dane z kopii są odtwarzane tylko wtedy, gdy nowa wersja zdążyła je zmigrować** (w jej logu jest „migrat…”,
   `PITERFY_MIGRATION_RE`), bo wtedy stary program mógłby ich nie odczytać. Przy zwykłej porażce samo odtworzenie starego obrazu
   wystarcza i dane nietknięte (bez utraty tego, co zapisało się w międzyczasie). Navidrome potrafi migrować bazę przy
   aktualizacji minor, dlatego kopia zostaje na `PITERFY_KEEP_DAYS` dni (7), potem jest sprzątana.
8. **Zwolnienie blokady** i sprzątanie kopii starszych niż `PITERFY_KEEP_DAYS` dni (bieżącej nigdy).

Kody wyjścia: `0` ok; `1` błąd użycia (albo trwa inna aktualizacja); `2` przerwano przed zmianami (kopia się nie udała, za mało
miejsca, usługa nie działa); `3` test po aktualizacji nie przeszedł, usługa **cofnięta i działa**; `4` cofnięcie się nie udało albo
po nim test nie przechodzi: sprawdź ręcznie (komunikat podaje katalog kopii i znacznik starego obrazu).

### Konkretna wersja (`--to`)

```bash
connect/stack/ops/update.sh apply navidrome --to 0.64.2            # znacznik
connect/stack/ops/update.sh apply navidrome --to sha256:abc…       # skrót obrazu
```

Skrypt pobiera wskazany obraz i nadaje mu **lokalnie** znacznik z pliku compose (np. `deluan/navidrome:latest`), więc plik compose
zostaje bez zmian, a kolejny zwykły `docker compose pull` wróciłby do „najnowszej”. To świadome: przypięcie na stałe robisz w pliku
compose (niżej).

### Ręczne cofnięcie

`update.sh rollback` cofa ostatnią niecofniętą aktualizację (albo wskazany STAMP z `status`). Domyślnie dane zostają, jak są; z
`--restore-data` wolumen jest **zastąpiony** kopią sprzed aktualizacji (stracisz zmiany zapisane od tego czasu: historię
odtwarzania, oceny z ostatnich godzin itd.), więc używaj tego tylko po nieudanej migracji.

## Jak sprawdzanie nowych wersji rozpoznaje aktualizacje

Co tydzień (`DISCOVER_CONTAINERS_CHECK_DAYS`) discover porównuje działające obrazy z rejestrami i wpisuje wynik do karty
„Stan serwera” (informacja, nigdy alarm) oraz do podsumowania tygodnia. Potrzebuje do tego raportu z serwera, bo sam nie ma dockera:

```bash
# cron na serwerze (crontab -e), poniedziałek 5:30, przed podsumowaniem tygodnia o 8:00
30 5 * * 1  ~/piterfy-stack/ops/containers-report.sh >/dev/null 2>&1
```

`ops/deploy.sh deploy` kopiuje skrypt do `~/piterfy-stack/ops/`. Ręcznie: `update.sh check` (pobiera raport z serwera, zapisuje go
tam jako `discover/state/containers.json` i porównuje z rejestrami na Macu).

Rodzaje aktualizacji:

| Rodzaj | Znaczenie |
|---|---|
| `patch` / `minor` / `major` | w rejestrze jest tag z wyższym numerem wersji niż etykieta `org.opencontainers.image.version` działającego obrazu (np. Navidrome 0.64.0 → 0.64.2) |
| `digest` | ten sam znacznik (np. `latest`, `3.12-alpine`), ale w rejestrze jest już inny obraz: przebudowa, poprawki bezpieczeństwa |

Obrazy budowane lokalnie (Caddy, beets, piterfy-dj) sprawdzamy przez obraz bazowy z ich `Dockerfile` (`FROM caddy:2-alpine`,
`FROM python:3.12-slim`). Jeśli obraz bazowy nie ma lokalnego skrótu (np. po `docker image prune`), wynik to „nie wiadomo”:
przebuduj z `--pull`, żeby go poznać. Kilka kontenerów na tym samym obrazie (discover i connect) liczy się jako jedna aktualizacja.

## Przypinanie wersji w `docker-compose.yml`

Dziś (stan z 2026-11-29) na serwerze: `deluan/navidrome:latest`, `slskd/slskd:latest`, `cloudflare/cloudflared:latest`,
`python:3.12-alpine` (discover i connect); Caddy i beets budowane z `caddy:2-builder`/`caddy:2-alpine` i `python:3.12-slim`.
Wszystko **niepinowane**: każdy `docker compose pull` albo przebudowa może zmienić wersję bez Twojej wiedzy. Repozytorium
(`connect/stack/compose.yaml`) przypina `python:3.12-alpine` do skrótu `@sha256:…`.

Rekomendacja (zmiana pliku compose jest Twoja, skrypt jej nie robi):

* **Navidrome i slskd**: przypnij do wersji (`deluan/navidrome:0.64.2`, `slskd/slskd:0.26.2`). To one trzymają Twoje dane i mogą migrować
  bazę, więc nowa wersja ma wchodzić świadomie, przez `update.sh apply … --to <wersja>`, z kopią.
* **cloudflared**: może zostać na `latest` (bezstanowy), ale cofnięcie działa tylko dzięki znacznikowi `piterfy-rollback/…`.
* **python (discover, connect)**: przypnij do skrótu jak w repozytorium: `python:3.12-alpine@sha256:…`. Kod discovera jest zamontowany z dysku,
  a nie wbudowany w obraz, więc zmiana obrazu to zmiana samego interpretera.
* **Caddy i beets**: przebudowuj przez `update.sh apply caddy|beets` (robi `build --pull`).

Przypięty obraz pokazuje w tygodniowym sprawdzeniu to, co w rejestrze jest pod tym **samym znacznikiem**: dla `…:0.64.2` nie ma
nowszej wersji, dopóki nie wyjdzie tag o wyższym numerze (wtedy `patch`/`minor`), a dla `python:3.12-alpine@sha256:…` raport mówi
`digest`, gdy znacznik `3.12-alpine` wskazuje już inny obraz (świadomy sygnał, że warto odświeżyć skrót).

## Testy

```bash
bash connect/stack/ops/update.test.sh                                   # update.sh i containers-report.sh na atrapie dockera i ssh
(cd connect/stack/discover && python3 -B -m unittest test_containers)   # porównanie z rejestrami (atrapa sieci)
```
