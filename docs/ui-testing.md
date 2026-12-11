# Testy UI: przepływy Maestro

Kilka krótkich przepływów w `.maestro/` przechodzi po najważniejszych ekranach i łapie to, czego nie widzą testy jednostkowe: aplikacja
nie startuje, ekran nie otwiera się, przycisk znika. Przykład: crash z `SummaryProvider` w wydaniu .45 przeszedłby wszystkie testy
jednostkowe, a otwarcie Ustawień w przepływie 05 by go złapało.

> **Uczciwie o stanie:** przepływy i workflow zostały napisane bez emulatora i bez zainstalowanego Maestro, więc **nigdy nie były
> uruchomione**. Identyfikatory i teksty wzięto z layoutów i zasobów (PL i EN w jednym wyrażeniu), ale pierwsze uruchomienie może
> wymagać drobnych poprawek selektorów. Traktuj je jako szkielet, który trzeba raz przejść z urządzeniem w ręku.

## Przepływy

| Plik | Co sprawdza | Wymaga serwera |
|---|---|---|
| `01_start.yaml` | zimny start, trzy zakładki dolnej nawigacji | tak (zalogowana aplikacja) |
| `02_play_song.yaml` | biblioteka → album → utwór → mini odtwarzacz, pauza/wznowienie | tak, z albumem |
| `03_podcast_chapters.yaml` | podcasty → audycja → odcinek → spis rozdziałów | tak, z audycją z rozdziałami |
| `04_unified_search.yaml` | wyszukiwanie w jednym polu, sekcje wyników | tak |
| `05_settings_search_and_reset.yaml` | „Najczęściej zmieniane”, wyszukiwarka ustawień, okno „Przywróć domyślne” (anulowane) | nie |
| `06_storage_usage.yaml` | strona „Zużycie i pamięć podręczna” | nie |

Przepływy zakładają **zalogowaną** aplikację: loginów i haseł nie ma w repozytorium. Zaloguj się raz ręcznie na emulatorze (stan zostaje
między przepływami; nie używaj `clearState`), albo w CI przekaż dane z sekretów.

## Uruchomienie lokalne

1. Zainstaluj Maestro (zob. <https://docs.maestro.dev>) i uruchom emulator z Androidem 12+.
2. Zbuduj i zainstaluj aplikację debug:

```bash
./gradlew installTempusDebug
```

3. Zaloguj się w aplikacji na serwer testowy.
4. Uruchom wszystkie przepływy albo tylko oznaczone tagiem:

```bash
maestro test .maestro --env APP_ID=eu.prosinski.piterfy.debug
```

```bash
maestro test .maestro --include-tags smoke --env APP_ID=eu.prosinski.piterfy.debug
```

Wariant `degoogled` ma identyfikator `eu.prosinski.piterfy.degoogled.debug`.

Wyszukiwanie z własnym zapytaniem: dopisz `--env QUERY=daft`.

## CI

Workflow `.github/workflows/ui-maestro.yml` uruchamia przepływy na emulatorze **tylko ręcznie** (`workflow_dispatch`). Nie jest częścią
`ci-gate` i nie blokuje wydań. Maestro jest pobierany w przypiętej wersji z weryfikacją sumy SHA-256, akcje są przypięte do commitów jak
w reszcie workflowów. Przepływy z danymi potrzebują serwera dostępnego z runnera i sekretów (`PITERFY_SERVER_URL`,
`PITERFY_SERVER_USER`, `PITERFY_SERVER_PASSWORD`); w tej chwili workflow nie loguje aplikacji sam, więc na czystym emulatorze
przejdzie najwyżej `05` i `06`.

## Testy zrzutowe (Paparazzi / Roborazzi): nie dodane

Zrzuty ekranów porównywane w testach jednostkowych (bez emulatora) byłyby dobrym uzupełnieniem, ale **nie zostały dodane**: nie dało się
tu zweryfikować, że wtyczki Paparazzi/Roborazzi działają z AGP 9.2.1 i Gradle 9.4, a zepsuty build jest gorszy niż brak zrzutów.
Jeśli ktoś to sprawdzi na osobnej gałęzi (`./gradlew recordPaparazziDebug` przechodzi i nie zmienia czasu `testTempusDebugUnitTest`),
można dodać zrzuty głównych ekranów w obu motywach i przy skali czcionki 1,0 i 2,0.

## Dopisywanie przepływów

- Selektory: najpierw identyfikator zasobu (`id:`), potem tekst z wyrażeniem `"English|Polski"`, żeby przepływ działał w obu językach.
- Przepływ ma być krótki (jedna rzecz) i nieszkodliwy: nie usuwa danych użytkownika i nie zmienia ustawień (wyjątek: tylko na emulatorze).
- Nowy ekran z wieloma stanami (pusty, błąd, offline) dostaje własny przepływ, jeśli da się go wywołać bez specjalnego serwera.
