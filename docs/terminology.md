# Słownik pojęć Piterfy (PL / EN)

Jedno pojęcie ma jedną nazwę w całym interfejsie: w aplikacji na Androida (`values` i `values-pl`), na stronie (Navidrome + `connect/web`),
w mailach i w dokumentacji. Test `PiterfyStringParityTest` pilnuje parytetu PL/EN i tego, żeby polskie napisy nie wracały do wariantów
zabronionych poniżej. Nowe pojęcie dopisz tutaj, zanim wejdzie do napisów.

| Pojęcie | Polski (używaj) | English | Nie używaj | Uwagi |
|---|---|---|---|---|
| Pojedynczy plik muzyczny | **Utwór** | Song | piosenka | W kodzie bywa „track”; w interfejsie po angielsku „song”. „Tekst utworu”, nie „tekst piosenki”. |
| Twórca | **Wykonawca** | Artist | artysta | |
| Zbiór utworów wydany razem | **Album** | Album | | |
| Lista utworów użytkownika | **Playlista** | Playlist | lista odtwarzania | |
| Dział aplikacji i funkcja | **Podcasty** | Podcasts | | Nagłówek sekcji i nazwa funkcji. |
| Pojedynczy podcast (serial) | **Audycja** | Show | kanał, kanał podcastu | W API i kodzie to „channel”; użytkownik widzi „audycję”. „Kanał powiadomień” (Androida) zostaje, to inne pojęcie. |
| Jedna część audycji | **Odcinek** | Episode | | |
| Podział odcinka na części | **Rozdział** | Chapter | | |
| Zapisane do słuchania bez sieci | **Pobrania** (czasownik: **pobierz**) | Downloads (verb: download) | ściągnij | „Offline” jest dopuszczalne jako nazwa trybu; w zdaniach „bez sieci” albo „bez internetu”. |
| Co zagra dalej | **Kolejka** | Queue | | „Kolejka odtwarzania” w pełnej nazwie. |
| Oznaczone jako ulubione | **Ulubione** (akcja: „Dodaj do ulubionych”) | Favorites | polubione | „Oznaczone gwiazdką” tylko wtedy, gdy opis dotyczy gwiazdki na serwerze (Subsonic). „Polubione ze Spotify” zostaje: tak nazywa się to w Spotify. |
| Słowa utworu | **Tekst utworu** | Lyrics | słowa piosenki | |
| Zapis mowy z podcastu | **Transkrypcja** | Transcript | | |
| Tekst pokazany w rytm odtwarzania | **Napisy** | Captions | | Tylko o widoku napisów (tryb Lite, odtwarzacz). |
| Zapamiętane słowa z trybu nauki | **Słówka** | Words | | Słownik użytkownika. |
| Cała muzyka na serwerze | **Biblioteka** | Library | kolekcja | |
| Ekran opcji | **Ustawienia** | Settings | preferencje | |
| Skrót do ekranu statystyk (Ekran główny) | **Statystyki** (pełna nazwa okna: „Statystyki dla nerdów”) | Statistics (window: Statistics for nerds) | | Kafelek jest krótki, żeby nie zawijał się do dwóch linii. |
| Zbiorcza playlista odkryć | **Wszystkie odkrycia** | All discoveries | | Napis na kafelku Ekranu głównego dla playlisty „Odkrywaj”; playlista z datą zostaje „Odkrywaj 16.12”. |
| Serwer muzyki | **Serwer** | Server | | |
| Działanie aplikacji, gdy nie jest na ekranie | **Praca w tle** | Background activity | działanie w tle | Dotyczy zatrzymywania aplikacji przez system (oszczędzanie baterii); nie mylić z „pobraniami w tle”. W podsumowaniu: „telefon zamknął Piterfy N razy” (nie „ubił”, nie „zabił”). |
| Zapis nieobsłużonych wyjątków aplikacji, tylko na telefonie | **Dziennik awarii** | Crash log | raport błędów, log błędów | Lokalny, nic nie jest wysyłane; „kopiuj” do schowka zamiast „udostępnij”. Nie mylić z „Pracą w tle” (zabicie procesu przez system). |

## Akcje i komunikaty

| Znaczenie | Polski | English | Nie używaj |
|---|---|---|---|
| Usunięcie rzeczy użytkownika | **Usuń** | Delete / Remove | skasuj |
| Wyczyszczenie pamięci podręcznej | **Wyczyść** | Clear | |
| Rezygnacja z okna | **Anuluj** | Cancel | |
| Odwrócenie właśnie wykonanej akcji | **Cofnij** | Undo | |
| Ponowienie nieudanej akcji | **Spróbuj ponownie** | Try again | ponów |
| Wznowienie odtwarzania | **Kontynuuj** (ekran), **Wznów** (przycisk) | Resume | |

## Komunikaty dla użytkownika (`PiterfyFeedback`)

Jedno miejsce pokazuje wszystkie krótkie komunikaty: `util/PiterfyFeedback.kt`. Toast jest zapasem tylko tam, gdzie nie ma okna aplikacji.

- **info**: coś się stało albo czegoś nie da się zrobić, bez winy użytkownika (2,5 s).
- **success**: akcja się udała (2,5 s, lekki impuls).
- **error**: akcja się nie udała (4,5 s, do pięciu linii, czytnik ekranu ogłasza od razu). Z `Throwable` pokazuje wyjaśnienie po ludzku
  z `PiterfyErrorExplainer`, z akcją „Spróbuj ponownie”, gdy ma sens.
- **undo**: po usunięciu albo wyczyszczeniu, z akcją „Cofnij”.

Zasady treści: zdanie zaczyna się wielką literą, bez wykrzykników; błąd mówi, co się stało i co zrobić dalej; liczby i nazwy w komunikatach
podawaj z zasobu z `%1$s`/`%1$d`, nie sklejaj tekstu w kodzie (tłumaczenie PL/EN).
