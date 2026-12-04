# Wdrożenia na serwer: `ops/deploy.sh`

Jedno polecenie z Maca (w repozytorium) zamiast ręcznego kopiowania: kontrola rozjazdu, kopia zapasowa, `scp`, sumy md5,
restart tylko tego, co trzeba, testy po wdrożeniu i **automatyczne cofnięcie**, gdy coś nie działa.

```bash
connect/stack/ops/deploy.sh status                 # co jest wdrożone, co czeka, czy serwer się nie rozjechał
connect/stack/ops/deploy.sh deploy --dry-run       # plan bez zmian (tylko odczyt na serwerze)
connect/stack/ops/deploy.sh deploy                 # wdrożenie zmian od ostatnio wdrożonej wersji
connect/stack/ops/deploy.sh rollback               # cofnięcie ostatniego wdrożenia (albo: rollback STAMP)
```

Opcje `deploy`: `--only web|server|dj|all` (zakres), `--base REV` (baza zamiast `.deployed-rev` z serwera), `--target REV`
(domyślnie HEAD), `--dirty` (pliki z katalogu roboczego, także niezacommitowane), `--force` (mimo rozjazdu; kopie powstają
i tak), `--host ADRES` (jeden adres na to wywołanie, patrz niżej). Ustawienia przez zmienne: `PITERFY_DIR` (`~/piterfy-stack`),
`PITERFY_REPO`, `PITERFY_KEEP_STAMPS` (10), `PITERFY_SMOKE_TIMEOUT` (90 s), `PITERFY_DISCOVER_CONTAINER`,
`PITERFY_BEETS_CONTAINER`, `PITERFY_DJ_CONTAINER` (piterfy-dj), `PITERFY_CONNECT_CONTAINER` (piterfy-connect), a adres serwera:

## Adres serwera (lista, nie jeden HostName)

Po restarcie serwer potrafi zmienić nazwę albo adres (4.12.2026: w Tailscale `server` → `pc`, więc `server.tail761586.ts.net` przestało
się rozwiązywać). Dlatego `deploy.sh` i `update.sh` próbują **listy adresów** po kolei i biorą pierwszy, który odpowiada I jest
serwerem Piterfy (istnieje katalog stosu i kontener `piterfy-discover`), więc nic nie trafia na przypadkowe urządzenie:

1. `--host ADRES` (wtedy tylko ten adres), 2. `PITERFY_HOST`, 3. `PITERFY_HOSTS` (spacje), 4. plik `~/.config/piterfy/hosts`
(po jednym w linii, `#` = komentarz; wzór: `ops/hosts.example`), 5. alias `thinkcentre` z `~/.ssh/config`.

Adres spoza `~/.ssh/config` dostaje `-i ~/.ssh/id_ed25519_piotr_rosinski -o IdentitiesOnly=yes` (`PITERFY_SSH_KEY`), `user@` (jeśli
brak) i `StrictHostKeyChecking=accept-new` (nowy klucz hosta jest zapisywany tylko dla adresów z Twojej listy; zmieniony klucz znanego
hosta nadal zatrzymuje połączenie). Limit połączenia: `PITERFY_CONNECT_TIMEOUT` (5 s). Gdy pierwszy adres nie działa, skrypt mówi,
którego użył, i podpowiada, jak dopisać go na początek listy.

```bash
connect/stack/ops/where-is-server.sh               # co działa: DNS, Tailscale, ssh i tożsamość dla każdego adresu z listy (nic nie skanuje)
connect/stack/ops/check-server.sh                  # kontrola z Maca (ssh, kontenery, opcjonalnie publiczny URL) z powiadomieniem po awarii
```

`check-server.sh` do uruchamiania z launchd (przykład: `ops/launchd/*.plist.example`) powiadamia dopiero po 10 minutach i 2 nieudanych
kontrolach, raz na 6 godzin przypomina i raz mówi „wrócił”. Po stronie serwera `ops/netwatch.sh` (timer: `ops/systemd/*.example`) co
minutę zapisuje `discover/state/netwatch.json`, a karta „Stan serwera” pokazuje z niego stan Tailscale, bramy LAN i niedawny restart.
Healthchecki i kolejność startu usług: `ops/compose-resilience.override.yml` (dla żywego serwera) i `connect/stack/compose.yaml`.

## Co dokąd jedzie

| Repozytorium | Serwer (`~/piterfy-stack/…`) | Restart |
|---|---|---|
| `connect/stack/discover/*.py` (bez `test_*`) | `discover/` | `piterfy-discover` |
| `connect/stack/discover/beets/*.py` | `discover/beets/` | `piterfy-beets` |
| `connect/stack/discover/podcasts.txt` | `discover/podcasts.txt` | — |
| `connect/web/*` (bez `*.test.cjs`) | `discover/navidrome-ui/` | — |
| `connect/stack/ops/*.sh` (w tym `backup.sh`, `restore.sh`, `install-backup-cron.sh`, `backup-lib.sh`, zob. `BACKUP.md`) | `ops/` | — |
| `connect/server/*.py` (bez `test_*`): kod DJ i Connect | `discover/connectserver/` | przebudowa obrazu `piterfy-dj` + restart `piterfy-connect` |

`piterfy.js` dostaje nowy znacznik `library.js?v=<stamp>` przy każdym wdrożeniu (także gdy zmienił się tylko `library.js`).
**Nie** są wdrażane automatycznie: `Caddyfile`, `compose.yaml`, `.env.example`, pliki `Dockerfile` (także `connect/server/Dockerfile.dj`),
`compose.service.yml`, `beets/config.yaml` (skrypt tylko głośno przypomina, że się zmieniły).

### Kod DJ (`connect/server/`)

Kontener `piterfy-dj` ma kod **wbudowany w obraz** (`Dockerfile.dj`: `COPY *.py /app/`, rootfs tylko do odczytu), więc samo
skopiowanie plików na serwer nic w nim nie zmienia. `piterfy-connect` natomiast czyta ten sam katalog `discover/connectserver/` jako
`/app:ro`. Gdy w planie są pliki `connect/server/*.py`, `deploy.sh`:

- po podmianie plików i sprawdzeniu sum restartuje `piterfy-connect`;
- przebudowuje obraz i odtwarza kontener: `docker compose -f … build piterfy-dj` oraz `up -d --no-deps piterfy-dj`. Pliki `-f` i nazwę
  usługi czyta z etykiet kontenera (`com.docker.compose.project.config_files`, `com.docker.compose.service`), bo usługa jest zdefiniowana
  w kilku plikach (`docker-compose.yml`, `docker-compose.override.yml`, `.dj-runtime.env`);
- w testach po wdrożeniu porównuje `md5sum /app/<plik>` **w kontenerze** (DJ i connect) z plikiem w `discover/connectserver/` oraz sprawdza,
  że log startu `piterfy-dj` nie zawiera `Traceback`. To wykrywa błąd „plik skopiowano, ale obraz jest stary”;
- przy porażce cofa pliki **i przebudowuje obraz** (`meta` zapisuje `rebuild_dj=1`); ręczny `rollback` robi to samo.

Bez zmian w `connect/server` nic się nie buduje, a `--only dj` wdraża tylko ten kod (`--only server` obejmuje go razem z discoverem i beets).

## Jak działa

1. **Baza:** wersja z `~/piterfy-stack/.deployed-rev`. Gdy pliku nie ma (pierwsze użycie), skrypt zakłada najnowszy tag, którego
   commit zaczyna się od „Release”, i mówi o tym wprost; to samo wymusisz przez `--base`.
2. **Rozjazd:** plik na serwerze musi być taki jak w bazie albo już taki jak w wersji docelowej. Inaczej (ktoś zmienił go ręcznie)
   deploy kończy się kodem 2 i niczego nie zmienia. Wdrożone wcześniej ręcznie pliki są po prostu pomijane.
3. **Kontrola lokalna** przed ruszeniem serwera: `node --check`, `ast` Pythona, `bash -n`.
4. **Kopia zapasowa:** `discover/backups/deploy-<stamp>/` z kopiami nadpisywanych plików, `manifest.tsv` (sumy md5, czy plik istniał)
   i `meta` (wersje, restarty). Zostaje 10 ostatnich wdrożeń; starsze kopie (`discover.py.<data>`) nie są ruszane.
5. **Podmiana:** `scp` do `~/piterfy-stack/.deploy-incoming/<stamp>/`, potem `mv` (atomowo), potem porównanie sum md5.
6. **Testy po restarcie** (ponawiane do 90 s): kontenery działają i zalogowały start, składnia wdrożonych plików
   (`python -I` w kontenerze), `discover.py --health-check`, `--discovery-stats` (gdy jest `discovery_learn.py`), trasa fal
   `/piterfy-api/peaks` (200/202, z tokenem Navidrome czytanym w kontenerze; nic nie jest wypisywane).
7. **Porażka testu → automatyczne cofnięcie** z kopii zapasowej (nowe pliki są usuwane), ponowny restart i test; `.deployed-rev`
   zostaje bez zmian.
8. **Sukces:** `.deployed-rev` = wdrożona wersja (tylko przy pełnym `deploy` z commita; `--only` i `--dirty` bazy nie przesuwają,
   a kolejne wdrożenie pominie pliki, które już są w wersji docelowej) oraz wpis w `.deployed-history`.

`rollback` przywraca pliki z kopii (domyślnie ostatniej niecofniętej), restartuje usługi z `meta`, sprawdza stan i oznacza kopię jako
cofniętą. Nowe pliki utworzone przez wdrożenie są usuwane tylko wtedy, gdy nie zmieniono ich po wdrożeniu.
Równoległe wdrożenia blokuje zamek `~/piterfy-stack/.deploy.lock` (zostaw go, jeśli inny deploy trwa; usuń ręcznie, jeśli został po awarii).

Kody wyjścia: `0` ok · `1` błąd użycia / kontrola lokalna / zamek · `2` rozjazd (nic nie zmieniono) · `3` test nie przeszedł,
wdrożenie cofnięte · `4` cofnięcie się nie udało albo nie przeszło testów (sprawdź ręcznie: `deploy.sh status`, `docker logs piterfy-discover`).

## Maile przez Resend (`ops/setup-resend.sh`, `ops/set-smtp.sh`)

Wysyłka maili Piterfy (domena `prosinski.eu`, nadawca `piterfy@prosinski.eu`) idzie przez Resend (`smtp.resend.com:465`). Jeden skrypt
robi całą konfigurację, a Ty podajesz tylko dwa klucze (bez echa albo ze zmiennych środowiskowych, nigdy w czacie):

```bash
export RESEND_API_KEY=…            # https://resend.com/api-keys → Full access (tylko do konfiguracji)
export CLOUDFLARE_API_TOKEN=…      # https://dash.cloudflare.com/profile/api-tokens → szablon „Edit zone DNS”, tylko strefa prosinski.eu
bash connect/stack/ops/setup-resend.sh --dry-run   # najpierw sam odczyt: pokazuje plan, nic nie zmienia
bash connect/stack/ops/setup-resend.sh --test      # pełna konfiguracja + próbny mail
```

Co robi (każdy krok jest idempotentny, drugi bieg niczego nie dubluje):

1. znajduje domenę w Resend albo ją tworzy (region `eu-west-1`) i czyta wymagane rekordy DNS (DKIM, SPF, MX);
2. w Cloudflare dopisuje te rekordy (`proxied=false`, TTL auto), a rekord Resend o innej treści aktualizuje. **Niczego nie usuwa i nie rusza
   cudzych rekordów:** poczta OVH na domenie głównej (MX, SPF) zostaje. Jeśli Resend wymagałby zmiany na domenie głównej albo jest kilka
   pasujących rekordów, skrypt zatrzymuje się **przed jakąkolwiek zmianą** (kod 5) i drukuje instrukcję ręczną;
3. wywołuje weryfikację i czeka do 10 minut (co 15 s), wypisując, które rekordy jeszcze nie propagowały;
4. tworzy klucz `piterfy-server` (`sending_access`, tylko ta domena; gdy nazwa istnieje, dopisuje datę, bo token widać tylko raz);
5. przekazuje go do `set-smtp.sh`, który wpisuje `SMTP_*` i `MAIL_FROM_*` do `~/piterfy-stack/.env` na serwerze (kopia `.env.bak-smtp-<czas>`,
   uprawnienia zachowane) i odtwarza `piterfy-discover` oraz `piterfy-dj`.

Opcje: `--domain`, `--from`, `--name`, `--region`, `--host`, `--test`, `--no-restart`, `--dry-run`; `--print-records` (bez tokenu Cloudflare: tworzy
domenę i drukuje rekordy do ręcznego wpisania), potem `--verify-only`; `--no-cloudflare` (DNS ręcznie, reszta automatycznie).
`set-smtp.sh` działa też osobno (np. po wymianie klucza): `RESEND_API_KEY=… bash connect/stack/ops/set-smtp.sh --test`.

Bezpieczeństwo: klucze są w środowisku procesu, nie w argumentach (`ps`), nie w plikach i nie w logach (każde wyjście jest maskowane); klucz
jedzie na serwer wejściem ssh. Klucz Cloudflare nigdy nie trafia do `set-smtp.sh` ani na serwer.

Kody wyjścia `setup-resend.sh`: `0` ok · `1` błąd użycia · `2` brak/zły klucz · `3` błąd Resend · `4` błąd Cloudflare (token, strefa) ·
`5` konflikt DNS (ręcznie) · `6` weryfikacja nie przeszła w limicie czasu (dokończ: `--verify-only`) · `7` `set-smtp.sh` się nie udało
(klucz wysyłkowy już istnieje w Resend: usuń go w panelu albo użyj od razu `set-smtp.sh`).

Cofanie: `.env` wraca z kopii `.env.bak-smtp-<czas>` (`cp -p` i `docker compose up -d --no-deps piterfy-discover piterfy-dj`). Rekordy DNS i domenę
usuwasz ręcznie (Cloudflare → DNS; Resend → Domains), skrypt niczego nie kasuje. Instrukcja dla użytkownika: `docs/wip/resend-setup.md`.

## Testy skryptu

```bash
bash connect/stack/ops/setup-resend.test.sh  # Resend i Cloudflare to lokalna atrapa HTTP; set-smtp to atrapa; potrzebne python3 i curl
bash connect/stack/ops/set-smtp.test.sh      # ssh i docker to atrapy; .env na katalogu tymczasowym (klucz poza argumentami, kopia, uprawnienia)
bash connect/stack/ops/deploy.test.sh     # ssh, scp i docker to atrapy na lokalnym katalogu; potrzebne git, node, python3
bash connect/stack/ops/backup.test.sh     # kopia zapasowa: backup, weryfikacja, przywracanie, retencja, crontab (zob. BACKUP.md)
bash connect/stack/ops/hosts.test.sh      # lista adresów, where-is-server, check-server (histereza), netwatch; atrapy ssh/docker/tailscale/ip/ping
```

Skrypty kopii zapasowej wdrażają się tą samą ścieżką co reszta `ops/*.sh` (scenariusz S17), ale same niczego nie uruchamiają: wpis crona
instaluje się osobno (`ops/install-backup-cron.sh`).

`hosts.test.sh` sprawdza kolejność kandydatów, odrzucanie cudzych komputerów (brak katalogu stosu albo kontenera discovera), opcje ssh
dla adresu spoza `~/.ssh/config`, `--host` i brak serwera (czytelny błąd), a dla `check-server.sh` próg czasu, brak spamu, przypomnienie
po 6 godzinach i jedną wiadomość o powrocie. Atrapy w `deploy.test.sh` i `update.test.sh` ustawiają `PITERFY_NO_VERIFY=1`.

Testy obejmują: kod DJ (plan, przebudowa obrazu, restart connect, test zgodności kodu w kontenerze także negatywny, cofnięcie z przebudową,
błąd builda, brak etykiety compose, `--only dj`), plan i `--dry-run` (nic nie zmienia), wdrożenie z kopią i manifestem, restarty tylko tam, gdzie trzeba, podbijanie
znacznika, rozjazd i `--force`, automatyczne cofnięcie po porażce testu (też gdy cofnięcie nie przechodzi testu), łańcuch ręcznych
cofnięć, retencję, kontrolę składni przed ruszeniem serwera, zamek, `--only`, `--dirty`.
