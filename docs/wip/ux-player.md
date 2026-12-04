# Odtwarzacz: przejścia, haptyka i układ dwupanelowy (notatki do wydania)

## Co już było (nie ruszane)
- **Okładka „leci” z mini odtwarzacza na duże miejsce** w miarę rozwijania panelu (`PiterfyCoverMorph` w `PiterfyTransitions.kt`, geometria
  `PiterfyMorphPlan`): duch rysowany nad panelem, zaokrąglenia i przenikanie, wyłączone przy ograniczonym ruchu i na TV. Działa w obie strony
  (zwijanie to ten sam ruch od 1 do 0) i sam znajduje dużą okładkę (`now_playing_artwork_pager`), więc działa też w lewym panelu układu
  dwupanelowego.
- **Gest „wstecz” z podglądem** (Android 14+, `MainActivity.initBackPressedDispatcher`): rozwinięty odtwarzacz kurczy się z palcem, po
  puszczeniu zwija się albo wraca na miejsce; przy ograniczonym ruchu bez podglądu. `android:enableOnBackInvokedCallback="true"` jest w manifeście.

## Co doszło

### 6. Haptyka progów panelu i ruch
- `PiterfySheetPlan` (czysta logika, testy `PiterfySheetPlanTest`): **tyknięcie**, gdy palec przeciągnie panel przez połowę drogi (puszczenie
  rozwinie albo zwinie panel), oraz **potwierdzenie** (`gestureEnd`), gdy panel ustali się w pełni rozwinięty albo zwinięty po ruchu
  użytkownika (przeciągnięcie, stuknięcie w mini odtwarzacz, zwinięcie gestem „wstecz”). Nie dzwoni przy odtwarzaniu stanu po starcie.
  Podpięte w `MainActivity.bottomSheetCallback`. Szanuje ustawienie haptyki (`PiterfyHaptics`) i systemowe wibracje.
- **Ograniczony ruch:** przejścia stron w odtwarzaczu (przycisk „kolejka”, przycisk „tekst”, „Tekst” przy rozdziale) zmieniają stronę od razu,
  bez przewijania, gdy `PiterfyMotion.enabled()` jest fałszem; przełączenie zakładki panelu bocznego robi krótkie rozjaśnienie tylko przy
  włączonym ruchu.

### 7. Układ dwupanelowy na szerokim ekranie
- **Kiedy:** okno co najmniej 600 dp szerokie **i** co najmniej 480 dp wysokie (tablet w pionie i w poziomie, składane urządzenie po rozłożeniu,
  duże okno), nie na telewizorze. Wybór: `PiterfyWindowPlan.layoutFor` (testy `PiterfyWindowPlanTest`), rozmiar z konfiguracji zasobów.
  **Odstępstwo od polecenia:** telefon w poziomie (np. 800 × 360 dp) jest szeroki, ale za niski na lewy panel „okładka nad sterowaniem”,
  więc zostaje przy dotychczasowym układzie poziomym (okładka z lewej, sterowanie z prawej, strony przesuwane palcem). Próg wysokości to stała
  `SPLIT_MIN_HEIGHT_DP`.
- **Wygląd:** lewy panel (50% szerokości, 42% od 1000 dp) to dotychczasowy odtwarzacz w układzie pionowym (okładka, tytuł, pasek, przyciski,
  szklana karta w trybie szklanym), prawy to chipsy-zakładki **Kolejka / Tekst** (jak na stronie głównej; dla podcastu druga zakładka
  nazywa się **Transkrypcja**) i treść. Tło prawego panelu jest tym samym gradientem co lewego (albo przezroczyste przy Canvasie i szkle).
- **Jak:** lewy panel dostaje zasoby „jak dla wąskiego ekranu w pionie” przez `PiterfyWindow.paneInflater` (kontekst z nadpisaną konfiguracją:
  pion, szerokość panelu), więc nie ma nowych plików układów; kolejka i tekst to te same fragmenty (`PlayerQueueFragment`, `PlayerLyricsFragment`)
  w kontenerze `player_side_container` arkusza. Pionowy pager ma wtedy jedną stronę (bez kolejki), a pager okładki jedną (bez tekstu).
- **Stan:** obie zakładki zostają w pamięci (ukryta ma cykl życia ograniczony do STARTED), więc przełączanie nie gubi pozycji przewijania
  kolejki ani transkrypcji. Wybrana zakładka jest w `PlayerBottomSheetViewModel` (przeżywa obrót ekranu), a menedżer fragmentów odtwarza
  obie zakładki po obrocie (znajdowane po tagach `pf_side_queue` / `pf_side_text`). Odstęp transkrypcji nad kartą z .41
  (`PiterfyTranscriptPanel.fitBottom`) działa bez zmian: w panelu bocznym nic nie zasłania dołu, więc zostaje zapas 160 dp.
- **Złożenie składanego urządzenia** (albo zmiana rozmiaru okna poniżej progu): aktywność wraca do układu jednopanelowego, a menedżer fragmentów
  odtwarza jeszcze fragmenty panelu bocznego bez kontenera; `removeStaleSideFragments()` je usuwa.
- **Tryb nauki w panelu bocznym:** dwie kolumny (oryginał | tłumaczenie) decydują się po szerokości samego panelu (`host.width`), nie okna, więc
  w oknie 800 dp panel ma ok. 400 dp i tłumaczenie zostaje pod oryginałem, a w oknie 1280 dp (panel ok. 740 dp) są dwie kolumny.
- **Przyciski:** „kolejka” otwiera zakładkę Kolejka, „tekst” przełącza Tekst/Kolejka i świeci, gdy tekst jest otwarty; „Tekst” przy
  rozdziale podcastu otwiera zakładkę transkrypcji i ustawia ją na początku rozdziału (`PlayerBottomSheetFragment.findLyricsFragment`).
- **Wyłącznik:** ukryte ustawienie `piterfy_split_player` (domyślnie true) w domyślnych preferencjach, bez przełącznika w interfejsie
  (żeby nie dotykać ekranu ustawień, nad którym pracuje inny fork).

## Pliki
- Nowe: `util/PiterfyWindowPlan.kt` (+ `PiterfySheetPlan`), `ui/components/PiterfyWindow.kt`, `res/values{,-pl}/piterfy_window.xml`,
  testy `PiterfyWindowPlanTest.kt`.
- Zmienione punktowo: `PlayerBottomSheetFragment.java` (panel boczny, zakładki), `PlayerControllerFragment.java` (inflater lewego panelu,
  pager okładki, przyciski), `pager/PlayerControllerVerticalPager.java`, `pager/PlayerControllerHorizontalPager.java` (parametr liczby stron),
  `PlayerBottomSheetViewModel.java` (zakładka), `MainActivity.java` (haptyka progów), `PiterfyPodcastControls.kt` (szukanie ekranu tekstu).

## Niezweryfikowane (brak urządzenia)
- Wygląd i proporcje dwóch paneli na prawdziwym tablecie i składanym urządzeniu; szklany panel i Canvas obok drugiego panelu.
- Czy kontekst z nadpisaną konfiguracją wybiera właściwe zasoby we wszystkich kombinacjach (np. `values-sw*dp` dla `sdp`).
- Przeciąganie panelu z lewej połowy (jedyny przewijany element „zagnieżdżony” może być teraz kolejką po prawej, więc przeciąganie w dół
  z kolejki na górze listy może nie zwijać panelu tak jak dotąd).
- Zachowanie po obrocie i zmianie rozmiaru okna (aktywność jest odtwarzana, a zakładka i pozycje wracają ze stanu fragmentów).
- Czucie haptyki progów (połowa drogi) i to, czy tyknięcie nie dubluje się z innymi impulsami panelu.
