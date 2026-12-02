# Last.fm odrzuca klucz: Deezer i ostrzeżenie zamiast alarmu (notatki do USAGE i do wydania)

## Do USAGE.md

**Last.fm odrzuca klucz (HTTP 403).** Rekomendacje przełączają się na Deezera samoczynnie: po trzech odmowach z rzędu serwer na 6 godzin
przestaje pytać Last.fm, a przebieg odkrywania używa Deezera (podobni wykonawcy i ich najpopularniejsze utwory). Po pauzie idzie jedno
zapytanie testowe; gdy Last.fm znów odmawia, pauza zaczyna się od nowa, a gdy odpowie, wszystko wraca do Last.fm samo. To samo dotyczy
kontenera DJ. Na Deezerze znikają: podobne utwory do konkretnego utworu, tagi i gatunki wykonawców (miksy wg pochodzenia opierają się
na języku, ISRC i tagach plików), scrobble („Nocny marek”, „Rok temu o tej porze”, uczenie się ze słuchania na wszystkich urządzeniach),
dalsze miejsca list przebojów i eksploracja tagów w trybie DJ. W pauzie te funkcje nic nie zapisują, więc po powrocie Last.fm ruszają od
tego samego miejsca.

Karta „Stan serwera” pokazuje wtedy **ostrzeżenie** „Last.fm odrzuca klucz (403), używam Deezera” (popraw `LASTFM_API_KEY` w `.env`), a nie
alarm krytyczny. Na Telegram i mail ostrzeżenie idzie tylko przy `HEALTH_NOTIFY=warn` i wtedy raz, bez przypomnień co kilka godzin.
Krytyczny alarm zostaje, gdy zawodzą oba źródła albo Last.fm pada z innego powodu niż odmowa klucza. Alarm znika sam po poprawnej odpowiedzi.

## Do opisu wydania (po polsku, krótko)

- Gdy Last.fm odrzuca klucz (403), rekomendacje idą z Deezera zamiast milknąć; po pauzie serwer robi jedną próbę, a nie serię.
- Karta „Stan serwera”: odmowa klucza Last.fm przy działającym Deezerze to ostrzeżenie (bez przypomnień na Telegramie), a nie alarm krytyczny.
- Funkcje zależne od Last.fm (tagi wykonawców, scrobble, „Rok temu o tej porze”) w pauzie pomijają przebieg po cichu i nic nie psują.

## Pliki

- Nowy `lastfm_fallback.py`: `Recommender` (wybór źródła przy każdym wywołaniu), `engine_name`, `level_for`/`fallback_alert`/`dedupe`
  (poziom i treść alarmu), `is_denied`.
- `discover.py` (minimalnie): `LastFm.is_blocked()` i `LastFm.probing` (jedna próba po pauzie), `recommend()` przez `Recommender`, etykieta
  silnika w historii, strażnicy w `lastfm_scrobbles`, `lookup_artist_tags`, `refresh_artist_tags`, `refresh_yearago`.
- `health.py`: poziom `warn` i alarm `lastfm_fallback` zamiast `lastfm_down`, gdy to odmowa klucza, a Deezer działa; usunięcie dubletu
  `lastfm_denied` z pracy w tle (`health_background.py` oznacza go `quiet`).
- `health_alerts.py`: alarmy z polem `quiet` nie wracają jako „przypomnienie” (powtarzają się tylko, gdy w serii jest też alarm bez `quiet`).
- Testy: `test_lastfm_fallback.py` (21 testów: wybór źródła, przełączenie w środku wywołania, zgodność interfejsów Deezera, jedna próba na
  okno, strażnicy, poziom alarmu, `quiet`); `test_lastfm_breaker.py` bez zmian.

## Niezweryfikowane

- Nie uruchamiałem tego na serwerze ani przeciw prawdziwemu Last.fm i Deezerowi; zachowanie po pauzie sprawdzone atrapą zegara.
- Jakość rekomendacji z samego Deezera (podobni wykonawcy) bywa niższa niż z Last.fm; to ograniczenie źródła, nie kodu.
- Każdy proces (discover i kontener DJ) uczy się odmowy osobno (3 odmowy w każdym), bo stan wyłącznika jest w pamięci procesu.
- Karta pokazuje nowe ostrzeżenie dopiero po przebiegu, w którym discover zapisze liczniki API (jak dotąd).
