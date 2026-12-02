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
i tak). Ustawienia przez zmienne: `PITERFY_HOST` (thinkcentre), `PITERFY_DIR` (`~/piterfy-stack`), `PITERFY_REPO`,
`PITERFY_KEEP_STAMPS` (10), `PITERFY_SMOKE_TIMEOUT` (90 s), `PITERFY_DISCOVER_CONTAINER`, `PITERFY_BEETS_CONTAINER`,
`PITERFY_DJ_CONTAINER` (piterfy-dj), `PITERFY_CONNECT_CONTAINER` (piterfy-connect).

## Co dokąd jedzie

| Repozytorium | Serwer (`~/piterfy-stack/…`) | Restart |
|---|---|---|
| `connect/stack/discover/*.py` (bez `test_*`) | `discover/` | `piterfy-discover` |
| `connect/stack/discover/beets/*.py` | `discover/beets/` | `piterfy-beets` |
| `connect/stack/discover/podcasts.txt` | `discover/podcasts.txt` | — |
| `connect/web/*` (bez `*.test.cjs`) | `discover/navidrome-ui/` | — |
| `connect/stack/ops/*.sh` | `ops/` | — |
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

## Testy skryptu

```bash
bash connect/stack/ops/deploy.test.sh     # ssh, scp i docker to atrapy na lokalnym katalogu; potrzebne git, node, python3
```

Testy obejmują: kod DJ (plan, przebudowa obrazu, restart connect, test zgodności kodu w kontenerze także negatywny, cofnięcie z przebudową,
błąd builda, brak etykiety compose, `--only dj`), plan i `--dry-run` (nic nie zmienia), wdrożenie z kopią i manifestem, restarty tylko tam, gdzie trzeba, podbijanie
znacznika, rozjazd i `--force`, automatyczne cofnięcie po porażce testu (też gdy cofnięcie nie przechodzi testu), łańcuch ręcznych
cofnięć, retencję, kontrolę składni przed ruszeniem serwera, zamek, `--only`, `--dirty`.
