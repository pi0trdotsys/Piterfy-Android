# Stany ekranów i pasek połączenia (Android)

Jeden wygląd pustego stanu, ładowania i błędu na wszystkich listach oraz jedna belka o połączeniu. Wersja webowa ma te same zasady (`data-pf-needs-net`, jeden pasek stanu).

## Komponent `PiterfyStateView`

`ui/components/PiterfyStateView.kt` rysuje jeden z czterech stanów listy:

| Stan | Co widać |
|---|---|
| `CONTENT` | nic: lista jest widoczna |
| `LOADING` | szkielet (`PiterfySkeletonView`) zamiast kręciołka |
| `EMPTY` | ikona, tytuł, jedno zdanie wyjaśnienia i, jeśli ma sens, jedna akcja |
| `ERROR` / `OFFLINE` | wyjaśnienie po ludzku z `PiterfyErrorExplainer` i akcja „Spróbuj ponownie” |

Decyzję podejmuje czysta logika `util/PiterfyStatePlan.kt` (`decide(...)`), więc da się ją testować bez urządzenia. Każdy ekran ma wpis w `PiterfyStatePlan.Screen` z własną ikoną, tytułem i komunikatem (`values/piterfy_states.xml`, `values-pl/piterfy_states.xml`). Test `PiterfyStatePlanTest` pilnuje, żeby teksty ekranów były różne i miały polską wersję.

### Użycie

- `PiterfyStateView.twin(lista, ...)` doklejone do listy: stan pojawia się w miejscu listy, a lista chowa się, gdy jest pusta.
- `PiterfyStateView.replaceIn(kontener)` wypełnia pusty kontener z układu (okna, zakładki, sekcje). `setCompact(true)` zmniejsza stan do okna dialogowego.
- `bind(hasContent, loading, failure, online, Screen.X)` ustawia stan. Błąd przechodzi przez `PiterfyErrorExplainer.explain(Failure(...))`, więc tekst jest ten sam co na pasku błędów.
- Akcje: `RETRY` (`PiterfyConnectionMonitor.retryNow()`), `REFRESH`, `CLEAR_SEARCH`, `CLEAR_FILTERS`, `BROWSE_LIBRARY`, `HIDE_SECTION` i inne w `PiterfyStatePlan.Action`.

### Ekrany (stan na tę zmianę)

Na wspólnym komponencie: Wyszukiwanie, Playlisty, strona playlisty, lista utworów, ulubione, pobrane, kolejka, historia, wykonawca, album, odkrycia, powtórki, ekran główny, audycje i odcinki, albumy i wykonawcy biblioteki, szukanie w ustawieniach oraz (nowe) **zakładki Podcasty i Radio na ekranie głównym** (`PODCAST_CHANNELS`, `RADIO_STATIONS`, z akcją „Ukryj sekcję”), **wyszukiwarka stacji radiowych** (`RADIO_SEARCH`, ładowanie, brak wyników i błąd z „Spróbuj ponownie”) i **wybór playlisty** (`PLAYLIST_CHOOSER`).

Kręciołki zastąpione szkieletem: lista utworów na stronie playlisty (pion i poziom) oraz dodatkowy kręciołek obok szkieletu siatki w katalogu albumów.

### Wyjątki (`PiterfyStateAdoptionGuardTest`)

Test przegląda `res/layout*` i nie pozwala dodać własnego napisu „pusto” (`@string/…empty…`, `…no_results…`) w układzie. Wyjątki mają powód w teście i lista ma tylko maleć:

- `fragment_login`: „nie dodano serwera” to krok formularza logowania, a nie pusta lista;
- `fragment_playlist_page` (pion i poziom): napis jest tylko kotwicą dla `PiterfyStateView.twin`, nie jest pokazywany.

Nowy ekran z listą: dodaj wpis do `Screen`, napisy w obu językach i użyj komponentu zamiast własnego `TextView`.

## Jedna belka połączenia

`PiterfyConnectionBanner` (jedna w `MainActivity`) pokazuje stan: brak sieci albo serwer niedostępny, z akcją „Spróbuj ponownie” i krótką informacją, że pobrane utwory grają dalej. Używa **tych samych napisów** co stany i pasek błędów (`piterfy_err_offline_title`, `piterfy_err_unreachable_title`, `piterfy_err_action_retry`), więc nigdzie nie ma dwóch wersji tego samego zdania.

### Belka a pasek błędów

`PiterfyConnectionPlan.coveredByBanner(kind, source, state, bannerShown)` decyduje, czy `PiterfyErrorBus` ma pominąć pasek błędów, bo belka już to mówi:

- brak internetu: zawsze pokrywa belka;
- serwer niedostępny lub błąd serwera: tylko gdy belka jest w stanie `SERVER_DOWN` (pojedyncza porażka, o której belka jeszcze nie wie, dostaje własny, konkretny komunikat);
- błąd w odpowiedzi na akcję użytkownika (`Source.CONNECT`) pokazuje się zawsze;
- wszystko inne (certyfikat, logowanie, brak miejsca…) pokazuje się zawsze.

HTTP 501 nie jest awarią połączenia: serwer odpowiedział, więc nie zapala belki (`PiterfyConnectionPlan.isFailureCode` uznaje tylko 502–504).

## Akcje bez serwera (`PiterfyOfflineGate`)

Akcje, które potrzebują sieci, nie znikają i nie kończą się błędem po długim czekaniu: dotknięcie mówi krótko, czego brakuje (ten sam pomysł co `data-pf-needs-net` w wersji webowej). Przyciski pobierania (kolejka, szczegóły odcinka, lista odcinków) są dodatkowo wygaszone (`mark`). Miks, DJ, radio, odświeżanie audycji i „Pobierz playlistę” z paska narzędzi (pozycja menu) pokazują powód po dotknięciu, bez zmiany wyglądu.

| Akcja (`Need`) | Brak internetu | Serwer niedostępny |
|---|---|---|
| `RADIO` (stacje internetowe) | zablokowane | działa (stacje grają prosto z internetu) |
| `MIX` (miks, DJ: nowa sesja, zmiana klimatu) | zablokowane | zablokowane |
| `PODCAST_REFRESH` (odświeżenie audycji) | zablokowane | zablokowane |
| `DOWNLOAD` (pobierz wszystko, playlistę, odcinek) | zablokowane | zablokowane |
| `SHARE` | zablokowane | zablokowane |

- `PiterfyOfflineGatePlan.blocked(state, need)`: czysta reguła (test `PiterfyOfflineGatePlanTest`).
- `PiterfyOfflineGate.check(context, need)`: w obsłudze kliknięcia; gdy zablokowane, pokazuje powód przez `PiterfyFeedback.info` i zwraca `false`.
- `PiterfyOfflineGate.mark(view, need)`: wygasza kontrolkę (alfa 0,38), dodaje opis stanu dla TalkBack (powód) i wyłącza ją dla usług dostępności, a po powrocie sieci przywraca; oznaczenie jest zdejmowane przy odpięciu widoku.
- `menuEnabled(need)`: dla pozycji menu kontekstowego zmienia się wyłącznie flaga `enabled`, bez przebudowy menu.

Wyszukiwanie online nie wymaga bramki: wspólne wyszukiwanie zawęża się samo do pobranych utworów i zapamiętanych haseł.

### Pozostało (poza tym zakresem)

Pozycje „Udostępnij” w arkuszach utworu i albumu oraz menu kontekstowe utworów należą do prac nad menu akcji; `Need.SHARE` i `menuEnabled` są gotowe do podłączenia.
