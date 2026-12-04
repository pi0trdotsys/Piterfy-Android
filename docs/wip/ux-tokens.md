# Jeden system wyglądu: tokeny (notatki do USAGE / wydania)

Wspólny zestaw tokenów w `res/values/piterfy_tokens.xml`, `piterfy_attrs.xml` i `piterfy_tokens_colors.xml` (ciemny: `values-night/`).
Skala jest też w kodzie (`PiterfyTokenScale`, czysta logika) i sprawdzana testem `PiterfyTokenScaleTest`, który czyta pliki zasobów:
zmiana wartości w jednym miejscu bez drugiego psuje test. Kod Androida czyta tokeny przez `PiterfyTokens` (odstępy, promienie, kolory
z motywu, tryb szklany, czas animacji z uwzględnieniem „ogranicz ruch”).

## Tabela tokenów

| Grupa | Token (zasób) | Wartość | Uwagi |
|---|---|---|---|
| Odstępy | `piterfy_space_xs / s / m / l / xl / xxl` | 4 / 8 / 12 / 16 / 24 / 32 dp | `l` = margines ekranu (16 dp) |
| Promienie | `piterfy_radius_s / m / l / xl` | 12 / 16 / 24 / 28 dp | s: kształt mały, m: karty i kształt średni, l: przyciski, xl: arkusze |
| | `piterfy_radius_full` | 999 dp | pigułki i kółka |
| Elewacja i obrys | `piterfy_elevation_flat / raised / overlay`, `piterfy_stroke` | 0 / 2 / 6 dp, 1 dp | karty domyślnie płaskie |
| Dotyk | `piterfy_touch_min` | 48 dp | minimalny cel dotyku (też w trybie Lite) |
| Animacje | `piterfy_motion_fast / normal / slow` | 120 / 260 / 420 ms | te same co `PiterfyMotionPlan`; 0 przy ograniczonym ruchu (`PiterfyTokens.duration`) |
| Tekst | `TextAppearance.Piterfy.Display` | 28 sp, pogrubiony | nagłówek ekranu |
| | `…Title` | 20 sp, pogrubiony | nagłówek sekcji, tytuł stanu |
| | `…Body` | 15 sp | tekst, opisy, Snackbar |
| | `…Label` | 14 sp, pogrubiony | przyciski, chipy |
| | `…Caption` | 12 sp | podpisy, belka połączenia |
| Kolory | `colorSurface`, `colorOnSurface`, `colorPrimary`, `colorError` | Material3 z motywu | powierzchnia, na-powierzchni, akcent, błąd |
| | `piterfyColorWarning / OnWarning / WarningContainer / OnWarningContainer` | jasny: #8A5100 / #FFFFFF / #FFDDB3 / #2D1600; ciemny: #FFB95C / #4A2800 / #5D3A00 / #FFDDB3; OLED: kontener #241500 | ostrzeżenie (np. brak sieci) |
| | `piterfyColorMuted` | `?attr/colorOnSurfaceVariant` | tekst i ikony drugorzędne; podąża za motywami z Wyglądu |
| Szkło/klasyka | `PiterfyTokens.glass()`, `cardFill()` | półprzezroczysty nalot ~12% (szkło) albo `colorSurfaceContainerHigh` | ilustracje stanów w trybie szklanym mają przezroczysty akcent |

## Wspólne style (do użycia w układach)

`Widget.Piterfy.SectionHeader`, `Widget.Piterfy.Caption`, `Widget.Piterfy.Chip`, `Widget.Piterfy.Button.Tonal`,
`Widget.Piterfy.Card`, `Widget.Piterfy.BottomSheet.Row`, `ShapeAppearance.Piterfy.Small / Medium / Large`.

## Co zmigrowano

- `PiterfyShapeSmall / Medium`, `PiterfyButton`, `PiterfyCard`, `PiterfyChipText`, `BottomSheetIconRow(+Icon)` w `piterfy_styles.xml` i
  `styles.xml` korzystają teraz z tokenów (promienie, minimalny dotyk, odstępy).
- Snackbary (`PiterfyUndo`, `PiterfyErrorSnackbar`, zwykłe): styl `Widget.App.Snackbar*` dostał kształt małego komponentu, margines `s`
  i tekst `Body`, więc wszystkie paski wyglądają tak samo.
- `PiterfyConnectionBanner`: odstępy, wysokość wiersza i tekst z tokenów; kolory semantyczne: brak sieci = ostrzeżenie (bursztyn),
  serwer nie odpowiada = błąd, „Połączono” = akcent (wcześniej brak sieci i awaria serwera miały ten sam czerwony kolor).

## Zmiany widoczne, o których warto wiedzieć

- Kształt średni (dialogi, karty z `shapeAppearanceMediumComponent`) ma 16 dp zamiast 18 dp, a wiersze arkuszy dolnych mają odstęp 16 dp
  zamiast 20 dp: obie wartości trafiły na skalę.
- Nowe kolory ostrzeżenia dodane do czterech definicji `AppTheme` (jasny, ciemny, API 35 jasny i ciemny) oraz do nakładki OLED.

## Niezweryfikowane

Wygląd po zmianie promieni i odstępów (sprawdzono kodem, testami i lintem, nie na urządzeniu); kontrast bursztynu w nakładkach motywów z Wyglądu
(`ThemeOverlay.PiterfyTheme.*` nie zmieniają kolorów ostrzeżenia, więc zostają bursztynowe na każdym motywie).
Ekrany zajęte przez inne forki (strona główna, Podcasty, Biblioteka, Ustawienia) nie były przepisywane na tokeny.
