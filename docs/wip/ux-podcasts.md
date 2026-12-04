# Podcasty jak w dobrej aplikacji podcastowej (Android) · notatki do USAGE i do opisu wydania

## Do USAGE.md (sekcja „Podcasty: siatka, lista odcinków i szczegóły”)

**Siatka audycji.** Zakładka Podcasty pokazuje audycje jako siatkę okładek ze znaczkiem z liczbą **nieodsłuchanych** odcinków (od 100
„99+”) i podpisem „2 nowe” (odcinki z ostatnich 7 dni, których jeszcze nie zaczęto) albo liczbą odcinków. Znaczki liczą się z
indeksu odcinków każdej audycji, który aplikacja uzupełnia w tle po jednej audycji naraz (pierwszy raz po instalacji kilka sekund,
potem co 6 godzin) i z postępu z biblioteki synchronizowanej z serwerem, więc ukończone odcinki z aplikacji i ze strony znikają ze
znaczka po powrocie na ekran. Audycji, której indeks jeszcze się nie zbudował, brakuje znaczka, ale nic poza tym.

**Lista odcinków audycji.** Wejście w audycję otwiera nową stronę zamiast zwykłej strony albumu:
- nagłówek z okładką, liczbą odcinków i nieodsłuchanych oraz przyciskiem **Odtwórz** (kontynuuje zaczęty odcinek, a w serii zaczyna od
  najstarszego nieodsłuchanego i idzie chronologicznie),
- chipy filtrów **Wszystkie / Nieodsłuchane / Pobrane / Z rozdziałami / Z transkrypcją** i przycisk sortowania **Najnowsze / Najstarsze**;
  wybór jest zapamiętany osobno dla każdej audycji,
- wiersze z okładką, tytułem, podpisem „Dziś / Wczoraj / dzień tygodnia / data · czas · Pobrane”, **paskiem postępu** z „Zostało N min”
  dla zaczętych odcinków oraz szybkimi akcjami: **Odtwórz** i menu „⋮” (Odtwórz jako następny, Dodaj do kolejki, Pobierz, Oznacz jako
  odsłuchany / nieodsłuchany, Szczegóły); **ukończone odcinki są przygaszone ze znacznikiem ✓**.

Filtry **Z rozdziałami** i **Z transkrypcją** korzystają z wiedzy zebranej wcześniej: serwer nie podaje listy odcinków, które je mają,
więc po wybraniu filtra aplikacja sprawdza do 25 najnowszych jeszcze niesprawdzonych odcinków (pod paskiem widać „Sprawdzam
odcinki…”), zapamiętuje te, które je mają, i uzupełnia listę na bieżąco. Odcinki otwarte wcześniej (szczegóły, odtwarzacz) są już
znane. Bez sieci sprawdzanie się nie uruchamia.

**Szczegóły odcinka.** Stuknięcie wiersza otwiera szczegóły: okładkę, tytuł, audycję, datę i czas, przyciski **Odtwórz / Wznów**,
**Pobierz** i **Oznacz jako (nie)odsłuchany**, **opis** (zwykły tekst z klikalnymi adresami, skrócony z „Więcej”; HTML z opisu jest
zamieniany na tekst, skrypty i style znikają), **Spis treści** (rozdziały z serwera; stuknięcie rozdziału zaczyna odtwarzanie od jego
początku; automatyczne mają dopisek „automatyczny”) i **podgląd transkrypcji** (pierwsze wypowiedzi) z przyciskiem **Otwórz pełną**, który
zaczyna odcinek i otwiera pełny odtwarzacz na stronie tekstu. Sekcje bez danych są ukryte. „Oznacz jako odsłuchany” zapisuje się na
serwerze, więc obowiązuje też na stronie i na innych urządzeniach.

**Tablet, składany telefon, poziom.** Od 600 dp szerokości strona jest dwupanelowa: lista odcinków po lewej, szczegóły wybranego po
prawej (zaznaczony odcinek jest podświetlony). Na telefonie w pionie szczegóły to arkusz od dołu.

## Do opisu wydania (po polsku, krótko)

- Zakładka Podcasty: siatka audycji ze znaczkami nieodsłuchanych odcinków i podpisem „N nowe”.
- Nowa strona audycji: lista odcinków z paskiem postępu (ukończone przygaszone z ✓), data, czas, stan pobrania i szybkie akcje; filtry
  Wszystkie / Nieodsłuchane / Pobrane / Z rozdziałami / Z transkrypcją (zapamiętane dla audycji) i sortowanie najnowsze/najstarsze.
- Szczegóły odcinka: opis, spis treści (stuknięcie zaczyna od rozdziału), podgląd transkrypcji, pobranie i „oznacz jako odsłuchany”.
- Na tabletach, składanych telefonach i w poziomie układ dwupanelowy: lista po lewej, szczegóły po prawej.

## Techniczne

- Czysta logika (testy JVM, `PiterfyPodcastLibraryTest`): `PiterfyPodcastLibrary`: ułamek postępu, „zaczęty”, „nowy” (≤ 7 dni i niezaczęty),
  „nieodsłuchany” (= nieukończony), filtry, sortowanie (data, potem tytuł; bez daty na końcu), „co odtworzyć” (zaczęty, a w serii
  najstarszy nieodsłuchany), minuty do końca, znaczki, indeks odcinków audycji (kodowanie JSON, TTL 6 h), flagi wiedzy o rozdziałach
  i transkrypcji, zwykły tekst z opisu (`plainDescription`) i skracanie.
- Klej z Androidem: `PiterfyPodcastData`: postęp z biblioteki serwera (`PiterfyLibrary.cached()["episodes"][id] = {position, duration,
  completed, revision}`; źródło wspólne z webem, więc nie ma osobnego zapisu „ukończone”), „oznacz jako (nie)odsłuchany” (akcja `progress`
  z pozycją = długość albo 0, z obsługą konfliktu wersji), indeks odcinków (przez `AlbumRepository.getAlbumTracks`, po jednej audycji,
  80 ms przerwy), opis odcinka (`BrowsingClient.getSongRaw`, pole `comment` zapisywane przez serwer, cache w pamięci), flagi
  rozdziałów/transkrypcji i zapamiętany filtr/sortowanie (SharedPreferences `piterfy_podcast_*`).
- Interfejs: `PiterfyShowGridAdapter` (siatka, zamiast `AlbumCatalogueAdapter` w `HomeTabPiterfyPodcastFragment`), `PiterfyPodcastShowFragment`
  (nowy cel `piterfyPodcastShowFragment` w `nav_graph.xml`; odcinki z `AlbumPageViewModel`, więc pobrania, offline i kolejka podcastów
  działają jak na stronie albumu), `PiterfyEpisodeAdapter`, `PiterfyEpisodeDetail`, układy `fragment_piterfy_podcast_show.xml`
  (+ `layout-w600dp`), `piterfy_show_list_pane.xml`, `item_piterfy_episode.xml`, `item_piterfy_show.xml`, `view_piterfy_episode_detail.xml`.
- Model `Child` nie ma pola `comment` (zmiana zmieniłaby schemat Room i zapisy historii), dlatego opis idzie osobnym zapytaniem
  `getSong` z surową odpowiedzią.

## Niezweryfikowane (brak urządzenia)

- Wygląd i płynność siatki, wierszy, arkusza i dwupanelowego układu; zaznaczenie wiersza i przewijanie list pod mini odtwarzaczem.
- Czy Navidrome oddaje pole `comment` w `getSong` (opis odcinka); bez niego sekcja opisu po prostu się nie pokazuje.
- Dokładność znaczków przed zbudowaniem indeksu i po nim (liczą się z `episodes` biblioteki serwera: odcinek bez wpisu to nieodsłuchany).
- Początek odtwarzania od rozdziału (`MediaManager.startQueue` z pozycją) i „Otwórz pełną” (rozwinięcie odtwarzacza, strona tekstu po
  ~0,8 s); możliwy wyścig z przywracaniem pozycji z biblioteki przy starcie odcinka.
- Filtry „Z rozdziałami / Z transkrypcją”: zapamiętywane są tylko pozytywne wyniki (brak odpowiedzi bywa błędem sieci), więc odcinki bez
  rozdziałów są sprawdzane ponownie przy każdym wyborze filtra (do 25 najnowszych); transkrypcje pobierają się w całości przy pierwszym
  sprawdzeniu (zapamiętuje je pamięć podręczna transkrypcji, 40 plików).
- Stara strona kanałów Subsonic (`PodcastChannelPageFragment`, podcasty dodawane przez API Subsonic) nie została zmieniona.
