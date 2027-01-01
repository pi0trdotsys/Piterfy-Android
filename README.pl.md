<div align="center">

<img src="docs/screenshots/piterfy.svg" width="96" alt="">

# Piterfy

**Własna muzyka, podcasty i radio na Androidzie, zegarku, telewizorze i w przeglądarce, odtwarzane z Twojego serwera.**

[🇬🇧 English](README.md) · 🇵🇱 Polski

[![CI](https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml/badge.svg)](https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml)
[![Wydanie](https://img.shields.io/github/v/release/pi0trdotsys/Piterfy-Android)](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest)
![Android 7+](https://img.shields.io/badge/Android-7%2B-3DDC84?logo=android&logoColor=white)
[![Licencja](https://img.shields.io/github/license/pi0trdotsys/Piterfy-Android)](LICENSE)
[![OpenSSF Scorecard](https://img.shields.io/ossf-scorecard/github.com/pi0trdotsys/Piterfy-Android)](https://scorecard.dev/viewer/?uri=github.com/pi0trdotsys/Piterfy-Android)

[**Pobierz APK**](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest) · [Piterfy Web](https://piterfy.prosinski.eu/app/) · [Instrukcja obsługi](USAGE.md) · [Zgłoś problem](https://github.com/pi0trdotsys/Piterfy-Android/issues)

</div>

Piterfy jest dla osób, które trzymają muzykę na własnym serwerze. Łączy natywną aplikację na Androida z odtwarzaczem w przeglądarce opartym na [Navidrome](https://www.navidrome.org/): słuchasz swojej biblioteki, odkrywasz nowe utwory z DJ-em i wracasz do polubionej muzyki, także bez internetu.

Sama aplikacja nie dostarcza żadnej muzyki. Potrzebujesz serwera Navidrome albo innego zgodnego z Subsonic. DJ, Connect i inne dodatki wymagają na nim dodatkowych usług Piterfy. One też są w tym repozytorium.

## Zrzuty ekranu

| Ekran główny | Biblioteka | Odtwarzacz | Ustawienia |
|---|---|---|---|
| ![Ekran główny z DJ-em, Odkrywaj, ulubionymi i paskiem odtwarzania](docs/screenshots/android-home.png) | ![Biblioteka z folderami, albumami i wykonawcami](docs/screenshots/android-biblioteka.png) | ![Odtwarzacz z falą dźwięku, jakością i oceną rekomendacji](docs/screenshots/android-odtwarzacz.png) | ![Ustawienia z sekcją Najczęściej zmieniane](docs/screenshots/android-ustawienia.png) |

![Piterfy w przeglądarce: strona startowa z biblioteką, playlistami Odkrywaj i paskiem odtwarzania](docs/screenshots/web-biblioteka.jpg)

*Interfejs jest po polsku i po angielsku. Zrzuty pokazują wersję polską.*

<details>
<summary>Więcej zrzutów: podcasty, DJ, muzyka offline i telewizor</summary>

| Podcasty na Androidzie | DJ w przeglądarce |
|---|---|
| <img src="docs/screenshots/android-podcasty.png" alt="Zakładka Podcasty z niedokończonymi odcinkami, audycjami i paskiem odtwarzania" width="260"> | <img src="docs/screenshots/web-dj-current.jpg" alt="Piterfy DJ: gotowe bloki, zmiana klimatu i oceny rekomendacji" width="420"> |

![Strona Offline w przeglądarce: zapisane ulubione, gotowe do słuchania bez sieci](docs/screenshots/web-offline-current.jpg)

![Podgląd ekranu Piterfy na telewizorze z Chromecastem: okładka, tytuł, wykonawca, pasek postępu i sterowanie](docs/screenshots/piterfy-tv-preview.jpg)

</details>

## Funkcje

- **DJ i Odkrywaj.** DJ zapowiada muzykę, zanim ją zagra. Gotowe bloki skracają czekanie, a „Więcej takich” i „Mniej takich” wpływają na kolejne propozycje.
- **Inteligentne odtwarzanie.** Po końcu kolejki grają dalej podobne utwory z Twojej biblioteki, a co kilka utworów trafia się propozycja.
- **Piterfy Connect.** Telefon, zegarek i przeglądarka na jednym koncie mają wspólną kolejkę. Odtwarzanie przenosisz między nimi razem z bieżącą pozycją.
- **Muzyka offline.** Android sam pobiera polubione utwory przez Wi-Fi. W przeglądarce otwarta karta zapisuje je w pamięci bieżącego profilu.
- **Podcasty.** Mają osobny katalog i kolejkę, a każdy odcinek pamięta miejsce, w którym przerwano słuchanie. Android może pobierać nowe odcinki subskrybowanych audycji. Transkrypcje, rozdziały i pomijanie reklam działają tam, gdzie są dane.
- **Radio.** 18 polskich i zagranicznych stacji jest gotowych do słuchania. Możesz je edytować i usuwać.
- **Odtwarzacz.** Zsynchronizowane teksty, płynne przejścia o ustawianej długości i edycja kolejki. Android pokazuje bieżące wyjście dźwięku, a strona ma pływający mini-odtwarzacz w obsługiwanych przeglądarkach.
- **Filmowy Canvas.** W tle odtwarzacza, na Androidzie i na stronie, mogą grać krótkie klipy bez dźwięku dobrane do słów utworu: deszcz, neony, morze albo taniec. Rozumie teksty w 10 językach, pokazuje bieżącą linijkę nad tytułem, a klip możesz zmienić samodzielnie. Wymaga serwera Piterfy i domyślnie jest wyłączony: włączysz go w **Ustawienia → Tło odtwarzacza (Canvas)**.
- **Zegarek, telewizor i samochód.** Osobna aplikacja na Wear OS, ekran pod pilota na Google TV, Chromecast i Android Auto.
- **Statystyki i Wrapped.** Podsumowanie dowolnego niedawnego miesiąca lub roku oraz sprawdzenie, ile plików bezstratnych jest naprawdę bezstratnych.
- **Twój wygląd.** 17 motywów i 11 ikon aplikacji, które mogą same zmieniać się w szczególne dni.

## Jak zacząć

### Instalacja

1. Pobierz właściwy plik z [najnowszego wydania](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest):

   | Plik | Dla kogo |
   |---|---|
   | `app-tempus-release.apk` | telefon i Google TV, z Android Auto i Chromecastem |
   | `app-degoogled-release.apk` | telefon, bez usług Google |
   | `piterfy-wear-tempus-release.apk` | zegarek z Wear OS |
   | `piterfy-wear-degoogled-release.apk` | zegarek z Wear OS, bez usług Google |

   Telefon musi mieć Androida 7.0 lub nowszego, a zegarek Wear OS 3 lub nowszy. Nazwy plików pochodzą od wariantów kompilacji; każdy z nich instaluje **Piterfy**.
2. Wpisz adres swojego serwera Navidrome lub zgodnego z Subsonic i zaloguj się.

Pierwsza instalacja na zegarku wymaga komputera z `adb`. Kroki są w [instrukcji obsługi](USAGE.md#piterfy-for-wear-os).

[Piterfy Web](https://piterfy.prosinski.eu/app/) też wymaga konta na swoim serwerze. Żeby słuchać w przeglądarce bez internetu, otwórz **Offline**, gdy masz sieć, i poczekaj na koniec zapisu. Potem otwórz ten sam adres w tym samym profilu przeglądarki. Na Androidzie ustawienia automatycznego pobierania są w **Pobrane → Centrum pobierania**.

### Aktualizacja

Piterfy sam znajduje nowe wydania, także w tle, i wysyła jedno powiadomienie na wersję: ze zmianami od Twojej wersji i przyciskiem **Zaktualizuj**. Pobiera plik Twojego wariantu, sprawdza jego sumę kontrolną, wersję i podpis, a system prosi o potwierdzenie. Możesz też sprawdzić ręcznie w **Ustawienia → Aktualizacje** albo wyłączyć tam sprawdzanie. W wariancie `tempus` telefon może zaktualizować również zegarek.

### Uruchomienie serwera

`connect/stack/` buduje cały serwer w Docker Compose: Navidrome, odtwarzacz w przeglądarce, Connect, DJ, Odkrywaj i podcasty. Potrzebujesz Linuksa x86-64, Pythona 3.10 lub nowszego i Docker Compose 2 lub nowszego. Prowadzi przez to [instrukcja instalacji i odtwarzania](connect/stack/README.md) (po polsku).

### Budowanie ze źródeł

Potrzebujesz Android SDK i JDK 21.

```bash
git clone https://github.com/pi0trdotsys/Piterfy-Android.git
cd Piterfy-Android
./gradlew assembleTempusDebug
```

Plik pojawi się w `app/build/outputs/apk/tempus/debug/`. Więcej o budowaniu, podpisywaniu i różnicach względem Tempus: [PITERFY.md](PITERFY.md) (po polsku).

## Zegarek, telewizor i samochód

- **Wear OS.** Samodzielna aplikacja (moduł `wear/`). Logujesz się na ten sam serwer, przeglądasz bibliotekę, słuchasz muzyki, podcastów i radia, a utwory i odcinki pobierasz do słuchania offline. Ma kafelek i komplikację „Teraz gra”, a ekran Urządzenia steruje odtwarzaniem na telefonie lub w przeglądarce przez Piterfy Connect.
- **Google TV.** Natywna aplikacja uruchamia się z ekranu głównego Google TV i całą obsłużysz pilotem. Ekran „Teraz odtwarzane” ma gradient wzięty z okładki, duże podpisane przyciski tekstu, kolejki i playlist oraz przełącznik Ambiente / Max OLED.
- **Chromecast.** Piterfy ma własny odbiornik: [otwórz interaktywny podgląd](https://piterfy.prosinski.eu/piterfy-ui/cast-receiver.html?preview=1) albo zobacz [konfigurację odbiornika](connect/README.md#piterfy-tv-chromecast).
- **Android Auto.** Dostępne w wariancie `tempus`. Konfiguracja i wskazówki są w [instrukcji obsługi](USAGE.md#android-auto).

## Prywatność

- Aplikacja łączy się z serwerem, którego adres wpiszesz. Nie ma reklam ani własnej analityki. Wariant `tempus` korzysta z usług Google do Chromecasta, Android Auto i zegarka, a `degoogled` obywa się bez nich.
- Gdy w Twojej bibliotece nie ma tekstu utworu, aplikacja pyta [LRCLIB](https://lrclib.net) i wysyła tylko tytuł, wykonawcę, album i długość.
- Pyta GitHuba o nowe wydania. Stacje radiowe grają bezpośrednio od nadawcy.
- Raport awarii trafia tylko na Twój własny serwer i tylko za Twoją zgodą.
- Jeśli prowadzisz własny serwer: głos DJ-a pochodzi domyślnie z usługi mowy Microsoftu, która dostaje tekst zapowiedzi. `DJ_VOICE_ENGINE=local` przełącza na głos lokalny. Stronę „Mój gust” (`/gust/`) i jej dane zobaczy każdy, kto może otworzyć adres Twojego serwera.

## Technologie

- Aplikacja na Androida: Kotlin i Java, Media3, Room, Glide, AndroidX Navigation, Gradle (compileSdk 37, minSdk 24)
- Aplikacja na zegarek: Kotlin, Compose for Wear OS i Media3 (minSdk 30)
- Dwa warianty kompilacji: `tempus` (Android Auto i Chromecast) i `degoogled` (bez usług Google)
- Przeglądarka: JavaScript dołożony do odtwarzacza Navidrome
- Serwer: Navidrome lub inny zgodny z Subsonic, usługi Piterfy w Pythonie, Docker Compose, Caddy
- GitHub Actions

## Dla deweloperów

| Ścieżka | Co tam jest |
|---|---|
| `app/` | aplikacja na telefon i telewizor |
| `wear/` | aplikacja na zegarek |
| `connect/web/` | odtwarzacz w przeglądarce |
| `connect/server/`, `connect/stack/` | Connect, DJ, Odkrywaj i konfiguracja serwera |
| `docs/` | CI, wydajność, zasady interfejsu i opisy wydań |

```bash
./gradlew testTempusDebugUnitTest testDegoogledDebugUnitTest
node --test connect/web/*.test.cjs
python3 -m unittest discover -s connect/server -p 'test_*.py'
```

Dokumentacja: [zmiany i budowanie Androida](PITERFY.md) · [instalacja i odtworzenie serwera](connect/stack/README.md) · [Connect](connect/README.md) · [bramki CI i testy](docs/ci.md) · [współpraca](CONTRIBUTING.md) · [bezpieczeństwo](SECURITY.md) · [źródła stacji radiowych](RADIO-SOURCES.md)

## Status projektu

Projekt aktywny. Znane ograniczenia:

- Ze zwykłym serwerem Navidrome lub Subsonic masz bibliotekę, odtwarzacz i pobieranie. DJ, Odkrywaj, Connect i inne dodatki wymagają usług Piterfy.
- Piterfy Connect jest w wersji zapoznawczej. Przenosi kolejki do 500 utworów, bez radia i bez wspólnej kolejności losowej.
- Telefony niektórych producentów zatrzymują aplikacje w tle i potrafią przerwać muzykę. Ustawienie **Praca w tle** pokazuje, kiedy to się stało i co zmienić.
- Szczegółowa dokumentacja jest częściowo po angielsku, a częściowo po polsku.

## Licencja

[GPL-3.0](LICENSE)

Piterfy rozwija kod [Tempus](https://github.com/eddyizm/tempus), który wywodzi się z [Tempo](https://github.com/CappielloAntonio/tempo) autorstwa CappielloAntonio. Dziękujemy także [SeattleGuy](https://github.com/SeattleGuy) za projekt logo Tempus oraz [współtwórcom Tempus](https://github.com/eddyizm/tempus/graphs/contributors).

Krój Figtree jest dostępny na licencji [SIL Open Font License](third-party/Figtree-OFL.txt). Logo stacji radiowych są znakami towarowymi ich właścicieli i służą tylko jako ikony stacji.
