# Powiadomienia o nowościach: serwer (notatki do wydania)

## Do USAGE.md (po polsku)

**Powiadomienia o nowościach (serwer).** Serwer buduje kanał zdarzeń: nowy odcinek ulubionej audycji, nowy album ulubionego wykonawcy i „odkrycie gotowe”.
Klient (aplikacja, strona) co jakiś czas odpytuje `GET /piterfy-api/notify/feed?since=…` i sam pokazuje powiadomienia lokalne (aplikacja nie ma push).
Ustawienia (`GET/POST /piterfy-api/notify/settings`) są osobne dla każdego konta: włączanie grup (odcinki, albumy, odkrycia) oraz wyciszanie pojedynczych
audycji i wykonawców. Cisza nocna działa po stronie klienta.

- **Ulubione:** audycja jest ulubiona, gdy uczenie gustu ocenia ją jako lubianą albo masz odsłuchane co najmniej dwa odcinki (nielubiane nie powiadamiają);
  wykonawca — gdy należy do 40 najważniejszych wykonawców biblioteki (odsłuchy, gwiazdki, oceny 4–5, niedawność).
- **Opóźnienie odcinka:** zdarzenie o nowym odcinku powstaje przy następnym odświeżaniu podcastów (domyślnie co 3 godziny), bo Navidrome musi najpierw zeskanować plik.
- **Pierwszy przebieg** radaru i przeglądu albumów niczego nie ogłasza (zapamiętuje obecny stan), żeby nie zalać kanału zaległościami.
- **Radar:** nowe wydanie, którego nie ma jeszcze w bibliotece, ma `id` `radar:<id>` (klient otwiera Radar nowości, a nie album); przy więcej niż 5 nowych naraz dochodzi zdarzenie zbiorcze.

## Co zostało zrobione

- `notify_events.py` — zdarzenia (id = skrót grupy i celu, tytuł ≤ 60 znaków), magazyn `DATA_DIR/notify-events.json` (zdarzenia, `pending` odcinków czekających na id w Navidrome,
  `seen_albums`; zapis atomowy, dedup po id, retencja 14 dni, maks. 2000 zdarzeń, wspólna blokada procesu), filtr per użytkownik przy odczycie, definicja „ulubionych”,
  ustawienia użytkownika (`DATA_DIR/notify/<skrót loginu>.json`) z częściowymi aktualizacjami i walidacją.
- `notify_api.py` — trasy `GET /piterfy-api/notify/feed`, `GET` i `POST /piterfy-api/notify/settings` (token Navidrome, 400 przy złych danych). Rejestracja w `discover.py` po trasach lang.
- Haki w `discover.py`: `podcasts.sync_show(…, on_new=…)` (nowy parametr, błąd haka tylko do logu) → `pending`; `refresh_podcasts` zamienia `pending` na zdarzenia, gdy Navidrome pokazuje plik;
  `refresh_radar` dopisuje zdarzenia o nowych wydaniach ulubionych (pomija pierwszy przebieg) i skanuje nowe albumy w bibliotece; `run` dodaje jedno zdarzenie „odkrycie gotowe” na przebieg
  (`update_playlist` zwraca teraz id playlisty). Każdy hak jest osłonięty `notify_safely`.
- Testy: `test_notify_events.py` (40: dedup, retencja, limit magazynu, since/limit, filtr grup i wyciszeń, ulubione, pending, albumy, radar, ustawienia, hak `sync_show`),
  `test_notify_api.py` (12: trasy, token, kształt, since/limit, ustawienia, błędy), `test_notify_wiring.py` (7: odcinki → zdarzenia przez dwa przebiegi, radar i albumy, osłona błędów,
  `update_playlist`, rejestracja tras). Całość `python3 -m unittest discover -s connect/stack/discover`: 1158 OK.

## Dla autora scalenia i klientów

- Kontrakt zgodny z briefem. Dodatki: `id` zdarzenia radaru ma prefiks `radar:`; zdarzenie zbiorcze radaru ma `target` `{"type":"album","id":"radar:","artist":""}`. Klient powinien dla `radar:` otwierać Radar nowości.
- Domyślny `limit` to 50; przy większej liczbie zdarzeń dostaje się najstarsze po `since`, więc kolejne strony pobiera się z `since` = największe `at` z ostatniej odpowiedzi.
- Zmiany w `discover.py` są w czterech miejscach (import i `notify_store`, `refresh_podcasts`, `refresh_radar`, `run` + rejestracja tras); fork od Last.fm edytuje inne miejsca (`class LastFm`).

## Niezweryfikowane

- Nic nie uruchamiałem na serwerze: haki sprawdzone atrapami (Navidrome, Deezer, `sync_show`), trasy na atrapie `profile_api`, nie na prawdziwym serwerze HTTP z tokenem.
- Definicja „ulubionej audycji” zależy od `state["podcast_taste"]`, które powstaje w `podcast_learn`; na świeżej instalacji, zanim ocena się policzy, nikt nie powiadamia (zamierzone).
- Rzeczywiste pola utworu z natywnego API Navidrome (`albumId`, `createdAt`) założone na podstawie użycia w kodzie i API; jeśli `createdAt` jest puste, album nie zostanie ogłoszony.
- Zdarzenie o odcinku może się spóźnić o jeden przebieg podcastów, gdy skan Navidrome trwa dłużej niż odstęp między przebiegami.
