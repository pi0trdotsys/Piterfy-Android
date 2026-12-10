# Wydajność aplikacji: start i płynność

Ten dokument opisuje, co zostało zrobione dla szybszego zimnego startu i płynniejszego przewijania, **czego nie da się
sprawdzić bez urządzenia**, i jak to zmierzyć ręcznie. Nie ma tu żadnych zmierzonych liczb, bo zmiany powstały bez
urządzenia; pierwszy pomiar jest do zrobienia na telefonie (poniżej).

## Co zmieniono

- **`App.onCreate`**: planowanie zadań w tle (`JobScheduler`: podcasty, aktualizacje, wygląd, ulubione, przygotowanie
  offline, powiadomienia o nowościach) i tworzenie kanałów powiadomień to rozmowy z systemem przez IPC. Poszły do osobnego
  wątku o niskim priorytecie (`PiterfyStartup`), więc nie blokują pierwszej klatki. Każdy krok jest w osobnym `try`,
  żeby jeden błąd nie zatrzymał reszty. Na wątku głównym zostaje to, od czego zależy reszta: motyw, preferencje,
  fabryka SSL (czytana przy budowie klientów sieciowych) i monitor połączenia.
- **Okresowe zadania nie zerują okresu**: `PiterfyFavoriteDownloads.schedule` i `PiterfyPodcastDownloads.schedule`
  wywoływały `JobScheduler.schedule()` przy każdym starcie, co zastępuje zadanie i zaczyna okres od nowa. Zadanie co
  15 minut u kogoś, kto otwiera aplikację częściej, mogło nigdy nie ruszyć. Teraz (`PiterfyJobPlan`) istniejące zadanie
  o takich samych parametrach zostaje, tak jak już robiły to pozostałe zadania.
- **Wyciek wątków w `MainActivity`**: `checkTempusUpdate()` (wołane w `onCreate` i przy każdym `onResume`) tworzyło
  nowy, nigdy niezamykany `ExecutorService`, czyli po jednym uśpionym wątku na każdy powrót do aplikacji. Jest jeden
  współdzielony wątek.
- **Okładki**: `CustomGlideRequest.createRequestOptions` budował przy każdym bindzie dwie identyczne okładki zastępcze
  (fallback i error), każdą z kilkoma `Paint`. Glide w jednym żądaniu pokazuje najwyżej jedną z nich, więc teraz jest
  jedna wspólna.
- **Baseline Profile** (`app/src/main/baseline-prof.txt` + `androidx.profileinstaller`): ręcznie napisane reguły dla
  ścieżek startu, ekranu głównego, list, odtwarzacza i podcastów. Przy pierwszym uruchomieniu `ProfileInstaller`
  przekazuje je do ART, więc te metody są kompilowane z góry zamiast interpretowane. Działa w buildach release
  (obie wersje, także bez usług Google).
- **Strażnik**: `PiterfyStartupGuardTest` pilnuje, żeby planowanie nie wróciło do wątku głównego i żeby profil był
  poprawnie zapisany; `PiterfyJobPlanTest` sprawdza porównanie zadań.

## Czego celowo nie zrobiono

- **Wspólny `RecycledViewPool` dla list ekranu głównego.** Wygląda kusząco (trzy listy `AlbumAdapter`, dwie
  `AlbumHorizontalAdapter` i dwie `SongHorizontalAdapter`), ale `ViewHolder` w tych adapterach jest klasą wewnętrzną i
  trzyma referencję do adaptera, który go utworzył (`albums`, `click`). Recykler z innego adaptera dostałby cudze
  dane i obsługę kliknięć. Bezpieczne byłoby dopiero przerobienie tych adapterów na statyczne holdery.
- **Zamiana `notifyDataSetChanged()` na `DiffUtil`** w ~80 miejscach: zmienia animacje i zachowanie zaznaczeń, a bez
  urządzenia nie da się tego sprawdzić. `SongHorizontalAdapter` już używa `DiffUtil`. W adapterach z `Filter`
  (`AlbumHorizontalAdapter` i podobne) `setItems` powiadamia dwa razy (od razu i po zakończeniu filtrowania); to
  kandydat na osobną, mierzoną zmianę.
- **Przenoszenie `ClientCertManager.setupSslSocketFactory` poza wątek główny**: fabrykę czytają `RetrofitClient` i
  `IPv6StringLoader` przy budowie klientów, więc asynchroniczne ustawienie zmieniłoby zachowanie przy mTLS.
- **`applyDefaultRequestOptions` w `CustomGlideRequest.Builder`** ustawia domyślne opcje całego `RequestManager`, co
  prawdopodobnie jest przypadkowe, ale inne ładowania w tym samym ekranie mogą na tym polegać (np. zaokrąglenie).
  Do zmiany dopiero z porównaniem zrzutów.

## Jak zmierzyć start i profil (ręcznie, na telefonie)

Potrzebne: fizyczne urządzenie z Androidem 9+ (najlepiej to samo przed i po), kabel albo `adb` przez Wi-Fi i build
**release** (profil działa tylko tam).

1. Zbuduj i zainstaluj: `./gradlew assembleTempusRelease`, potem `adb install -r app/build/outputs/apk/tempus/release/app-tempus-release.apk`
   (ścieżka zależy od wersji AGP; plik podpisany kluczem z `.signing/keystore.properties`).
2. Wymuś kompilację z profilu (inaczej wynik zależy od tego, czy system zdążył to zrobić w tle):
   `adb shell cmd package compile -f -m speed-profile eu.prosinski.piterfy`
   (dla wersji bez Google: `eu.prosinski.piterfy.degoogled`). Żeby zobaczyć stan bez profilu:
   `adb shell cmd package compile --reset eu.prosinski.piterfy`.
3. Zimny start: `adb shell am force-stop eu.prosinski.piterfy` i
   `adb shell am start -W -n eu.prosinski.piterfy/com.eddyizm.tempus.ui.activity.MainActivity`.
   Interesuje cię `TotalTime` (do pierwszej klatki) i `WaitTime`. Powtórz co najmniej 10 razy i weź medianę; pierwszy
   pomiar po instalacji pomiń.
4. Porównaj trzy warianty tego samego APK: bez kompilacji (`--reset`), z `speed-profile`, z `-m speed` (górna granica).
5. Płynność: `adb shell dumpsys gfxinfo eu.prosinski.piterfy reset`, przewiń ekran główny i listy kilkanaście razy,
   potem `adb shell dumpsys gfxinfo eu.prosinski.piterfy` i porównaj „Janky frames” oraz percentyle 90/95/99.
6. Wątki i start: `adb shell ps -T -p $(adb shell pidof eu.prosinski.piterfy)` po kilkunastu powrotach do aplikacji
   nie powinno pokazywać rosnącej liczby wątków `pool-*-thread-1` (to był wyciszony wyciek).

### Prawdziwy profil (Macrobenchmark), gdy będzie urządzenie w CI albo na biurku

Moduł Macrobenchmark nie jest dodany: wymaga urządzenia lub emulatora do zbudowania i sprawdzenia, a zmiana
konfiguracji AGP 9 bez możliwości uruchomienia mogłaby zepsuć wspólny build. Gdy będziesz chciał go dodać:

1. Dodaj moduł `baselineprofile` (wtyczka `androidx.baselineprofile`) i skonfiguruj `BaselineProfileRule` z przejściem
   przez: start → ekran główny → album → odtwarzanie → podcasty (rozdziały, transkrypcja) → ustawienia.
2. Uruchom `./gradlew :app:generateTempusReleaseBaselineProfile` na urządzeniu z Androidem 13+; wynik zastąpi
   `app/src/main/baseline-prof.txt` (zatrzymaj ręczny plik w historii git jako punkt odniesienia).
3. Zmierz `StartupBenchmark` w trybach `CompilationMode.None()` i `CompilationMode.Partial()` i zapisz wynik tutaj.
