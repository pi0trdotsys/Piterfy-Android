# Porządek w Ustawieniach (Android) · notatki do USAGE i do opisu wydania

## Do USAGE.md (sekcja „Ustawienia”)

Ustawienia są teraz ułożone według zadań, a nie według pochodzenia opcji. Dziewięć grup (rozwijanych dotknięciem nagłówka, z ikoną, krótkim opisem
i strzałką; grupa bez opcji się nie pokazuje):

| Grupa | Co tam jest |
|---|---|
| **Wygląd** | motyw, język, kolory z okładki i inne ustawienia wyglądu, listy i kafelki, zaokrąglenia, teksty piosenek (karaoke), Canvas, szkielety ładowania |
| **Odtwarzanie** | płynne przejścia i przejścia DJ, korektor, normalizacja głośności (ReplayGain), kolejka i losowe uzupełnianie, przyciski w powiadomieniu, odkrywanie |
| **Podcasty** | sekcja podcastów, pomijanie reklam (i intro/outro), licznik pominiętych minut, podpowiedź powrotu po przewinięciu |
| **Nauka** | tryb nauki języków i powtórki (pojawia się, gdy są w nim opcje) |
| **Powiadomienia** | nowe odcinki, albumy i odkrycia (pojawia się, gdy są w nim opcje) |
| **Pobieranie i pamięć** | pobieranie, synchronizacja ulubionych offline, pamięć podręczna strumieni i okładek, przygotowanie offline, przygotowanie kolejnych utworów, teksty offline, transkodowanie pobrań |
| **Serwer i połączenie** | biblioteka i skanowanie, tylko Wi-Fi i oszczędzanie danych, jakość strumienia (Wi-Fi i sieć komórkowa), belka połączenia, granie pobranych bez sieci, synchronizacja kolejki |
| **Konto i prywatność** | wylogowanie, uprawnienia, scrobbling, udostępnianie, statystyki i Wrapped |
| **Zaawansowane** | rzadko potrzebne: limit czasu pingu, rozmiar okładek, bufor, liczba utworów w kolejce, dodatkowe przyciski powiadomienia, priorytety transkodowania |

Tuż przed „Konto i prywatność” są wiersze „Piterfy Connect” i odtwarzanie przez sieć lokalną (jak dotąd). Android Auto (tylko wariant z usługami Google) leży
między „Konto i prywatność” a „Zaawansowane”, a pod „Zaawansowane” zostały aktualizacje z GitHuba i „O aplikacji”.

**Wyszukiwarka.** Pole na górze filtruje ustawienia po tytule, opisie i nazwie grupy. Wszystkie wpisane słowa muszą wystąpić (kolejność bez znaczenia),
wielkość liter i polskie znaki nie mają znaczenia („plynne” znajdzie „Płynne przejścia”). Trafienie w tytule jest podświetlone, a lista przewija się do
pierwszego wyniku. Wpisanie nazwy grupy („wygląd”) pokazuje wszystkie jej opcje. Gdy nic nie pasuje, jest wiersz „Żadne ustawienie nie pasuje do …”.

**Opisy.** Opcje, które nie miały opisu (m.in. wylogowanie, skanowanie biblioteki, język, motyw, formaty i bitrate transkodowania, ustawienia Android Auto,
aktualizacje), mają teraz krótki opis. Na listach wyboru opis jest uzupełniony bieżącym wyborem („opis · wybrana wartość”).

Żadna opcja nie zmieniła klucza ani wartości domyślnej, więc dotychczasowe ustawienia zostają bez zmian.

## Do opisu wydania (po polsku, krótko)

- Ustawienia ułożone według zadań: Wygląd, Odtwarzanie, Podcasty, Pobieranie i pamięć, Serwer i połączenie, Konto i prywatność, Zaawansowane (oraz Nauka i Powiadomienia, gdy mają opcje), z ikonami, krótkimi opisami i strzałką rozwijania.
- Lepsza wyszukiwarka w ustawieniach: ignoruje polskie znaki i wielkość liter, wymaga wszystkich słów, podświetla trafienia, przewija do pierwszego wyniku i szuka też po nazwie grupy.
- Krótkie opisy przy opcjach, które ich nie miały. Żadne ustawienie nie zmieniło klucza ani wartości domyślnej.

## Techniczne

- `PiterfySettingsGroups` (czyste, testy JVM): tabela klucz → grupa, prefiksy dla opcji dodawanych później (`notify_`, `learn_`, `podcast_`, …), planista przydziału
  (`plan`): opcja → grupa z tabeli kluczy, potem z tabeli tytułów (opcje dodawane w kodzie nie mają kluczy), potem domyślna grupa jej kategorii; podkategorie
  przechodzą w całości; wiersz opisu bez klucza podąża za następnym rozpoznanym sąsiadem.
- `PiterfySettingsLayout.regroup(screen)`: wołane raz w `SettingsContainerFragment.onCreatePreferences` po `PiterfyPlaybackPreferences.install`. Przenosi opcje ze znanych
  kategorii (Ogólne, Interfejs, Dźwięk, Odtwarzacze, Playlisty, Dane, Transkodowanie, Różne, „Piterfy · odtwarzanie i odkrywanie”) do nagłówków grup. **Kategorie, których
  nie zna (np. nowe sekcje dodane w innych wydaniach), zostają nietknięte** i leżą między „Konto i prywatność” a „Zaawansowane”. Opcja z nieznanym kluczem zostaje w grupie
  swojej dawnej kategorii. Nowe opcje najlepiej dopisywać dalej do XML albo do instalatora w kodzie: trafią do grupy po kluczu lub prefiksie (albo dopisz klucz do
  `PiterfySettingsGroups`; `PiterfySettingsKeysTest.everyKeyInTheCategoriesWeReorderHasAGroup` zawiedzie, jeśli nowy klucz w znanej kategorii nie ma grupy).
- `PiterfySettingsLayout.applySummaries`: opisy dla opcji bez własnego (tablica klucz → zasób `ps_sum_<klucz>` w `values/` i `values-pl/piterfy_settings.xml`).
- `PiterfySettingsSearch` (czyste, testy JVM): składanie znaków 1:1 (długość się nie zmienia, więc zakresy podświetlenia są poprawne), słowa zapytania łączone „i”.
- `ClickablePreferenceCategory.setGroupHeader/setExpanded` + `layout/piterfy_settings_group_header.xml`: nagłówek ze strzałką (obrót zgodny z „ogranicz ruch”), opis dla
  TalkBack „Wygląd: rozwiń/zwiń”.
- Test `PiterfySettingsKeysTest` porównuje `global_preferences.xml` z migawką `src/test/resources/settings_keys_snapshot.txt` (typ, klucz, wartość domyślna z 4.29.0-piterfy.43):
  żadne wpisy nie mogą zniknąć ani się zmienić, nowe są dozwolone.

## Jak dodać opcję do grupy (dla kolejnych wydań i przy scalaniu)

1. **Opcja w XML** (`global_preferences.xml`): wstaw ją do dowolnej ze znanych kategorii (Ogólne, Interfejs, Dźwięk, Odtwarzacze, Playlisty, Dane, Transkodowanie,
   Różne). Układ ekranu przenosi ją do grupy według klucza. Nie trzeba nic więcej, jeśli klucz zaczyna się od prefiksu z `PiterfySettingsGroups.prefixes`
   (`notify_`/`piterfy_notify` → Powiadomienia, `learn_`/`piterfy_learn`/`lang_` → Nauka, `podcast_`/`piterfy_podcast`/`adskip_` → Podcasty, `piterfy_home` → Wygląd);
   w przeciwnym razie dopisz klucz do tabeli `byKey` w `PiterfySettingsGroups.kt` w wierszu właściwej grupy (jedna linia).
2. **Opcja dodawana w kodzie** (jak w `PiterfyPlaybackPreferences`): jeśli ma klucz, działa to samo co w pkt 1. Jeśli klucza nie ma (opcja nietrwała), dopisz jej TYTUŁ
   (zasób) do `titleGroups` w `PiterfySettingsLayout.kt`, w wierszu właściwej grupy.
3. **Przycisk otwierający okno** (np. „Powiadomienia o nowościach”, „Układ strony głównej”): zwykła `Preference` z kluczem w XML w kategorii `ui`; klucz
   przypisz jak w pkt 1 (np. `piterfy_notify_…` → Powiadomienia, `piterfy_home_…` → Wygląd). Bez przypisania trafi do domyślnej grupy swojej kategorii
   (Interfejs → Wygląd) i test `everyKeyInTheCategoriesWeReorderHasAGroup` zawiedzie, więc nie da się o tym zapomnieć.
4. **Krótki opis**: dopisz `ps_sum_<klucz>` do `values/` i `values-pl/piterfy_settings.xml` oraz wiersz klucz → zasób w `summaries()` w `PiterfySettingsLayout.kt`
   (test pilnuje, żeby EN i PL miały te same nazwy i żeby każdy klucz z opisem istniał w XML). Opcja z własnym `android:summary` nie potrzebuje wpisu.
5. **Cała nowa sekcja** (osobna `ClickablePreferenceCategory` z własnym kluczem): jeśli nie jest w liście znanych kategorii, zostaje nietknięta i leży między
   „Konto i prywatność” a „Zaawansowane”. Chcąc ją wciągnąć do grupy, wstaw jej opcje do znanej kategorii (pkt 1).
6. **Migawka kluczy** (`src/test/resources/settings_keys_snapshot.txt`) zawiera stan z 4.29.0-piterfy.43 i NIE wymaga aktualizacji przy dodawaniu opcji (nowe wpisy są
   dozwolone); aktualizuj ją tylko, gdy świadomie zmieniasz typ albo wartość domyślną (wtedy popraw też wpis).

## Niezweryfikowane na urządzeniu

Wygląd nagłówków (odstępy, kontrast ikon w jasnym/ciemnym/OLED), obrót strzałki, zachowanie wyszukiwarki (przewijanie do pierwszego wyniku, podświetlenie w motywie Material 3),
telewizor (D-pad na nagłówkach), a także to, że po przeniesieniu opcji (`removeAll` + ponowne dodanie) każda zachowuje zapisaną wartość. Kod tylko kompilowany i testowany jednostkowo.
Przy scaleniu z forkami dodającymi ustawienia (powiadomienia, widżet, wygląd): konflikty możliwe w `SettingsContainerFragment.java` (okolice `onCreatePreferences`) i
`PiterfyPlaybackPreferences.java`; mój kod nie edytuje tego drugiego pliku.
