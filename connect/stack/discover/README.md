# piterfy-discover

Codziennie sam ściąga przez slskd nowe utwory podobne do tego, czego słuchasz, i uczy się z Twoich reakcji.

## Jak to działa

```
Navidrome + Last.fm ──► discover ──► slskd ──► incoming/ ──► beets ──► library/ ──► Navidrome
   (co słuchasz)      (co pobrać)   (Soulseek)            (tagi, ReplayGain)       (playlisty)
```

1. **Profil słuchania.** Odsłuchy z Navidrome z ostatnich 30 dni (świeższe ważą więcej), do tego scrobble z Last.fm
   ze wszystkich urządzeń, polubione utwory i odkrycia, które Ci się spodobały.
2. **Rekomendacje.** Z Last.fm (podobne utwory i wykonawcy), a bez klucza albo gdy Last.fm odrzuca klucz (HTTP 403) z Deezera (podobni wykonawcy); patrz „Last.fm odrzuca klucz”.
   Około 70% utworów pochodzi od nowych wykonawców, najwyżej 2 od jednego wykonawcy. Pomija to, co już masz,
   i wszystko, co kiedyś pobrał.
3. **Pobieranie.** Przez slskd wybiera najlepszy plik (FLAC albo MP3 od 220 kbps, bez wersji live i remiksów,
   z pasującą długością). Jeśli źródło zawiedzie, próbuje u innego użytkownika. Między wyszukiwaniami robi
   przerwy, bo za szybkie wyszukiwanie kończy się czasową blokadą na serwerze Soulseek.
4. **beets.** Przenosi pobrane pliki z `incoming/` do `library/`: poprawia tagi według MusicBrainz (także kilku
   wykonawców jako osobne wpisy), wyrównuje głośność (ReplayGain) i układa pliki w foldery `Wykonawca/Album/Tytuł`.
   Istniejącej biblioteki nie rusza.
5. **Playlisty.** Każdy dzień ma własną playlistę, np. „Odkrywaj 12.10” (znika po 7 dniach), a zbiorcza „Odkrywaj”
   trzyma ostatnie 60 utworów.
6. **Twoje reakcje.** Odkrycie z gwiazdką, oceną 4–5★ albo co najmniej 3 odsłuchami staje się punktem wyjścia
   do kolejnych rekomendacji, a jego wykonawca pojawia się częściej. Odkrycie z oceną 1★ od razu, a nieodsłuchane
   po 30 dniach trafia do `discover-trash/`; jego wykonawca pojawia się rzadziej. Z kosza pliki znikają po kolejnych 30 dniach.

   **Fałszywa jakość.** Beets analizuje widmo każdego pliku (`beets/spectrum.py`). Jeśli odkrycie okaże się
   FLAC-iem zrobionym z MP3 albo MP3 podbitym z niższego bitrate, a nie dałeś mu ★ ani oceny, to przy
   następnym przebiegu idzie do kosza. Discover od razu pobiera je ponownie od innej osoby z Soulseek,
   tym razem najchętniej jako MP3. Po 3 fałszywych kopiach jednego utworu przestaje go szukać.
7. **Maile** (przez to samo konto co `msmtp` na serwerze):
   - podsumowanie każdego przebiegu: co pobrał i dlaczego, co polubiłeś, co poszło do kosza, ile jest miejsca;
   - alarm, gdy slskd od 30 minut nie jest połączony z Soulseekiem (i drugi mail, gdy połączenie wróci);
   - alarm, gdy przebieg się nie udał;
   - ostrzeżenie, gdy na dysku zostaje mniej niż 20 GB (wtedy nic nie pobiera).
8. **Panel gustu** (`/gust/`, przycisk „Mój gust” w Navidrome) odświeża się co noc o północy (`taste.py`).
   Discover zapisuje liczniki odsłuchów z Navidrome; z różnic między kolejnymi nocami powstaje historia słuchania.
   Panel pokazuje:
   - rytm dni, wykonawców ze zdjęciami, utwory „na zapętleniu”;
   - mapę nastroju (cechy audio z eksportu Spotify), gatunki i dekady;
   - zegar słuchania (scrobble Last.fm);
   - skuteczność odkryć;
   - porównanie z polubionymi ze Spotify.

   Przez pierwszy tydzień okno 30 dni jest szacowane z daty ostatniego odsłuchu.
9. **Wygląd Piterfy (Navidrome).** Caddy dopisuje do strony Navidrome krótki skrypt, który ładuje
   `navidrome-ui/piterfy.js` (a ten `piterfy.css`) z wersją zmieniającą się co 10 minut. Cloudflare każe
   przeglądarce trzymać pliki .js i .css przez 4 godziny, więc bez tego poprawki docierałyby z opóźnieniem.
   Co dodaje:
   - wygląd Noir w stylu Spotify, nazwę i logo Piterfy zamiast Navidrome;
   - stronę startową `#/start`, od której aplikacja się otwiera:
     - powitanie i kafelki szybkiego dostępu;
     - „Odkryte dla Ciebie” (playlisty Odkrywaj) i „Świeże odkrycia”;
     - ostatnio słuchane, ulubieni wykonawcy z panelu gustu i baner „Mój gust”;
     - Twoje playlisty, najczęściej słuchane i nowe w bibliotece;
     - zielony przycisk na karcie otwiera album lub playlistę i od razu ją odtwarza;
   - logo i pozycję „Start” w panelu bocznym;
   - nagłówki albumów z rozmytą okładką w tle;
   - przycisk „Mój gust” (otwiera się w nowej karcie, muzyka gra dalej);
   - plakietkę rzeczywistej jakości na pasku odtwarzania, np. `FLAC 16/44,1`, `FLAC 24/96`, `MP3 320`:
     - zielona — prawdziwy plik bezstratny; szara — stratny;
     - pomarańczowa `≈ MP3 128` — fałszywa kopia (FLAC zrobiony z MP3 albo MP3 podbite z niższego bitrate);
     - żółta `≈ MP3 320?` / `≈ CD` — niepewne (może MP3 320, może mastering) albo „hi-res” zrobione z CD;
     - po najechaniu: poziom jak w Spotify (Bezstratna, Bardzo wysoka…), szczegóły pliku, wynik analizy
       widma i to, czy serwer transkoduje (wtedy plakietka pokazuje to, co faktycznie słyszysz);
   - zdjęcie profilowe: menu użytkownika (prawy górny róg) → „Dodaj/Zmień zdjęcie profilowe”. Przeglądarka
     przycina je do kwadratu 512 × 512, a zapisuje `profile_api.py` (mały serwer w kontenerze discover,
     Caddy kieruje do niego `/piterfy-api/`) w `discover/state/avatars/`.

   Działa na ciemnych motywach. Przy jasnym motywie wygląd sam się wyłącza, a zostają tylko przycisk i strona startowa.
   Aplikacje mobilne (API Subsonic) tego nie widzą.

10. **Podcasty.** Navidrome ich nie obsługuje, więc `podcasts.py` ściąga je jako zwykłe pliki audio:
    - Audycje wpisujesz w `discover/podcasts.txt` (`Nazwa | adres RSS`); zmiana działa po restarcie discover
      albo przy następnym sprawdzeniu (co 3 godziny).
    - Z każdej audycji trzyma 20 najnowszych odcinków i dociąga nowe. Odcinki lądują w `library/Podcasty/<audycja>/`,
      z tagami (audycja = album, gatunek „Podcast”, numer, data, opis) i okładką audycji (`cover.jpg`). W Piterfy
      i w aplikacji na Androida wyglądają jak album, a pobieranie offline działa tak jak dla muzyki.
    - Odsłuchany odcinek znika po 30 dniach od ostatniego odsłuchania (chyba że dasz mu gwiazdkę).
      Odcinka, którego nie odsłuchałeś, discover nie rusza. Usunięty odcinek nie wraca.
    - Podcasty nie liczą się do „Mojego gustu”, rekomendacji discover, analizy jakości ani inteligentnego odtwarzania.
    - Starsze odcinki na życzenie (najpierw podgląd, potem `--yes`):
      ```bash
      docker compose run --rm --no-deps piterfy-discover --podcast-fetch "Easy German" --year 2024
      docker compose run --rm --no-deps piterfy-discover --podcast-fetch "Raport" --match "Raport o książkach" --yes
      ```
      `--year RRRR` bierze odcinki z danego roku, `--match REGEX` pasujące tytuły (np. serię). Bez `--year` i `--match`
      weźmie całą audycję — podgląd pokaże, ile to odcinków i ile GB.
    - Sprawdzenie od ręki: `docker compose run --rm --no-deps piterfy-discover --podcasts`.
    - Domyślna lista zawiera audycje o Ameryce (NPR, The Daily, Americast, American History Tellers, Throughline,
      „Ameryka dla Zaawansowanych”, AmerykaPL i inne). `last=N` po adresie RSS ogranicza liczbę trzymanych odcinków;
      dzienne serwisy mają ich tylko kilka.
    - **Nauka gustu i nowe podcasty na próbę.** `podcast_taste.py` ocenia każdy kanał z tego, co robisz z odcinkami: odsłuch,
      gwiazdka i ocena 4–5 liczą się na plus, ocena 1★ na mocny minus, a odcinek nietknięty od dwóch tygodni na lekki minus
      (świeższe zdarzenia ważą więcej, półokres 30 dni; ocena od trzech rozstrzygniętych odcinków). Z kanałów, które lubisz,
      powstaje profil: języki, kategorie Apple i słowa z tytułów. Raz w tygodniu discover szuka w publicznym katalogu iTunes
      (tylko ogólne hasła, kraj i język, nic o Tobie), sprawdza RSS kandydatów (świeży odcinek ≤ 90 dni, ≥ 10 odcinków, język
      z Twojego gustu, bez „explicit”, jeśli takich nie słuchasz) i dopisuje najlepsze, po jednym z kategorii, **na próbę**
      (domyślnie 2 na przebieg, najwyżej 8 naraz) do `podcasts-auto.json`; `podcasts.txt` zostaje Twój i nigdy nie jest zmieniany.
      Kanał na próbie trzyma 3 najnowsze odcinki. Po 21 dniach: jeśli odsłuchałeś choć jeden, zostaje na stałe (8 odcinków);
      jeśli nie, znika razem z nieodsłuchanymi odcinkami i trafia do `podcasts-block.json`, więc nie wróci. Kanał, który
      mocno Ci nie podszedł (np. dwie oceny 1★), znika od razu. O nowym, zatrzymanym i usuniętym kanale dostajesz mail i wiadomość
      na Telegramie (`DISCOVER_PODCAST_DISCOVER_NOTIFY=0` wyłącza).
      ```bash
      docker compose run --rm --no-deps piterfy-discover --podcast-discover --dry-run   # co by wybrał i dlaczego
      docker compose run --rm --no-deps piterfy-discover --podcast-discover             # dobierz od razu
      docker compose run --rm --no-deps piterfy-discover --podcast-keep "Nazwa"          # zostaw kanał na stałe
      docker compose run --rm --no-deps piterfy-discover --podcast-block "Nazwa"         # usuń i nie wracaj
      ```
11. **Tematyczne miksy.** `mixes.py` układa z całej biblioteki playlisty „Happy Mix”, „Dark Mix”, „Electronic Mix”,
    „Bass Boost”, „Chill Mix”, „Workout Mix”, „Rock Mix” i „Hip-Hop Mix”:
    - Utwór wchodzi do miksu według gatunku (tagi w bibliotece, a gdy jest eksport Spotify, także jego gatunki) albo
      nastroju z eksportu (energia, walencja, tempo). Wykluczenia mają pierwszeństwo: w „Happy Mix” nie ma death metalu,
      a w „Dark Mix” wesołego popu. „Bass Boost” bierze też szybką elektronikę (tag BPM od 124).
    - Miks odświeża się co 24 godziny i od razu po pobraniu nowych utworów. Za każdym razem losuje od nowa z całej
      biblioteki, więc rośnie razem z nią (od 40 do 100 utworów, ok. piątej części puli). Ulubione (★, ocena 4–5,
      dużo odsłuchań) i świeże odkrycia wracają częściej, a utwory z poprzedniej wersji są karane, żeby playlista się obracała.
    - Najwyżej 3 utwory jednego wykonawcy. Pomija utwory ocenione na 1★, podcasty oraz krótsze niż minuta i dłuższe niż 12 minut.
    - Miks bez co najmniej 12 pasujących utworów nie powstaje. Playlista usunięta w Navidrome nie wraca, a cudza
      playlista o tej samej nazwie nie jest nadpisywana.
    - **Miksy kontekstowe** o stałych nazwach (aplikacje wyróżniają je wg pory dnia i po połączeniu z samochodem):
      „Poranek” (akustycznie i miękko), „Skupienie” (instrumentalnie, bez słów), „Wieczór” (ciepłe, wolniejsze) i „W drodze”
      (znane, żywe utwory do śpiewania, co najmniej 40, bez granych w ostatnich 3 dniach). Nie mają mowy (audiobooki,
      stand-up), „W drodze” omija też utwory oznaczone jako explicit, o ile biblioteka w ogóle ma takie oznaczenia, a „Poranek”,
      „Wieczór” i „W drodze” biorą tylko ulubione (★, ocena 4–5, ≥ 3 odsłuchy), gdy starcza ich na miks — inaczej całą pulę
      pasujących utworów. `DISCOVER_MIXES=all` obejmuje je razem z resztą.
    - Aplikacja pokazuje miksy w półce „Twoje miksy” na ekranie głównym (rozpoznaje je po początku komentarza „Piterfy Mix”).
    - Odświeżenie od ręki: `docker compose run --rm --no-deps piterfy-discover --mixes`.
12. **Listy przebojów.** `charts.py` układa „Top 100 Polska” z playlisty Deezera „Top Poland” (100 utworów, odświeżana codziennie,
    publiczne API bez klucza):
    - Playlista Navidrome może zawierać tylko utwory z biblioteki, więc zostają te z listy, które masz, **w kolejności listy**
      (komentarz: „w bibliotece X/100”). Utwory, których nie masz, są pomijane — nic się nie pobiera.
    - Dopasowanie: najpierw po ISRC (Deezer podaje go dla każdego utworu; zapamiętujemy go w `state.json`), potem po tytule
      i wykonawcy (bez „feat.”, „radio edit”, „remastered”; „Slowed”, „Remix” i inne wersje nie podszywają się pod oryginał;
      długość może się różnić o 12 s). Jeden utwór trafia do listy raz.
    - **Cel: `DISCOVER_CHART_TARGET` (100) utworów z listy w bibliotece.** Gdy z pierwszej setki jest ich mniej, lista sięga głębiej:
      do top 200, 300, 500 i 1000 (dalsze miejsca z Last.fm `geo.getTopTracks` dla Polski — wymaga `LASTFM_API_KEY`), aż będzie cel;
      playlista nazywa się wtedy „Top 200 Polska” itd. (nazwa zmienia się sama). Z włączonym dociąganiem, dopóki w bibliotece
      jest mniej niż cel, serwer dociąga do `DISCOVER_CHART_FILL_CATCHUP` (20) utworów na odświeżenie z całej listy, nie tylko z czołówki.
    - Lista odświeża się co 12 godzin i zaraz po pobraniu nowych utworów. Poniżej 3 pasujących utworów playlista nie
      powstaje, usunięta ręcznie nie wraca, a cudza playlista o tej samej nazwie nie jest nadpisywana.
    - Aplikacja i strona pokazują listy w półce „Listy przebojów” (rozpoznają je po początku komentarza „Piterfy Chart”).
    - **Dociąganie brakujących** (domyślnie wyłączone: `DISCOVER_CHART_FILL=1`): z `DISCOVER_CHART_FILL_TOP` (30) pierwszych
      miejsc listy brakujące utwory są szukane w Soulseek tym samym mechanizmem co odkrycia (te same reguły formatu, bitrate,
      kontroli fałszywej jakości, wolnego miejsca i listy zablokowanych wykonawców), najwyżej `DISCOVER_CHART_FILL_PER_RUN` (5)
      na jedno odświeżenie i najwyżej 2 od jednego wykonawcy. Po pobraniu lista powstaje od nowa z nowymi utworami. Pobrane
      utwory nie trafiają do playlisty „Odkrywaj”; jeśli ich nie odsłuchasz, po `DISCOVER_CLEANUP_DAYS` dniach idą do kosza jak
      inne odkrycia (ocena 1★ wyrzuca od razu, ★ zostawia). Pobieranie komercyjnej muzyki z Soulseek bywa nielegalne zależnie
      od kraju — włączasz to świadomie.
    - Podgląd bez zmian: `docker compose run --rm --no-deps piterfy-discover --charts --dry-run` pokazuje, ile utworów jest
      w bibliotece i co by się dociągnęło.

13. **Miksy według pochodzenia i dekady.** Do miksów z gatunków (punkt 11) dochodzą „French Music”, „Latin Music”, „Polska Muzyka”,
    „Polski Rap”, „German Music”, „Asia Pop”, „Brazil Music”, „Phonk Mix” oraz „Lata 80.”, „Lata 90.” i „Lata 2000.”:
    - Gatunki w tagach niewiele mówią o kraju wykonawcy, więc `origins.py` liczy pochodzenie z trzech słabych sygnałów — tagów
      wykonawcy z Last.fm (`artist.getTopTags`: „french”, „polish”, „latin”…, pamiętane w `state.json`, po `DISCOVER_ARTIST_TAG_BATCH`
      (400) wykonawców na odświeżenie, odświeżane co `DISCOVER_ARTIST_TAG_DAYS` (120) dni), języka z tagów plików (MusicBrainz
      `language`) i kraju z kodu ISRC — a utwór wchodzi do miksu od dwóch punktów (sam ISRC nie wystarcza). „Polski Rap” wymaga
      dodatkowo gatunku rap/hip-hop. Miks bez 12 pasujących utworów nie powstaje, jak inne miksy.
    - Dekady biorą rok wydania, bez względu na gatunek. Miksy mają te same zasady odświeżania i okładki co pozostałe.
14. **Soundtracki z gier.** `games.py` układa playlisty „Soundtrack: Minecraft”, „Soundtrack: The Witcher 3”, „Soundtrack: Elden Ring”
    i inne (18 najpopularniejszych gier, lista w `games.py`):
    - Utwór należy do gry, gdy album w bibliotece ma w tytule nazwę gry i słowo typu „soundtrack”/„score”, albo gdy tytuł i
      wykonawca zgadzają się z albumem soundtracku z Deezera (znajdowanym po nazwie gry; sequele, wersje „lofi”, „piano”, „remix”
      są pomijane). Playlista powstaje od `DISCOVER_GAME_MIN` (5) utworów w bibliotece.
    - Z `DISCOVER_CHART_FILL=1` serwer dociąga brakujące utwory najpopularniejszej gry, której w bibliotece jest mniej niż
      `DISCOVER_GAME_TARGET` (15): najwyżej `DISCOVER_GAME_FILL_PER_RUN` (10) na odświeżenie (co `DISCOVER_GAME_EVERY_HOURS`, 6),
      po jednej grze naraz, w kolejności popularności. Pliki szukane są po nazwie gry w ścieżce (np. „Witcher 3”), te same reguły
      jakości, formatu i miejsca co przy odkryciach; nie trafiają do „Odkrywaj”, a nieodsłuchane znikają po `DISCOVER_CLEANUP_DAYS` dniach.
    - Aplikacja i strona pokazują je w półce „Soundtracki z gier” (komentarz zaczyna się od „Piterfy Game”).
    - Podgląd: `docker compose run --rm --no-deps piterfy-discover --games --dry-run`; od ręki: `--games`.

- **Statystyki dla nerdów** (`stats.py`): co `DISCOVER_STATS_EVERY_HOURS` (domyślnie 6) godzin discover liczy trzy zestawienia
  i zapisuje je w `discover/state/stats.json`; aplikacja i strona WWW pobierają plik z `GET /piterfy-api/stats`
  (wymaga zalogowania do Navidrome, jak zdjęcia profilowe).
    - **Biblioteka**: liczby utworów, albumów i wykonawców, czas i rozmiar, formaty, bitrate plików stratnych, próbkowanie
      i głębia bitowa, hi-res, dekady, gatunki, rekordy oraz **rachunek jakości** z analizy widma (ile plików jest naprawdę
      bezstratnych, ile „udawanych”, lista do wymiany od najczęściej słuchanych).
    - **Serwer**: przyrost biblioteki tydzień po tygodniu (z daty dodania w Navidrome), miejsce na dysku (wolne
      jest odświeżane przy każdym pytaniu), kosz, czas ostatniego skanu i odkrywania, skuteczność Soulseek, trafność odkryć
      (polubione z ocenionych) oraz skuteczność według silnika rekomendacji (Last.fm albo Deezer) i puli (nowi albo
      znani wykonawcy). Podział na silnik i pulę liczy się dopiero od wersji z statystykami: `remember()` zapisuje te pola
      w historii od teraz, starsze wpisy ich nie mają.
    - **Wrapped**: podsumowanie każdego z ostatnich 13 miesięcy i dwóch lat z dziennej historii odsłuchów panelu gustu (także jako „story”: przesuwane slajdy z okładkami i 25-sekundowym fragmentem najczęściej słuchanego utworu)
      (czas słuchania, odsłuchy, top wykonawcy i utwory, nowi wykonawcy, seria dni, rekordowy dzień) wraz z porównaniem do
      poprzedniego miesiąca albo roku (przy trwającym okresie: do tej samej liczby dni) i **typem słuchacza**
      (Eksplorator, Wierny fan, Nocny marek, Maratończyk, Powtarzacz, Podróżnik w czasie, Na fali albo Równy rytm).
      „Nocny marek” wymaga scrobbli Last.fm (co najmniej 40 w okresie), bo Navidrome nie zna godzin słuchania.
      Wymaga co najmniej 15 odsłuchów, a porównanie pojawia się, gdy historia obejmuje poprzedni okres.
    - Odsłuchy są liczone dla konta, którego discover używa do Navidrome (tak samo jak panel gustu).
    - Odświeżenie od ręki: `docker compose run --rm --no-deps piterfy-discover --stats`.

## Pliki

| Na serwerze | Co to jest |
|---|---|
| `discover/discover.py` | skrypt; kontener czyta go wprost z folderu, więc po podmianie pliku wystarczy restart |
| `discover/state/state.json` | historia pobranych utworów, Twoje reakcje, playlisty dnia, stan alarmów |
| `discover/services_status.py`, `services_probe.py`, `services_api.py`, `state/services-status.json` | rejestr stanu usług zewnętrznych, ich lekki test kondycji i trasa `GET /piterfy-api/services`; plik z licznikami zapisuje discover (atomowo) |
| `discover/beets/` | obraz beets (`Dockerfile`), `config.yaml`, pętla importu, baza beets, `import.log`, `failed/` |
| `incoming/` | tu slskd zapisuje pobrania; beets co minutę przenosi je do `library/` |
| `discover-trash/` | kosz: odrzucone odkrycia; po `DISCOVER_TRASH_DAYS` dniach są kasowane |
| `reports/discover-*.md` | raport z każdego przebiegu (ta sama treść co w mailu) |
| `discover/taste.py` | generator panelu gustu (uruchamia go discover co noc) |
| `discover/mixes.py` | tematyczne miksy (Happy Mix, Dark Mix, Electronic Mix, Bass Boost...): reguły gatunków i nastroju oraz dobór utworów |
| `discover/charts.py` | listy przebojów (Top 100 Polska): dopasowanie wpisów z Deezera do biblioteki (ISRC, tytuł i wykonawca) |
| `discover/origins.py` | miksy według pochodzenia (French Music, Latin Music, Polski Rap…): sygnały z tagów Last.fm, języka i ISRC |
| `discover/games.py` | soundtracki z gier jako playlisty: lista gier, wybór albumu w Deezerze i dopasowanie do biblioteki |
| `discover/podcasts.py`, `discover/podcasts.txt` | podcasty: moduł (RSS → pliki audio z tagami) i lista audycji |
| `library/Podcasty/` | odcinki podcastów, po jednym folderze na audycję |
| `discover/stats.py`, `discover/state/stats.json` | statystyki dla nerdów: liczy je discover co kilka godzin, oddaje `/piterfy-api/stats` |
| `discover/profile_api.py` | serwer zdjęć profilowych i jakości utworów (port 8090 w sieci Dockera; uruchamia go discover) |
| `discover/beets/spectrum.py` | analiza widma: wykrywa FLAC-i zrobione z MP3 i podbite MP3; liczy ją pętla importu beets |
| `discover/beets/spectrum.json` | wyniki analizy widma dla każdego pliku biblioteki |
| `discover/state/avatars/` | zapisane zdjęcia profilowe |
| `gust/index.html`, `gust/data/taste.json` | panel gustu; `data/spotify-baseline.json` to dawny panel ze Spotify, do porównań |
| `discover/caddy/` | obraz Caddy z dodatkiem `replace-response`; `Caddyfile` jest w `~/piterfy-stack/Caddyfile` |
| `discover/navidrome-ui/` | wygląd Navidrome i przycisk „Mój gust”; zmiany widać od razu po odświeżeniu strony |

## Ustawienia (`.env`)

Po zmianie uruchom `docker compose up -d piterfy-discover`.

| Zmienna | Domyślnie | Co robi |
|---|---|---|
| `DISCOVER_EVERY_DAYS` | `3` | co ile dni (`1` = codziennie) |
| `DISCOVER_HOUR` | `4` | od której godziny może ruszyć |
| `DISCOVER_TRACKS` | `20` | ile utworów na przebieg |
| `DISCOVER_FAMILIAR` | `0.3` | bazowa część od wykonawców, których już masz (0 = same nowe); przy `DISCOVER_FAMILIAR_ADAPT=1` korygowana skutecznością odkryć |
| `DISCOVER_FAMILIAR_ADAPT` | `1` | `1` = udział znanych wykonawców wynika z tego, które odkrycia (od znanych czy nowych wykonawców) Ci się podobały: baza × √(skuteczność znanych ÷ nowych), w granicach 15–60 %, gdy każda pula ma ≥ 40 rozstrzygniętych odkryć; `0` = stały `DISCOVER_FAMILIAR` |
| `DISCOVER_LEARN` | `1` | `1` = wyniki wcześniejszych odkryć ważą wzory (utwór lub wykonawca, z którego wyprowadzono rekomendację) i tagi Last.fm wykonawców przy doborze, a losowość spada z ±25 % do ±10 %; `0` = jak dawniej |
| `DISCOVER_TAG_LOOKUPS` | `80` | ile wykonawców na przebieg dopytać w Last.fm o tagi (do nauki i doboru; wyniki trafiają do tej samej pamięci co miksy wg pochodzenia); `0` = tylko tagi z pamięci |
| `DISCOVER_MAX_PER_ARTIST` | `2` | maks. utworów od jednego wykonawcy na przebieg |
| `DISCOVER_LOOKBACK_DAYS` | `30` | z ilu dni brać historię słuchania |
| `DISCOVER_FORMATS` | `flac,mp3` | dozwolone formaty w kolejności preferencji (`mp3,flac` zajmuje 3–4× mniej miejsca) |
| `DISCOVER_MIN_BITRATE` | `220` | minimalny bitrate dla mp3 itp. |
| `DISCOVER_CLEANUP_DAYS` | `30` | po ilu dniach nieodsłuchane odkrycie idzie do kosza (`0` = nigdy) |
| `DISCOVER_TRASH_DAYS` | `30` | po ilu dniach kosz kasuje pliki (`0` = nigdy) |
| `DISCOVER_MIN_FREE_GB` | `20` | poniżej tylu GB wolnego miejsca nic nie pobiera |
| `DISCOVER_MAIL_TO` | | adres na podsumowania i alarmy (pusty = bez maili) |
| `TELEGRAM_BOT_TOKEN` / `TELEGRAM_CHAT_ID` | | Telegram: razem z mailem dostają alarmy o awarii serwera (patrz „Powiadomienia o awarii”) |
| `HEALTH_NOTIFY` | `crit` | od jakiego poziomu stanu serwera wysyłać alarm: `crit` (tylko czerwony), `warn` (też ostrzeżenia, np. brak kopii zapasowych) albo `off` |
| `HEALTH_NOTIFY_REPEAT_H` / `HEALTH_NOTIFY_CONFIRM` | `6` / `2` | co ile godzin przypominać o trwającej awarii (`0` = bez przypomnień) i ile kolejnych kontroli (co ~10 min) musi potwierdzić zmianę stanu |
| `SERVICES_PROBE` | `1` | `0` = bez lekkiego testu kondycji usług zewnętrznych raz na ok. 30 min (Telegram `getMe`, LibreTranslate, Ollama, Last.fm i Deezer, gdy nikt ich nie pytał); same zapisy użycia i karta „Usługi zewnętrzne” działają dalej (patrz „Stan usług zewnętrznych”) |
| `DISCOVER_DISK_AUTOCLEAN` | `1` | `0` = bez automatycznego sprzątania miejsca (prognoza „pełny za ~N dni” na karcie stanu działa zawsze) |
| `DISCOVER_DISK_SOFT_PCT` / `DISCOVER_DISK_SOFT_GB` | `12` / `40` | sprzątanie rusza, gdy wolne miejsce na dysku muzyki spadnie poniżej tylu procent dysku albo tylu GB (liczy się większy próg) |
| `DISCOVER_DISK_TARGET_PCT` | `5` | tyle punktów procentowych ponad próg ma zostać wolne po sprzątaniu (przy 477 GB: cel ok. 81 GB) |
| `DISCOVER_DISK_UNPLAYED_DAYS` | `14` | nieodsłuchane odkrycia, odcinki list przebojów i soundtracki gier kwalifikują się do sprzątania po tylu dniach (krócej niż `DISCOVER_CLEANUP_DAYS`) |
| `DISCOVER_DISK_NOTIFY` | `1` | `1` = mail i Telegram, gdy sprzątanie coś przeniosło do kosza albo nie ma już czego bezpiecznie usunąć |
| `DISCOVER_UPGRADE` | `0` | `1` = raz na dobę w nocy discover szuka lepszej wersji ulubionych utworów o słabej jakości i podmienia pliki (patrz „Upgrade jakości”); **domyślnie wyłączone**, bo pobiera i podmienia pliki w bibliotece |
| `DISCOVER_UPGRADE_PER_RUN` | `3` | ile utworów na dobę (najcenniejsze pierwsze) |
| `DISCOVER_UPGRADE_MIN_PLAYS` | `3` | od ilu odsłuchań utwór liczy się jako lubiany (poza ★ i oceną ≥ 4) |
| `DISCOVER_UPGRADE_HOUR` | `2` | od której godziny zaczyna się nocne okno (trwa 6 godzin; jedna partia na dobę) |
| `DISCOVER_UPGRADE_LOSSLESS` | `0` | `1` = także zamień dobre MP3/M4A/OGG na bezstratne, gdy pierwszy w `DISCOVER_FORMATS` jest FLAC (zajmuje ok. 3× więcej miejsca) |
| `DISCOVER_UPGRADE_NOTIFY` | `1` | `1` = mail i Telegram, gdy coś podmieniono |
| `DISCOVER_UPGRADE_TIMEOUT_MIN` | `30` | ile minut czekać na pobrania jednej partii |
| `DISCOVER_AUDIT` | `1` | `1` = raz na dobę skan biblioteki (duplikaty, albumy bez okładki, błędne tagi) do `audit.json`; `0` = bez automatycznego skanu |
| `DISCOVER_AUDIT_EVERY_HOURS` | `24` | co ile godzin odświeżać skan audytu (`0` = tylko ręcznie przez `--audit`) |
| `DISCOVER_PLAYLIST` | `Odkrywaj` | nazwa zbiorczej playlisty (pusta = bez niej) |
| `DISCOVER_PLAYLIST_SIZE` | `60` | ile ostatnich odkryć trzymać w zbiorczej playliście |
| `DISCOVER_DAILY_PLAYLIST` | `Odkrywaj` | początek nazwy playlisty dnia, dalej jest data (pusta = bez playlist dnia) |
| `DISCOVER_DAILY_KEEP_DAYS` | `7` | po ilu dniach playlista dnia znika (`0` = nigdy) |
| `DISCOVER_PODCAST_EVERY_HOURS` | `3` | co ile godzin sprawdza kanały podcastów |
| `DISCOVER_PODCAST_LATEST` | `20` | ile najnowszych odcinków audycji trzyma |
| `DISCOVER_PODCAST_KEEP_DAYS` | `30` | po ilu dniach od odsłuchania odcinek znika |
| `DISCOVER_PODCAST_DISCOVER_EVERY_DAYS` | `7` | co ile dni discover szuka nowych podcastów wg Twojego gustu (`0` = wyłączone) |
| `DISCOVER_PODCAST_DISCOVER_PER_RUN` / `_MAX` | `2` / `8` | ile nowych kanałów na próbę na jeden przebieg i ile kanałów dobranych automatycznie naraz |
| `DISCOVER_PODCAST_DISCOVER_TRIAL_DAYS` | `21` | po ilu dniach próby kanał zostaje (był odsłuch) albo odpada (nie było) |
| `DISCOVER_PODCAST_DISCOVER_QUERIES` | `10` | ile zapytań do iTunes na przebieg |
| `DISCOVER_PODCAST_DISCOVER_NOTIFY` | `1` | `1` = mail i Telegram o nowym, zatrzymanym i usuniętym kanale |
| `DISCOVER_PODCAST_DISCOVER_LANGS` | | dodatkowe języki, które dobór nowych podcastów przyjmuje nawet bez Twoich kanałów w tym języku, np. `zh` albo `zh,ja` |
| `DISCOVER_TRANSCRIPTS` | `1` | `0` wyłącza pobieranie transkrypcji podcastów (patrz „Transkrypcje podcastów”) |
| `DISCOVER_TRANSCRIPT_BACKFILL` | `20` | ile już pobranych odcinków na jeden przebieg podcastów dostaje transkrypcję wstecznie (bez ponownego pobierania dźwięku) |
| `DISCOVER_TRANSCRIPT_RETRY_DAYS` | `14` | po ilu dniach ponawiamy odcinek, którego transkrypcji nie dało się pobrać |
| `DISCOVER_MIXES` | `all` | które miksy tworzyć: `all`, lista nazw po `;` (np. `Happy Mix;Bass Boost`) albo pusta = bez miksów |
| `DJ_FEATURES` | `1` | `0` wyłącza liczenie cech audio (tempo, tonacja, energia) w kontenerze beets — ustawienie kontenera `piterfy-beets`, nie discovera |
| `FEATURES_DIR` | `<katalog spectrum.json>/features` | gdzie leżą wyniki analizy audio (ten sam folder widzą oba kontenery; zwykle bez zmian) |
| `DISCOVER_MIX_EVERY_HOURS` | `24` | co ile godzin miksy dobierają utwory od nowa |
| `DISCOVER_WEEKLY_MAIL` | `1` | `1` = raz w tygodniu mail (HTML) i Telegram z podsumowaniem; `0` = bez wysyłki (karta „Tydzień” w statystykach zostaje) |
| `DISCOVER_WEEKLY_DAY` / `DISCOVER_WEEKLY_HOUR` | `1` / `8` | dzień (1 = poniedziałek … 7 = niedziela) i godzina (czas serwera), od których wysyła się podsumowanie; gdy serwer spał, dochodzi w kolejnych dniach tygodnia |
| `DISCOVER_HEARTBEAT_URL` | | adres zewnętrznego „pulsu”: co kilka minut discover pinguje usługę poza serwerem (własny Worker Cloudflare z `heartbeat/worker` albo Healthchecks.io), która alarmuje, gdy pingi znikną; pusty = wyłączone (patrz „Puls zewnętrzny”) |
| `DISCOVER_HEARTBEAT_EVERY_MIN` / `DISCOVER_HEARTBEAT_STALL_H` | `5` / `6` | co ile minut ping i po ilu godzinach bez obiegu głównej pętli zgłosić awarię |
| `DISCOVER_HEARTBEAT_STYLE` / `DISCOVER_HEARTBEAT_TOKEN` | `auto` / | styl adresu (`worker`, `healthchecks`, `kuma`; `auto` rozpoznaje po adresie) i opcjonalny token wysyłany nagłówkiem `X-Heartbeat-Token` |
| `DISCOVER_CONTAINERS_CHECK_DAYS` | `7` | co ile dni porównywać obrazy kontenerów z rejestrami (tylko informacja w karcie stanu i podsumowaniu tygodnia; `0` = wyłączone). Raport z serwera robi `ops/containers-report.sh` (patrz `ops/UPDATES.md`) |
| `DISCOVER_CONTAINERS_REPORT` | `DATA_DIR/containers.json` | plik z raportem o kontenerach |
| `DISCOVER_MIX_SIZE` / `DISCOVER_MIX_SIZE_MAX` | `40` / `100` | najmniejsza i największa liczba utworów w miksie |
| `DISCOVER_MIX_MAX_PER_ARTIST` | `3` | najwyżej tylu utworów jednego wykonawcy w miksie |
| `DISCOVER_CHARTS` | `all` | które listy przebojów tworzyć: `all`, lista nazw po `;` (np. `Top 100 Polska`) albo pusta = bez list |
| `DISCOVER_CHART_EVERY_HOURS` | `12` | co ile godzin listy przebojów odświeżają się |
| `DISCOVER_CHART_MIN` | `3` | ile utworów z listy musi być w bibliotece, żeby powstała playlista |
| `DISCOVER_CHART_TARGET` | `100` | ile utworów z listy przebojów chcemy mieć w bibliotece (poniżej lista sięga głębiej: 200–1000) |
| `DISCOVER_CHART_FILL_CATCHUP` | `20` | ile utworów na odświeżenie dociągać, gdy w bibliotece jest mniej niż cel |
| `DISCOVER_CHART_FILL` | `0` | `1` = dociągaj przez slskd brakujące utwory z czołówki list przebojów (patrz wyżej) |
| `DISCOVER_CHART_FILL_TOP` / `DISCOVER_CHART_FILL_PER_RUN` | `30` / `5` | z ilu pierwszych miejsc listy i ile utworów na jedno odświeżenie |
| `DISCOVER_CHART_FILL_TIMEOUT_MIN` | `20` | ile minut czekać na pobrania przy odświeżeniu listy (reszta dociągnie się później) |
| `DISCOVER_ARTIST_TAG_BATCH` / `DISCOVER_ARTIST_TAG_DAYS` | `400` / `120` | ilu wykonawców na odświeżenie pytać Last.fm o tagi (miksy wg pochodzenia) i po ilu dniach je odświeżać |
| `DISCOVER_GAMES` | `all` | które soundtracki gier tworzyć: `all`, lista nazw po `;` albo pusta = bez soundtracków |
| `DISCOVER_GAME_EVERY_HOURS` | `6` | co ile godzin soundtracki odświeżają się (i dociąga się kolejna porcja) |
| `DISCOVER_GAME_TARGET` / `DISCOVER_GAME_MIN` / `DISCOVER_GAME_FILL_PER_RUN` | `15` / `5` / `10` | ile utworów soundtracku gry chcemy mieć, od ilu powstaje playlista i ile dociągać na odświeżenie (dociąganie wymaga `DISCOVER_CHART_FILL=1`) |
| `DISCOVER_STATS_EVERY_HOURS` | `6` | co ile godzin liczą się statystyki dla nerdów (`0` = wyłączone) |
| `DISCOVER_BLOCK` | | wykonawcy do pomijania, rozdzieleni `;` |
| `DISCOVER_DOWNLOAD_TIMEOUT_MIN` | `90` | ile minut czekać na pobrania (reszta dociągnie się później) |
| `LASTFM_API_KEY` / `LASTFM_SECRET` | | klucz API Last.fm: rekomendacje w discover i scrobblowanie w Navidrome |
| `LASTFM_USER` | | Twój login Last.fm; jego scrobble wchodzą do historii słuchania |

Jak oceniać w Navidrome:
- ★ (polub) albo ocena 4–5 oznacza „więcej takich”;
- ocena 1 oznacza „wyrzuć i rzadziej tego wykonawcę”;
- ocena 2 oznacza „rzadziej tego wykonawcę”, ale plik zostaje.

## Last.fm odrzuca klucz: Deezer jako źródło zastępcze

Gdy Last.fm odpowiada HTTP 401/403 (klucz zablokowany albo błędny), po trzech odmowach z rzędu serwer wstrzymuje zapytania na 6 godzin
(wyłącznik w `LastFm`, stan w `lastfm-status.json`). Rekomendacje nie milkną: `lastfm_fallback.Recommender` przełącza się na **Deezera**
przy każdym wywołaniu, więc przebieg odkrywania, który trafi w pauzę (albo w której pauza zacznie się w trakcie), kończy się z wynikami
z Deezera. Po pauzie idzie **jedno** zapytanie testowe: gdy Last.fm znów odmawia, pauza zaczyna się od razu od nowa (bez serii trzech
prób co 6 godzin), a gdy odpowie poprawnie, wszystko wraca do Last.fm samo. Ta sama logika działa w kontenerze DJ (ten sam `discover.py`).

Co się traci na Deezerze (Deezer nie ma tych funkcji i zwraca pustkę, nie błąd): podobne utwory do konkretnego utworu (zostają podobni
wykonawcy i ich najpopularniejsze utwory), tagi i gatunki wykonawców (miksy wg pochodzenia opierają się wtedy na języku, ISRC i tagach
plików), scrobble (uczenie się ze słuchania na wszystkich urządzeniach, „Nocny marek”, „Rok temu o tej porze”), dalsze miejsca list
przebojów (`geo.getTopTracks`) i eksploracja tagów w trybie DJ. W pauzie te funkcje pomijają przebieg po cichu i **niczego nie zapisują**
(puste odpowiedzi nie trafiają do pamięci tagów), więc po powrocie Last.fm uczą się dalej od tego samego miejsca.

Alarm na karcie „Stan serwera”: gdy Last.fm odrzuca klucz, a Deezer działa, poziom to **ostrzeżenie** „Last.fm odrzuca klucz (403), używam
Deezera” z podpowiedzią, by poprawić `LASTFM_API_KEY` w `.env`, a nie alarm krytyczny. Ostrzeżenie idzie na Telegram i mail tylko wtedy,
gdy `HEALTH_NOTIFY=warn`, a nawet wtedy **raz**, bez przypomnień co `HEALTH_NOTIFY_REPEAT_H` godzin (alarmy oznaczone `quiet`). Krytyczny
zostaje, gdy zawodzą **oba** źródła albo Last.fm pada z innego powodu niż odmowa klucza (np. brak odpowiedzi). Alarm znika sam, gdy
Last.fm znów odpowie poprawnie.

## Martwe kanały RSS i skanowanie biblioteki (mniej szumu w logach)

- **Martwy kanał podcastu** (np. 404 po zmianie adresu) nie jest już odpytywany przy każdym przebiegu. `feed_backoff.py` odkłada kolejną próbę:
  3 h, 6 h, 12 h, 24 h (404 i 410 od razu na dobę), a ten sam błąd trafia do logu najwyżej raz na dobę, z dopiskiem „N. porażka z rzędu, kolejna
  próba za ok. X h”. Gdy kanał wróci, licznik się zeruje. Stan trzyma `state["podcast_feed_errors"]`; ręczne odświeżenie (`force`) pyta zawsze.
- **Skanowanie Navidrome** (`Navidrome.rescan`): gdy skan już trwa (własny harmonogram Navidrome `ND_SCANSCHEDULE` albo inny nasz przebieg),
  discover czeka, aż się skończy, i dopiero wtedy startuje własny. Wcześniej kończyło się to błędem „already scanning” w logu.
- **Głos DJ**: proces syntezy ponawia edge-tts jeden raz po 1,5 s (usługa Microsoftu zawodziła w ok. co czwartej próbie), a przy porażce
  w stanie DJ (`voice.last_error`) jest teraz nazwa wyjątku, a nie sam „returned non-zero exit status”.

## Stan usług zewnętrznych

Dotąd zablokowany klucz (np. Last.fm odpowiadający 403) było widać dopiero na karcie „Stan serwera”. Teraz karta ma sekcję **Usługi
zewnętrzne** (aplikacja i strona, Statystyki → Serwer), a ta sama lista jest pod `GET /piterfy-api/services` (token Navidrome):

```json
{"services":[{"id":"lastfm","name":"Last.fm","role":"rekomendacje, tagi i scrobble","state":"warn","last_ok":1796394800,
  "last_error":"artist.getSimilar: HTTP Error 403: Forbidden","error_code":403,"streak":3,"fallback":"Deezer","using_fallback":true,
  "hint":"Popraw LASTFM_API_KEY w .env, potem docker compose up -d --no-deps piterfy-discover."}],"at":1796394900}
```

`state`: `ok` | `warn` | `crit` | `unknown` (skonfigurowana, ale jeszcze bez wywołań); `last_ok`: epoka sekund albo `null`; `streak`: błędy z rzędu;
`fallback` / `using_fallback`: źródło zastępcze i czy właśnie z niego korzystamy. Usługi niewłączone w `.env` (np. Ollama bez `OLLAMA_URL`) nie
są wymieniane. Obejmuje: Navidrome (niezbędna: bez niej alarm krytyczny), Soulseek (slskd), Last.fm (zamiennik: Deezer), Deezer, trzy silniki
tłumaczenia osobno (LibreTranslate, MyMemory, Ollama; zamiennik: kolejny silnik), Telegram (zamiennik: poczta), pocztę SMTP (zamiennik:
Telegram), głos DJ (edge-tts; zamiennik: muzyka bez zapowiedzi) i kanały RSS podcastów.

**Skąd dane.** Z zapisów użycia: miejsca, które i tak rozmawiają z usługą (klient Navidrome, `check_slskd`, wysyłka na Telegram i mail,
backendy tłumaczeń), wołają `services_status.record(id, ok, błąd)`; Last.fm i Deezer liczą się z `health.api_record`, a głos DJ liczy kontener DJ
(`status.json`, sekcja `voice`). Nic nie odpytuje usług w pętli: raz na ok. **30 minut** `services_probe.py` robi tani test tego, co nie ma
ruchu (Telegram `getMe` (bez wysyłania wiadomości), LibreTranslate `/languages`, Ollama `/api/tags`, Last.fm jednym zapytaniem, jeśli nie ma
pauzy po odmowie klucza, Deezer); `SERVICES_PROBE=0` go wyłącza. Liczniki zapisuje `state/services-status.json`, więc restart nie zaczyna od zera.

**Alarmy** (przez istniejący mechanizm alarmów; `HEALTH_NOTIFY=warn` dorzuca ostrzeżenia, a alarmy `quiet` idą **raz**, bez przypomnień co 6 godzin):

- usługa odrzuca klucz lub hasło (HTTP 401/403, SMTP 535, Subsonic 40): „*Telegram (bot) odrzuca klucz (HTTP 401)*” z instrukcją
  „*Popraw TELEGRAM_BOT_TOKEN w .env, potem docker compose up -d --no-deps piterfy-discover.*”; to samo dla poczty (`SMTP_PASSWORD`),
  Navidrome (`NAVIDROME_PASSWORD`) i LibreTranslate (`LIBRETRANSLATE_KEY`); Last.fm ma własny alarm z tą samą instrukcją (patrz wyżej);
- seria błędów: **krytyczny** tylko dla usługi niezbędnej bez zamiennika (Navidrome), reszta to ostrzeżenie;
- żaden silnik tłumaczenia nie odpowiada: ostrzeżenie; Telegram i poczta zawodzą naraz: krytyczny (awarie serwera do Ciebie nie dotrą).

Last.fm, Deezer i slskd mają własne alarmy w karcie, więc ten moduł ich nie dubluje (są tylko na liście usług). Moduły `services_status.py` i
`services_probe.py` są w większości czyste i mają testy.

## Powiadomienia o awarii

Karta „Stan serwera” (Statystyki → Serwer) ma też wersję bez patrzenia na ekran: co ~10 minut pętla discovera ocenia ten sam stan (`health.report`) i gdy robi się **czerwony** (np. odmontowany dysk USB, zapełniona biblioteka, Last.fm lub Deezer nie odpowiada od wielu prób), wysyła wiadomość na mail (`DISCOVER_MAIL_TO`) i na Telegram (`TELEGRAM_BOT_TOKEN` + `TELEGRAM_CHAT_ID`) — każdy kanał działa, gdy jest skonfigurowany. Awaria musi utrzymać się przez dwie kolejne kontrole, żeby chwilowa czkawka nie budziła telefonu. Potem dostajesz jedną wiadomość o awarii, kolejną przy każdym nowym krytycznym alarmie, przypomnienie co 6 godzin, dopóki trwa, i „✅ znów w normie”, gdy się skończy. Gdy żaden kanał nie dotrze (np. chwilowy brak sieci), wiadomość jest ponawiana przy następnej kontroli. Stan zapamiętuje `state.json` (`health_alerts`), więc restart nie powtarza alarmu. `HEALTH_NOTIFY=warn` dorzuca ostrzeżenia (np. brak kopii zapasowych), `HEALTH_NOTIFY=off` wyłącza powiadomienia. Logika (`health_alerts.py`) jest czysta i ma testy.

## Puls zewnętrzny (alarm, gdy cały serwer zniknie)

Maile i Telegram o awarii wysyła sam serwer, więc przy awarii zasilania, internetu albo tunelu Cloudflare nic nie przyjdzie. Z
`DISCOVER_HEARTBEAT_URL` osobny wątek discovera (niezależny od głównej pętli, która potrafi czekać godzinami na pobrania) pinguje co
`DISCOVER_HEARTBEAT_EVERY_MIN` minut usługę **poza serwerem**: ta usługa pisze do Ciebie na Telegramie, gdy pingi przestaną przychodzić.
Gdy stan serwera jest krytyczny (np. odmontowany dysk) albo główna pętla stoi dłużej niż `DISCOVER_HEARTBEAT_STALL_H` godzin, ping
niesie status „awaria” i alarm przychodzi od razu. Ping nigdy nie blokuje discovera (limit 4 s) i nie wypisuje adresu w logach (jest
sekretem). W Statystykach → Serwer jest pozycja „Puls zewnętrzny”. Własny Worker Cloudflare (darmowy plan) i instrukcja wdrożenia
(po polsku, krok po kroku): `connect/stack/heartbeat/worker/README.md`; alternatywa to Healthchecks.io z tym samym nadawcą.

## Aktualizacje kontenerów

Raz w tygodniu discover porównuje obrazy działających kontenerów z rejestrami (Docker Hub, ghcr.io…) i pokazuje, co ma nowszą wersję
(w karcie stanu jako informacja, nigdy alarm, oraz w podsumowaniu tygodnia). Niczego nie aktualizuje. Discover nie ma dostępu do
dockera, więc raport o kontenerach robi na serwerze `ops/containers-report.sh` (cron raz w tygodniu). Samą aktualizację robisz z Maca
poleceniem `ops/update.sh apply <usługa>`: z kopią wolumenu, testami po aktualizacji i automatycznym cofnięciem (patrz `ops/UPDATES.md`).

## Budżet miejsca na dysku

Dysk z muzyką (USB) ma ograniczoną pojemność, a przybywają na nim odkrycia, listy przebojów, soundtracki gier i podcasty. `diskbudget.py` pilnuje tego bez Twojej uwagi:

- **Prognoza „dysk pełny za ~N dni”.** Co godzinę discover zapisuje wolne miejsce (`disk-samples.json`, ~90 dni, w ostatnich 14 dniach godzinowo) i liczy tempo przyrostu jako medianę dobowych różnic (zwolnienia po sprzątaniu liczą się jako zero, pojedyncze duże dostawy nie przesuwają wyniku). Wynik trafia na kartę „Stan serwera” (`disk-budget.json`): pozycja „Prognoza” oraz ostrzeżenie poniżej 60 dni i alarm krytyczny poniżej 14 dni, z podpowiedzią, co przybyło najwięcej w ostatnich 14 dniach (podcasty, listy przebojów, odkrycia, soundtracki gier, pozostałe; podział liczony raz na dobę z listy utworów Navidrome). Pierwsze 5 dni to „zbieram dane”.
- **Sprzątanie sterowane budżetem.** Dopiero gdy wolnego miejsca jest mniej niż próg (`DISCOVER_DISK_SOFT_PCT`/`_GB`), discover przenosi pliki **do kosza** (nie kasuje: wracają do `DISCOVER_TRASH_DAYS` dni) aż wolne miejsce przekroczy cel (próg + `DISCOVER_DISK_TARGET_PCT` punktów). Kolejność: 1) odsłuchane odcinki podcastów (od największych, najwcześniej 2 dni po odsłuchu), 2) nieodsłuchane odcinki starsze niż `keep` kanału, 3) nieodsłuchane odcinki kanałów, których nie słuchasz (poza dwoma najnowszymi), 4) nieodsłuchane odkrycia, odcinki list przebojów i soundtracki gier starsze niż `DISCOVER_DISK_UNPLAYED_DAYS` dni — najpierw te od najmniej lubianych wykonawców.
- **Czego nigdy nie rusza:** utworów z ★, ocenionych na 3+, odsłuchanych co najmniej 2 razy, z playlist założonych przez Ciebie (playlisty Piterfy: miksy, listy, gry, „Odkrywaj” nie chronią niczego), pobranych w ostatnich 7 dniach oraz własnej biblioteki (wszystko, czego nie przyniósł discover). Odcinek dostaje status „deleted”, więc nie pobierze się znowu; odkrycie dostaje werdykt `trash-budget`, który nie wpływa na naukę gustu.
- **Kosz leży na innym dysku niż muzyka** (zwykle SSD serwera): sprzątanie zatrzymuje się, gdy na dysku kosza zostałoby mniej niż 20 GB.
- **Podgląd i ręczne sprzątanie:** `--disk-budget` pokazuje prognozę, podział miejsca i plan (nic nie zapisuje); `--need-gb N` udaje potrzebę zwolnienia N GB, a `--yes` wykonuje.

## Upgrade jakości

Biblioteka ma utwory, które lubisz i grasz, a które leżą w kiepskiej jakości: MP3 do 160 kb/s oraz „fałszywe” pliki, które analiza widma
(`beets/spectrum.py`) rozpoznaje jako FLAC zrobiony z MP3 albo podbite MP3. `quality_upgrade.py` (czysty planer) i `upgrade_run.py` (przebieg)
szukają dla nich lepszej wersji w Soulseek. **Funkcja jest domyślnie wyłączona** (`DISCOVER_UPGRADE=0`), bo pobiera pliki i podmienia pliki w bibliotece.
Włączenie: dopisz `DISCOVER_UPGRADE=1` do `.env`, odtwórz kontener (`docker compose up -d --no-deps piterfy-discover`), a wcześniej obejrzyj podgląd
(`--quality-upgrade`) i ewentualnie uruchom jedną partię na próbę (`--quality-upgrade --yes`).

- **Kogo dotyczy:** utworów z ★, oceną ≥ 4 albo co najmniej `DISCOVER_UPGRADE_MIN_PLAYS` odsłuchaniami, leżących w bibliotece (nie podcastów
  i nie plików spoza `/music`). Wartość = jak mocno je lubisz × jak słaba jest dzisiejsza kopia; najcenniejsze pierwsze, `DISCOVER_UPGRADE_PER_RUN` na dobę.
- **Co uchodzi za słabe:** stratne ≤ 160 kb/s; FLAC/MP3 z werdyktem widma „fake” albo „transcoded” (liczą się jako bitrate źródła, np. FLAC z MP3 128);
  opcjonalnie (`DISCOVER_UPGRADE_LOSSLESS=1`) każde stratne, gdy pierwszy w `DISCOVER_FORMATS` jest FLAC.
- **Co uznajemy za lepsze:** plik ściśle lepszy od dzisiejszego (stratne ≥ 224 kb/s i co najmniej o 64 kb/s więcej, albo bezstratne), długość w granicach ±3 s,
  bez wersji live/remix/karaoke (chyba że tytuł je ma), bez użytkowników, którzy już dali złą kopię. Po złej kopii kolejna próba woli wysokie MP3
  (ten sam fałszywy FLAC krąży u wielu osób). Utwór ma najwyżej 3 próby; po „brak w Soulseek” czeka 30 dni, po błędzie pobrania 14.
- **Bezpieczna podmiana:** nowy plik trafia przez zwykły potok (slskd → beets → biblioteka). Po skanie discover sprawdza go (jakość, długość, rozmiar),
  przenosi na niego **gwiazdkę, ocenę i miejsce w Twoich playlistach**, i dopiero wtedy STARY plik idzie do kosza (wraca w ciągu `DISCOVER_TRASH_DAYS`).
  Nigdy nic nie jest kasowane. Gdy cokolwiek się nie uda, playlisty wracają do poprzedniego układu, NOWY plik idzie do kosza, a stary zostaje.
- **Czego nie da się przenieść:** licznika odsłuchań (Navidrome liczy go per plik, a jedyna droga do jego zwiększenia, `scrobble`, powielałaby wpisy
  w Last.fm). Nowy plik zaczyna od 0; stare odsłuchania zapisują się w historii odkrycia (`carried_plays`), więc dla odkryć nic się nie zmienia w ocenie „polubione”.
- **Podgląd i ręcznie:** `--quality-upgrade` pokazuje kandydatów (powód, dzisiejsza jakość, czego szukamy, zapytania do Soulseek) i niczego nie robi;
  z `--yes` wykonuje jedną partię (także przy `DISCOVER_UPGRADE=0`). Wyniki w `state.json` (`quality_upgrade`, `quality_upgrade_last`).

## Podsumowanie tygodnia i „Dlaczego to polecone?”

- **Podsumowanie tygodnia** (`weekly.py`): raz w tygodniu (domyślnie w poniedziałek od 8:00) mail i Telegram — ile nowych utworów, ile
  polubionych i wyrzuconych, czego discover się nauczył (wzory i gatunki, które trafiają albo chybiają, udział znanych wykonawców),
  podcasty na próbie, postęp największej listy przebojów (np. Top 100 Polska) i wolne miejsce na dysku. Te same dane są w
  `stats.json` jako `server.weekly` (karta „Tydzień” w Statystykach strony i aplikacji). „Polubione” i „wyrzucone” to rozstrzygnięcia
  z tygodnia (różnica względem poprzedniego maila; `state['weekly_snapshot']`). Po restarcie w środku tygodnia pierwszy raz tylko
  zapamiętuje bieżący tydzień (bez niespodziewanego maila), a nieudana wysyłka jest ponawiana najwyżej raz na godzinę.
  `--weekly` pokazuje podsumowanie, `--weekly --send` wysyła je od razu.
- **„Dlaczego to polecone?”** `GET /piterfy-api/why/<id utworu>` (token sesji Navidrome jak w pozostałych trasach) zwraca krótki powód:
  `{"v":1,"id","source":"discovery|chart|game|podcast|mix","reason","via","tags","pool","date","actions":{"less":"rate1","more":"star"}}`
  albo 404 dla utworu spoza odkryć, list, gier, podcastów i miksów. Powód składa się z `state.json` (wzór, tagi wykonawcy, pula
  nowi/znani, wyuczone czynniki, pozycja na liście, kanał podcastu na próbie, miks) — bez sieci. Przyciski w aplikacjach:
  „mniej takich” = ocena 1★ (discover wyrzuca utwór i rzadziej szuka wykonawcy), „więcej takich” = ★ (liczy się jak polubienie).

## Cechy audio dla trybu DJ (tempo, tonacja, energia)

Obok fal dźwięku kontener beets liczy dla każdego utworu cechy potrzebne do płynnych przejść i kolejki „po energii” (`beets/djfeatures.py`,
numpy z obrazu beets; osobny wątek o niskim priorytecie, najpierw prośby z kolejki, potem powoli cała biblioteka, podcasty tylko na
prośbę). Wynik to mały plik JSON w `features/` (klucz = ścieżka + rozmiar + czas zmiany pliku, więc podmiana pliku liczy się od nowa).

- **BPM** (złożone do 70–180, na krańcach możliwa pomyłka o oktawę; `null`, gdy brak wyraźnego rytmu), **tonacja** jako kod Camelot
  (`8B` = C dur, `8A` = A moll; `null`, gdy muzyka nie jest tonalna albo wynik niepewny), **energia** 0–1 *względem Twojej biblioteki*
  (miejsce w rozkładzie `energy-dist.json`, który odświeża się co ~200 utworów), `intro_s` i `outro_s` (jak długo trwa cichy wstęp i
  końcówka, do 60 s) oraz `first_beat_s` (czas pierwszego uderzenia po wstępie).
- **Trasa** `POST /piterfy-api/features` z `{"ids":[…]}` (do 200) i `GET /piterfy-api/features/<id>`: 200 z cechami, `pending` albo 202 dla
  jeszcze nieobliczonych (trafiają do kolejki), 404 dla nieznanych. Trasa niczego nie liczy, tylko czyta wyniki (kontener discover nie ma
  numpy; korzysta z `beets/djfeatures_core.py`).
- **Miksy kontekstowe** układają się teraz po energii zamiast losowo, gdy cechy zna ≥ 70 % wybranych utworów: „Poranek” narasta, „Wieczór”
  opada, „W drodze” rozkręca się do szczytu i schodzi, „Skupienie” trzyma równy poziom (z preferencją podobnego tempa dla sąsiadów).
- **Dokładność** (sprawdzona na syntetycznych utworach i na 14 prawdziwych utworach z tagiem BPM): tempo zgadza się z tagiem w ok.
  2/3 przypadków (w ok. 4/5 dla `bpm_conf` ≥ 0,6); myli się głównie na utworach bez wyraźnego rytmu albo z tempem różnym od tagu.
  Tonacja z `key_conf` ≥ 0,5 jest zwykle trafna, niżej bywa pomyłką o sąsiednią tonację (±1 na kole Camelot) albo względną. Klienci powinni
  podejmować decyzje o miksowaniu (dopasowanie tempa, tonacji) tylko przy wystarczającej pewności, a poniżej niej zostać przy zwykłym
  przejściu.
- Pierwsze wyniki pojawiają się po restarcie beets w ciągu minut; cała biblioteka (~3000 utworów) po kilkudziesięciu minutach (ok. 0,5 s
  na utwór przy `nice 15`). `DJ_FEATURES=0` w środowisku `piterfy-beets` wyłącza liczenie.
## Transkrypcje podcastów

Kanały, które podają transkrypcje w RSS (`<podcast:transcript>`, Podcasting 2.0), dostają je razem z odcinkiem: `transcripts.py` pobiera
najlepszy dostępny format (kolejno JSON, VTT, SRT, HTML, zwykły tekst; format rozpoznaje po zawartości, bo nagłówek serwera bywa
fałszywy), skleja krótkie linijki napisów i słowa w czytelne segmenty z czasem i mówcą (`{"s","e","t","who"}`) i zapisuje wynik w
`DATA_DIR/transcripts/` (plus `index.json`: ścieżka pliku → klucz, tytuł, kanał, język). Odcinki pobrane wcześniej dostają transkrypcję
wstecznie (do `DISCOVER_TRANSCRIPT_BACKFILL` na przebieg). Transkrypcja znika razem z odcinkiem (sprzątanie podcastów, budżet dysku,
ręczne kasowanie: sprawdza to każdy przebieg podcastów). Nic nie jest pobierane powyżej 2 MB, a błąd pobrania nie psuje synchronizacji.
Nie każdy kanał ją podaje: z 89 kanałów z listy robią to m.in. Radio Ambulante, Behind the Bastards, Giant Bombcast, Porozmawiajmy o IT,
Techlove, Nadgryzieni, What the Fox says, Raport o stanie świata i Slow German (tylko najnowszy odcinek); Easy Languages i Coffee Break trzymają transkrypcje na swoich stronach,
nie w RSS.

- `GET /piterfy-api/transcript/<id utworu>` (token Navidrome jak w pozostałych trasach): `200 {"v":1,"id","language","source":"rss",
  "type","timed":true|false,"segments":[{"s":sekundy|null,"e":sekundy|null,"t":"tekst","who":"mówca"|null}]}` albo `404`. Przy
  `timed:false` (sam tekst) segmenty nie mają czasów.
- `GET /piterfy-api/transcript/search?q=…&limit=30`: `200 {"v":1,"results":[{"id","title","show","s":sekundy|null,"snippet"}]}`.
  Wyszukiwanie ignoruje wielkość liter i ogonki, wymaga wszystkich słów w jednym segmencie (albo w dwóch sąsiednich), wyżej stawia całą
  frazę i trafienia w tytule, a z jednego odcinka zwraca najwyżej trzy trafienia.

### Odtwarzacz podcastów: tłumaczenie, rozdziały i pomijanie reklam

Trzy dalsze trasy (token Navidrome jak wyżej; `<id>` to id utworu; nieznany utwór to `404`, odcinek bez danych to `200` z pustą listą):

- `GET /piterfy-api/transcript/<id>/translate?lang=pl` → `{"lang","status":"ready"|"pending"|"unavailable","lines":[{"i","text"}]}`; `i` to
  indeks segmentu w `segments` z `GET transcript/<id>` (segmenty bez tekstu są pomijane). `pending` — tłumaczenie trwa w tle, w `lines` są już
  gotowe segmenty (klient dopytuje co kilka–kilkanaście sekund); `unavailable` — odcinek jest już w tym języku, nie ma transkrypcji, brak
  silnika, tekst za długi albo silnik od kilku prób nic nie zwraca (ponowna próba po 6 h). Zły `lang` to `400`. Silniki te same co przy
  piosenkach (`translate.py`: LibreTranslate → MyMemory → Ollama), cache w `DATA_DIR/transcript-translations/`, jeden odcinek naraz w wątku w tle.
- `GET /piterfy-api/podcast/<id>/chapters` → `{"chapters":[{"start","title","end","source"}]}` (sekundy; `end` to początek następnego rozdziału, przy
  ostatnim czas trwania odcinka z Navidrome albo `null`; `source` jest opcjonalne: `id3|rss|notes|transcript`). Źródła w tej kolejności, pierwsze
  z wynikiem wygrywa: (a) `id3` — ramki `CHAP` pliku mp3 (zachowywane przy zapisie odcinka, CTOC niepotrzebny, kolejność wynika z czasów);
  (b) `rss` — `<podcast:chapters>` (JSON); (c) `notes` — znaczniki czasu w opisie odcinka z RSS (`description`, `content:encoded`,
  `itunes:summary`): linie „00:00 Wstęp”, „12:30 – Temat”, „1:02:15 Podsumowanie”, „Temat (12:30)”, także w HTML (`<li>`, `<p>`, `<br>`, linki);
  walidacja: czasy rosną, co najmniej 3 punkty, pierwszy w pierwszych 90 s, mediana i średnia odstępu ≥ 20 s (odrzuca wklejone transkrypty
  dialogów, np. Easy Languages), ostatni przed końcem odcinka; (d) `transcript` — tylko gdy odcinek ma transkrypcję z czasami: automatyczny
  podział tematyczny w stylu TextTiling (zmiana słownictwa + przerwy w mowie, 4–12 rozdziałów, odcinki krótsze niż 5 min bez podziału), tytuł to
  2–3 najważniejsze słowa rozdziału w języku odcinka (reklamy i prośby o wsparcie są pomijane). Źródła (b) i (c) zapisujemy przy pobraniu odcinka
  w `DATA_DIR/podcast-chapters/` i dociągamy wstecznie (do 20 odcinków na przebieg, ponowna próba po 14 dniach); (d) jest liczone przy pierwszym
  pytaniu i trzymane w `<klucz>-auto.json`, przeliczane, gdy zmieni się transkrypcja. Rozdziałów w plikach m4a nie czytamy.
- `GET /piterfy-api/podcast/<id>/skips` → `{"status":"ready"|"pending"|"none","segments":[{"start","end","kind":"sponsor"|"promo"|"intro"|"outro",
  "confidence","source":"chapter"|"transcript"}]}`. `none` — odcinek nie ma ani rozdziałów, ani transkrypcji z czasami, więc nie ma skąd wziąć
  wiedzy o reklamach; `ready` z pustą listą — dane były, reklam nie znaleziono; `pending` — ten sam odcinek jest właśnie liczony. Rozdziały o
  tytułach typu „Reklama”, „Sponsor”, „Ad break”, „Patronite” dają pewność 0,9 (`intro`/`outro` 0,7; automatyczne rozdziały z transkrypcji
  nigdy nie są reklamami); w transkrypcji szukamy zapowiedzi sponsora, kodów rabatowych, próśb o wsparcie i podziękowań dla patronów (PL i EN),
  konserwatywnie: co najmniej jedna mocna fraza i 1,5 punktu łącznie, 8–180 s, pewność ≥ 0,7. Blok z listą firm („Najhojniejsi patroni to: …”,
  nazwa, opis, adres strony; co najmniej 6 segmentów z adresami) może trwać do 10 min i kończy się na puencie „Dziękuję bardzo. To dzięki
  Państwu…”. Wewnątrz pierwszego i ostatniego segmentu granice docinamy do zdań z frazą (czas interpolowany po znakach). Heurystyka jest
  dopasowana do prawdziwych odcinków „Raportu o stanie świata” (fixtura `testdata/raport_ads.json`). Wynik jest w `DATA_DIR/skips/` i
  przelicza się, gdy zmieni się transkrypcja lub rozdziały.

Zmienne środowiskowe tłumaczenia transkrypcji (poza ustawieniami silników z `translate.py`):

| Zmienna | Domyślnie | Znaczenie |
|---|---|---|
| `TRANSLATE_PODCASTS` | `1` | `0` wyłącza tłumaczenie transkrypcji (odpowiedź zawsze `unavailable`) |
| `TRANSLATE_PODCAST_MAX_CHARS` | `120000` | najwięcej znaków w jednym odcinku; dłuższe nie są tłumaczone |
| `TRANSLATE_PODCAST_DAILY_CHARS` | `200000` | dzienny budżet znaków wysyłanych do silników (`0` = bez limitu); po wyczerpaniu tłumaczenie czeka do następnej doby |
| `TRANSLATE_PODCAST_PACE` | `0.5` | przerwa w sekundach między paczkami |

Uwaga: samo MyMemory (domyślny silnik) ma limit ok. 5 tys. znaków dziennie (z `MYMEMORY_EMAIL` ok. 50 tys.), a transkrypcja godzinnego odcinka to
50–70 tys. znaków; do podcastów potrzebna jest własna instancja LibreTranslate (`LIBRETRANSLATE_URL`) albo Ollama (`OLLAMA_URL`, `OLLAMA_MODEL`).
## Tryb nauki języków: znaczenie słowa i słowniczek z powtórkami

Trzy trasy z tokenem Navidrome (moduły `lang_lookup.py`, `vocab.py`, `lang_api.py`), dla trybu nauki w transkrypcie podcastu (aplikacja i strona).

| Trasa | Odpowiedź |
|---|---|
| `GET /piterfy-api/lang/lookup?word=…&sentence=…&from=es&to=pl` | `{"word","from","to","translation","alternatives":[…],"status":"ready\|unavailable"}` |
| `GET /piterfy-api/vocab` | `{"items":[{"id","word","translation","sentence","lang","episode","startMs","added","due","interval","ease","reps"}],"due":N}` |
| `POST /piterfy-api/vocab` | JSON z polem `action` (poniżej) |

`lookup`: `word` ≤ 40 znaków (małe litery, interpunkcja na brzegach jest zdejmowana), `sentence` opcjonalne (do 300 znaków, jako kontekst), `from`
wymagane (znane kody: pl, en, es, de, fr, it, pt, ru, uk, ja, ko, zh, nl, tr, sv, cs, ar, el, ca, no, da, fi, hu, ro), `to` domyślnie `pl`. Tłumaczy ten sam
silnik co teksty piosenek i transkrypcje (LibreTranslate → MyMemory → Ollama, patrz „Ustawienia”), wynik trafia do cache
(`DATA_DIR/lang-lookup/`). Brak silnika, awaria, limit szybkości (60 zapytań na minutę na użytkownika) i ten sam język źródłowy i docelowy to NIE błąd:
200 ze statusem `unavailable` i pustym `translation`. Złe parametry: 400. Przy podanym zdaniu `alternatives` może zawierać słowo z przekładu zdania stojące
w tym samym względnym miejscu (heurystyka, nie wyrównanie słów: `translation` zawsze pochodzi z tłumaczenia samego słowa).

`POST /piterfy-api/vocab`:
- `{"action":"add","word","translation","sentence","lang","episode","startMs"}` → `{"ok":true,"item":{…},"added":true|false,"due":N}`; ta sama para (język, słowo) się nie dubluje,
- `{"action":"remove","id"}` → `{"ok":true,"removed":true|false,"due":N}`,
- `{"action":"review","id","grade":0-5}` → `{"ok":true,"item":{…},"due":N}`; powtórki SM-2: ocena poniżej 3 zeruje serię i ustawia odstęp 1 dzień, od 3 odstęp rośnie 1 → 6 → odstęp × `ease`
  (`ease` ≥ 1,3, start 2,5), `due` to czas (epoch, sekundy) następnej powtórki,
- `{"action":"list","due":true}` → `{"items":[…tylko do powtórki…],"due":N}` (bez `due` albo z `false`: cała lista, jak `GET`).

`items` są ułożone od najstarszej zaległości, `due` to liczba pozycji do powtórki teraz (nowa pozycja jest do powtórki od razu). Zły `grade` albo dane: 400, pełny
słowniczek (5000 pozycji na użytkownika): 409, nieznane `id` przy powtórce: 404. Słowniczek leży w `DATA_DIR/vocab/<skrót loginu>.json` (zapis atomowy).

## Powiadomienia o nowościach (kanał zdarzeń)

Aplikacja nie ma push (wariant degoogled bez FCM), więc serwer buduje **kanał zdarzeń**, a klient (Android, strona) co jakiś czas go odpytuje i sam pokazuje powiadomienia
lokalne. Trzy trasy (wszystkie z tokenem Navidrome, `notify_api.py`):

- `GET /piterfy-api/notify/feed?since=<epoch s, domyślnie 0>&limit=<1–50, domyślnie 50>` → `{"now":<epoch s serwera>,"items":[{"id","group":"episode"|"album"|"discovery","title","text","at","target":{…}}]}`:
  rosnąco po `at`, tylko `at` > `since`, tylko grupy włączone i nie wyciszone u tego użytkownika, nie starsze niż 14 dni; przy większej liczbie zdarzeń niż `limit` dostajesz
  najstarsze, a następne pobierasz z `since` = największe `at`. `id` jest stabilny (skrót grupy i celu), więc klient deduplikuje po nim. Tytuł ma najwyżej 60 znaków, tekst 160.
- `GET /piterfy-api/notify/settings` → `{"groups":{"episode":true,"album":true,"discovery":true},"muted":{"shows":["…"],"artists":["…"]}}`.
- `POST /piterfy-api/notify/settings`: ten sam kształt (częściowo: `{"groups":{"album":false}}`; `{"muted":{"shows":[…]}}` zastępuje listę) albo
  `{"mute":{"type":"show"|"artist","name":"X","on":true|false}}`; odpowiedź to pełne ustawienia. Zły kształt: 400. Ustawienia leżą w `DATA_DIR/notify/<skrót loginu>.json` (zapis atomowy).
  Cisza nocna jest wyłącznie po stronie klienta (czas lokalny telefonu), serwer jej nie zna.

`target` zależy od grupy: `episode` → `{"type":"episode","id":<id utworu w Navidrome>,"show":<audycja>}`; `album` → `{"type":"album","id":<id albumu w Navidrome>,"artist":<wykonawca>}`;
`discovery` → `{"type":"playlist","id":<id playlisty>}`. **Nowe wydanie z radaru, którego nie ma jeszcze w bibliotece**, ma `id` w postaci `radar:<id w Deezerze>` (klient otwiera wtedy Radar nowości
zamiast albumu); zdarzenie zbiorcze („Jeszcze N nowych wydań”) ma `id` `radar:`.

Skąd zdarzenia (wspólny magazyn `DATA_DIR/notify-events.json`: zdarzenia, odcinki czekające na id, widziane albumy; dedup po `id`, retencja 14 dni, najwyżej 2000 zdarzeń; filtr per użytkownik dopiero przy
odczycie, więc zdarzenia nie zależą od tego, czy ktoś był wtedy online):

- **`episode`** — nowy odcinek **ulubionej audycji** pobrany przez synchronizację podcastów (`podcasts.sync_show(…, on_new=…)`). Ulubiona = ocena z uczenia gustu (`state["podcast_taste"]`) „liked”
  albo co najmniej dwa odsłuchane odcinki i nie „disliked”; audycje bez odsłuchów nie powiadamiają, więc 89 kanałów nie zasypie kanału. Odcinek dostaje id w Navidrome dopiero po skanie biblioteki, więc zdarzenie
  powstaje w następnym przebiegu odświeżania podcastów (co `DISCOVER_PODCAST_EVERY_HOURS`, domyślnie 3 h), a `at` to czas pobrania.
- **`album`** — (a) nowe wydanie z radaru nowości (`radar.json`) **ulubionego wykonawcy** (40 najważniejszych wykonawców biblioteki wg `radar.top_artists`: odsłuchy, gwiazdki, oceny 4–5, niedawność); do 5 osobnych
  zdarzeń na przebieg, reszta jednym zbiorczym; (b) świeżo dodany do biblioteki album ulubionego wykonawcy (dodany w ciągu 3 dni). Pierwszy przebieg radaru i pierwszy przegląd albumów tylko zapamiętują stan,
  żeby nie ogłosić całej zaległej listy.
- **`discovery`** — jedno zdarzenie na przebieg „Odkrywaj” (gdy coś pobrano i playlista istnieje): „Dodano N nowych utworów do playlisty”.

Błąd w magazynie zdarzeń nigdy nie zatrzymuje odkrywania, podcastów ani radaru (każdy hak jest osłonięty).

## Import listy utworów (Spotify)

`song_import.py` obsługuje stronę „Import ze Spotify” (`#/import`): `GET /piterfy-api/import`, `POST /piterfy-api/import` `{"text","name"}`, `…/check` i `…/remove` `{"id"}`. Czyta CSV z Exportify, `YourLibrary.json` i `Playlist1.json` z danych konta Spotify oraz wiersze „Wykonawca - Tytuł”. Dopasowanie: ISRC, ten sam tytuł, a na końcu podobny tytuł tego samego wykonawcy przy zgodnej długości (bez mieszania wersji live, remix, slowed). Playlista powstaje na koncie zalogowanego użytkownika. Listy i braki leżą w `song-imports.json`, a pętla główna co pół godziny dopisuje do playlist utwory, które doszły do biblioteki. Moduł niczego nie pobiera.

## Audyt biblioteki

Raz na dobę discover przegląda utwory z Navidrome (tylko odczyt) i szuka trzech rzeczy: **duplikatów** (ten sam utwór w kilku plikach, np. FLAC i MP3 albo pobrany dwa razy; wersje live, remix, acoustic i instrumental to osobne utwory), **albumów bez okładki** oraz **błędnych tagów** (ten sam wykonawca lub album zapisany na kilka sposobów, album rozbity na kilka albumów, wpisy „Unknown”). Wynik leży w `audit.json` i jest pod `GET /piterfy-api/audit` dla strony „Audyt biblioteki”.

Naprawa jest zawsze dwuetapowa i odwracalna:

- **Podgląd:** `POST /piterfy-api/audit/preview` `{"id"}` albo `--audit ID` — zdania po polsku o tym, co się stanie; nic nie jest zmieniane. Naprawa wykonuje dokładnie ten sam plan.
- **Naprawa (tylko administrator Navidrome):** `POST /piterfy-api/audit/fix` `{"id","confirm":true}` albo `--audit ID --yes`. Duplikaty: gwiazdka, ocena i miejsce na Twoich playlistach przechodzą na zostawioną kopię (najlepsza jakość, przy remisie ta z odsłuchami), a pozostałe kopie idą do kosza discovera (wracają przez `DISCOVER_TRASH_DAYS`). Okładka: najpierw z plików, potem iTunes i Deezer, zapisana jako `cover.jpg` w folderze albumu (cudzych plików nie nadpisuje). Tagi: jedno pole w plikach, które nadal mają starą wartość.
- **Cofnięcie (tylko administrator):** `POST /piterfy-api/audit/undo` `{"undo":"<token>"}` albo `--audit-undo TOKEN` — pliki wracają z kosza, tagi dostają stare wartości (zapisane przed zmianą w `discover/beets/audit/backup/`), okładka dodana przez audyt jest usuwana. Licznika odsłuchów usuwanej kopii nie da się przenieść na zostawioną (Navidrome na to nie pozwala); gwiazdka, ocena i playlisty przechodzą.
- **Bezpieczniki:** do 5 plików (duplikaty) i 20 plików (tagi) na jedno kliknięcie, ścieżki spoza `/music` są odrzucane, naraz jedna naprawa (zamek), nic nie jest kasowane na stałe. Różnice samego separatora wielu wykonawców („A, B” i „A • B”) są zgłaszane bez automatycznej poprawki.
- **Tagi i okładki zapisuje kontener beets** (`beets/audit_worker.py`, biblioteka `mediafile`): discover zostawia prośbę w `discover/beets/audit/queue/`, bo kontener beets nie ma gniazda dockera. Po zmianie discover prosi Navidrome o przeskanowanie biblioteki.

## Przydatne komendy

```bash
docker compose run --rm --no-deps piterfy-discover --dry-run        # co by pobrał, bez pobierania
docker compose run --rm piterfy-discover --search "Artysta - Tytuł"  # jedno próbne wyszukiwanie w Soulseek
docker compose run --rm --no-deps piterfy-discover --test-mail      # próbny mail
docker compose run --rm --no-deps piterfy-discover --test-telegram  # próbna wiadomość na Telegram
docker compose run --rm --no-deps piterfy-discover --health-check   # stan serwera i ustawienia alarmów (nic nie wysyła)
docker compose run --rm --no-deps piterfy-discover --taste          # odśwież panel gustu od razu
docker compose run --rm --no-deps piterfy-discover --mixes          # odśwież miksy (Happy Mix, Dark Mix...) od razu
docker compose run --rm --no-deps piterfy-discover --charts         # odśwież listy przebojów (Top 100 Polska) od razu
docker compose run --rm --no-deps piterfy-discover --games          # odśwież soundtracki gier od razu (z --dry-run: tylko podgląd)
docker compose run --rm --no-deps piterfy-discover --stats          # policz statystyki dla nerdów od razu
docker compose run --rm --no-deps piterfy-discover --discovery-stats  # czego discover nauczył się z wyników odkryć (nic nie pobiera)
docker compose run --rm --no-deps piterfy-discover --disk-budget  # prognoza zapełnienia dysku, podział miejsca i plan sprzątania (podgląd)
docker compose run --rm --no-deps piterfy-discover --disk-budget --need-gb 30  # podgląd: co trafiłoby do kosza, gdyby trzeba było zwolnić 30 GB
docker compose run --rm --no-deps piterfy-discover --disk-budget --need-gb 30 --yes  # ręcznie: naprawdę przenieś do kosza
docker compose run --rm --no-deps piterfy-discover --quality-upgrade  # ulubione utwory o słabej jakości i co by się zmieniło (podgląd)
docker compose run --rm piterfy-discover --quality-upgrade --yes  # jedna partia: szuka lepszych wersji i podmienia pliki (potrzebuje slskd)
docker compose run --rm --no-deps piterfy-discover --audit  # audyt biblioteki: duplikaty, albumy bez okładki, błędne tagi (odświeża skan)
docker compose run --rm --no-deps piterfy-discover --audit d-1a2b3c4d  # podgląd naprawy jednego problemu (nic nie zmienia)
docker compose run --rm --no-deps piterfy-discover --audit d-1a2b3c4d --yes  # naprawa; na końcu token do --audit-undo
docker compose run --rm --no-deps piterfy-discover --audit-undo TOKEN  # cofnij naprawę
docker compose run --rm --no-deps piterfy-discover --weekly            # podsumowanie tygodnia (z --send: wyślij je od razu)
docker compose run --rm --no-deps piterfy-discover --test-heartbeat     # jeden ping zewnętrznego pulsu i odpowiedź (DISCOVER_HEARTBEAT_URL)
docker compose run --rm --no-deps piterfy-discover --containers         # czy są nowsze obrazy kontenerów (z raportu ops/containers-report.sh)
docker compose run --rm piterfy-discover --now                      # przebieg poza harmonogramem
docker logs -f piterfy-discover                                      # co robi discover
docker logs -f piterfy-beets                                         # co importuje beets
ls reports/ && cat reports/discover-*.md | tail -40                  # ostatnie raporty
```

Jeśli usuniesz `discover/state/state.json`, skrypt zapomni historię i przy najbliższym sprawdzeniu ruszy od nowa.
