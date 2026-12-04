# CI: bramki jakości na GitHubie

Testy uruchamiają się automatycznie przy każdym pull requeście (do `main` i `development`), przy każdym pushu na te gałęzie, przed
publikacją wydania i raz na dobę. Wszystkie bramki da się uruchomić lokalnie tymi samymi poleceniami (niżej).

## Co uruchamia `ci.yml`

| Job | Co robi | Kiedy |
| --- | --- | --- |
| `changes` | Ustala, które obszary repozytorium zmienił PR (poza PR zawsze „wszystkie") | zawsze |
| `android` | Testy jednostkowe obu wariantów (`tempus`, `degoogled`), lint release obu wariantów, build debug obu wariantów | zmiany w `app/`, `gradle/`, plikach Gradle |
| `python` (full) | Testy serwera: `connect/stack/discover`, `connect/server`, `connect/discovery`, z numpy i ffmpeg, więc testy DJ z prawdziwym dekoderem faktycznie biegną | zmiany w `connect/stack/discover`, `connect/server`, `connect/discovery` |
| `python` (minimal) | To samo bez numpy i ffmpeg: testy DJ muszą się **pominąć**, nie paść (wcześniej taki błąd wywrócił wydanie) | jak wyżej |
| `web` | `node --check` wszystkich plików `connect/web/*.js` i `node --test connect/web/*.test.cjs` (razem z zgodnością z Safari 15 i trybem Lite) | zmiany w `connect/web/` |
| `ops-linux` | `deploy.test.sh` i `update.test.sh` na Linuksie (serwer jest udawany); **wymagany**, bo runner jest zawsze dostępny | zmiany w `connect/stack/` |
| `ops` (macOS) | To samo na macOS (bash 3.2, jak na Twoim Macu); **tylko informacyjny**: darmowe runnery macOS bywają zajęte, a GitHub anuluje job po długim staniu w kolejce, co blokowało wydania. Łapie błędy specyficzne dla macOS | jak wyżej |
| `static` | `actionlint` i `shellcheck` (błędy). Raportuje, ale nie wchodzi do bramki | zawsze |
| `ci-gate` | Zbiorczy status: przechodzi, gdy żaden z jobów `changes`, `android`, `python`, `web`, `ops-linux` nie zakończył się błędem lub anulowaniem | zawsze |

Zmiana tylko w dokumentacji (`docs/`, `*.md`) nie uruchamia żadnego z ciężkich jobów, a `ci-gate` i tak przechodzi: pominięte joby
liczą się jako zaliczone. Dzięki temu `ci-gate` można ustawić jako wymagany status bez ryzyka, że PR z samą dokumentacją utknie.

Kolejny bieg tego samego PR zastępuje poprzedni (`concurrency`). Pushe na `main` i wydania nigdy się nie anulują. Workflow ma
uprawnienia tylko do odczytu (`contents: read`) i nie używa sekretów, więc bezpiecznie działa też dla PR z forków. Cache Gradle zapisuje tylko
`main`, PR-y go czytają.

## Pozostałe workflowy

- **Wydanie (`github_release.yml`, tagi `v*-piterfy.*`):** zaczyna od jobu `gate`, który wywołuje `ci.yml` (Python, strona, skrypty
  operacyjne, analiza). Job `release` startuje dopiero po jego przejściu (`needs: gate`). Androida testuje i buduje sam job `release` tymi samymi
  poleceniami co dotąd (testy, lint, build obu wariantów z podpisem), dlatego bramka dostaje `android: 'false'`. Logika podpisywania,
  sekrety, nazwy artefaktów i publikacja wydania nie zmieniły się.
- **Noc (`nightly.yml`):** codziennie o 02:23 UTC pełna bramka (z Androidem) oraz build `assemble*Release` obu wariantów bez podpisu
  (to jedyne miejsce, gdzie R8 i zasoby release są sprawdzane poza wydaniem). Testy instrumentalne są pomijane. Porażka zakłada
  zgłoszenie z etykietą `ci-nightly` albo dopisuje komentarz do otwartego. Można go też uruchomić ręcznie (`workflow_dispatch`).
- **Dependabot (`.github/dependabot.yml`):** raz w tygodniu sprawdza akcje GitHuba i zależności Gradle (do 5 otwartych PR na ekosystem).
- **Stary `github-pr.yml`:** nadal uruchamia `./gradlew check` na PR. Dubluje Androida z `ci.yml`, więc po sprawdzeniu, że `ci-gate`
  działa, można go usunąć.
- **Szablon PR (`.github/pull_request_template.md`):** lista kontrolna z testami, dokumentacją i zrzutami ekranu.

## Te same bramki lokalnie

```bash
# Android (testy obu wariantów, lint release, build debug)
export ANDROID_HOME=$HOME/Library/Android/sdk
./gradlew testTempusDebugUnitTest testDegoogledDebugUnitTest lintTempusRelease lintDegoogledRelease assembleTempusDebug assembleDegoogledDebug

# Serwer
python3 -m unittest discover -s connect/stack/discover -p 'test_*.py'
python3 -m unittest discover -s connect/server -p 'test_*.py'
python3 -m unittest discover -s connect/discovery -p 'test_*.py'

# Strona
ls connect/web/*.js | xargs -n1 node --check
node --test connect/web/*.test.cjs

# Skrypty operacyjne (bez prawdziwego serwera)
bash connect/stack/ops/deploy.test.sh
bash connect/stack/ops/update.test.sh
```

Testy DJ z prawdziwym dekoderem wymagają numpy i ffmpeg (`pip install numpy`, `brew install ffmpeg`); bez nich się pomijają.

## Jak ustawić ochronę gałęzi (zrobi to właściciel repozytorium)

Workflowy niczego nie zmieniają w ustawieniach repozytorium. Żeby `ci-gate` blokował merge:

1. GitHub → repozytorium → **Settings → Branches → Add branch protection rule** (albo **Rules → Rulesets → New branch ruleset**).
2. Wzorzec gałęzi: `main` (osobno ewentualnie `development`).
3. Zaznacz **Require status checks to pass before merging**, a w polu wyszukiwania wybierz **`ci-gate`**. Status pojawia się na liście
   dopiero po pierwszym biegu `ci.yml`. Nie dodawaj pozostałych jobów: pomijane przy zmianach samej dokumentacji nie dałyby się spełnić.
4. Opcjonalnie **Require a pull request before merging**.

To samo z wiersza poleceń (zastąp gałąź, jeśli trzeba; polecenie nadpisuje istniejącą ochronę tej gałęzi):

```bash
gh api -X PUT repos/pi0trdotsys/piterfy-android/branches/main/protection --input - <<'JSON'
{
  "required_status_checks": { "strict": false, "contexts": ["ci-gate"] },
  "enforce_admins": false,
  "required_pull_request_reviews": null,
  "restrictions": null
}
JSON
```

**Uwaga o pracy bezpośrednio na `main`:** przy ochronie wymagającej statusu GitHub odrzuca zwykły `git push` na `main`, dopóki zmiany nie
przejdą przez PR (administrator z `enforce_admins: false` może to obejść). Jeśli nadal pracujesz bezpośrednio na `main`, zostaw
ochronę wyłączoną: `ci-gate` i tak uruchomi się po pushu i pokaże wynik przy commicie, a przy PR-ach działa jako bramka.

## Czego CI nie sprawdza

- Aplikacji na urządzeniu ani emulatorze (testy instrumentalne są pomijane).
- Prawdziwego serwera: skrypty operacyjne biegną na atrapach ssh, scp i dockera.
- Wyglądu ekranów: nie ma jeszcze testów zrzutowych.
