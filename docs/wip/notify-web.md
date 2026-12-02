# Nowości na stronie: dzwonek, lista, wyciszenia (notatki do wydania)

Dotyczy tylko `connect/web` (bez kroku budowania, bez Androida i serwera). Serwer pisze osobny fork; ten moduł trzyma się kontraktu dosłownie.

## Sekcja do USAGE.md / connect/README.md

### Strona: Nowości (dzwonek)

W pasku u góry, tuż przed menu użytkownika, jest dzwonek **Nowości** ze znacznikiem liczby nieprzeczytanych (od dziesięciu „9+”). Ta sama pozycja jest w menu użytkownika („Nowości: odcinki, albumy i odkrycia”). Strona pyta serwer co 5 minut (w trybie Lite co 10) i przy powrocie na kartę, jeśli ostatnie zapytanie było dawniej niż minutę temu; gdy karta jest ukryta, nic nie jest odpytywane. Nie używa web push ani service workera, więc powiadomienia pojawiają się, dopóki strona jest otwarta.

- **Okno „Nowości”:** pozycje w grupach z ikonami (nowe odcinki, nowe albumy, odkrycia), z czasem względnym („5 min temu”, „wczoraj”) i kropką nieprzeczytanych. Kliknięcie oznacza pozycję jako przeczytaną i prowadzi do celu: album i playlista otwierają swoje strony, odcinek jest odtwarzany i otwiera się strona „Podcasty”.
- **Oznacz wszystkie jako przeczytane** zeruje licznik. **Wycisz tę audycję** / **Wycisz tego wykonawcę** przy pozycji wycisza źródło (z paskiem „Cofnij”); odkrycia nie mają wyciszenia.
- **Ustawienia** (w tym samym oknie): przełączniki trzech grup (odcinki, albumy, odkrycia) i lista wyciszonych audycji i wykonawców z przyciskiem „Odwołaj”. Zmiany są widoczne od razu i zapisywane na serwerze, więc obowiązują też w aplikacji; przy błędzie wracają do poprzedniego stanu.
- **Pamięć w przeglądarce** (localStorage, osobno dla każdego konta): zakładka czasu serwera, lista z ostatnich 100 pozycji i znaczniki przeczytanych (przycinane po 30 dniach). Dzięki temu licznik jest od razu po odświeżeniu strony. Pierwsze użycie pokazuje nowości z ostatnich 3 dni.
- **Starszy serwer** bez tras Nowości (404) pokazuje w oknie komunikat „Serwer nie ma jeszcze Nowości (zaktualizuj serwer Piterfy)”, inne błędy mówią po polsku, co się stało (PiterfyStatus). Belka „brak połączenia” jest wspólna i nie jest dublowana.
- **Tryb Lite i Safari 15:** duże cele dotykowe (48 px), bez animacji i rozmycia tła, rzadsze odpytywanie. Kod trzyma się Safari 15 (test `safari15-compat.test.cjs` przechodzi).

## Notatki wydania (PL)

- **Nowości na stronie:** dzwonek w pasku z liczbą nieprzeczytanych, a w oknie nowe odcinki ulubionych audycji, nowe albumy ulubionych wykonawców i gotowe odkrycia, z przejściem do celu jednym kliknięciem, oznaczaniem jako przeczytane, wyciszaniem audycji i wykonawców (z „Cofnij”) oraz przełącznikami grup. Odpytywanie tylko przy widocznej karcie (co 5 minut, w Lite co 10).

## Kontrakt serwera (używany dosłownie)

- `GET /piterfy-api/notify/feed?since=<epoch s>&limit=<=50` → `{"now", "items":[{"id","group":"episode|album|discovery","title","text","at","target":{"type":"episode|album|playlist","id","show"?,"artist"?}}]}`
- `GET /piterfy-api/notify/settings` → `{"groups":{"episode","album","discovery"},"muted":{"shows":[],"artists":[]}}`
- `POST /piterfy-api/notify/settings` z częściowym kształtem (np. `{"groups":{"album":false}}`) albo `{"mute":{"type":"show|artist","name":"X","on":true}}`; odpowiedź może być pełnymi ustawieniami (wtedy zastępują stan lokalny) albo dowolnym 2xx.
- Zakładka: `since` = czas serwera z poprzedniej odpowiedzi (`now`) minus 120 s zapasu; pozycje deduplikowane po `id`.
- Trasy celów: album → `#/album/<id>/show`, playlista → `#/playlist/<id>/show`, odcinek → `PiterfyLibrary.play([{id}], 0)` i `#/podcasty`.

## Pliki

- Nowe: `connect/web/notify-core.js` (+ `notify-core.test.cjs`, 20 testów: logika), `notify.js` (+ `notify.test.cjs`, 21 testów: udawany DOM i podłączenie), `notify.css`.
- Zmienione: `connect/web/piterfy.js` (loader `piterfy-notify-loader`, pozycja menu, `ensureBell` w pętli obserwatora, ikona), `.github/workflows/github_release.yml` (nowe testy w CI).

## Niezweryfikowane

- Prawdziwy serwer z trasami `notify/*` (pisze go inny fork): testy używają atrapy; zweryfikowałem tylko wygląd okna i ustawień w Chromium na stronie próbnej z atrapami (usuniętej po próbie).
- Wygląd dzwonka w prawdziwym pasku Navidrome (selektor `header.MuiAppBar-root .MuiToolbar-root` jak dla przycisku „Mój gust”) i obok niego na wąskim ekranie.
- iPad mini 4 z Safari 15 (chroni tylko test statyczny).
- Odtwarzanie odcinka z listy zależy od `PiterfyLibrary.play`; gdy go nie ma, kliknięcie tylko otwiera stronę „Podcasty”.
- Pozycji „na stronie startowej” nie dodawałem osobno: wejścia są dwa (dzwonek i menu użytkownika).
