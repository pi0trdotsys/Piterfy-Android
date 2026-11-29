"""Audyt biblioteki po stronie discovera: skan raz na dobę (audit.json), trasy `/piterfy-api/audit*` i wykonywanie napraw.

  GET  /piterfy-api/audit              wynik skanu (każdy zalogowany): duplikaty, albumy bez okładki, błędne tagi
  POST /piterfy-api/audit/preview      {"id"}                   → {"actions": [zdania po polsku]} — nic nie zmienia
  POST /piterfy-api/audit/fix          {"id","confirm":true}    → {"ok","done":[…],"undo":"<token>"}  (tylko administrator Navidrome)
  POST /piterfy-api/audit/undo         {"undo":"<token>"}       → {"ok","done":[…]}                   (tylko administrator)

Napraw nie da się zrobić „po cichu”: najpierw plan z aktualnych danych Navidrome (`plan_for`), ten sam plan jest podglądem i
wykonaniem, każdy krok trafia do `done` jako zdanie. Duplikaty: gwiazdka, ocena i playlisty przechodzą na zostawioną kopię, a kopie idą
do kosza discovera (odwracalnie przez TRASH_DAYS). Tagi i okładki zapisuje kontener beets (beets/audit_worker.py) przez pliki w
katalogu `audit`; stare wartości tagów są zapisane, więc `undo` je przywraca. Nic nie jest kasowane na stałe.
"""

import base64
import json
import os
import secrets
import shutil
import sys
import threading
import time
import urllib.parse
from pathlib import Path

import audit

sys.path.insert(0, str(Path(__file__).resolve().parent / "beets"))  # audit_worker.py leży w katalogu kontenera beets
import audit_worker  # noqa: E402

EVERY_HOURS = float(os.environ.get("DISCOVER_AUDIT_EVERY_HOURS") or 24)    # 0 = bez automatycznego skanu (zostaje ręczny)
ENABLED = str(os.environ.get("DISCOVER_AUDIT", "1")).strip().lower() not in ("0", "false", "no", "nie")
COVER_TIMEOUT_S = 90
TAG_TIMEOUT_S = 60
NO_CACHE = {"Cache-Control": "no-cache"}
FIX_LOCK = threading.Lock()
SCAN_LOCK = threading.Lock()


# ── pliki wyników ──────────────────────────────────────────────────────────────────────────────────────────────────────────

def audit_file(data_dir):
    return Path(data_dir) / "audit.json"


def undo_dir(data_dir):
    return Path(data_dir) / "audit-undo"


def load(data_dir):
    try:
        data = json.loads(audit_file(data_dir).read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else None
    except (OSError, ValueError):
        return None


def save(data_dir, result):
    path = audit_file(data_dir)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(result, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    tmp.replace(path)


def empty_result():
    return {"v": audit.VERSION, "generated": None, "pending": True,
            "summary": {"duplicates": 0, "no_cover": 0, "tag_issues": 0, "fixable": 0, "songs": 0},
            "duplicates": [], "no_cover": [], "tag_issues": []}


def load_spectrum():
    try:
        data = json.loads(Path(os.environ.get("SPECTRUM_FILE") or "/app/beets/spectrum.json").read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


# ── kontekst (prawdziwy w discoverze, atrapa w testach) ───────────────────────────────────────────────────────────────────────────

class Context:
    """Wszystko, czego potrzebuje audyt od świata: Navidrome, dysk, mostek do beets, zegar. Test podstawia atrapy."""

    def __init__(self, music_dir, trash_dir, data_dir, bridge, songs, song, playlists, subsonic, rescan, submit, trash_days=30,
                 now=time.time, log=print, spectrum=None):
        self.music_dir, self.trash_dir, self.data_dir, self.bridge = Path(music_dir), Path(trash_dir), Path(data_dir), Path(bridge)
        self.songs, self.song, self.playlists, self.subsonic = songs, song, playlists, subsonic
        self.rescan, self.submit, self.trash_days, self.now, self.log = rescan, submit, trash_days, now, log
        self.spectrum = spectrum or load_spectrum


def build_context(state=None):
    """Prawdziwy kontekst: Navidrome na koncie discovera, katalogi z ustawień discovera."""
    import discover as d
    import diskrun
    holder = {}

    def nd():
        holder.setdefault("nd", d.Navidrome())
        return holder["nd"]

    def song(song_id):
        try:
            data = nd().native(f"song/{urllib.parse.quote(str(song_id), safe='')}")
        except Exception:
            return None
        return data if isinstance(data, dict) and data.get("id") else None

    def playlists():
        """Playlisty założone przez użytkownika ({"id","name","ids"}); miksy i listy discovera odtwarza on sam."""
        current = state if state is not None else d.load_state()
        out = []
        for playlist in d.as_list(nd().call("getPlaylists").get("playlists", {}).get("playlist")):
            if diskrun.managed_playlist(playlist, current, d):
                continue
            entries = nd().call("getPlaylist", id=playlist["id"]).get("playlist", {}).get("entry")
            out.append({"id": playlist["id"], "name": playlist.get("name") or "",
                        "ids": [str(e["id"]) for e in d.as_list(entries) if isinstance(e, dict) and e.get("id")]})
        return out

    def rescan():
        threading.Thread(target=lambda: nd().rescan(), name="audit-rescan", daemon=True).start()

    bridge = audit_worker.bridge_dir()
    return Context(d.MUSIC_DIR, d.TRASH_DIR, d.DATA_DIR, bridge, lambda: d.all_native_songs(nd()), song, playlists,
                   lambda endpoint, **params: nd().call(endpoint, **params), rescan,
                   lambda payload, timeout=60: audit_worker.submit(bridge, payload, timeout=timeout), trash_days=d.TRASH_DAYS, log=d.log)


# ── skan ───────────────────────────────────────────────────────────────────────────────────────────────────────────────────

def refresh(ctx, force=True):
    """Liczy audyt z aktualnych utworów Navidrome i zapisuje go; zwraca wynik. Naraz tylko jeden skan."""
    if not SCAN_LOCK.acquire(blocking=False):
        return load(ctx.data_dir) or empty_result()
    try:
        result = audit.build_audit(ctx.songs(), ctx.now(), ctx.spectrum())
        save(ctx.data_dir, result)
        return result
    finally:
        SCAN_LOCK.release()


def maybe_refresh(state, force=False):
    """Skan w pętli głównej discovera: co `DISCOVER_AUDIT_EVERY_HOURS` godzin. Błąd nie zatrzymuje odkrywania."""
    if not ENABLED or (not force and (EVERY_HOURS <= 0 or time.time() - state.get("audit_checked", 0) < EVERY_HOURS * 3600)):
        return
    import discover as d
    try:
        result = refresh(build_context(state))
        state["audit_checked"] = time.time()
        s = result["summary"]
        d.log(f"Audyt biblioteki: duplikatów {s['duplicates']}, albumów bez okładki {s['no_cover']}, problemów z tagami {s['tag_issues']}.")
    except Exception as e:
        d.log(f"Audyt biblioteki się nie udał: {e} — spróbuję za godzinę.")
        state["audit_checked"] = time.time() - EVERY_HOURS * 3600 + 3600


# ── plan naprawy ────────────────────────────────────────────────────────────────────────────────────────────────────────────

class AuditError(Exception):
    def __init__(self, message, status=400):
        super().__init__(message)
        self.status = status


def plan_for(ctx, issue_id, keep=None):
    """(rodzaj, problem, kroki) z AKTUALNYCH danych Navidrome — podgląd i wykonanie używają dokładnie tego samego planu.
    `keep` (tylko duplikaty): inny utwór do zostawienia niż polecany; musi należeć do tej grupy."""
    result = load(ctx.data_dir)
    kind, issue = audit.find_issue(result, str(issue_id))
    if not issue:
        raise AuditError("Nie znam takiego problemu — odśwież audyt.", 404)
    if keep not in (None, ""):
        if kind != "duplicate":
            raise AuditError("Wybór utworu do zostawienia dotyczy tylko duplikatów.", 400)
        if str(keep) not in {str(t["id"]) for t in issue.get("tracks") or []}:
            raise AuditError("Wybrany utwór nie należy do tej grupy duplikatów — odśwież audyt.", 409)
        issue = {**issue, "keep": str(keep)}
    try:
        if kind == "duplicate":
            live = {}
            for track in issue.get("tracks") or []:
                data = ctx.song(track["id"])
                if data and not data.get("missing"):
                    live[str(data["id"])] = data
            return kind, issue, audit.plan_duplicate(issue, live, ctx.playlists())
        live_songs = [s for s in (ctx.song(i) for i in (issue.get("items") or [])[:100]) if s and not s.get("missing")]
        if kind == "cover":
            album = [s for s in ctx.songs() if str(s.get("albumId")) == str(issue.get("albumId"))] if not live_songs else live_songs
            return kind, issue, audit.plan_cover(issue, album)
        return kind, issue, audit.plan_tags(issue, live_songs)
    except ValueError as e:
        raise AuditError(str(e), 409)


def preview(ctx, issue_id, keep=None):
    kind, issue, actions = plan_for(ctx, issue_id, keep)
    answer = {"actions": [audit.describe(a, ctx.trash_days) for a in actions]}
    if kind == "duplicate":
        answer["keep"] = str(issue.get("keep"))     # potwierdza wybór: strona porównuje go z tym, co pokazuje użytkownikowi
    return answer


# ── wykonanie ──────────────────────────────────────────────────────────────────────────────────────────────────────────────

def trash_move(path, music_dir, trash_dir):
    """Przenosi plik z biblioteki do kosza (ta sama ścieżka względem, jak w diskbudget.trash_file) i zwraca ścieżkę w koszu
    względem `trash_dir`. Liczy od teraz TRASH_DAYS."""
    path, music_dir, trash_dir = Path(path), Path(music_dir).resolve(), Path(trash_dir)
    path = path.resolve()
    if music_dir not in path.parents or not path.is_file():
        raise ValueError("plik jest poza biblioteką albo go nie ma")
    target = trash_dir / path.relative_to(music_dir)
    target.parent.mkdir(parents=True, exist_ok=True)
    if target.exists():
        target = target.with_name(f"{target.stem} (kosz {int(time.time())}){target.suffix}")
    shutil.move(str(path), str(target))
    os.utime(target)
    folder = path.parent
    while folder != music_dir and music_dir in folder.parents:
        try:
            if any(folder.iterdir()):
                break
            folder.rmdir()
        except OSError:
            break
        folder = folder.parent
    return target.relative_to(trash_dir).as_posix()


def write_undo(ctx, record):
    token = secrets.token_urlsafe(12)
    folder = undo_dir(ctx.data_dir)
    folder.mkdir(parents=True, exist_ok=True)
    (folder / f"{token}.json").write_text(json.dumps({**record, "at": ctx.now()}, ensure_ascii=False), encoding="utf-8")
    return token


def execute(ctx, kind, issue, actions, done, undo):
    """Wykonuje kroki z `plan_for`. `done` (zdania wykonanych kroków) i `undo` (rekord do cofnięcia) uzupełnia na bieżąco, żeby
    po błędzie w środku `fix` mógł zostawić cofnięcie tego, co już się stało."""
    undo.update(kind=kind, issue=issue.get("id"))
    if kind == "duplicate":
        undo.update(moved=[], star=None, ratings=[], playlists=[])
        for action in actions:
            op = action["op"]
            if op == "star":
                ctx.subsonic("star", id=action["id"])
                undo["star"] = action["id"]
            elif op == "rating":
                ctx.subsonic("setRating", id=action["id"], rating=action["value"])
                undo["ratings"].append({"id": action["id"], "previous": action.get("previous", 0)})
            elif op == "playlist_add":
                ctx.subsonic("updatePlaylist", playlistId=action["playlist"], songIdToAdd=action["id"])
                undo["playlists"].append({"playlist": action["playlist"], "id": action["id"]})
            elif op == "trash":
                source = audit.safe_rel(ctx.music_dir, action["path"])
                trash_rel = trash_move(source, ctx.music_dir, ctx.trash_dir)
                undo["moved"].append({"from": action["path"], "trash": trash_rel})
            done.append(audit.describe(action, ctx.trash_days))
        if undo["moved"]:
            ctx.rescan()
        return
    action = actions[0]
    if kind == "cover":
        response = ctx.submit({"op": "cover", "folder": action["folder"], "artist": action["artist"], "album": action["album"],
                               "songs": action["songs"]}, timeout=COVER_TIMEOUT_S)
        if response.get("pending"):
            raise AuditError("Kontener beets jeszcze szuka okładki — sprawdź za chwilę (zapiszę ją, gdy ją znajdzie).", 202)
        if not response.get("ok"):
            raise AuditError(str(response.get("error") or "Nie udało się pobrać okładki."), 502)
        if response.get("created"):
            undo.update(file=response["file"], sha256=response["sha256"])
            ctx.rescan()
        done.append(audit.describe(action, ctx.trash_days) + f" Zapisano ({response.get('source')}): {response.get('file')}.")
        return
    token = secrets.token_urlsafe(12)
    response = ctx.submit({"op": "tags", "token": token, "field": action["field"], "from": action["from"], "to": action["to"],
                           "files": action["files"]}, timeout=TAG_TIMEOUT_S)
    if response.get("pending"):
        raise AuditError("Kontener beets jeszcze zapisuje tagi — sprawdź za chwilę.", 202)
    if not response.get("ok"):
        raise AuditError("Nie udało się zapisać tagów: " + "; ".join(response.get("errors") or [str(response.get("error") or "błąd")]), 502)
    if not response.get("changed"):
        raise AuditError("Żaden plik nie zmienił się — mają już inną wartość tego tagu.", 409)
    undo.update(tags_token=token, changed=response["changed"])
    ctx.rescan()
    done.append(audit.describe({**action, "files": action["files"][:response["changed"]]}, ctx.trash_days))


def fix(ctx, issue_id, confirm=False, keep=None):
    """Naprawia jeden problem. Wymaga `confirm`; naraz jedna naprawa. Zwraca {"ok","done","undo"}."""
    if confirm is not True:
        raise AuditError("Potrzebne jest potwierdzenie (confirm: true).", 400)
    if not FIX_LOCK.acquire(blocking=False):
        raise AuditError("Trwa już inna naprawa biblioteki — spróbuj za chwilę.", 409)
    try:
        with audit_worker.Lock(ctx.bridge):
            kind, issue, actions = plan_for(ctx, issue_id, keep)
            done, record = [], {}
            try:
                execute(ctx, kind, issue, actions, done, record)
            except AuditError:
                raise
            except Exception as e:
                if any(record.get(key) for key in ("moved", "star", "ratings", "playlists")):
                    token = write_undo(ctx, record)       # część kroków już się wykonała: zostaje do cofnięcia
                    ctx.log(f"Audyt: {issue_id} przerwany ({e}); cofnięcie {token[:4]}…")
                    raise AuditError(f"Naprawa przerwała się w połowie ({str(e)[:100]}). Wykonane kroki można cofnąć tokenem {token}.", 500)
                if isinstance(e, ValueError):
                    raise AuditError(str(e)[:150], 400)
                raise
            ctx.log(f"Audyt: naprawiono {issue_id} ({kind}): " + " | ".join(done))
            return {"ok": True, "done": done, "undo": write_undo(ctx, record)}
    except BlockingIOError as e:
        raise AuditError(str(e), 409)
    finally:
        FIX_LOCK.release()


def undo(ctx, token):
    """Cofa naprawę z tokenu: pliki wracają z kosza, tagi dostają stare wartości, okładka dodana przez audyt jest usuwana."""
    if not audit_worker.valid_token(token):
        raise AuditError("Niepoprawny token cofnięcia.", 400)
    path = undo_dir(ctx.data_dir) / f"{token}.json"
    try:
        record = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        raise AuditError("Nie ma takiego cofnięcia (wygasło albo już było użyte).", 404)
    if not FIX_LOCK.acquire(blocking=False):
        raise AuditError("Trwa już inna naprawa biblioteki — spróbuj za chwilę.", 409)
    done, errors = [], []
    try:
        with audit_worker.Lock(ctx.bridge):
            kind = record.get("kind")
            if kind == "duplicate":
                for moved in record.get("moved") or []:
                    try:
                        trashed = audit.safe_rel(ctx.trash_dir, moved["trash"])
                        target = audit.safe_rel(ctx.music_dir, moved["from"])
                        if not trashed.is_file():
                            errors.append(f"{moved['from']}: pliku już nie ma w koszu")
                            continue
                        if target.exists():
                            errors.append(f"{moved['from']}: w tym miejscu jest już plik")
                            continue
                        target.parent.mkdir(parents=True, exist_ok=True)
                        shutil.move(str(trashed), str(target))
                        done.append(f"Przywróciłem „{moved['from']}” z kosza.")
                    except (ValueError, OSError) as e:
                        errors.append(f"{moved.get('from')}: {str(e)[:80]}")
                if record.get("star"):
                    ctx.subsonic("unstar", id=record["star"])
                    done.append("Zdjąłem gwiazdkę dodaną zostawionemu utworowi.")
                for rating in record.get("ratings") or []:
                    ctx.subsonic("setRating", id=rating["id"], rating=rating.get("previous", 0))
                    done.append("Przywróciłem poprzednią ocenę zostawionego utworu.")
                for added in record.get("playlists") or []:
                    index = _last_index(ctx, added["playlist"], added["id"])
                    if index is not None:
                        ctx.subsonic("updatePlaylist", playlistId=added["playlist"], songIndexToRemove=index)
                        done.append("Usunąłem zostawiony utwór z playlisty, do której go dodałem.")
                if record.get("moved"):
                    ctx.rescan()
            elif kind == "tag":
                response = ctx.submit({"op": "restore_tags", "token": record.get("tags_token")}, timeout=TAG_TIMEOUT_S)
                if not response.get("ok"):
                    errors.append("; ".join(response.get("errors") or [str(response.get("error") or "błąd")]))
                else:
                    done.append(f"Przywróciłem stare wartości tagów w {response.get('restored', 0)} plikach.")
                    ctx.rescan()
            elif kind == "cover":
                if record.get("file"):
                    response = ctx.submit({"op": "undo_cover", "file": record["file"], "sha256": record.get("sha256")}, timeout=TAG_TIMEOUT_S)
                    if response.get("ok"):
                        done.append("Usunąłem okładkę dodaną przez audyt.")
                        ctx.rescan()
                    else:
                        errors.append(str(response.get("error") or "błąd"))
            else:
                errors.append("nieznany rodzaj naprawy")
            if not errors:
                path.unlink(missing_ok=True)
            ctx.log("Audyt: cofnięto " + token[:4] + "…: " + " | ".join(done + errors))
            return {"ok": not errors, "done": done, **({"errors": errors} if errors else {})}
    except BlockingIOError as e:
        raise AuditError(str(e), 409)
    finally:
        FIX_LOCK.release()


def _last_index(ctx, playlist_id, song_id):
    """Pozycja ostatniego wystąpienia utworu na playliście albo None."""
    try:
        reply = ctx.subsonic("getPlaylist", id=playlist_id)
    except Exception:
        return None
    entries = reply.get("playlist", {}).get("entry") or []
    if isinstance(entries, dict):
        entries = [entries]
    indexes = [i for i, e in enumerate(entries) if isinstance(e, dict) and str(e.get("id")) == str(song_id)]
    return indexes[-1] if indexes else None


# ── trasy HTTP ─────────────────────────────────────────────────────────────────────────────────────────────────────────────────

def claims_admin(auth):
    """Czy token sesji Navidrome należy do administratora (claim `adm`). Ważność i podpis sprawdza już `profile_api` przed trasą."""
    try:
        payload = auth.split(" ", 1)[1].split(".")[1]
        claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
    except (IndexError, ValueError, AttributeError):
        return False
    return claims.get("adm") is True


def respond(handler, code, body, headers=None):
    handler.send(code, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json", {**NO_CACHE, **(headers or {})})


def register_routes(profile_api, log=print, context_factory=None):
    """Dopisuje trasy audytu do serwera profile_api. `context_factory` pozwala testom podstawić atrapę."""
    factory = context_factory or build_context

    def read_body(handler):
        try:
            data = handler.read_json()
        except (ValueError, OSError):
            raise AuditError("Niepoprawne żądanie.", 400)
        return data if isinstance(data, dict) else {}

    def guarded(handler, run, admin=False):
        try:
            if admin and not claims_admin(handler.headers.get("X-ND-Authorization", "")):
                return respond(handler, 403, {"error": "Naprawy biblioteki może uruchomić tylko administrator Navidrome."})
            respond(handler, 200, run())
        except AuditError as e:
            respond(handler, e.status, {"error": str(e), **({"pending": True} if e.status == 202 else {})})
        except Exception as e:
            log(f"Audyt: błąd trasy: {e}")
            respond(handler, 500, {"error": "Błąd audytu — szczegóły w logu discovera."})

    def get_audit(handler, match, user):
        ctx = factory()
        result = load(ctx.data_dir)
        if result is None:
            result = empty_result()
            if ENABLED and not SCAN_LOCK.locked():       # pierwszy raz: policz w tle, strona zapyta ponownie
                threading.Thread(target=lambda: refresh(ctx), name="audit-scan", daemon=True).start()
        respond(handler, 200, result)

    def post_preview(handler, match, user):
        body = read_body_safe(handler)
        guarded(handler, lambda: preview(factory(), str(body.get("id") or ""), body.get("keep")))

    def post_fix(handler, match, user):
        body = read_body_safe(handler)
        guarded(handler, lambda: fix(factory(), str(body.get("id") or ""), body.get("confirm"), body.get("keep")), admin=True)

    def post_undo(handler, match, user):
        body = read_body_safe(handler)
        guarded(handler, lambda: undo(factory(), str(body.get("undo") or "")), admin=True)

    def read_body_safe(handler):
        try:
            return read_body(handler)
        except AuditError:
            return {}

    profile_api.register("GET", r"/piterfy-api/audit", get_audit)
    profile_api.register("POST", r"/piterfy-api/audit/preview", post_preview)
    profile_api.register("POST", r"/piterfy-api/audit/fix", post_fix)
    profile_api.register("POST", r"/piterfy-api/audit/undo", post_undo)


# ── CLI ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────

def report(ctx, issue_id=None, apply=False, out=print):
    """`--audit`: podsumowanie (z odświeżeniem skanu); `--audit ID`: podgląd naprawy; `--audit ID --yes`: naprawa."""
    result = refresh(ctx)
    if not issue_id:
        s = result["summary"]
        out(f"Audyt biblioteki ({s.get('songs', 0)} utworów): duplikatów {s['duplicates']}, albumów bez okładki {s['no_cover']}, "
            f"problemów z tagami {s['tag_issues']}; do naprawy automatycznie: {s['fixable']}.")
        for title, key in (("Duplikaty", "duplicates"), ("Bez okładki", "no_cover"), ("Tagi", "tag_issues")):
            rows = result.get(key) or []
            if rows:
                out(f"\n{title}:")
            for row in rows[:10]:
                if key == "duplicates":
                    best = next((t for t in row["tracks"] if t["id"] == row["keep"]), row["tracks"][0])
                    out(f"  {row['id']}  {len(row['tracks'])} kopii, zostawię {audit.label(best)}: {best['path']}")
                elif key == "no_cover":
                    out(f"  {row['id']}  {row['artist']} — {row['album']} ({row['tracks']} utw.)")
                else:
                    out(f"  {row['id']}  {row['detail']}{'' if row.get('suggest') else '  [bez automatycznej poprawki]'}")
        out("\nPodgląd naprawy: --audit ID ;  naprawa: --audit ID --yes ;  cofnięcie: --audit-undo TOKEN")
        return result
    if not apply:
        for sentence in preview(ctx, issue_id)["actions"]:
            out("  • " + sentence)
        out("(podgląd — nic nie zmieniono; dodaj --yes, żeby naprawić)")
        return None
    answer = fix(ctx, issue_id, confirm=True)
    for sentence in answer["done"]:
        out("  ✓ " + sentence)
    out(f"Cofnięcie: --audit-undo {answer['undo']}")
    return answer
