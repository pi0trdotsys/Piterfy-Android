# Jedno menu akcji i jedno „Kontynuuj” (Android)

Dwie rzeczy, które wcześniej każdy ekran robił po swojemu: **jakie akcje i w jakiej kolejności** pokazuje menu utworu, albumu, odcinka
itd., oraz **co to znaczy, że coś jest do kontynuowania**.

## 1. Menu akcji

### Zasady

- Każdy rodzaj elementu (`PiterfyActionMenu.Kind`) ma jedną listę akcji, zależną od stanu (`State`): pobrany lub nie, odsłuchany lub nie,
  w playliście, przypięty, możliwy do edycji itd. Lista wychodzi z `PiterfyActionMenu.actions(kind, state)`; to czysta logika z testami.
- **Kolejność jest jedna dla wszystkich rodzajów**: odtwarzanie (Odtwórz, Odtwórz losowo, Natychmiastowy mix, radio) → kolejka
  (Odtwórz jako następne, Dodaj do kolejki) → pobrania → porządkowanie (playlista, ocena, odsłuchany, przypięcie) → udostępnianie i
  przejścia („Przejdź do albumu”, „Przejdź do wykonawcy”, „Szczegóły”) → edycja → **akcje usuwające zawsze na końcu**.
- Nazwy akcji są w `piterfy_actions.xml` (`values` i `values-pl`) jako `action_<klucz>`; jedna akcja = jeden napis w całej aplikacji
  (wcześniej „Zagraj następne”, „Odtwórz jako następne”, „Odtwórz następny”… dla tej samej rzeczy). Słownik pojęć: `docs/terminology.md`.
- Menu ma zawsze ten sam skrót „Więcej opcji”, także jako czynność dla TalkBack na listach, które otwierały menu tylko długim
  przytrzymaniem (`PiterfyActionMenuUi.exposeLongPress(itemView)`).

### Gdzie to działa

| Ekran | Jak |
|---|---|
| Arkusze: utwór, album, wykonawca, playlista, wiersz playlisty, pobrane, odcinek, audycja | Układ XML zostaje (zachowuje widoczność i kliknięcia), a `PiterfyActionMenuUi.applySheet(view, Kind.X)` ustawia kanoniczne napisy i **kolejność wierszy** |
| Kolejka odtwarzacza (długie przytrzymanie) | `PiterfyActionMenuUi.populate` z `PiterfyActionMenu.queueItem(przypięty)` |
| Strona audycji, menu odcinka | `populate` z `Kind.EPISODE` |
| Historia, „Posłuchaj później” | `populate` z `historyItem()` / `listenLaterItem(...)` |

Nie dotyczy: menu sortowania i filtrów (z `R.menu`), wybór biblioteki w pasku narzędzi i dodatki przycisku „Podcast” w odtwarzaczu
(posłuchaj później, reklamy). To nie są menu elementów, a test `PiterfyActionMenuGuardTest` trzyma ich liczbę na stałym poziomie.

### Dodawanie akcji

1. Dopisz wartość do `PiterfyActionMenu.Action` we właściwym miejscu kolejności i dodaj ją do listy właściwych `Kind`.
2. Dodaj napis `action_<klucz>` w `values` i `values-pl` (test `PiterfyActionMenuTest` sprawdza oba języki).
3. Nowe menu buduj przez `PiterfyActionMenuUi.populate(...)`; surowe `menu.add(...)` zatrzymuje `PiterfyActionMenuGuardTest`.

## 2. Jedno „Kontynuuj”

Reguła w `PiterfyContinue` (czysta logika), źródło danych w `PiterfyContinueSource`:

| | Zasada |
|---|---|
| Zaczęte | odsłuchane co najmniej **10 s** |
| Skończone | do końca nie więcej niż **min(15 s, 5% długości)**, ta sama reguła co `completed` na serwerze (`library_core.py`); nieznana długość nigdy nie znaczy „skończony” |
| Odsłuchane w bibliotece | odcinek oznaczony jako odsłuchany nie wraca do „Kontynuuj” |
| Kolejność | od ostatnio słuchanego; limit 20 pozycji na półce |

Z tego korzystają: karta „Kontynuuj” na ekranie głównym (`PiterfyHomePlan.pickResume`), półki w Muzyce i Podcastach, przygotowanie
offline (`PiterfyOfflinePrep`), Android Auto (`MediaBrowserTree`, `PiterfyAutoResume.continuePosition`) i lista odcinków w audycji
(`PiterfyPodcastLibrary.MIN_SHOWN_MS`). Strona w przeglądarce ma tę samą zasadę w `connect/web/continue-core.js` (sekundy).
Oznaczenie odcinka jako odsłuchanego (lub nieodsłuchanego) kasuje teraz też punkt wznowienia i zakładkę na serwerze.

**Zostaje osobno:** poranny przegląd (`PiterfyMorningBriefPlan`, próg „prawie skończony” 90%): to decyzja, co warto włączyć do
przeglądu, a nie czy odcinek jest skończony.

Zmieniasz regułę? Zmień ją w trzech miejscach naraz: `PiterfyContinue.kt`, `library_core.py` i `continue-core.js`; testy każdego
z nich sprawdzają te same wartości.
