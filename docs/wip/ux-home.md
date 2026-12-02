# Strona główna jako centrum „Teraz dla Ciebie” (Android) · notatki do USAGE i do opisu wydania

## Do USAGE.md

### Strona główna: „Teraz dla Ciebie”

Pod skrótami (Piterfy DJ, Odkrywaj, Mój gust, Statystyki, Wrapped) strona główna ma jedną listę w stałej kolejności, z nagłówkami
w jednym stylu i akcją **Zobacz wszystko**. Sekcje bez zawartości chowają się razem z nagłówkiem.

1. **Kontynuuj**: wyróżniona karta ostatniego odsłuchu (okładka, tytuł, pasek postępu, „12:03 z 1:35:33”, przycisk odtwarzania)
   i mniejsza karta ostatniego odsłuchu drugiego rodzaju (zwykle ostatni odcinek podcastu i ostatni album). Stuknięcie wznawia
   od zapisanego miejsca (albumy dalej do końca albumu). Odsłuchy krótsze niż 5 s i prawie skończone (od 97%) nie wchodzą.
2. **Nowe odcinki**: gotowe do odtworzenia odcinki audycji; audycje, które już słuchasz (mają zapisane wznowienie), są pierwsze,
   potem najnowsze. Stuknięcie gra odcinek. „Zobacz wszystko” otwiera katalog audycji.
3. **Miks dnia**: wyróżniona karta miksu najlepiej pasującego do pory dnia i kontekstu (Poranek, Skupienie, Wieczór, W drodze,
   słuchawki, samochód), pozostałe miksy jako chipy.
4. **Odkrycia**: playlisty „Odkrywaj”; „Zobacz wszystko” otwiera okno Odkrywaj.
5. **Więcej**: listy przebojów, soundtracki, radar nowości i półki biblioteki (ostatnio dodane, najczęściej odtwarzane, ulubione
   i inne) pod spodem; **Pokaż mniej / Pokaż więcej** zwija całość (zapamiętane). Półka „Kontynuuj słuchanie” nie powtarza się, gdy
   widać „Kontynuuj”.

**Układ.** Przycisk **Układ** obok tytułu otwiera listę sekcji: przełącznik pokazuje lub ukrywa sekcję, strzałki ▲ ▼ zmieniają
kolejność, **Domyślne** przywraca fabryczną kolejność. Układ półek w „Więcej” nadal zmienia się w oknie „Zmień układ” na dole strony.

**Szerokie ekrany.** Od 600 dp szerokości (tablet, składany telefon) i w poziomie karty układają się w 2–3 kolumny zamiast
rozciągniętej listy: „Kontynuuj” obok siebie, „Nowe odcinki” w siatce (do 3 wierszy).

## Do opisu wydania (po polsku, krótko)

- Strona główna jako centrum „Teraz dla Ciebie”: Kontynuuj (ostatni odcinek i album z postępem), Nowe odcinki ulubionych audycji,
  Miks dnia (wyróżniony miks na porę dnia i chipy), Odkrycia i zwijane „Więcej” z półkami biblioteki.
- Puste sekcje chowają się razem z nagłówkiem; kolejność i widoczność sekcji zmienisz przyciskiem „Układ”.
- Na tabletach, składanych telefonach i w poziomie karty układają się w kolumny.

## Dla autora scalenia (nie do USAGE)

- Czysta logika w `PiterfyHomePlan` (sekcje `Hub`, `HubLayout`, zapis/odczyt, przesuwanie, ukrywanie pustych, `pickResume`,
  `featuredMix`, `columns`, `pickEpisodes`) i testy `PiterfyHomeHubPlanTest` (13). Zapis układu: `PiterfyHomeHubPrefs`
  (klucze `piterfy_home_hub_layout`, `piterfy_home_hub_more_expanded`).
- Interfejs w `PiterfyHomePanel` (sekcje, karty, siatka), okno układu `PiterfyHomeHubDialog`, integracja w `HomeTabMusicFragment`
  (akcje wznowienia/odcinka, odświeżenie w `onResume`, zwijanie „Więcej”, brak dubla „Kontynuuj”).
- `ContinueListeningAdapter.resume(future, point)` jest teraz statyczne (ta sama logika wznowienia dla półki i dla centrum).
- Stringi: `values{,-pl}/piterfy_home_hub.xml`.

## Ograniczenia i niezweryfikowane (nic nie sprawdzono na urządzeniu)

- „Ulubione audycje” to audycje z zapisanym punktem wznowienia (aplikacja nie ma osobnej listy ulubionych audycji); gdy takich nie
  ma, „Nowe odcinki” są po prostu najnowsze. Kanał powiadomień `/piterfy-api/notify/feed` (inny fork) nie jest używany, żeby nie
  zależeć od serwera. Odcinki „skończone” nie są odfiltrowywane osobno (aplikacja usuwa ich punkt wznowienia).
- Wygląd kart i siatki na telefonie, tablecie i w poziomie, tryb szklany/OLED, dostępność (nagłówki, opisy), kolejność fokusu
  na TV (centrum nie ma osobnej obsługi D-pad).
- Zmiana orientacji przelicza kolumny tylko wtedy, gdy aktywność nie jest odtwarzana od nowa.
- Odświeżenie „Kontynuuj” następuje przy powrocie na stronę główną, nie w trakcie słuchania na tym ekranie.
