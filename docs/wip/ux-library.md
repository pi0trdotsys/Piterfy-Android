# Biblioteka: szybkie przewijanie i filtry (notatki do wydania)

Zakres: ekrany **Albumy** i **Wykonawcy** (pełny zestaw), **Playlisty** (pasek liter i licznik) oraz **listy utworów** (filtry Pobrane / Z gwiazdką).

## Co doszło

- **Pasek liter** przy prawej krawędzi listy: przeciągnięcie palcem pokazuje dymek z literą i skacze listą, a pasek podświetla literę, na której jest teraz lista.
  Działa przy sortowaniu po nazwie albo po wykonawcy; dla pozostałych sortowań (rok, ostatnio dodane, najczęściej odtwarzane, losowo, liczba albumów) oraz gdy
  lista ma jedną literę, pasek jest ukryty. Litery składają się bez znaków diakrytycznych (Ą→A, Ł→L, Ż→Z, Ö→O, ß→SS), angielskie „The ” jest pomijane
  (The Beatles pod „B”), początkowa interpunkcja i cudzysłowy też, a cyfry, symbole i pismo nie-łacińskie trafiają do „#” (na początku listy). Gdy liter jest więcej,
  niż mieści się w pionie, pasek rysuje co którąś, ale dotyk dociera do każdej. TalkBack: opis „Skocz do litery”, akcje „Następna / Poprzednia litera”
  i opis stanu z bieżącą literą. Wrażenia: lekki impuls przy zmianie litery (jeśli haptyka jest włączona).
- **Siatka / lista:** przycisk po lewej stronie paska filtrów (ikona pokazuje tryb, na który przełączy stuknięcie), zapamiętany osobno dla Albumów i Wykonawców.
  Lista to wiersz z okładką 56 dp (albumy) albo 48 dp (wykonawcy); kolumny zależą od szerokości ekranu: 1 na telefonie, 2 od 600 dp, 3 od 960 dp (tablet, składany,
  poziom). Siatka zostaje przy rozmiarze kafli z ustawień.
- **Filtry (łączone, AND):** chipy „Pobrane”, „Z gwiazdką”, „Gatunek” (wybór z listy gatunków z liczbą albumów; chip pokazuje wybrany gatunek i ma „×”) i „Ostatnio dodane”
  (ostatnie 30 dni) dla albumów; wykonawcy mają „Z gwiazdką”. Pod chipami jest licznik „Pokazano 12 z 345 · Nazwa” (z opisem bieżącego sortowania) i przycisk „Wyczyść”,
  a gdy nic nie pasuje: „Nic nie pasuje do wybranych filtrów”. Szukanie tekstowe w pasku narzędzi działa razem z filtrami.
- **Sortowanie** zapamiętane dla ekranu: albumy zostają przy dotychczasowym kluczu (nic się nie zmienia dla tych, którzy już wybrali porządek), wykonawcy
  zapamiętują wybór (wcześniej wracali do nazwy). Wybrane sortowanie widać w liczniku, także gdy nagłówek się zwinie. Losowe zachowuje kolejność przy zmianie filtrów
  i tasuje od nowa dopiero po ponownym wybraniu.

## Playlisty i listy utworów

- **Playlisty:** pasek liter przy sortowaniu po nazwie (kolejność ustawia ta sama reguła co dla albumów, więc litery się zgadzają; pozostałe sortowania playlist — przypięte, data,
  liczba utworów, ostatnio odtwarzane i inne — zostają z repozytorium, a pasek jest wtedy ukryty) oraz licznik „Pokazano N z M · sortowanie” pod nagłówkiem. Sortowanie playlist było już
  zapamiętywane, więc bez zmian. Poprawka: szukanie w playlistach nie modyfikuje już listy należącej do ViewModelu.
- **Listy utworów** (ostatnio odtwarzane, najczęściej odtwarzane, ostatnio dodane, gatunek, wykonawca, z gwiazdką): chipy „Pobrane” i „Z gwiazdką” działają na utworach wczytanych dotąd
  (lista jest dociągana stronami, a jej kolejność ma znaczenie), z licznikiem „Pokazano N z M” i „Wyczyść”. Przewinięcie przefiltrowanej listy do końca dalej wczytuje kolejne strony.
  Bez paska liter i bez zmiany sortowania: kolejność tych list jest semantyczna (ostatnio, najczęściej), więc litery nic by nie dały.

## Dane i wydajność

- „Pobrane” korzysta z tego samego źródła co strona albumu: album liczy się jako pobrany, gdy jego utwór ma wiersz w bazie **i** jest w indeksie Media3
  (`DownloadUtil.getDownloadTracker(...).isDownloaded`), więc `isDownloaded` zostaje autorytatywne (AGENTS.md). Gwiazdki: `FavoriteRegistry.resolve` (lokalne zmiany są widoczne od razu).
- Filtrowanie, sortowanie i lista gatunków liczą się na osobnym wątku, a wynik trafia do adaptera; starsze przeliczenia są porzucane. Test czystej logiki sortuje 6000 pozycji
  w czasie poniżej 2 s (w praktyce kilkadziesiąt ms).
- Poprawka przy okazji: po wyczyszczeniu szukania w Albumach stary tekst nie wraca przy kolejnym odświeżeniu listy; lista wykonawców nie modyfikuje już listy należącej do ViewModelu.

## Pliki

- Logika (testy JVM): `util/PiterfyLibraryPlan.kt` (litery, filtry, sortowanie, przystanki, kolumny), `util/PiterfyLibraryPrefs.kt` (siatka/lista i sortowanie per ekran, mapowanie dotychczasowych
  stałych), testy `PiterfyLibraryPlanTest`, `PiterfyLibraryPrefsTest`.
- Widoki: `ui/components/PiterfyLetterIndex.kt`, `ui/components/PiterfyLibraryBar.kt` (budowane w kodzie i dopinane do istniejących układów: pasek do `AppBarLayout`, pasek liter do `CoordinatorLayout`).
- Ekrany i adaptery: `AlbumCatalogueFragment`, `ArtistCatalogueFragment`, `PlaylistCatalogueFragment`, `SongListPageFragment`, `AlbumCatalogueAdapter`, `ArtistCatalogueAdapter`
  (tryb listy, nasłuch zmiany listy), `PlaylistHorizontalAdapter` (nasłuch zmiany listy, kopia listy).
- Zasoby: `layout/item_library_catalogue_album_row.xml`, `item_library_catalogue_artist_row.xml`, `drawable/ic_view_grid.xml`, `ic_view_list.xml`, `values{,-pl}/piterfy_library.xml`.

## Do sprawdzenia na urządzeniu (nic z tego nie było uruchamiane)

- Położenie paska liter pod zwiniętym nagłówkiem (`ScrollingViewBehavior`) i nakładanie na prawy margines kafli; dymek wystający na lewo od paska.
- Wygląd chipów (styl Filter w Material 3) i przypięcie paska filtrów pod nagłówkiem po zwinięciu; czy po skoku do litery nagłówek zwija się płynnie.
- Wiersze listy (okładki, wyrównanie, długie tytuły) oraz układ w poziomie i na tablecie (2–3 kolumny).
- Zachowanie przy wielu tysiącach albumów i wielokrotnych emisjach listy podczas ładowania stronami.

## Poza zakresem / niezrobione

- Przełącznik siatka/lista i filtr gatunku/„Ostatnio dodane” tylko dla albumów (wykonawcy: siatka/lista i „Z gwiazdką”); playlisty i listy utworów nie mają siatki (to wiersze z przyciskami).
- **Biblioteka (hub)** i ekran gatunków: bez zmian.
- Lint i `assemble` nie były uruchamiane w tym worktree (robi je koordynator po scaleniu); uruchomione były testy jednostkowe obu flavorów.
