<p align="center">
  <img src="docs/screenshots/piterfy.svg" alt="" width="72">
</p>
<h1 align="center">Piterfy (Piterfy-Android)</h1>
<p align="center"><strong>Piterfy - personal music, podcast &amp; radio client for Android and web, built on Navidrome · Własna biblioteka muzyki, podcastów i radia na Androida i do przeglądarki</strong></p>
<p align="center">
  <a href="https://github.com/pi0trdotsys/Piterfy-Android/releases/latest">Pobierz APK</a> ·
  <a href="https://piterfy.prosinski.eu/app/">Otwórz Piterfy Web</a> ·
  <a href="USAGE.md">Instrukcja obsługi</a>
</p>
<p align="center"><a href="README.md">🇬🇧 English</a> · 🇵🇱 Polski</p>
<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/github/license/pi0trdotsys/Piterfy-Android" alt="Licencja"></a>
  <a href="https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml"><img src="https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
</p>

Piterfy łączy natywną aplikację Android z odtwarzaczem webowym opartym na Navidrome. Słuchaj swojej biblioteki, odkrywaj nowe utwory z DJ-em i wracaj do polubionej muzyki bez internetu.

## Zobacz Piterfy

| Ekran główny | Biblioteka | Odtwarzacz | Ustawienia |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/android-home.png" alt="Piterfy na Androidzie: ekran główny z DJ-em, Odkrywaj, ulubionymi i paskiem odtwarzania" width="190"> | <img src="docs/screenshots/android-biblioteka.png" alt="Piterfy na Androidzie: biblioteka z folderami, albumami i wykonawcami" width="190"> | <img src="docs/screenshots/android-odtwarzacz.png" alt="Piterfy na Androidzie: odtwarzacz z falą dźwięku, jakością i oceną rekomendacji" width="190"> | <img src="docs/screenshots/android-ustawienia.png" alt="Piterfy na Androidzie: ustawienia z sekcją Najczęściej zmieniane" width="190"> |

![Piterfy Web: strona startowa z biblioteką, playlistami Odkrywaj i paskiem odtwarzania](docs/screenshots/web-biblioteka.jpg)

| Android · osobny katalog podcastów | Web · Piterfy DJ |
| :---: | :---: |
| <img src="docs/screenshots/android-podcasty.png" alt="Piterfy na Androidzie: zakładka Podcasty i pasek odtwarzania" width="210"> | <img src="docs/screenshots/web-dj-current.jpg" alt="Piterfy DJ: gotowe bloki, zmiana klimatu i oceny rekomendacji" width="420"> |

![Piterfy Web: zapisane ulubione i ekran startowy gotowy do działania bez sieci](docs/screenshots/web-offline-current.jpg)

**Piterfy TV · podgląd własnego odbiornika Chromecast**

![Podgląd Piterfy TV: stała okładka, tytuł, wykonawca, pasek postępu i sterowanie](docs/screenshots/piterfy-tv-preview.jpg)

[Otwórz interaktywny podgląd TV](https://piterfy.prosinski.eu/piterfy-ui/cast-receiver.html?preview=1) · [Konfiguracja odbiornika](connect/README.md#piterfy-tv-chromecast)

**Piterfy na Google TV**

Natywna aplikacja uruchamia się z ekranu Google TV i jest w pełni obsługiwana
pilotem: ekran „Teraz odtwarzane” ma gradient wyprowadzony z okładki, duże
opisane akcje tekstu/kolejki/playlist oraz przełącznik Ambiente / Max OLED.

## Funkcje

| Funkcja | Jak działa |
| --- | --- |
| **DJ i Odkrywaj** | DJ zapowiada muzykę przed odtworzeniem. Gotowe bloki skracają oczekiwanie, a „Więcej takich” i „Mniej takich” wpływają na kolejne rekomendacje. |
| **Piterfy Connect** | Przekazuj kolejkę i bieżącą pozycję między Androidem a przeglądarką na tym samym koncie. |
| **Ulubione offline** | Android automatycznie zleca pobieranie polubionych utworów przez Wi-Fi. W webie otwarta karta zapisuje muzykę w pamięci bieżącego profilu przeglądarki. |
| **Podcasty i radio** | Podcasty mają osobną kategorię i kolejkę, z zapisem miejsca odsłuchu. Android może automatycznie pobierać nowe odcinki subskrybowanych audycji. |
| **Odtwarzacz** | Zsynchronizowane teksty, konfigurowalne płynne przejścia i edycja kolejki. Android pokazuje bieżące wyjście dźwięku, a web oferuje pływający mini-odtwarzacz w obsługiwanych przeglądarkach. |

## Piterfy na zegarku

Samodzielna aplikacja na **Wear OS** (moduł `wear/`): logujesz się na ten sam serwer Subsonic lub Navidrome, przeglądasz bibliotekę, słuchasz muzyki, podcastów i radia, pobierasz utwory do słuchania offline i korzystasz z kafelka oraz komplikacji „Teraz gra”. Ekran Pilot steruje odtwarzaniem na telefonie lub w przeglądarce przez Piterfy Connect. Opis w [USAGE.md](USAGE.md#piterfy-for-wear-os).

## Technologie

- Aplikacja Android w Kotlinie, budowana Gradle (compileSdk 37, minSdk 24 - Android 7.0 lub nowszy)
- Baza Room, Glide, Media3 i AndroidX Navigation
- Dwa warianty kompilacji: `tempus` (Android Auto i Chromecast) oraz `degoogled` (bez usług Google)
- Navidrome lub dowolny serwer zgodny z Subsonic jako backend oraz dodatkowe usługi Piterfy (DJ, Connect) po stronie serwera
- CI w GitHub Actions (`ci.yml`)

## Zacznij słuchać

1. Pobierz APK z [najnowszego wydania](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest). Aplikacja wymaga Androida 7.0 lub nowszego.
2. Wybierz `app-tempus-release.apk` z Android Auto i Chromecastem albo `app-degoogled-release.apk` bez usług Google. Nazwy plików odpowiadają wariantom kompilacji; oba instalują **Piterfy**.
3. Dodaj adres swojego serwera Navidrome lub serwera zgodnego z Subsonic i zaloguj się. Funkcje takie jak DJ i Connect wymagają dodatkowych usług Piterfy na serwerze. [Wersja webowa Piterfy](https://piterfy.prosinski.eu/app/) również wymaga konta na tym serwerze.

Aby przygotować web do słuchania bez internetu, otwórz **Offline**, będąc online, i poczekaj na zakończenie zapisu. Potem otwórz ten sam adres w tym samym profilu przeglądarki. Na Androidzie ustawienia automatycznego pobierania są w **Pobrane → Centrum pobierania**.

## Kod i dokumentacja

[Wydania](https://github.com/pi0trdotsys/Piterfy-Android/releases) · [Zmiany i budowanie Androida](PITERFY.md) · [Instalacja i odtworzenie serwera](connect/stack/README.md) · [Dokumentacja Connect](connect/README.md) · [Zgłoś problem](https://github.com/pi0trdotsys/Piterfy-Android/issues) · [Bramki CI i testy](docs/ci.md)

## Status projektu

Aktywny

## Licencja

GPL-3.0 - zobacz [LICENSE](LICENSE).

Piterfy rozwija kod [Tempus](https://github.com/eddyizm/tempus), który wywodzi się z [Tempo](https://github.com/CappielloAntonio/tempo) autorstwa CappielloAntonio. Dziękujemy także [SeattleGuy](https://github.com/SeattleGuy) za projekt logo Tempus oraz [współtwórcom Tempus](https://github.com/eddyizm/tempus/graphs/contributors). Kod jest dostępny na licencji [GPL-3.0](LICENSE), a używany krój Figtree na [SIL Open Font License](third-party/Figtree-OFL.txt).
