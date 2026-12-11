# Tokeny wyglądu na Androidzie: odstępy, kolory, dostępność

Ten dokument opisuje, skąd w układach (`res/layout*`) mają pochodzić odstępy i kolory oraz co pilnują testy. To refaktor spójności:
wartości zostały te same, więc wygląd się nie zmienił (poza zaznaczonymi niżej poprawkami kontrastu).

## Odstępy

Margines i dopełnienie (`layout_margin*`, `padding*`) bierzemy z tokenów, nie z literałów `Ndp`.

| Token | dp | Gdzie zdefiniowany |
| --- | --- | --- |
| `piterfy_space_xs` | 4 | `piterfy_tokens.xml` (skala główna, test `PiterfyTokenScaleTest`) |
| `piterfy_space_s` | 8 | j.w. |
| `piterfy_space_m` | 12 | j.w. |
| `piterfy_space_l` | 16 | j.w. |
| `piterfy_space_xl` | 24 | j.w. |
| `piterfy_space_xxl` | 32 | j.w. |
| `piterfy_space_1`, `_2` | 1, 2 | `piterfy_spacing.xml` (kreski i szczeliny) |
| `piterfy_space_6`, `_10`, `_18`, `_20` | 6, 10, 18, 20 | `piterfy_spacing.xml` (pół stopnia między skalą główną) |
| `piterfy_space_neg_s` | -8 | `piterfy_spacing.xml` (ujemny margines) |

Drobne stopnie istnieją, bo wiele układów miało wartości spoza skali głównej, a zamiana na najbliższy token zmieniłaby wygląd bez możliwości
obejrzenia go na urządzeniu. **W nowych układach używaj skali głównej** (xs..xxl); drobne stopnie są dla układów istniejących.

Zamiana ze starych wartości: 3 i 5 dp na `xs` (4), 7 i 9 dp na `s` (8). Reszta mapuje się 1:1.

### Wyjątki (twarde dp, które zostały)

48 wartości w 22 układach: 14, 22, 28, 30, 36, 40, 56, 60, 64, 70, 75, 120 i 260 dp. Zwykle to rozmiary (okładki, pasy, szerokości),
a nie odstępy, więc nie pasują do skali. Pełna lista (plik po pliku) jest w `app/src/test/resources/piterfy_dp_baseline.txt`.

### Zapadka (`PiterfySpacingRatchetTest`)

- liczba twardych dp w żadnym układzie nie może wzrosnąć ponad liczbę z `piterfy_dp_baseline.txt`;
- nowy układ (spoza listy) nie może mieć twardego dp wcale;
- gdy zamienisz kolejne literały na tokeny, zmniejsz liczbę w pliku bazowym (test `baselineIsNotStale` pilnuje, żeby nie zostawał luz);
- każdy `@dimen/piterfy_*` użyty w układzie musi istnieć.

## Kolory

W układach nie ma `#RRGGBB`. Są dwa rodzaje kolorów:

1. **Zależne od motywu** (jasny, ciemny, OLED, nakładki wyglądu): `?attr/colorOnSurface`, `?attr/colorPrimary`, `?attr/piterfyColorMuted` itd.
2. **O stałej wartości** (leżą na okładce, ściemnieniu okładki albo stałej ciemnej powierzchni odtwarzacza i TV): `@color/piterfy_*` z
   `values/piterfy_fixed_colors.xml`:
   - `piterfy_on_media`, `_muted`, `_subtle`, `_hint`: tekst i ikony na okładce;
   - `piterfy_on_accent`, `piterfy_media_accent`: czarny tekst na jaskrawej zieleni;
   - `piterfy_media_scrim`, `_scrim_soft`, `_chip`, `_track`, `_track_faint`: ściemnienia i półprzezroczyste powierzchnie;
   - `piterfy_tv_*`: ekran odtwarzacza na telewizorze;
   - `piterfy_swatch_*`: próbki motywów w ustawieniach wyglądu;
   - `piterfy_placeholder_block`: szare bloki szkieletu listy.

`PiterfyColorAdoptionTest` pilnuje braku literałów i istnienia każdego użytego `@color/piterfy_*`.

### Kontrast (`PiterfyContrastTest`)

Test liczy kontrast WCAG 2.x dla kluczowych par: tekst 4,5:1, obrys i akcent elementu 3:1. Obejmuje motyw jasny, ciemny i OLED, kolory
ostrzeżeń, wszystkie nakładki wyglądu i kolory stałe. Przy wprowadzaniu testu poprawiono:

| Gdzie | Co | Przed | Po |
| --- | --- | --- | --- |
| Ciemny motyw | `md_theme_dark_outline` (obrys na powierzchni) | `#535353` (2,2:1) | `#6B6B6B` (3,2:1) |
| OLED | `md_theme_amoled_outline` | `#3E4A40` (2,3:1) | `#5E6A60` (3,7:1) |
| Generator wyglądu | `on_color` wybiera czerń albo biel wg kontrastu WCAG, a nie wg jasności bez linearyzacji | biały tekst na różowym akcencie Noir Neon 3,0:1 | czarny 6,9:1 |
| Generator wyglądu | obrys nakładek jest przesuwany ku tekstowi przygaszonemu, aż da 3:1 | Papier, Sakura i Wiosna poniżej 3:1 | 3:1 i więcej |
| Motyw Wiosna / Wielkanoc | akcent `#4FA84A` na `#4BA046`, tekst przygaszony `#6A8062` na `#657B5D` | 3,0:1 i 4,3:1 | 3,3:1 i 4,6:1 |

Nakładki wyglądu są generowane (`python3 tools/appearance/generate.py`); poprawki są w `tools/appearance/catalog.py` i `generate.py`, a pliki
wynikowe (`piterfy_themes.xml`, `PiterfyCatalog.kt`, blok motywów w `connect/web/piterfy.css`) wygenerowane ponownie. Zmieniły się kolory
tekstu na akcencie w motywach: Noir Neon, Boże Narodzenie, Biało-czerwony, Sakura, Złoto, Halloween i Wiosna (czerń zamiast bieli albo odwrotnie).

## Dostępność

`PiterfyAccessibilityGuardTest` (czyta XML; TalkBack i czcionkę 200% trzeba sprawdzić na urządzeniu):

- każdy `ImageView`/`ImageButton` ma `android:contentDescription` albo `android:importantForAccessibility="no"` (ozdoby: okładki, ilustracje,
  ikony przy podpisie). Nowe teksty są w `values/piterfy_a11y.xml` i `values-pl/piterfy_a11y.xml`; tam, gdzie istniał odpowiedni tekst, użyto go
  (`content_description_more_options`, `piterfy_play`, `favorite_icon_description`, teksty `exo_controls_*` z Media3 dla przycisków odtwarzacza).
  Opisy ustawiane w kodzie (np. stan odtwarzania) nadpisują opis z układu;
- klikalny element o stałym rozmiarze poniżej 48 dp bez `minWidth`/`minHeight` musi być na liście `piterfy_touch_baseline.txt`;
- teksty z `android:textSize` nie mają stałej wysokości w dp (przyciski narzędzi tekstu piosenki rosną z czcionką: `wrap_content` + `minHeight 48dp`).

Powiększone cele dotykowe do 48 dp: przyciski sterowania w odtwarzaczu poziomym i na tabletach (`exo_*`, ikona nie zmienia rozmiaru, bo dopełnienie
zachowuje dawny obszar ikony), `piterfy_queue_more`, `search_directory_button` oraz przyciski „więcej” (`...more_button`) na listach albumów,
wykonawców i playlist oraz udostępnień (kontener `minWidth/minHeight`, ikona wyśrodkowana).

Wyjątki nadal poniżej 48 dp (potrzebują obejrzenia na urządzeniu albo `TouchDelegate` w kodzie): awatar w pasku (`toolbar_avatar`, 36 dp),
przyciski mini-odtwarzacza rysowane jako `background` (`player_header_*`, 28 i 40 dp) i przyciski widżetów (RemoteViews).
