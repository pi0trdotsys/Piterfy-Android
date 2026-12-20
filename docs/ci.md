# CI: bramki jakości na GitHubie

Testy uruchamiają się automatycznie przy każdym pull requeście (do `main` i `development`), przy każdym pushu na te gałęzie, przed
publikacją wydania i raz na dobę. Wszystkie bramki da się uruchomić lokalnie tymi samymi poleceniami (niżej).

## Co uruchamia `ci.yml`

| Job | Co robi | Kiedy |
| --- | --- | --- |
| `changes` | Ustala, które obszary repozytorium zmienił PR (poza PR zawsze „wszystkie") | zawsze |
| `android` | Testy jednostkowe obu wariantów (`tempus`, `degoogled`), lint release obu wariantów, build debug obu wariantów; zadania o tych samych nazwach wykonują się w aplikacji telefonu (`:app`) i aplikacji Wear OS (`:wear`) | zmiany w `app/`, `wear/`, `gradle/`, plikach Gradle |
| `python` (full) | Testy serwera: `connect/stack/discover`, `connect/server`, `connect/discovery`, z numpy i ffmpeg, więc testy DJ z prawdziwym dekoderem faktycznie biegną | zmiany w `connect/stack/discover`, `connect/server`, `connect/discovery` |
| `python` (minimal) | To samo bez numpy i ffmpeg: testy DJ muszą się **pominąć**, nie paść (wcześniej taki błąd wywrócił wydanie) | jak wyżej |
| `web` | `node --check` wszystkich plików `connect/web/*.js` i `node --test connect/web/*.test.cjs` (razem z zgodnością z Safari 15 i trybem Lite) | zmiany w `connect/web/` |
| `ops-linux` | Testy skryptów operacyjnych na Linuksie (serwer jest udawany): `deploy`, `update`, `hosts` (adresy serwera, netwatch), `backup` (kopie, przywracanie, cron), `set-smtp`, `setup-resend`. Każdy w locale `C` i `C.UTF-8`; **wymagany**, bo runner jest zawsze dostępny | zmiany w `connect/stack/` |
| `ops` (macOS) | `deploy` i `update` na macOS (bash 3.2, jak na Twoim Macu); **tylko informacyjny i tylko w nocnej bramce lub ręcznie** (nie na push ani PR): darmowe runnery macOS bywają zajęte, a GitHub anuluje job „not acquired by Runner” po długim staniu w kolejce, co blokowało wydania, a potem zaznaczało na czerwono bieg CI na main mimo zielonego `ci-gate`. Łapie błędy specyficzne dla macOS | noc, ręcznie |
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
- **Weryfikacja wydania:** APK z `github_release.yml` mają poświadczenie pochodzenia buildu (kto, z którego commita i workflow je zbudował),
  a wydanie zawiera obok nich `piterfy.sbom.cdx.json` (SBOM w formacie CycloneDX z plików lock, bez zależności Gradle). Sprawdzenie:
  `gh attestation verify <plik.apk> --repo pi0trdotsys/Piterfy-Android`. Poświadczenie powstaje tylko przy tagu, nie przy ręcznym
  uruchomieniu. Przed bramką CI job `preflight` sprawdza, czy sekrety podpisu (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS_GITHUB`,
  `KEY_PASSWORD_GITHUB`) są ustawione, i wymienia brakujące. Podpisywanie się nie zmieniło. Próba bez publikacji: Actions, „Piterfy signed
  release", „Run workflow" (przy braku tagu pomija publikację i poświadczenie).
- **Noc (`nightly.yml`):** codziennie o 02:23 UTC pełna bramka (z Androidem) oraz build `assemble*Release` obu wariantów bez podpisu
  (to jedyne miejsce, gdzie R8 i zasoby release są sprawdzane poza wydaniem). Testy instrumentalne są pomijane. Porażka zakłada
  zgłoszenie z etykietą `ci-nightly` albo dopisuje komentarz do otwartego. Można go też uruchomić ręcznie (`workflow_dispatch`).
- **Dependabot (`.github/dependabot.yml`):** raz w tygodniu sprawdza tylko akcje GitHuba (do 5 otwartych PR). Zależności Gradle są poza
  Dependabotem, bo podbicia AGP, wrappera Gradle czy Retrofit (major) wymagają ręcznej weryfikacji na urządzeniu.
- **Automatyczne scalanie (`dependabot-automerge.yml`):** PR Dependabota z podbiciem akcji (także major) scala się sam, gdy wszystkie
  pozostałe workflowy PR-a zakończyły się sukcesem (squash, gałąź usuwana). Workflow nie pobiera ani nie uruchamia kodu z PR-a. Uwaga: PR
  sprawdza `ci.yml`, ale `github_release.yml` i `nightly.yml` biegną dopiero przy wydaniu i w nocy, więc zmiana wersji akcji użytej tylko
  tam wychodzi na jaw przy najbliższym wydaniu (sprawdź wtedy log).
- **Stary `github-pr.yml` ("PR Check"):** uruchamia `./gradlew check` na każdym PR (także przy zmianach samej dokumentacji). Zostawiony celowo:
  `check` obejmuje coś, czego `ci.yml` nie robi (lint wariantów debug i testy jednostkowe wariantów release), a ochrona gałęzi nie jest
  włączona, więc nie koliduje z `ci-gate`. Kosztuje ok. 5 min dodatkowego Gradle na PR; jeśli to przeszkadza, usuń plik albo dopisz
  `lintTempusDebug lintDegoogledDebug` do jobu `android` i wtedy usuń.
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
for t in deploy update hosts backup set-smtp setup-resend; do bash connect/stack/ops/$t.test.sh; done
# CI dodatkowo powtarza każdy z nich z LC_ALL=C.UTF-8; lokalnie na macOS użyj LC_ALL=en_US.UTF-8
```

Testy `backup` wymagają `sqlite3`, `python3`, `tar` i `gzip` (`zstd` opcjonalnie).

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
