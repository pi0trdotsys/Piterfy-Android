"""Last.fm z automatycznym przełączaniem na Deezera i łagodniejszym alarmem.

Gdy Last.fm odrzuca klucz (HTTP 401/403), `discover.LastFm` wstrzymuje zapytania na kilka godzin (wyłącznik). Rekomendacje nie mogą
wtedy zamilknąć, więc `Recommender` przełącza się na Deezera i wraca do Last.fm, gdy pauza minie: wtedy idzie JEDNO zapytanie testowe
(`LastFm.probing`), a pierwsza odmowa od razu zakłada nową pauzę, żeby nie było lawiny prób po każdej pauzie.

Co traci się na Deezerze (Deezer nie ma tych funkcji i zwraca pustkę, nie wyjątek):
  • podobne utwory do konkretnego utworu (track.getSimilar), zostają podobni wykonawcy i ich najpopularniejsze utwory,
  • tagi i gatunki wykonawców (miksy wg pochodzenia opierają się wtedy na języku, ISRC i tagach plików),
  • scrobble z Last.fm (uczenie się ze słuchania na wszystkich urządzeniach, playlista „Rok temu o tej porze”),
  • dalsze miejsca list przebojów (geo.getTopTracks) i eksploracja tagów w trybie DJ.

Czysta logika (bez sieci, zegara i dysku), żeby dało się ją sprawdzić testami.
"""

import re

DENIED = re.compile(r"HTTP Error (401|403)\b")

FALLBACK_CODE = "lastfm_fallback"
FALLBACK_TITLE = "Last.fm odrzuca klucz (403), używam Deezera"
FALLBACK_DETAIL = ("Popraw LASTFM_API_KEY w .env (klucz jest zablokowany albo błędny), potem uruchom: docker compose up -d --no-deps "
                   "piterfy-discover. Do tego czasu rekomendacje idą z Deezera: bez podobnych utworów do utworu, tagów wykonawców "
                   "i scrobbli z Last.fm.")


class Recommender:
    """Źródło rekomendacji z tym samym interfejsem co `LastFm` i `Deezer` (similar_tracks, similar_artists, top_tracks).

    `lastfm_cls` ma `is_blocked()` (klasowy stan wyłącznika) i działa jak `LastFm()`; `deezer` to egzemplarz `Deezer`. Przełączenie
    następuje przy KAŻDYM wywołaniu: gdy wyłącznik zadziała w środku przebiegu, reszta idzie z Deezera, a pierwsze wywołanie, które
    samo zablokowało Last.fm i nic nie zwróciło, jest od razu powtórzone na Deezerze."""

    def __init__(self, lastfm_cls, deezer, api_key):
        self.lastfm_cls, self.deezer, self.api_key = lastfm_cls, deezer, api_key

    def uses_lastfm(self):
        return bool(self.api_key) and not getattr(self.lastfm_cls, "is_blocked", lambda: False)()

    @property
    def name(self):
        return "Last.fm" if self.uses_lastfm() else "Deezer"

    def _call(self, method, *args):
        if self.uses_lastfm():
            result = getattr(self.lastfm_cls(), method)(*args)
            if result or self.uses_lastfm():   # wynik jest, albo Last.fm działa i po prostu nic nie ma
                return result
        return getattr(self.deezer, method)(*args)

    def similar_tracks(self, artist, title):
        return self._call("similar_tracks", artist, title)

    def similar_artists(self, artist):
        return self._call("similar_artists", artist)

    def top_tracks(self, artist, limit):
        return self._call("top_tracks", artist, limit)


def engine_name(api_key, blocked):
    """Nazwa silnika zapisywana w historii odkryć."""
    return "Last.fm" if api_key and not blocked else "Deezer"


def is_denied(error):
    """Czy opis ostatniego błędu API to odmowa klucza (401/403), a nie chwilowa awaria."""
    return bool(error) and bool(DENIED.search(str(error)))


def level_for(row, deezer_row, fail_streak):
    """Poziom alarmu dla wiersza licznika Last.fm. Zwraca (poziom, kod alarmu albo None).

    crit, gdy Last.fm pada serią błędów, a źródła zastępczego nie ma; warn (kod `lastfm_fallback`), gdy to odmowa klucza, a Deezer
    działa (albo jeszcze nie był pytany, bo przełączenie następuje przy najbliższym przebiegu); crit zostaje, gdy zawodzą OBA źródła."""
    streak = int((row or {}).get("streak") or 0)
    if streak < fail_streak:
        return None, None
    deezer_down = bool(deezer_row) and int(deezer_row.get("streak") or 0) >= fail_streak
    if is_denied((row or {}).get("last_error")) and not deezer_down:
        return "warn", FALLBACK_CODE
    return "crit", None


def fallback_alert():
    """Alarm ostrzegawczy; `quiet`: nie wraca co kilka godzin na Telegramie (patrz health_alerts.decide)."""
    return {"level": "warn", "code": FALLBACK_CODE, "title": FALLBACK_TITLE, "detail": FALLBACK_DETAIL, "quiet": True}


def dedupe(alerts):
    """Gdy jest alarm o zastępczym źródle, osobny alarm „Last.fm odrzuca klucz API” (praca w tle) byłby dubletem."""
    if any(a.get("code") == FALLBACK_CODE for a in alerts):
        return [a for a in alerts if a.get("code") != "lastfm_denied"]
    return alerts
