# Nocna kopia zapasowa Piterfy

Skrypty w `connect/stack/ops` (wdrażane na serwer przez `ops/deploy.sh` do `~/piterfy-stack/ops/`):

| Skrypt | Do czego |
|---|---|
| `backup.sh [run] [--dry-run]` / `backup.sh status` | wykonuje kopię, pokazuje plan, wypisuje ostatni status |
| `restore.sh list [--verify]` / `restore.sh restore <stamp\|latest> [--only …] [--dry-run] [--yes]` | lista kopii i przywracanie |
| `install-backup-cron.sh [--time HH:MM] [--dry-run] [--remove] [--show]` | wpis crona (domyślnie 03:15), idempotentny |
| `backup-lib.sh` | wspólne funkcje (nie uruchamia się samodzielnie) |
| `backup.test.sh` | testy z atrapami dockera, rsync i crontab oraz prawdziwymi plikami SQLite |

## Co jest w kopii

Jeden katalog na kopię: `~/piterfy-stack/backups/nightly-YYYYmmdd-HHMMSS/` (uprawnienia 700) z archiwum `backup.tar.zst` (albo `.tar.gz`,
gdy nie ma `zstd`), `manifest.txt` i `SHA256SUMS` (pliki 600). Składniki archiwum (nazwa = argument `--only`):

- `navidrome`: baza Navidrome (playlisty, oceny, gwiazdki). Leży w wolumenie Dockera, więc migawka idzie przez API SQLite z kontenera
  `python:3.12-alpine` (`docker run --volumes-from piterfy-navidrome`), nie przez kopiowanie żywego pliku.
- `dj`: `discover/dj-state/dj.sqlite` (migawka SQLite). `beets`: `discover/beets/library.db` (migawka SQLite).
- `discover`: cały `DATA_DIR` (`discover/state`: stan, ustawienia, słowniczek, powiadomienia, statystyki, dane Connect, tłumaczenia…) bez katalogów
  odtwarzalnych, plus `discover/podcasts.txt` i `liked_songs.csv`.
- `slskd` (opcjonalny): `slskd.yml` i `transfers.db` z wolumenu slskd.
- `config` (SEKRETY): `.env`, `.dj-runtime.env`, `docker-compose*.yml`, `Caddyfile`, `~/.msmtprc`.

Pomijane świadomie (duże albo odtwarzalne): cache i `artwork` Navidrome (1,3 GB), voice DJ, `peaks`/`features`/`spectrum.json` w beets,
`beets/backup` (1,7 GB starych kopii), transkrypty, wyniki pomijania reklam, rozdziały z RSS, cache słówek (`lang-lookup`), logi, muzyka (dysk USB)
i pliki Soulseek. Listę wyłączeń w `discover/state` zmienia `PITERFY_BACKUP_STATE_EXCLUDES`.

Weryfikacja po każdej kopii: suma SHA-256, test kompresji, lista plików archiwum i `PRAGMA integrity_check` każdej bazy po rozpakowaniu. Niepoprawna
kopia nie zostaje zatwierdzona (katalog `.partial` znika), a stare kopie nie są ruszane. Retencja: 7 ostatnich + po jednej (najnowszej) z 4 wcześniejszych
tygodni; kasuje wyłącznie katalogi `nightly-<stamp>` z manifestem, dopiero po udanej kopii.

## Status i alerty

Po każdym przebiegu `backup.sh` zapisuje `DATA_DIR/backup-status.json` (`at`, `ok`, `bytes`, `target`, `stamp`, `components`, `duration_s`, `remote`, `errors`,
`warnings`). Kartę „Stan serwera” i alerty robi discover (`health.py`): ostrzeżenie, gdy kopia ma ponad 36 h, alarm krytyczny po 72 h albo od razu przy
`ok=false`, ostrzeżenie przy błędzie kopii zdalnej. Alert idzie istniejącą drogą (Telegram i mail), więc skrypt nie wysyła własnych powiadomień.

Katalog stanu discovera należy do roota (kontener działa jako root), a cron uruchamia kopię jako zwykły użytkownik. Gdy zapis wprost się nie uda,
`backup.sh` zapisuje status przez `docker exec` w kontenerze `piterfy-discover` (zmienna `PITERFY_DISCOVER_CONTAINER`), bez zmiany uprawnień na serwerze.
Jeśli nie uda się ani jedno, ani drugie, skrypt ostrzega w logu, a alarm „brak kopii” nie zobaczy tej kopii.

## Instalacja (na serwerze)

```bash
bash ~/piterfy-stack/ops/backup.sh run --dry-run             # plan, szacunek, wolne miejsce
bash ~/piterfy-stack/ops/backup.sh run                       # pierwsza kopia ręcznie
bash ~/piterfy-stack/ops/install-backup-cron.sh --dry-run    # podgląd zmiany w crontabie
bash ~/piterfy-stack/ops/install-backup-cron.sh              # wpis na 03:15
```

## Przywracanie krok po kroku

1. `bash ~/piterfy-stack/ops/restore.sh list --verify`: wybierz kopię (stamp) i upewnij się, że ma `[OK]`.
2. `bash ~/piterfy-stack/ops/restore.sh restore <stamp> --dry-run`: weryfikacja i plan. Skrypt odmawia, gdy kopia jest uszkodzona.
3. `bash ~/piterfy-stack/ops/restore.sh restore <stamp> --yes` (bez `--only`: Navidrome, DJ, beets, discover i slskd; `--only dj,navidrome` zawęża). Skrypt robi
   kopię bezpieczeństwa nadpisywanych plików do `backups/pre-restore-<stamp>-<czas>`, zatrzymuje tylko potrzebne kontenery, przywraca, uruchamia je ponownie
   i sprawdza kontenery oraz integralność baz.
4. Konfigurację i sekrety (`.env`, compose, Caddyfile, `~/.msmtprc`) przywracasz tylko wyraźnie: `restore.sh restore <stamp> --only config --yes`.
5. Po nowej instalacji serwera: zainstaluj Dockera i skopiuj kopię do `~/piterfy-stack/backups/`, przywróć `--only config`, uruchom `docker compose up -d`,
   a potem wykonaj pełne przywracanie. Muzykę (dysk USB) trzeba odtworzyć osobno.
6. Przywrócenie ręczne bez skryptu: `zstd -d -c backup.tar.zst | tar -xf - -C /tmp/kopia` i podmiana potrzebnego pliku przy zatrzymanym kontenerze.

## Ostrzeżenia

- **Kopia na tym samym dysku nie chroni przed awarią dysku, kradzieżą ani pożarem.** Chroni przed pomyłką, błędem aktualizacji i uszkodzeniem bazy.
  Ustaw `PITERFY_BACKUP_REMOTE=host:/ścieżka` (rsync po ssh; opcjonalnie `PITERFY_BACKUP_RSH`), żeby kopia trafiała na drugą maszynę.
- Kopie zawierają sekrety (hasła, klucze API). Nie dodawaj ich do repozytorium, nie wysyłaj na obcy dysk bez szyfrowania i nie zmieniaj uprawnień 600/700.
- Kontener migawek (`--volumes-from`) widzi wszystkie wolumeny usługi, także bibliotekę muzyki, ale skrypt czyta tylko pliki baz i konfiguracji.
