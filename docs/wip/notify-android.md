# Powiadomienia o nowościach (Android): notatki do USAGE i do opisu wydania

Zakres: tylko aplikacja Android (oba warianty, bez FCM i bez usług Google). Serwer (`/piterfy-api/notify/feed` i `/notify/settings`) pisze inny fork;
aplikacja trzyma się kontraktu dosłownie. Starszy serwer bez tych tras (404/501/503) jest „niedostępny”, a nie błędem.

## Do USAGE.md (sekcja „Powiadomienia o nowościach”)

**Powiadomienia o nowościach.** Ustawienia → **Powiadomienia o nowościach** (domyślnie wyłączone). Aplikacja co jakiś czas pyta serwer o zdarzenia
i pokazuje lokalne powiadomienia: **nowy odcinek** audycji, którą obserwujesz, **nowy album** ulubionego wykonawcy i **odkrycie gotowe**.
Nie ma usługi push, więc powiadomienie może przyjść z opóźnieniem wybranego odstępu (30 minut, 1 godzina, 3 godziny albo 12 godzin; domyślnie
1 godzina). Sprawdzanie jest małym zapytaniem, działa tylko z siecią, przy niezbyt niskiej baterii, pomija się przy włączonym Oszczędzaniu
danych na sieci z limitem, a „Tylko przez Wi-Fi albo sieć bez limitu” ogranicza je do takich sieci. Zadanie przeżywa restart telefonu i
aktualizację aplikacji.

- **Zgoda systemu.** Na Androidzie 13 i nowszych aplikacja prosi o zgodę na powiadomienia dopiero przy pierwszym włączeniu tej funkcji.
  Gdy system je blokuje, okno ustawień mówi o tym i ma przycisk do ustawień systemowych; sprawdzenia nie tracą wtedy zdarzeń.
- **Trzy kanały systemowe** („Nowe odcinki”, „Nowe albumy”, „Odkrycia”): każdy można wyciszyć osobno w ustawieniach Androida. W aplikacji są też
  trzy przełączniki grup (zapisywane na serwerze, który filtruje zdarzenia).
- **Dotknięcie** powiadomienia otwiera cel: odcinek jak utwór (z opcją odtwarzania), album jego stronę, odkrycie playlistę. Akcja **Odtwórz** gra od
  razu (odcinek, album albo playlistę). Akcja **Wycisz tę audycję** / **Wycisz tego wykonawcę** wysyła wyciszenie na serwer bez otwierania aplikacji;
  wyciszone pozycje widać na liście w ustawieniach i odwołuje się je tam przyciskiem **Odwołaj**.
- **Grupowanie i limity.** Do trzech zdarzeń jednej grupy to osobne powiadomienia; więcej to jedno zbiorcze („Nowe odcinki (5)”). Najwyżej 12
  powiadomień na dzień: nadmiar zbiera się w jedno ostatnie, a gdy limit się wyczerpie, zdarzenia czekają do następnego dnia. To samo zdarzenie
  powiadamia tylko raz (aplikacja pamięta ostatnie 300).
- **Cisza nocna** (domyślnie 22:00 do 07:00, do zmiany): w ciszy nic nie dzwoni, zdarzenia czekają i po jej końcu przychodzą jednym
  powiadomieniem zbiorczym „Nowości (N)”. Pierwsze uruchomienie nie zalewa starymi nowościami (pytamy o ostatnie 6 godzin), a po długiej przerwie nie
  cofamy się dalej niż o 3 doby.
- **Sprawdź teraz** robi przebieg od razu i pokazuje wynik (nowych, pokazanych, czekających), **Wyślij próbne powiadomienie** pokazuje wygląd bez ruchu
  na serwerze.

## Do opisu wydania (po polsku, krótko)

- Powiadomienia o nowościach: nowe odcinki ulubionych audycji, nowe albumy ulubionych wykonawców i „odkrycie gotowe”, bez usług Google (aplikacja sama pyta serwer w tle).
- Trzy kanały powiadomień wyciszane osobno, cisza nocna ze zbiorczym podsumowaniem rano, limit 12 dziennie i grupowanie „Nowe odcinki (5)”.
- Akcje w powiadomieniu: Odtwórz oraz Wycisz tę audycję / tego wykonawcę (bez otwierania aplikacji).
- Ustawienia: włączanie (zgoda systemu dopiero tu), grupy, lista wyciszonych z „Odwołaj”, godziny ciszy, częstotliwość, „Sprawdź teraz” i próbne powiadomienie.

## Pliki

- Czysta logika (testy JVM): `util/PiterfyNotifyModel.kt` (parsowanie i treści zapytań), `util/PiterfyNotifyPlan.kt` (okno `since`, deduplikacja, grupowanie,
  cisza nocna, limit dzienny, zapis stanu).
- Android: `util/PiterfyNotifyStore.kt` (ustawienia i stan per konto), `util/PiterfyNotifyClient.kt` (klient HTTP, to samo uwierzytelnianie co
  `PiterfyLangClient`), `service/PiterfyNotifyRunner.kt` (jeden przebieg), `service/PiterfyNotifyJob.kt` (JobScheduler, trwały),
  `service/PiterfyNotifier.kt` (kanały i powiadomienia), `service/PiterfyNotifyReceiver.kt` (akcja „Wycisz”), `service/PiterfyNotifyActions.kt`
  (akcja „Odtwórz”), `ui/dialog/PiterfyNotifyDialog.kt` (ustawienia), `res/drawable/ic_piterfy_news.xml`, `res/values{,-pl}/piterfy_notify.xml`.
- Zmienione punktowo: `AndroidManifest.xml` (zadanie i odbiornik), `App.java` (kanały i planowanie przy starcie), `MainActivity.java` („Odtwórz” czeka na
  przeglądarkę mediów jak odtwarzanie z pobranego pliku), `SettingsContainerFragment.java` i `xml/global_preferences.xml` (wpis w ustawieniach).
- Testy: `PiterfyNotifyModelTest` (14), `PiterfyNotifyPlanTest` (23).

## Do wiedzy przy scalaniu

- Kontrakt `notify/*` z forkiem serwerowym: `feed?since=&limit=` zwraca `{"now","items":[{"id","group","title","text","at","target":{"type","id","show"?,"artist"?}}]}`;
  `settings` GET/POST z `groups` i `muted`, wyciszenie jako `{"mute":{"type":"show"|"artist","name","on"}}`. `now` z odpowiedzi jest zegarem, od którego
  liczymy kolejne `since` (nie zegar telefonu). Wymagane pole `now`: bez niego odpowiedź jest błędem.
- Cel `episode` otwiera się linkiem `tempo://asset/song/<id>` (odcinek jest w Navidrome utworem), `album` i `playlist` jak w udostępnianiu.
- Wspólne pliki: `MainActivity.java` (pole, dwa wywołania, jedna metoda), `App.java` (2 linie), manifest (3 linie), `global_preferences.xml` (jeden wpis).

## Niezweryfikowane (brak urządzenia)

- Wygląd i zachowanie powiadomień (kanały, grupowanie, ikona, akcje) w prawdziwym systemie, także tryb Nie przeszkadzać i różne wersje Androida (zgoda na 13+).
- Rzeczywiste uruchamianie zadania w tle (JobScheduler, tryb Doze, oszczędzanie baterii producenta) i przeżycie restartu; okres jest dolną granicą, system może opóźniać.
- Akcja „Odtwórz” na zimnym starcie (odtwarzacz wstaje po powiadomieniu) i „Wycisz” z ekranu blokady.
- Działanie z prawdziwym serwerem: trasy pisze inny fork, aplikacja sprawdzona tylko testami parsera na przykładach z kontraktu.
- Czas zdarzeń: cisza i dzień liczą się w strefie telefonu (testy w UTC i UTC+2).
