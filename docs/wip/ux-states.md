# Stany ekranów: pusto, ładowanie, błąd, offline (notatki do USAGE / wydania)

Jeden komponent `PiterfyStateView` z czystą logiką wyboru stanu `PiterfyStatePlan` (testy `PiterfyStatePlanTest`). Ilustracja to ikona w kółku
z gradientem z tokenów (bez rastrów; tryb szklany ma półprzezroczysty akcent), pod nią tytuł, jedno zdanie wyjaśnienia, ewentualny kod
techniczny i JEDNA akcja (przycisk). PL + EN w zasobach (`piterfy_states.xml`). Ograniczony ruch: stan pojawia się bez animacji,
a szkielet stoi w miejscu.

## Zasady wyboru stanu

| Sytuacja | Stan | Akcja |
|---|---|---|
| Lista ma treść | brak (stan się chowa, nigdy nie zasłania listy) | – |
| Ładowanie, bez treści i bez błędu | szkielet (jak w .38) | – |
| Brak sieci na ekranie, który jej wymaga, albo błąd sieci | „Brak internetu” (bursztyn), wskazówka, że pobrane grają | Spróbuj ponownie |
| Inny błąd (opis z `PiterfyErrorExplainer`) | tytuł, wskazówka, kod (np. „HTTP 503”) | z błędu: Spróbuj ponownie / Ustawienia serwera / Zaloguj ponownie / Zwolnij miejsce |
| Pusta lista | tekst ekranu | z ekranu (np. Wyczyść szukanie, Przeglądaj bibliotekę) albo brak |

Pobrane, kolejka i historia nie potrzebują sieci, więc offline zostają zwykłym „pusto”.

## Zastosowanie

- **Wyszukiwanie:** pusty wynik (akcja „Wyczyść szukanie”) oraz błąd zapytania (offline lub opis błędu, akcja „Spróbuj ponownie”); przy błędzie
  poprzednie wyniki są chowane, żeby stan nie siedział pod nimi.
- **Pobrane:** pusta lista (akcja „Przeglądaj bibliotekę”).
- **Playlisty:** brak playlist (katalog) i pusta playlista (strona playlisty).
- **Ulubione i inne listy utworów:** ulubione, pobrane i ogólny stan „Na razie pusto”.
- **Kolejka** (także zdalna kolejka LAN) i **Historia** (arkusz).
- **Album:** pusty album.
- **Wykonawca:** brak popularnych utworów to zwarty stan sekcji (`setCompact(true)`) zamiast dawnej, gołej etykiety; reszta strony wykonawcy
  składa się z niezależnych sekcji, które chowają się same, więc nie ma jednej pustej strony do zastąpienia.
- **Odkrywaj (wyniki propozycji):** ładowanie (szkielet), „Brak propozycji” z akcją „Spróbuj ponownie” i błąd z opisem (offline albo
  `PiterfyErrorExplainer`); dawny tekst w linii stanu dla błędów i pustych wyników został zastąpiony.
- **Powtórki:** ładowanie, pusto, błąd z akcją „Spróbuj ponownie” i „brak trasy na serwerze”; „Wszystko powtórzone” zostaje dawnym tekstem.

## Nie zrobione

Strona główna, Podcasty, Biblioteka i Ustawienia (zajęte przez inne forki) dostaną komponent po scaleniu osobnym przebiegiem
(`PiterfyStateView.twin(lista)` / `.bind(...)`).

## Jak użyć w kolejnym ekranie

```kotlin
val state = PiterfyStateView.twin(recyclerView)            // wstawia stan w miejsce listy, sam chowa/pokazuje listę
state.setActionListener { action -> /* RETRY, CLEAR_SEARCH, BROWSE_LIBRARY, … */ }
state.bind(hasContent, loading, explanation, online, PiterfyStatePlan.Screen.PLAYLISTS)
```

Nowy ekran = nowy wpis w `PiterfyStatePlan.Screen` (ikona, teksty pustego stanu, czy potrzebuje sieci) i dwa stringi w `piterfy_states.xml` (EN, PL).

## Niezweryfikowane

Wygląd i układ stanów na urządzeniu (telefon, tablet, TV z pilotem, tryb szklany i OLED), zachowanie `twin` na ekranach z AppBarLayout
(przy Albumie kopiowane jest zachowanie przewijania), błysk stanu „pusto” przy pierwszym ładowaniu ekranów, których model nie odróżnia
„jeszcze nie załadowano” od „załadowano pustą listę” (tam stan pokazuje się dopiero, gdy dane dojdą).
