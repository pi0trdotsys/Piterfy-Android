# Widżet „Teraz gra” i kafelki szybkich ustawień (notatki do wydania)

Stan wyjściowy: aplikacja miała już widżet w czterech układach (zwarty, średni, duży, rozszerzony; `widget/`), odświeżany co sekundę
przez serwis mediów **także wtedy, gdy nikt nie dodał widżetu**. Bez Glance (RemoteViews), więc zostajemy przy RemoteViews z nowym wyglądem.

## Co doszło

- **Pięć układów zamiast czterech.** Nowy najmniejszy `widget_layout_small` (okładka na całym widżecie i okrągły przycisk odtwarzania w rogu)
  wybiera się, gdy widżet jest węższy niż 150 dp. Dotąd nie dało się go zmniejszyć poniżej 250 dp, więc `widget_info.xml` ma teraz
  `minResizeWidth=110dp` (domyślny rozmiar bez zmian). Pozostałe układy są wybierane jak dotąd z wysokości (100/160/220 dp);
  reguły są w `PiterfyWidgetPlan.layoutFor`.
- **Nowy wygląd.** Zaokrąglone tło (18 dp) jako osobna warstwa `widget_bg` z kolorem ustawianym w kodzie (`setColorFilter` + `setImageAlpha`),
  pasek postępu rysowany bitmapą (`progress_art`), zamiast ProgressBar z tintem, bo `RemoteViews` nie ma pewnej metody do tintowania
  paska. Brak okładki: ten sam wygenerowany zamiennik co w aplikacji (`PiterfyCoverArtDrawable`, osobny dla muzyki i podcastów) zamiast logo.
- **Kolory z okładki.** Kolor dominujący z pamięci podręcznej `PiterfyAmbientCache` albo z próbki 24 × 24 px (jak w odtwarzaczu,
  `PiterfyPlayerPalette`, bez analizy pełnej bitmapy), tło ciemne z kontrastem białego tekstu co najmniej 4,5, akcent paska i aktywnych
  przycisków z palety. Bez okładki (albo szarej/czarnej/białej) widżet zostaje przy kolorach z zasobów, które idą za jasnym/ciemnym motywem
  systemu (`values/` i `values-night/colors_widget.xml`).
- **Podcast.** W trakcie odcinka „poprzedni”/„następny” mają ikony przewijania i opisy „Cofnij o 10 sekund”/„Do przodu o 10 sekund”
  (od .40 sesja multimediów robi z nich ±10 s, więc widżet nie potrzebuje nowych poleceń). W dużych układach wiersz
  „2/7 · Tytuł rozdziału” z `PiterfyChapterHub`; przełącznik w Ustawieniach → „Widżet i kafelki”.
- **Oszczędne odświeżanie.** Serwis mediów nie robi nic dla widżetu, gdy żadnego nie ma na ekranie (`WidgetUpdateManager.hasWidgets`,
  wynik pamiętany 30 s, czyszczony przy dodaniu/usunięciu widżetu), a postęp odświeża się co 5 s (było 1 s) i tylko przy włączonym
  ekranie (`PiterfyWidgetPlan.progressDue`). Zmiany stanu (utwór, pauza, tryb) odświeżają widżet zawsze. Ta sama okładka nie jest ładowana
  ponownie przy każdym odświeżeniu.
- **Kafelki szybkich ustawień** (oba warianty, `TileService` nie wymaga usług Google):
  - **Mix dla mnie** (`PiterfyMixTileService`): stuknięcie otwiera aplikację (`ACTION_PLAY_CONTEXT_MIX`) i gra miks kontekstowy wybrany
    przez `PiterfyContextPlan` (samochód → „W drodze”, dzień roboczy ze słuchawkami → „Skupienie”, rano „Poranek”, wieczorem „Wieczór”,
    inaczej pierwszy dla pory dnia). Logika uruchomienia w `PiterfyMixLauncher` (ta sama droga co przycisk „Odtwórz” na stronie playlisty).
    Bez miksu albo przy błędzie sieci krótki komunikat.
  - **Sleep timer** (`PiterfySleepTileService`): cykl 15 → 30 → 60 min → do końca utworu → wyłączony, stan i odliczanie na kafelku
    (podpis od Androida 10, wcześniej w etykiecie). Używa istniejącego `SleepTimerManager`, więc wyciszanie i pauza działają jak z ekranu
    odtwarzacza. Nowy publiczny `SleepTimerManager.getRemainingMs()`.
- **Ustawienia:** nowa mała kategoria „Widżet i kafelki” z jednym przełącznikiem (`piterfy_widget_chapter`), wstawiona jednym wpisem w
  `global_preferences.xml` tuż przed „Piterfy Connect”.

## Pliki

Nowe: `util/PiterfyWidgetPlan.kt`, `util/PiterfyWidgetPrefs.kt`, `widget/PiterfyWidgetArt.kt`, `widget/PiterfyMixTileService.kt`,
`widget/PiterfySleepTileService.kt`, `ui/components/PiterfyMixLauncher.kt`, `layout/widget_layout_small.xml`, `drawable/widget_bg_shape.xml`,
`widget_small_play_bg.xml`, `ic_tile_mix.xml`, `ic_tile_sleep.xml`, `values{,-pl}/piterfy_widget.xml`, test `PiterfyWidgetPlanTest.kt`.
Zmienione: `WidgetViewsFactory.java` (przepisany), `WidgetUpdateManager.java` (przepisany), `WidgetProvider.java` (onEnabled/onDisabled),
cztery istniejące układy widżetu (opakowane w FrameLayout z warstwą tła, `progress_art`, w dużych `chapter_line`), `widget_info.xml`,
`AndroidManifest.xml` (dwa kafelki), `BaseMediaService.kt` (rzadsze odświeżanie), `MainActivity.java` (akcja miksu), `Constants.kt`,
`SleepTimerManager.java`, `global_preferences.xml`.

## Decyzje i kompromisy

- RemoteViews, nie Glance (brak zależności; Glance dodałby dużą bibliotekę Compose dla widżetów, a wygląd da się uzyskać bez niej).
- Tło i pasek to warstwy obrazu zamiast `setBackgroundTintList` i `setProgressTintList`: tych metod RemoteViews nie ma gwarancji na starszych
  Androidach, a ich błąd po stronie launchera kończy się napisem „Nie można załadować widżetu”.
- Kolor tła z okładki jest zawsze ciemny (kontrast białego tekstu), więc w jasnym motywie systemu widżet z okładką też jest ciemny;
  widżet bez okładki idzie za motywem. To spójne z tłem pełnego odtwarzacza.
- Kafelek „Mix dla mnie” otwiera aplikację (`startActivityAndCollapse`): tylko ona ma połączenie z serwerem i odtwarzaczem; przy
  zablokowanym telefonie Android poprosi o odblokowanie.

## Niezweryfikowane (brak urządzenia)

Wygląd widżetu (zaokrąglenia, kontrast, pasek, zamiennik okładki) na prawdziwym launcherze w pięciu rozmiarach i w jasnym/ciemnym motywie,
zmiana rozmiaru do najmniejszego układu na różnych launcherach (część nie pozwala schodzić poniżej minWidth), kafelki w panelu (dodawanie,
podpisy, odliczanie), uruchomienie miksu z zablokowanego telefonu i przy zimnym starcie aplikacji, oraz to, że rzadsze odświeżanie nie
psuje pasków postępu przy wyłączonym i włączonym ekranie (ekran blokady z widżetem).
