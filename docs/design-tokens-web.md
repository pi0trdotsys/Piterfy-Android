# Tokeny projektowe strony Piterfy (connect/web)

Jedno miejsce prawdy dla kolorów pomocniczych, skali czcionek, promieni, odstępów i przezroczystych nakładek. Zmienne są zdefiniowane na początku
`connect/web/piterfy.css` (blok `:root`), więc działają w całej aplikacji, także w trybie Lite i w jasnym motywie. Kolory marki i motywu
(`--pf-bg`, `--pf-panel`, `--pf-card`, `--pf-text`, `--pf-muted`, `--pf-accent`…) ustawiają blok `html:not([data-pf-light])` oraz motywy
okolicznościowe; tokeny z tej listy są ich uzupełnieniem.

## Tokeny

| Grupa | Zmienne | Wartości |
| --- | --- | --- |
| Akcent | `--pf-accent`, `--pf-accent-hover` | `#1db954`, `#1ed760` (motyw może je podmienić) |
| Stany | `--pf-ok`, `--pf-warn`, `--pf-danger` | `#4ade80`, `#fbbf24`, `#ff6b6b` (≥ 4,5:1 na karcie) |
| Czcionki | `--pf-fs-xs … --pf-fs-xxxl` | 11, 12, 13, 14, 16, 18, 22, 28 px |
| Promienie | `--pf-r-xs … --pf-r-xl`, `--pf-r-pill` | 4, 8, 12, 16, 24 px, 999 px |
| Odstępy (`gap`) | `--pf-sp-1 … --pf-sp-6` | 4, 8, 12, 16, 24, 32 px |
| Nakładki jasne | `--pf-ov-1 … --pf-ov-4` | biel 6 %, 10 %, 14 %, 22 % |
| Nakładki ciemne | `--pf-shade-1`, `--pf-shade-2` | czerń 35 %, 50 % |
| Cel dotykowy | `--pf-tap` | 44 px |

## Jak dodawać style

- Rozmiar tekstu: `font-size: var(--pf-fs-md)` albo w skrócie `font: 600 var(--pf-fs-md)/1.4 Figtree, system-ui, sans-serif`. Nie wpisuj kolejnych liczb px.
- Kolor akcentu i stanów: tokeny, nie `#1db954`. Czysta biel i czerń (`#fff`, `#000`) zostają literałami.
- Nowy kolor, który ma wrócić w kilku miejscach? Dodaj token w bloku `:root` i opisz go w tej tabeli.
- Test `connect/web/design-tokens.test.cjs` nie pozwala zwiększyć liczby „gołych” kolorów i rozmiarów czcionek w żadnym pliku CSS (ratchet). Gdy ją
  zmniejszysz, obniż `BASELINE` w teście. Sprawdza też, że każdy użyty token jest zdefiniowany, oraz kontrast WCAG: tekst i tekst przygaszony 4,5:1
  oraz akcent 3:1 w domyślnym motywie i we wszystkich motywach okolicznościowych.

## Co celowo zostało poza migracją

- **Pliki startu Lite** (`lite.css`, `cover.css`, `why.css`, `podcast.css`, `status.css`): `var(--pf-fs-md)` jest dłuższe niż `13px`, a budżet bajtów
  trybu Lite (`lite-budget.test.cjs`) jest twardy. Ich bieżące liczby są w `BASELINE` jako stan wyjściowy.
- **`miniplayer.css`**: ładuje się także do okienka Picture-in-Picture, czyli osobnego dokumentu bez `piterfy.css`, więc zmienne by tam nie istniały.
- **`cast-receiver.css`**: osobna strona odbiornika Chromecast z własnymi zmiennymi.
- **Wygenerowany blok motywów** w `piterfy.css` (`tools/appearance/generate.py`): to definicje, nie użycie.
- **Odstępy `margin` i `padding`**: tokeny `--pf-sp-*` są użyte tylko w `gap` (dokładne dopasowania 4/8/12/16/24/32 px). Reszta układu ma nietypowe wartości
  (6, 10, 14 px), których zamiana na skalę zmieniłaby wygląd.

## Mapowanie wartości (zmiany wizualne ≤ 2 px)

Rozmiary czcionek idą do najbliższego stopnia, remis w górę: 9–11,5 → 11; 12–12,5 → 12; 13–13,5 → 13; 14–14,5 → 14; 15–16 → 16; 17–19 → 18; 20–23 → 22; 24–30 → 28.
Promienie: 2–4 → 4; 6–8 → 8; 10–14 → 12; 16–20 → 16; 22–24 → 24. Nakładki: biel 4–7 % → 6 %, 8–12 % → 10 %, 14–18 % → 14 %, 20–24 % → 22 %; czerń 28–40 % → 35 %, 45–60 % → 50 %.
Żółte i czerwone warianty (`#f5c542`, `#f2c94c`, `#ff6b6b`) łączą się w `--pf-warn` i `--pf-danger`. Akcent `#1db954` przechodzi na `var(--pf-accent)`, więc w motywach
okolicznościowych podąża za kolorem motywu tam, gdzie wcześniej był na stałe zielony.

## Wspólne komunikaty i stany (status.js)

- `PiterfyStatus.toast("tekst")` albo `toast({ text, action: "Cofnij", onAction, ms, tone })` to jedyne wejście dla krótkich komunikatów. Rysuje je `PiterfyFeel`
  (pełna wersja, z przyciskiem i wstrzymaniem pod palcem), `PiterfyWhy` (Lite) albo prosty `.pf-toast`. Błąd (`tone: "error"`) ma `role="alert"`.
- `PiterfyStatus.stateHtml(kind, opts)` / `stateNode(kind, opts)`: `empty` (`title`, `hint`, `action`), `loading` (`title`, `lines`; szkielet w miejscu w Lite i przy ograniczonym ruchu)
  oraz `error` (`error`, `retry`, `retryAttr`; tytuł i podpowiedź z `describe()`). Jedna struktura `.pf-state`, jedne role ARIA, tekst tylko przez `textContent`.
- `html[data-pf-conn]` = `offline` albo `down` (serwer nie odpowiada); brak atrybutu = wszystko gra. Akcja, która bez serwera nic nie zrobi, dostaje `data-pf-needs-net`: jest
  wyszarzona, ma `aria-disabled` i `title` z powodem, a dotknięcie pokazuje ten powód w toaście zamiast uruchamiać akcję. Obecnie: radio wykonawcy/albumu i przyciski DJ-a.

## Słownik nazw (web, Android i dokumentacja)

Podcasty (dział) → Audycje (kanał podcastu) → Odcinki. Ulubione (gwiazdka), Pobrania (zapisane offline), Kolejka (odtwarzanie), „Do posłuchania” (lista odkładania odcinków).
„Kanał RSS” zostaje tylko tam, gdzie chodzi o technikę (transkrypcja z kanału RSS).
