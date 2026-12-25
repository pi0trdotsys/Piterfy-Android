# Piterfy na Androida

Aplikacja Piterfy na telefon: odtwarzanie z serwera Piterfy (Navidrome), pobieranie offline,
Android Auto i Chromecast. To fork [Tempus](https://github.com/eddyizm/tempus) (GPL-3.0) z marką
i wyglądem Piterfy. Licencja zostaje ta sama (`LICENSE`); kod źródłowy zmian jest w tym repozytorium.

## Co zmieniono względem Tempus

Zmiany Piterfy są opisane poniżej; wiele miejsc oznaczono komentarzem `Piterfy:`.

| Zmiana | Gdzie |
|---|---|
| Identyfikator `eu.prosinski.piterfy` (instaluje się obok Tempus), wersja `4.29.0-piterfy.N` | `app/build.gradle` |
| Nazwa „Piterfy” we wszystkich językach, w „O aplikacji” dopisek „Na bazie Tempus” | `app/src/main/res/values*/strings.xml` |
| Ikona i logo: zielone koło ze słupkami na czarnym tle | `res/drawable/ic_launcher_*.xml`, `ic_splash_logo.xml`, `logo.xml` (też w `src/degoogled`) |
| Ekran startowy: słupki zaczynają grać (0,9 s), na dole logo NullPointer Studio (Android 12 i nowsze; starsze pokazują nieruchomy znak). Gdy animacje w systemie są wyłączone, aplikacja na nie nie czeka. Znak studia jest też na końcu „O aplikacji” | `res/drawable/splash_icon.xml`, `splash_branding.xml`, `ic_studio_mark.xml`, `res/values*/splash.xml`, `ui/activity/AppSplash.java` |
| Paleta Material 3 z zieleni Piterfy `#1DB954` (jasna, ciemna i czarna AMOLED) | `res/values/colors.xml` |
| Domyślnie: ciemny motyw, czarne tło, zielony akcent, bez kolorów z tapety | `util/Preferences.kt` |
| Kafelek „Szmaragd” na ekranie wyboru motywu = zieleń Piterfy | `ui/login/LoginThemeFragment.kt`, `res/layout/fragment_login_theme.xml` |
| Nowy serwer podpowiada nazwę „Piterfy” i adres `https://piterfy.prosinski.eu` | `ui/dialog/ServerSignupDialog.java`, `res/values/strings.xml` |
| Sprawdzanie wydań `pi0trdotsys/piterfy-android` domyślnie włączone; uwzględnia numer rewizji Piterfy | `util/Preferences.kt` |
| **Poprawka:** adres serwera zapisany jako `HTTPS://…` (np. przez klawiaturę) psuł wszystkie okładki — Glide rozpoznaje tylko `https://`; bez okładki system nie pokazywał odtwarzacza na ekranie blokady i w Hyper Island. Adres jest teraz ujednolicany przy każdym użyciu, a Glide rozpoznaje protokół bez względu na wielkość liter | `util/Preferences.kt` (`normalizeServerUrl`), `App.java`, `glide/IPv6StringLoader.java` |
| Pola adresu serwera jako adres URL (klawiatura nie zmienia liter), ekran powitalny podpowiada Piterfy | `res/layout/fragment_login_server.xml`, `dialog_server_signup.xml`, `ui/login/LoginServerFragment.kt` |
| **Poprawka:** po zmianie języka w ustawieniach telefonu (Android 13 i nowsze) aplikacja zamknięta wcześniej w tle wracała z listy ostatnich w poprzednim języku | `util/RestoredLanguage.java`, `ui/activity/MainActivity.java` |
| **Poprawka:** prośba systemu o okładkę przed końcem startu aplikacji wywracała dostawcę okładek | `provider/AlbumArtContentProvider.java`, `App.java` (`isReady`) |
| **Podcasty:** zakładka „Podcasty” pokazuje audycje z biblioteki (albumy z gatunkiem „Podcast”, które zapisuje `podcasts.py` na serwerze) zamiast pola RSS z Tempus, bo Navidrome nie obsługuje podcastów z API Subsonic. Odcinki w audycji są od najnowszego | `ui/fragment/HomeTabPiterfyPodcastFragment.java`, `ui/fragment/HomeFragment.java`, `ui/fragment/AlbumPageFragment.java`, `subsonic/api/albumsonglist/*` (`getAlbumListByGenre`) |
| **Miksy:** półka „Twoje miksy” na ekranie głównym pokazuje tematyczne playlisty (Happy Mix, Dark Mix, Electronic Mix, Bass Boost, Chill, Workout, Rock, Hip-Hop), które serwer sam odświeża i rozszerza razem z biblioteką; app rozpoznaje je po komentarzu „Piterfy Mix”. Lista podcastów zawiera też audycje o Ameryce | `ui/components/PiterfyHomePanel.java`, `connect/stack/discover/mixes.py`, `discover.py` (`refresh_mixes`), `podcasts.txt` |
| **Inteligentne odtwarzanie (Android i web):** wzorem jest kilka ostatnio granych utworów, nie tylko bieżący; podobieństwa z wielu źródeł się sumują, wykonawcy sprzed chwili są wyciszani, utwory losowane ważonym losowaniem z pamięcią zagranych (14 dni), rankingiem gustu i suwakiem odkrywania. Co kilka utworów wpleciony jest jeden polecony; po końcu kolejki dokładane są kolejne. W tle serwer sprowadza podobne utwory, których jeszcze nie ma w bibliotece (tryb `radio` Piterfy DJ), a aplikacja dokłada je po jednym | `util/PiterfySmartPolicy.kt`, `service/PiterfySmartPlayback.kt`, `service/MediaManager.java` (`continuousPlay`), `repository/SongRepository.java` (`getSmartCandidateLists`), `connect/web/library.js` (`smartCore`), `connect/web/piterfy.js`, `connect/server/radio_core.py`, `dj_buffer.py`, `dj_worker.py` |
| **Ruch i animacje:** łagodne wejście ekranów, kaskada kafelków i kart, sprężyste naciśnięcie, „pyknięcie” przycisku play, okładka zmniejsza się na pauzie (Android); wejście kafelków i kart, unoszenie okładek, „oddychająca” okładka w odtwarzaczu, animacja przycisku inteligentnego odtwarzania i powiadomień, płynna zmiana widoku (web). Szanują wyłączenie animacji w systemie i `prefers-reduced-motion` | `util/PiterfyMotion.kt`, `ui/activity/MainActivity.java`, `ui/components/PiterfyHomePanel.java`, `ui/fragment/PlayerCoverFragment.kt`, `connect/web/piterfy.css`, `piterfy.js` |
| **Aktualizacje z poziomu aplikacji (jak w Szpili i Kropi):** ostatnie wydanie GitHuba jest kanałem; aplikacja sprawdza je przy starcie i powrocie (najwyżej co 3 godziny) oraz w tle co 6 godzin (powiadomienie raz na wersję), pobiera APK własnego wariantu z postępem, weryfikuje SHA-256 z GitHuba, nazwę pakietu, nowszy `versionCode` i ten sam podpis, po czym oddaje plik systemowemu instalatorowi. „Później” ukrywa wersję na 24 godziny; w Ustawieniach → Aktualizacje jest „Sprawdź aktualizacje teraz”. Wersje debug się nie aktualizują. Pierwszą wersję z tym mechanizmem trzeba zainstalować ręcznie | `github/utils/PiterfyUpdateLogic.kt`, `PiterfyUpdateManager.kt`, `ui/dialog/PiterfyUpdateDialog.kt`, `service/PiterfyUpdateJob.kt`, `AndroidManifest.xml` (`REQUEST_INSTALL_PACKAGES`, `FileProvider`) |
| **Web:** półka „Twoje miksy” na stronie startowej (gradientowe okładki 8 miksów), szkielet ładowania, odsłanianie sekcji przy przewijaniu, ruchome światło za powitaniem, połysk i uniesienie kart, rozmyty pasek odtwarzacza | `connect/web/piterfy.js` (`renderHome`, `homeSkeleton`, `revealSections`), `piterfy.css` |
| **Wygląd: motywy, ikony i dni okolicznościowe (Android i web):** 17 motywów (Noir Neon, Synthwave, Papier, Las, Ocean, Sakura, Retro Terminal, Złoto, Lato, Zima oraz okolicznościowe) i 11 ikon aplikacji (Klasyk, Neon, Winyl, Walentynki, Wielkanoc, Lato, Halloween, Boże Narodzenie, Sylwester, Urodziny, Biało-czerwona). W dni okolicznościowe (Sylwester, Walentynki, Wielkanoc, Dzień Muzyki, Dzień Niepodległości, Halloween, Mikołajki, Boże Narodzenie, Urodziny Piterfy), od 2 dni przed do 2 dni po święcie, motyw i ikona zmieniają się same; automat można wyłączyć. Android: ikona to alias launchera (zmiana przy zejściu aplikacji z ekranu i zadaniem w tle), motyw to nakładka na schemat Material. Web: motywy ciemne jako zmienne CSS, ikona karty jako favicon; jasne motywy są tylko w aplikacji. Źródło wszystkiego: `tools/appearance/catalog.py`, pliki powstają przez `python3 tools/appearance/generate.py` | `tools/appearance/*`, `appearance/PiterfyOccasions.kt`, `PiterfyAppearance.kt`, `PiterfyAppIcon.kt`, `ui/dialog/PiterfyAppearanceDialog.kt`, `service/PiterfyAppearanceJob.kt`, `helper/ThemeHelper.kt`, `connect/web/library.js` (`appearanceCore`), `piterfy.css` |
| Tryb nocny przy starcie aplikacji domyślnie ciemny (spójnie z resztą motywu) | `App.java` |

## Aplikacja na zegarek (Wear OS)

Moduł `wear/` to osobna, samodzielna aplikacja na Wear OS 3 lub nowszy (minSdk 30). Ma te same identyfikatory i wersję co telefon (`eu.prosinski.piterfy`, `eu.prosinski.piterfy.degoogled`), jest podpisana tym samym kluczem i wydawana razem z telefonem jako `piterfy-wear-tempus-release.apk` oraz `piterfy-wear-degoogled-release.apk`. Wersja (`versionCode`, `versionName`) w `wear/build.gradle` musi być równa tej w `app/build.gradle`; pilnuje tego `WearBuildGuardTest`.

| Obszar | Jak działa | Gdzie w kodzie |
| --- | --- | --- |
| Logowanie | Serwer, użytkownik i hasło wpisywane na zegarku. Hasło jest szyfrowane kluczem z Android Keystore (AES-GCM) i nie trafia do logów. Token Subsonic to `md5(hasło + sól)` z solą zapisaną przy koncie, więc adresy strumieni i klucze pamięci podręcznej są stabilne | `data/Account.kt`, `AccountStore.kt`, `SubsonicApi.kt` |
| Konto z telefonu | Ustawienia → Konto → „Wyślij konto na zegarek” (tylko `tempus`; `degoogled` nie ma usług Google). Jedna wiadomość `MessageClient` na ścieżkę `/piterfy/account/v1` do zegarków z możliwością `piterfy_watch`, nic nie jest zapisywane w Data Layer. Zegarek zapisuje propozycję zaszyfrowaną (Keystore, 15 minut) i loguje dopiero po dotknięciu „Użyj konta z telefonu”; bez hasła w wiadomości dopytuje o nie sam. Wspólna umowa: `PiterfyWatchContract` (telefon) i `PhoneSetup` (zegarek), zgodność pilnuje `WearPhoneSetupGuardTest` | `app/.../util/PiterfyWatchContract.kt`, `src/tempus/.../PiterfyWatchSetup.kt`, `ui/dialog/PiterfyWatchSetupDialog.kt`, `wear/.../data/PhoneSetup.kt`, `wear/src/tempus/.../PhoneSetupService.kt` |
| Aktualizacja z telefonu | Ustawienia → Konto → „Piterfy na zegarku” (wysyłka tylko `tempus`). Telefon pyta zegarek o wersję (`sendRequest` `/piterfy/watch/status/v1`), pobiera `piterfy-wear-<wariant>-release.apk` z ostatniego wydania, sprawdza SHA-256, pakiet, podpis i numer, po czym wysyła plik kanałem `/piterfy/watch/apk/v1`. Zegarek sprawdza pakiet, podpis i numer jeszcze raz i instaluje dopiero po dotknięciu „Zainstaluj aktualizację” oraz potwierdzeniu systemowym (`REQUEST_INSTALL_PACKAGES` tylko w `tempus`). Pierwszej instalacji telefon zrobić nie może: okno podaje polecenia `adb` | `app/.../ui/dialog/PiterfyWatchAppDialog.kt`, `src/tempus/.../PiterfyWatchUpdate.kt`, `wear/.../update/*`, `wear/src/tempus/.../PhoneSetupService.kt` |
| Biblioteka | Ostatnio grane, albumy, wykonawcy, playlisty, ulubione, szukaj; parser JSON jest tolerancyjny (pojedynczy obiekt zamiast tablicy, czas jako „mm:ss”) | `data/SubsonicParser.kt`, `ui/LibraryScreens.kt` |
| Odtwarzanie | Media3 `MediaSessionService`, powiadomienie z przyciskami, `OngoingActivity` z ikoną na tarczy (wymaga skrótu z `LocusId`, publikowanego przez `WearNotificationProvider`), zapis migawki dla kafelka i komplikacji | `playback/*` |
| Podcasty | Postęp przez `POST /piterfy-api/connect/library` (`get`, `progress`, HTTPS i token Navidrome). Zapis co 15 s, od 3 s i znanej długości; wznowienie tylko gdy odcinek się nie skończył, bieżąca pozycja < 5 s a zapisana > 5 s (jak `PiterfyPodcastSync`). „Do posłuchania” to lista lokalna na zegarku (limit 100) | `data/PodcastProgress.kt`, `ListenLater.kt`, `ui/PodcastScreens.kt` |
| Pobieranie | Media3 `DownloadManager` do osobnego `SimpleCache`; domyślnie tylko Wi-Fi (sieć bez limitu), limit miejsca z Ustawień. Odtwarzanie najpierw czyta z pobranych, potem z pamięci strumieni (64 MB), potem z sieci | `download/*`, `WearApp.kt` (`playbackDataSource`) |
| Kafelek i komplikacja | Kafelek (ProtoLayout) z play/pauza/dalej i komplikacja (krótki tekst, długi tekst, pasek postępu) czytają migawkę „teraz gra” | `tile/*`, `complication/*` |
| Connect | Zegarek jest urządzeniem `kind: "wear"`: odpytuje `/piterfy-api/connect/poll` co 2 s na ekranie, co 5 s grając w tle, raportuje kolejkę biblioteki (bez radia) i przyjmuje przeniesienie. Zasady (start muzyki przejmuje sesję, inne urządzenie ucisza, `stopAck` przed oddaniem, po restarcie nie gra sam) są w czystej klasie `ConnectPlanner`; te same reguły po stronie telefonu w `ConnectPolicy` (domyślnie włączony, `adopt` gdy nikt nie gra, play przejmuje od wstrzymanego urządzenia) | `wear/.../remote/*`, `playback/PlayerSnapshot.kt`, `ui/RemoteScreen.kt`, `app/.../connect/*` |

Testowanie na emulatorze: `wear/tools/mock_subsonic.py` to lokalny, minimalny serwer Subsonic (użytkownik `tester`, hasło `test`; emulator widzi go pod `http://10.0.2.2:4533`). Kompilacje debug przyjmują dane logowania z intentu (`--es debug_server`, `--es debug_user`, `--es debug_password`) oraz propozycję konta z telefonu (`--es debug_offer '{"v":1,"server":"…","user":"…","password":"…"}'`, ten sam kod co usługa Data Layer), bo emulator nie przekazuje tekstu z klawiatury ekranu RemoteInput; w wydaniu ta ścieżka nie istnieje (`BuildConfig.DEBUG`). Aktualizację z telefonu można przejść bez telefonu: nowszy APK debug skopiować przez `adb shell run-as eu.prosinski.piterfy.debug` do `files/update/incoming.apk` i uruchomić `MainActivity` z `--ez debug_update true`. Postępu podcastów i Connect nie da się sprawdzić na tym mocku (wymagają HTTPS i serwera Piterfy).

Budowanie i testy: `./gradlew :wear:assembleTempusDebug`, `./gradlew :wear:testTempusDebugUnitTest :wear:testDegoogledDebugUnitTest`, `./gradlew :wear:lintTempusRelease :wear:lintDegoogledRelease`. Zadania bez prefiksu (`testTempusDebugUnitTest`, `lintTempusRelease`, `assembleTempusRelease`) uruchamiają się w obu modułach.

## Budowanie

Wymaga Android SDK (`ANDROID_HOME`) i JDK 21. Wariant `tempus` = Piterfy z Android Auto i Chromecastem.

```bash
./gradlew assembleTempusDebug      # wersja testowa: app/build/outputs/apk/tempus/debug/
./gradlew assembleTempusRelease    # wersja docelowa (wymaga klucza do podpisu — patrz niżej)
```

Instalacja na telefonie przez USB (debugowanie USB włączone w opcjach programisty):

```bash
adb install -r app/build/outputs/apk/tempus/debug/app-tempus-debug.apk
```

## Nowe wersje Tempus

```bash
git fetch upstream --tags
git merge v4.30.0          # albo inny tag; konflikty zwykle tylko w miejscach oznaczonych „Piterfy:”
```

## Wydanie 4.29.0-piterfy.2

- Noir: czerń, spokojniejsze powierzchnie, Figtree, czytelniejsze tytuły i zaokrąglone karty.
- Kompaktowy przycisk „Mój gust” zastępuje duży baner (około 75% mniej wysokości).
- Strona główna: trzy najnowsze playlisty „Odkrywaj” z serwera, odtwarzanie, pobieranie i „Mój gust”.
- Podcasty: osobna zakładka, pamięć katalogu, odświeżanie, komunikaty błędów z ponowieniem, filtr „Pobrane”, wznawianie i „Dokończ odcinek”.
- Wyszukiwanie: opóźnienie podpowiedzi 300 ms, anulowanie poprzednich zapytań, historia poza wątkiem UI, pełna kolejka pobierana dopiero po „Odtwórz wszystkie wyniki”.
- „Best Of”: usunięto obserwator, który uruchamiał powtarzające się pobieranie.
- Odtwarzacz pokazuje bieżące wyjście (np. Bluetooth · MAJOR IV), także po zmianie urządzenia.
- Osobna informacja o analizie źródła przez `/piterfy-api/quality/<id>`. Nie jest to pomiar bieżącego strumienia; brak rozszerzenia na serwerze nie blokuje odtwarzania.
- Aktualizacje: publiczne wydania GitHub bez logowania, tylko wersje z sufiksem `-piterfy.N`. Przy wcześniejszym ręcznym wyłączeniu sprawdzania aktualizacji należy je włączyć w ustawieniach.

„Mój gust” otwiera `/gust/` w przeglądarce dla skonfigurowanego serwera. Mobilny układ tej strony jest wdrażany na serwerze osobno. Analiza jakości korzysta wyłącznie z HTTPS i tokenu przechowywanego w pamięci.

## Radio

18 gotowych stacji polskich i zagranicznych (BBC World Service, LBC, NDR). Są dodawane raz jako stacje lokalne; możesz je edytować i usuwać. Lista źródeł: `RADIO-SOURCES.md`.

## Podpis i publikowanie

Prywatny klucz jest w `.signing/piterfy-release.p12`, a hasła w `.signing/keystore.properties`. Cały katalog jest wykluczony z Git. Zachowaj jego bezpieczną kopię: kolejne aktualizacje muszą być podpisane tym samym kluczem. Kopia do CI jest przechowywana jako zaszyfrowane GitHub Actions Secrets.

`./gradlew assembleTempusRelease assembleDegoogledRelease` używa tego podpisu, jeśli lokalna konfiguracja istnieje. Bez niej powstaje APK bez podpisu. Workflow dla tagów `v*-piterfy.*` testuje, sprawdza lint i buduje oba warianty przed publikacją. Debug (`eu.prosinski.piterfy.debug`) i wydanie stabilne (`eu.prosinski.piterfy`) to osobne instalacje; stabilna wymaga pierwszego logowania.

Wersja standardowa i degoogled także mają osobne identyfikatory. Ekran aktualizacji otwiera stronę wydania, gdzie wybierasz APK swojego wariantu.

## Wygląd w stylu Spotify (warstwa wizualna)

Szkielet Tempus (fragmenty, logika, odtwarzanie) bez zmian; przerobiona jest tylko warstwa wizualna:

| Element | Gdzie |
|---|---|
| Font Figtree z wagami 400–800 (plik zmienny wymaga rodziny z `fontVariationSettings`, inaczej wszystko było „regular”) | `res/font/figtree_family.xml` |
| Dolna nawigacja: bez „pigułki”, aktywny element biały, pełny domek, czarny gradient | `PiterfyBottomNav` (`piterfy_styles.xml`), `piterfy_nav_*` |
| Nagłówek: awatar (zdjęcie z `/piterfy-api/avatar/…` albo zielone kółko z inicjałem), zakładki jako chipsy, zielony gradient u góry | `fragment_toolbar.xml`, `piterfy_chips_tabs.xml`, `ToolbarFragment.initAvatar` |
| Strona główna: kafelki szybkiego dostępu 2×4, półka „Odkryte dla Ciebie” z kwadratowymi okładkami i zielonym przyciskiem play (dłuższe przytrzymanie = pobierz offline) | `ui/components/PiterfyHomePanel.java` |
| Kolor „z okładki”: karta mini-odtwarzacza i gradient pełnego odtwarzacza | `util/PiterfyAmbient.java`, `PlayerBottomSheetFragment.paintAmbient` |
| Pełny odtwarzacz: duży biały przycisk play, cienki biały pasek postępu, serce zielone po polubieniu, losowo/powtarzaj zielone gdy włączone | `inner_fragment_player_controller_layout.xml`, `PlayerControllerFragment.tintModeButtons` |
| Strona albumu i playlisty: gradient z okładki, tytuł do lewej, zielony przycisk „Odtwórz” | `fragment_album_page.xml`, `fragment_playlist_page.xml` |
| Okrągłe zdjęcia wykonawców | `Artist*Adapter.java` (`circleCrop`) |

### Poprawki wyglądu (po testach na telefonie)

| Zmiana | Gdzie |
|---|---|
| Tekst chipsów Muzyka/Podcasty/Radio na środku pigułki (własny widok zakładki; odstępy jako marginesy, bo padding paska przesuwał tło względem tekstu) | `layout/piterfy_chip_tab.xml`, `piterfy_chips_tabs.xml`, `HomeFragment.styleChips` |
| Przycisk play/pauza: białe koło z czarną ikoną bez własnego kółka (podmienione ikony Media3) | `drawable/exo_styled_controls_play.xml`, `exo_styled_controls_pause.xml` |
| Jakość utworu zielonym słowem: Niska / Normalna / Wysoka / Bezstratna (z formatu i bitrate, od razu); analiza widma z serwera koryguje: pomarańczowo przy fałszywych kopiach, żółto przy niepewnych | `util/PiterfyQualityClient.java` |
| Logo 18 stacji radiowych wbudowane w aplikację (`res/raw/radio_<id>.png`) i kopiowane do okładek radia; Jedynka, Dwójka i RMF Classic mają własne kafelki, bo nie ma do nich oficjalnych logo do pobrania | `util/PiterfyRadioCatalog.installCovers` |

Logo stacji są znakami towarowymi ich właścicieli — wykorzystane tylko jako ikony stacji w prywatnej aplikacji.
